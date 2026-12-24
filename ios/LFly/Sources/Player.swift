import AVFoundation
import MediaPlayer
import Observation
import UIKit

/// Playback: AVQueuePlayer (plus an outgoing player during crossfades), LFly's own queue,
/// lock screen and Control Center (Now Playing and remote commands), N+1 pre-buffering,
/// offline-first lyrics, and optional 5-band AudioEqualizer audio mix.
@MainActor
@Observable
final class Player {
    private(set) var queue: [Song] = []
    private(set) var index: Int = 0
    private(set) var isPlaying = false
    private(set) var isLoading = false
    /// AVPlayer itself is playing. `isPlaying` is what the listener asked for: it stays true through
    /// a phone call, headphones pulled out or a stall.
    private(set) var isSounding = false
    private(set) var position: Double = 0
    private(set) var duration: Double = 0
    private(set) var lyrics: SongLyrics?
    private(set) var lyricsLoading = false
    /// The lyrics source the listener picked (an id of `lyricsSources()`), or nil for the usual race.
    private(set) var lyricsSource: String? = UserDefaults.standard.string(forKey: "lyricsSource")
    /// When `position` was last read from the player, to run it on between reads.
    private(set) var positionAt = Date.now
    private(set) var error: String?
    private(set) var shuffle = false
    /// When the queue runs out, YouTube Music's next songs follow (the phone's ∞).
    private(set) var autoplay = UserDefaults.standard.object(forKey: "autoplayOn") as? Bool ?? true
    /// Where the song plays from ("YouTube Music (VISIONOS)", "Monochrome", "Scaricato").
    private(set) var provider: String?
    private(set) var currentStreamInfo: String?
    private(set) var repeatMode: RepeatMode = .off
    /// Playback speed (pitch kept).
    private(set) var rate: Float = 1
    /// When the sleep timer stops the music; `endOfSong` stops after this one.
    private(set) var sleepAt: Date?
    private(set) var sleepAtEndOfSong = false

    @ObservationIgnored weak var equalizer: AudioEqualizer?
    @ObservationIgnored weak var library: Library?

    var crossfadeSeconds: Int {
        didSet {
            let clamped = min(max(crossfadeSeconds, 0), 12)
            if clamped != crossfadeSeconds {
                crossfadeSeconds = clamped
                return
            }
            UserDefaults.standard.set(crossfadeSeconds, forKey: "crossfadeSeconds")
        }
    }

    var automixEnabled: Bool {
        didSet { UserDefaults.standard.set(automixEnabled, forKey: "automixEnabled") }
    }

    var automixStyle: String {
        didSet { UserDefaults.standard.set(automixStyle, forKey: "automixStyle") }
    }

    var audioQuality: String {
        didSet { UserDefaults.standard.set(audioQuality, forKey: "audioQuality") }
    }

    private(set) var dislikedIds: Set<String>

    enum RepeatMode { case off, all, one }

    /// In a Party as a guest: the controls go to the host instead (true = handled).
    enum PartyAction { case toggle, next, previous, seek }
    var partyTransport: ((PartyAction, Int64) -> Bool)?
    private var partyDrift: SyncEngine.DriftAction = .none

    var current: Song? { queue.indices.contains(index) ? queue[index] : nil }

    /// The current song is really being heard now (what "Il tuo mese" counts).
    var isHeard: Bool { isPlaying && !isLoading && isSounding }

    let launchMuted: Bool

    private let core: Core
    private let fallbackLibrary: Library
    private var activeLibrary: Library { library ?? fallbackLibrary }

    /// A queue player: the song after this one waits in its queue, buffering.
    private var avPlayer = AVQueuePlayer()
    private var fadingOutPlayer: AVPlayer?
    private var crossfadeTask: Task<Void, Never>?
    private var crossfadeStartedForSongId: String?

    private var timeObserver: Any?
    private var endObserver: NSObjectProtocol?
    private var loadTask: Task<Void, Never>?
    /// Streams resolved ahead, by song id.
    private var ready: [String: AudioStream] = [:]
    /// The next song already queued in the player behind this one, where AVQueuePlayer buffers it
    /// ahead (the phone's N+1 pre-cache: up to two minutes, some 2 MB at 130 kbit/s).
    private var warm: (id: String, item: AVPlayerItem)?
    private var controlObs: NSKeyValueObservation?
    private var itemObs: NSKeyValueObservation?
    /// The song whose refused URL was already resolved again once.
    private var retried: String?
    /// Per-track source overrides ("YOUTUBE_MUSIC", "MONOCHROME", "AUTO").
    private var trackOverrides: [String: String]

    /// Where songs play from first ("YOUTUBE_MUSIC", "AUTO", "MONOCHROME"). On iPhone YouTube
    /// Music by default: Auto waits 1.5 s more for Monochrome on every song.
    var playbackSource: String = UserDefaults.standard.string(forKey: "playbackSource") ?? "YOUTUBE_MUSIC" {
        didSet {
            UserDefaults.standard.set(playbackSource, forKey: "playbackSource")
            core.setPlaybackSource(name: playbackSource)
            ready.removeAll()
            dropWarm()
            prepareNext()
        }
    }
    private var activeStreamDurationMs: Int64?
    private var activeLocalMp4Duration: Double?
    private var trueDurationLimit: Double?
    private var endedItemId: ObjectIdentifier?
    private var lastReportedNowPlayingDuration: Double = 0
    private var artwork: (id: String, image: MPMediaItemArtwork)?
    /// The queue in its own order, to go back to when shuffle goes off.
    private var unshuffled: [Song]?
    private var sleepTask: Task<Void, Never>?
    private var extending = false
    /// Songs in a row that could not play: a few are skipped, more than that is the network missing.
    private var failures = 0
    private static let maxFailures = 3

    init(core: Core, library: Library) {
        self.core = core
        self.fallbackLibrary = library
        self.library = library

        let d = UserDefaults.standard
        let mutedArg = d.bool(forKey: "mute") || ProcessInfo.processInfo.arguments.contains("-mute")
        self.launchMuted = mutedArg
        self.crossfadeSeconds = min(max(d.integer(forKey: "crossfadeSeconds"), 0), 12)
        self.automixEnabled = d.bool(forKey: "automixEnabled")
        self.automixStyle = d.string(forKey: "automixStyle") ?? "AUTO"
        self.audioQuality = d.string(forKey: "audioQuality") ?? "HIGH"
        self.dislikedIds = Set(d.stringArray(forKey: "dislikedIds") ?? [])
        self.trackOverrides = (d.dictionary(forKey: "trackSourceOverrides") as? [String: String]) ?? [:]

        core.setPlaybackSource(name: playbackSource)
        if !mutedArg {
            try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .default, policy: .longFormAudio)
        }
        configurePlayer(avPlayer)
        endObserver = NotificationCenter.default.addObserver(forName: AVPlayerItem.didPlayToEndTimeNotification, object: nil, queue: .main) { [weak self] note in
            MainActor.assumeIsolated {
                guard let self, let item = note.object as? AVPlayerItem, item === self.avPlayer.currentItem else { return }
                self.handleItemEnded(item: item)
            }
        }
        setupRemoteCommands()
    }

    private func configurePlayer(_ player: AVQueuePlayer) {
        if launchMuted {
            player.isMuted = true
            player.volume = 0.0
        }
        player.automaticallyWaitsToMinimizeStalling = false
        player.actionAtItemEnd = .pause
        timeObserver = player.addPeriodicTimeObserver(forInterval: CMTime(seconds: 0.25, preferredTimescale: 600), queue: .main) { [weak self] time in
            MainActor.assumeIsolated { self?.tick(time) }
        }
        controlObs = player.observe(\.timeControlStatus) { [weak self] _, _ in
            DispatchQueue.main.async { MainActor.assumeIsolated { self?.controlChanged() } }
        }
    }

    private func detachObservers(from player: AVQueuePlayer) {
        if let obs = timeObserver {
            player.removeTimeObserver(obs)
            timeObserver = nil
        }
        controlObs?.invalidate()
        controlObs = nil
    }

    /// Plays [songs] from [start]: the queue becomes that list, mixed after that song when shuffle
    /// is on, as on the phone.
    func play(_ songs: [Song], from start: Int = 0) {
        guard songs.indices.contains(start) else { return }
        cancelCrossfade()
        failures = 0
        if shuffle {
            unshuffled = songs
            var rest = songs
            let first = rest.remove(at: start)
            queue = [first] + rest.shuffled()
            index = 0
        } else {
            queue = songs
            index = start
        }
        load()
    }

    /// Puts [song] right after the one playing.
    func playNext(_ song: Song) {
        guard let playing = current else { return play([song]) }
        // A copy of it before the one playing leaves its place: the index moves back with it.
        index -= queue[..<index].filter { $0.id == song.id && $0.id != playing.id }.count
        queue.removeAll { $0.id == song.id && $0.id != playing.id }
        queue.insert(song, at: min(index + 1, queue.count))
        prepareNext()
    }

    /// Puts [song] at the end of the queue.
    func addToQueue(_ song: Song) {
        guard current != nil else { return play([song]) }
        queue.append(song)
        prepareNext()
    }

    /// Clears all upcoming tracks after the currently playing song.
    func clearUpcoming() {
        guard index + 1 < queue.count else { return }
        queue.removeSubrange((index + 1)..<queue.count)
        dropWarm()
    }

    func toggleDislike(_ song: Song) {
        if dislikedIds.contains(song.id) {
            dislikedIds.remove(song.id)
        } else {
            dislikedIds.insert(song.id)
        }
        UserDefaults.standard.set(Array(dislikedIds), forKey: "dislikedIds")
    }

    func trackSourceOverride(_ songId: String) -> String? {
        trackOverrides[songId]
    }

    func setTrackSourceOverride(_ songId: String, source: String?) {
        if let s = source?.trimmingCharacters(in: .whitespacesAndNewlines), !s.isEmpty {
            trackOverrides[songId] = s
        } else {
            trackOverrides.removeValue(forKey: songId)
        }
        UserDefaults.standard.set(trackOverrides, forKey: "trackSourceOverrides")
        ready.removeValue(forKey: songId)
        core.forgetStream(songId: songId)
        if warm?.id == songId { dropWarm(); prepareNext() }
        if current?.id == songId {
            load()
        }
    }

    /// Shuffle keeps the song playing and mixes the rest; off puts the list back in order.
    func toggleShuffle() {
        guard let cur = current else { return }
        if shuffle, let original = unshuffled {
            // What was taken out meanwhile stays out, what was added follows.
            let here = Set(queue.map(\.id))
            let kept = original.filter { here.contains($0.id) }
            let had = Set(kept.map(\.id))
            queue = kept + queue.filter { !had.contains($0.id) }
            index = queue.firstIndex { $0.id == cur.id } ?? 0
            unshuffled = nil
        } else {
            unshuffled = queue
            var rest = queue
            rest.remove(at: index)
            queue = [cur] + rest.shuffled()
            index = 0
        }
        shuffle.toggle()
        ready.removeAll()
        dropWarm()
        prepareNext()
    }

    func toggleAutoplay() {
        autoplay.toggle()
        UserDefaults.standard.set(autoplay, forKey: "autoplayOn")
        if autoplay { extendIfNeeded() }
    }

    /// Near the queue's end with autoplay on: YouTube Music's next songs join it.
    private func extendIfNeeded() {
        guard autoplay, partyTransport == nil, repeatMode == .off, let cur = current, index + 2 >= queue.count, !extending else { return }
        extending = true
        Task { [weak self] in
            guard let self else { return }
            defer { self.extending = false }
            let more = (try? await self.core.upNext(song: cur)) ?? []
            // Another list may play by now: these songs were for the one before.
            guard self.queue.contains(where: { $0.id == cur.id }) else { return }
            let have = Set(self.queue.map(\.id))
            let new = more.filter { !have.contains($0.id) }.prefix(20)
            guard !new.isEmpty else { return }
            self.queue.append(contentsOf: new)
            self.prepareNext()
        }
    }

    /// Off → all → one → off, as on the phone.
    func cycleRepeat() {
        repeatMode = switch repeatMode { case .off: .all; case .all: .one; case .one: .off }
    }

    /// Plays the queue's song at [i].
    func jump(to i: Int) {
        guard queue.indices.contains(i) else { return }
        cancelCrossfade()
        index = i
        load()
    }

    func removeFromQueue(at offsets: IndexSet) {
        let playing = current?.id
        for i in offsets.sorted(by: >) where i != index {
            queue.remove(at: i)
            if i < index { index -= 1 }
        }
        if let id = playing, let i = queue.firstIndex(where: { $0.id == id }) { index = i }
        prepareNext()
    }

    func moveInQueue(from: IndexSet, to: Int) {
        let playing = current?.id
        queue.move(fromOffsets: from, toOffset: to)
        if let id = playing, let i = queue.firstIndex(where: { $0.id == id }) { index = i }
        prepareNext()
    }

    // MARK: Party (guest side, as the phone's applyRemoteState)

    /// The host plays [song] at [targetMs]: change song if needed, else follow its position.
    func applyRemoteState(_ song: Song, targetMs: Int64, playing: Bool) {
        if current?.id != song.id {
            avPlayer.rate = playing ? 1 : 0
            partyDrift = .none
            if let i = queue.firstIndex(where: { $0.id == song.id }) { index = i } else { queue = [song]; index = 0 }
            load()
            return
        }
        applyRemotePosition(targetMs: targetMs, playing: playing)
    }

    /// Small drift is closed by playing 2% faster or slower (pitch kept), a big one by a seek.
    func applyRemotePosition(targetMs: Int64, playing: Bool) {
        guard current != nil, !isLoading else { return }
        if !playing {
            partyDrift = .none
            if isPlaying { avPlayer.pause(); isPlaying = false; updateNowPlaying() }
            return
        }
        if !isPlaying { avPlayer.play(); isPlaying = true }
        let now = Int64(livePosition() * 1000)
        let action = SyncEngine.driftAction(targetMs - now, playing: true, previous: partyDrift)
        switch action {
        case .seek: partyDrift = .none; avPlayer.rate = 1; localSeek(Double(targetMs) / 1000)
        case .speedUp: partyDrift = .speedUp; avPlayer.rate = SyncEngine.speedUp
        case .slowDown: partyDrift = .slowDown; avPlayer.rate = SyncEngine.slowDown
        case .none: partyDrift = .none; if avPlayer.rate != rate { avPlayer.rate = rate }
        }
        updateNowPlaying()
    }

    /// The host's queue, shown here without touching what plays.
    func mirrorRemoteQueue(_ songs: [Song], index i: Int) {
        let playing = current?.id
        queue = songs
        index = playing.flatMap { id in songs.firstIndex { $0.id == id } } ?? i
    }

    func resetPartyAdjustments() {
        partyDrift = .none
        if isPlaying { avPlayer.rate = rate }
    }

    func setRate(_ r: Float) {
        rate = r
        avPlayer.currentItem?.audioTimePitchAlgorithm = .timeDomain
        if isPlaying { avPlayer.rate = r }
        updateNowPlaying()
    }

    func refreshEqualizerMix() {
        guard let item = avPlayer.currentItem else { return }
        Task { [weak self] in
            guard let self else { return }
            let mix = await self.equalizer?.makeAudioMix(for: item.asset)
            guard self.avPlayer.currentItem === item else { return }
            item.audioMix = mix
        }
    }

    /// Stops the music after [minutes], or at the end of this song (nil); 0 turns it off.
    func sleep(minutes: Int?) {
        sleepTask?.cancel()
        sleepAt = nil
        sleepAtEndOfSong = false
        guard let m = minutes else {
            sleepAtEndOfSong = true
            return
        }
        guard m > 0 else { return }
        let at = Date.now.addingTimeInterval(TimeInterval(m * 60))
        sleepAt = at
        sleepTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(Double(m * 60)))
            guard !Task.isCancelled, let self else { return }
            if self.isPlaying { self.toggle() }
            self.sleepAt = nil
        }
    }

    func toggle() {
        if let route = partyTransport, route(.toggle, 0) { return }
        guard current != nil else { return }
        // Nothing to go on with (it could not play before): the song is looked for again.
        if !isPlaying, !isLoading, avPlayer.currentItem == nil || avPlayer.currentItem?.status == .failed {
            return load()
        }
        if isPlaying { avPlayer.pause() } else { avPlayer.play(); if rate != 1 { avPlayer.rate = rate } }
        isPlaying.toggle()
        updateNowPlaying()
    }

    private func handleItemEnded(item: AVPlayerItem?) {
        guard let item else { return }
        let id = ObjectIdentifier(item)
        guard endedItemId != id else { return }
        endedItemId = id
        ended()
    }

    /// A song played to its end: the sleep timer, repeat one, then the next (or the first again).
    private func ended() {
        // A Party's guest waits for its host, whose song ends too: asking for the next one would
        // make the host, and everybody with it, skip one more.
        if partyTransport != nil { return }
        if sleepAtEndOfSong {
            sleepAtEndOfSong = false
            avPlayer.pause()
            isPlaying = false
            updateNowPlaying()
            return
        }
        switch repeatMode {
        case .one: seek(to: 0); avPlayer.play()
        case .all where index + 1 >= queue.count: jump(to: 0)
        default: next()
        }
    }

    func next() {
        if let route = partyTransport, route(.next, 0) { return }
        cancelCrossfade()
        if index + 1 >= queue.count, autoplay, let cur = current {
            let place = index
            let wasPlaying = isPlaying
            Task { [weak self] in
                guard let self else { return }
                let more = (try? await self.core.upNext(song: cur)) ?? []
                // The listener chose something else, or paused, while these were looked for.
                guard self.current?.id == cur.id, self.index == place, !wasPlaying || self.isPlaying else { return }
                let have = Set(self.queue.map(\.id))
                let new = more.filter { !have.contains($0.id) }.prefix(20)
                if new.isEmpty { self.stopAtEnd() } else {
                    self.queue.append(contentsOf: new)
                    self.index += 1
                    self.load()
                }
            }
            return
        }
        guard index + 1 < queue.count else {
            avPlayer.pause()
            isPlaying = false
            updateNowPlaying()
            return
        }
        index += 1
        load()
    }

    private func stopAtEnd() {
        avPlayer.pause()
        isPlaying = false
        updateNowPlaying()
    }

    func previous() {
        if let route = partyTransport, route(.previous, 0) { return }
        // As Music: back to the start first, then the song before.
        if position > 3 || index == 0 {
            seek(to: 0)
            return
        }
        cancelCrossfade()
        index -= 1
        load()
    }

    func seek(to seconds: Double) {
        if let route = partyTransport, route(.seek, Int64(seconds * 1000)) { return }
        localSeek(seconds)
    }

    private func localSeek(_ seconds: Double) {
        let maxTarget = duration > 0 ? max(0, duration - 0.1) : max(0, seconds)
        let clamped = min(max(0, seconds.isFinite ? seconds : 0), maxTarget)
        avPlayer.seek(to: CMTime(seconds: clamped, preferredTimescale: 600))
        position = clamped
        positionAt = .now
        updateNowPlaying()
    }

    // MARK: Loading & Crossfade

    private func cancelCrossfade() {
        crossfadeTask?.cancel()
        crossfadeTask = nil
        fadingOutPlayer?.pause()
        fadingOutPlayer = nil
        avPlayer.isMuted = launchMuted
        avPlayer.volume = launchMuted ? 0.0 : 1.0
    }

    private func startCrossfade(fadeSeconds: Double) {
        guard queue.indices.contains(index + 1) else { return }
        crossfadeTask?.cancel()
        fadingOutPlayer?.pause()

        let outgoing = avPlayer
        dropWarm()
        detachObservers(from: outgoing)
        fadingOutPlayer = outgoing

        let incoming = AVQueuePlayer()
        incoming.isMuted = launchMuted
        incoming.volume = 0.0
        configurePlayer(incoming)
        avPlayer = incoming

        index += 1
        load(initialVolume: 0.0)

        crossfadeTask = Task { [weak self, weak outgoing, weak incoming] in
            let steps = max(1, Int(fadeSeconds / 0.04))
            for step in 1...steps {
                try? await Task.sleep(for: .milliseconds(40))
                guard !Task.isCancelled else { return }
                let muted = self?.launchMuted ?? false
                let t = Float(step) / Float(steps)
                outgoing?.volume = muted ? 0.0 : max(0, 1 - t)
                incoming?.volume = muted ? 0.0 : min(1, t)
            }
            outgoing?.pause()
            if let self, self.fadingOutPlayer === outgoing {
                self.fadingOutPlayer = nil
            }
            let muted = self?.launchMuted ?? false
            incoming?.isMuted = muted
            incoming?.volume = muted ? 0.0 : 1.0
        }
    }

    private func load(initialVolume: Float = 1.0) {
        guard let song = current else { return }
        loadTask?.cancel()
        itemObs = nil
        crossfadeStartedForSongId = nil
        activeStreamDurationMs = nil
        activeLocalMp4Duration = nil
        trueDurationLimit = nil
        endedItemId = nil
        lastReportedNowPlayingDuration = 0
        avPlayer.isMuted = launchMuted
        avPlayer.volume = launchMuted ? 0.0 : initialVolume

        // The next song, already queued and buffering: it takes over at once.
        if let w = warm, w.id == song.id, w.item.status != .failed, avPlayer.items().contains(where: { $0 === w.item }) {
            warm = nil
            loadTask = nil
            lyrics = nil
            lyricsLoading = true
            position = 0
            positionAt = .now
            error = nil

            if avPlayer.currentItem !== w.item { avPlayer.advanceToNextItem() }
            if let s = ready.removeValue(forKey: song.id) {
                provider = s.provider
                currentStreamInfo = Self.formatStreamInfo(s)
                activeStreamDurationMs = s.durationMs
            }
            let rawItemDur = w.item.duration.seconds
            let (trueDur, clampEnd) = Self.resolveTrueDuration(
                itemDuration: rawItemDur.isFinite ? rawItemDur : nil,
                streamDurationMs: activeStreamDurationMs,
                catalogueDurationMs: song.durationMs,
                localMp4Duration: nil
            )
            duration = trueDur
            if trueDur > 0 && (clampEnd || activeStreamDurationMs != nil) {
                w.item.forwardPlaybackEndTime = CMTime(seconds: trueDur, preferredTimescale: 600)
            }
            trueDurationLimit = clampEnd && trueDur > 0 ? trueDur : nil

            activeLibrary.played(Self.songWithResolvedDuration(song, durationSeconds: trueDur))
            w.item.audioTimePitchAlgorithm = .timeDomain
            watch(w.item, song: song)
            avPlayer.play()
            if rate != 1 { avPlayer.rate = rate }
            isPlaying = true
            isLoading = false
            controlChanged()
            updateNowPlaying()
            prepareNext()
            extendIfNeeded()
            Task { [weak self] in
                guard let self else { return }
                if let mix = await self.equalizer?.makeAudioMix(for: w.item.asset), self.avPlayer.currentItem === w.item {
                    w.item.audioMix = mix
                }
            }
            loadLyrics()
            return
        }

        // The old song goes now: while the new URL is found nothing plays and the spinner shows.
        avPlayer.removeAllItems()
        warm = nil
        isLoading = true
        error = nil
        lyrics = nil
        lyricsLoading = true
        position = 0
        positionAt = .now
        duration = Self.resolveTrueDuration(
            itemDuration: nil,
            streamDurationMs: nil,
            catalogueDurationMs: song.durationMs,
            localMp4Duration: nil
        ).duration
        currentStreamInfo = nil
        updateNowPlaying()
        loadTask = Task { [weak self] in
            guard let self else { return }
            do {
                let item: AVPlayerItem
                // A downloaded song plays from its file, without a network.
                if let local = self.activeLibrary.localFile(for: song) {
                    let ext = local.pathExtension.lowercased()
                    if ext == "m4a" || ext == "mp4" {
                        Mp4DurationHelper.fixFragmentedHeaderIfNeeded(at: local)
                        self.activeLocalMp4Duration = Mp4DurationHelper.trueDuration(of: local)
                    } else {
                        self.activeLocalMp4Duration = nil
                    }
                    self.activeStreamDurationMs = nil
                    item = AVPlayerItem(asset: AVURLAsset(url: local))
                    self.provider = "Scaricato"
                    self.currentStreamInfo = "File locale • \(local.pathExtension.uppercased())"
                } else {
                    let stream = try await self.stream(for: song)
                    self.provider = stream.provider
                    self.currentStreamInfo = Self.formatStreamInfo(stream)
                    self.activeStreamDurationMs = stream.durationMs
                    self.activeLocalMp4Duration = nil
                    item = try Self.item(stream)
                }
                if let mix = await self.equalizer?.makeAudioMix(for: item.asset) {
                    item.audioMix = mix
                }
                guard !Task.isCancelled, self.current?.id == song.id else { return }
                let rawItemDur = item.duration.seconds
                let (trueDur, clampEnd) = Self.resolveTrueDuration(
                    itemDuration: rawItemDur.isFinite ? rawItemDur : nil,
                    streamDurationMs: self.activeStreamDurationMs,
                    catalogueDurationMs: song.durationMs,
                    localMp4Duration: self.activeLocalMp4Duration
                )
                self.duration = trueDur
                if trueDur > 0 && (clampEnd || self.activeStreamDurationMs != nil || self.activeLocalMp4Duration != nil) {
                    item.forwardPlaybackEndTime = CMTime(seconds: trueDur, preferredTimescale: 600)
                }
                self.trueDurationLimit = clampEnd && trueDur > 0 ? trueDur : nil
                self.endedItemId = nil
                if !self.launchMuted {
                    try? AVAudioSession.sharedInstance().setActive(true)
                }
                self.activeLibrary.played(Self.songWithResolvedDuration(song, durationSeconds: trueDur))
                item.audioTimePitchAlgorithm = .timeDomain
                self.watch(item, song: song)
                self.avPlayer.replaceCurrentItem(with: item)
                self.avPlayer.isMuted = self.launchMuted
                // In a crossfade the volume is the fade's: over already when the song took long to
                // come, and putting it back to 0 here would leave the song silent.
                if initialVolume > 0 { self.avPlayer.volume = self.launchMuted ? 0.0 : initialVolume }
                self.avPlayer.play()
                if self.rate != 1 { self.avPlayer.rate = self.rate }
                self.isPlaying = true
                self.controlChanged()
                self.updateNowPlaying()
                self.prepareNext()
                self.extendIfNeeded()
                await self.fetchLyrics(song, forceSource: nil)
            } catch {
                guard !Task.isCancelled else { return }
                self.isLoading = false
                self.error = error.localizedDescription
                self.skipUnplayable()
            }
        }
    }

    /// A song that cannot play is skipped, as on the phone; after a few in a row the music stops
    /// there, or a moment without a network would run through the whole queue. A Party's guest
    /// waits for its host's next song.
    private func skipUnplayable() {
        failures += 1
        guard partyTransport == nil, failures < Self.maxFailures, index + 1 < queue.count else {
            if partyTransport == nil {
                failures = 0
                isPlaying = false
                updateNowPlaying()
            }
            return
        }
        next()
    }

    func loadLyrics(forceSource: String? = nil) {
        guard let song = current else { return }
        lyrics = nil
        lyricsLoading = true
        Task { await fetchLyrics(song, forceSource: forceSource) }
    }

    private func fetchLyrics(_ song: Song, forceSource: String?) async {
        lyricsLoading = true
        let requested = forceSource ?? lyricsSource
        if requested == nil, let offline = activeLibrary.offlineLyrics(for: song.id) {
            guard current?.id == song.id else { return }
            lyrics = offline
            lyricsLoading = false
            return
        }
        let l = try? await core.lyrics(song: song, source: requested)
        guard current?.id == song.id else { return }
        lyrics = l
        lyricsLoading = false
        if let l, activeLibrary.isDownloaded(song), activeLibrary.downloadLyricsWithSongs, activeLibrary.offlineLyrics(for: song.id) == nil {
            activeLibrary.saveOfflineLyrics(l, for: song)
        }
    }

    /// Lyrics from that source only (nil: all of them, the best wins), now and for the next songs.
    func setLyricsSource(_ id: String?) {
        lyricsSource = id
        UserDefaults.standard.set(id, forKey: "lyricsSource")
        guard current != nil else { return }
        loadLyrics(forceSource: id)
    }

    nonisolated static func resolveTrueDuration(
        itemDuration: Double?,
        streamDurationMs: Int64?,
        catalogueDurationMs: Int64,
        localMp4Duration: Double?
    ) -> (duration: Double, clampEnd: Bool) {
        let ref: Double? = if let localMp4Duration, localMp4Duration.isFinite, localMp4Duration > 0 {
            localMp4Duration
        } else if let streamDurationMs, streamDurationMs > 0 {
            Double(streamDurationMs) / 1000.0
        } else if catalogueDurationMs > 0 {
            Double(catalogueDurationMs) / 1000.0
        } else {
            nil
        }

        if let itemDuration, itemDuration.isFinite, itemDuration > 0 {
            if let ref, itemDuration > ref * 1.55 {
                return (ref, clampEnd: true)
            }
            return (itemDuration, clampEnd: false)
        }
        if let ref {
            return (ref, clampEnd: true)
        }
        return (0, clampEnd: false)
    }

    private nonisolated static func songWithResolvedDuration(_ song: Song, durationSeconds: Double) -> Song {
        guard song.durationMs <= 0, durationSeconds.isFinite, durationSeconds > 0 else { return song }
        let ms = Int64((durationSeconds * 1000).rounded())
        var updatedRaw = song.raw
        if let data = song.raw.data(using: .utf8),
           var obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] {
            obj["durationMs"] = ms
            if let out = try? JSONSerialization.data(withJSONObject: obj),
               let str = String(data: out, encoding: .utf8) {
                updatedRaw = str
            }
        }
        return Song(
            id: song.id,
            title: song.title,
            artist: song.artist,
            album: song.album,
            durationMs: ms,
            coverUrl: song.coverUrl,
            isVideo: song.isVideo,
            raw: updatedRaw
        )
    }

    /// The position now, run on from the last read at the playing speed (frame-accurate karaoke).
    func livePosition(at date: Date = .now) -> Double {
        guard isPlaying, !isLoading else { return position }
        let elapsed = max(0, date.timeIntervalSince(positionAt))
        let upper = duration > 0 ? duration : max(duration, position)
        return min(position + elapsed * Double(rate), upper)
    }

    private func stream(for song: Song) async throws -> AudioStream {
        if let s = ready.removeValue(forKey: song.id) { return s }
        await installPoSession(for: song)
        defer { core.clearPoSession() }
        do {
            let stream: AudioStream
            if let override = trackOverrides[song.id], override != playbackSource {
                core.setPlaybackSource(name: override)
                defer { core.setPlaybackSource(name: playbackSource) }
                stream = try await core.stream(song: song)
            } else {
                stream = try await core.stream(song: song)
            }
            await renewPoSessionIfAsked()
            return stream
        } catch {
            await renewPoSessionIfAsked()
            throw error
        }
    }

    /// On a mobile network YouTube caps anonymous clients after the first megabyte: hand the core
    /// a PO token session minted by the hidden WebView, so the whole song is served. Wi-Fi keeps
    /// the plain, faster anonymous requests.
    private func installPoSession(for song: Song) async {
        await PoTokenProvider.shared.install(on: core, songId: song.id)
    }

    /// YouTube refused the visitor: the next resolution mints a new one.
    private func renewPoSessionIfAsked() async {
        if core.takePoRenewal() { await PoTokenProvider.shared.invalidate() }
    }

    private static func formatStreamInfo(_ s: AudioStream) -> String {
        let kbps = s.bitrate > 0 ? "\(s.bitrate / 1000) kbps" : nil
        let codec = Library.fileExtension(for: s.mime).uppercased()
        return [s.provider, kbps, codec].compactMap { $0 }.joined(separator: " • ")
    }

    /// A player item for a stream, sending the user agent its source asks for.
    private static func item(_ stream: AudioStream) throws -> AVPlayerItem {
        var options: [String: Any] = [:]
        if let ua = stream.userAgent {
            options["AVURLAssetHTTPHeaderFieldsKey"] = ["User-Agent": ua]
        }
        guard let url = URL(string: stream.url) else { throw URLError(.badURL) }
        return AVPlayerItem(asset: AVURLAsset(url: url, options: options))
    }

    /// The next song: its stream resolved and its first two minutes buffered while this one plays.
    private func prepareNext() {
        guard queue.indices.contains(index + 1) else { return dropWarm() }
        let next = queue[index + 1]
        guard warm?.id != next.id, activeLibrary.localFile(for: next) == nil else { return }
        dropWarm()
        Task { [weak self] in
            guard let self, let s = try? await self.stream(for: next) else { return }
            guard self.queue.indices.contains(self.index + 1), self.queue[self.index + 1].id == next.id,
                  self.warm?.id != next.id, let item = try? Self.item(s) else { return }
            if let mix = await self.equalizer?.makeAudioMix(for: item.asset) {
                item.audioMix = mix
            }
            let rawItemDur = item.duration.seconds
            let (trueDur, clampEnd) = Self.resolveTrueDuration(
                itemDuration: rawItemDur.isFinite ? rawItemDur : nil,
                streamDurationMs: s.durationMs,
                catalogueDurationMs: next.durationMs,
                localMp4Duration: nil
            )
            if trueDur > 0 && (clampEnd || s.durationMs != nil) {
                item.forwardPlaybackEndTime = CMTime(seconds: trueDur, preferredTimescale: 600)
            }
            guard let cur = self.avPlayer.currentItem, self.avPlayer.canInsert(item, after: cur) else { return }
            self.ready[next.id] = s
            item.preferredForwardBufferDuration = 120
            self.warm = (next.id, item)
            self.avPlayer.insert(item, after: cur)
        }
    }

    private func dropWarm() {
        guard let w = warm else { return }
        warm = nil
        avPlayer.remove(w.item)
    }

    /// Loading follows AVPlayer: spinning while it waits for data, not once it plays or pauses.
    private func controlChanged() {
        let sounding = avPlayer.timeControlStatus == .playing
        if isSounding != sounding { isSounding = sounding }
        if sounding { failures = 0 }
        guard avPlayer.currentItem != nil else { return }
        let waiting = avPlayer.timeControlStatus == .waitingToPlayAtSpecifiedRate
        if isLoading != waiting {
            isLoading = waiting
            updateNowPlaying()
        }
    }

    /// A URL refused once AVPlayer opens it (expired, or the host said no): resolved again once,
    /// then the song is skipped as on the phone.
    private func watch(_ item: AVPlayerItem, song: Song) {
        itemObs = item.observe(\.status) { [weak self] item, _ in
            guard item.status == .failed else { return }
            let reason = item.error?.localizedDescription
            DispatchQueue.main.async {
                MainActor.assumeIsolated {
                    guard let self, self.avPlayer.currentItem === item, self.current?.id == song.id else { return }
                    self.core.forgetStream(songId: song.id)
                    self.ready.removeValue(forKey: song.id)
                    if self.retried != song.id, self.activeLibrary.localFile(for: song) == nil {
                        self.retried = song.id
                        self.load()
                        return
                    }
                    self.isLoading = false
                    self.isPlaying = false
                    self.error = reason ?? "Il brano non si riproduce"
                    self.skipUnplayable()
                }
            }
        }
    }

    private func tick(_ time: CMTime) {
        guard !isLoading else { return }
        let rawPos = time.seconds.isFinite ? max(0, time.seconds) : 0

        let rawItemDur = avPlayer.currentItem?.duration.seconds
        let validItemDur = (rawItemDur.map { $0.isFinite && $0 > 0 } ?? false) ? rawItemDur : nil
        let (resolvedDuration, clampEnd) = Self.resolveTrueDuration(
            itemDuration: validItemDur,
            streamDurationMs: activeStreamDurationMs,
            catalogueDurationMs: current?.durationMs ?? 0,
            localMp4Duration: activeLocalMp4Duration
        )
        if resolvedDuration > 0 {
            duration = resolvedDuration
        }
        if clampEnd && duration > 0 {
            trueDurationLimit = duration
            if let item = avPlayer.currentItem {
                let target = CMTime(seconds: duration, preferredTimescale: 600)
                if !item.forwardPlaybackEndTime.isValid || abs(item.forwardPlaybackEndTime.seconds - duration) > 0.05 {
                    item.forwardPlaybackEndTime = target
                }
            }
        } else {
            trueDurationLimit = nil
            if let item = avPlayer.currentItem, item.forwardPlaybackEndTime.isValid {
                item.forwardPlaybackEndTime = .invalid
            }
        }

        position = duration > 0 ? min(rawPos, duration) : rawPos
        positionAt = .now

        if let curItem = avPlayer.currentItem,
           endedItemId == ObjectIdentifier(curItem),
           duration > 2,
           position < duration - 2.0 {
            endedItemId = nil
        }

        if abs(duration - lastReportedNowPlayingDuration) > 0.5 {
            updateNowPlaying()
        }

        if isPlaying,
           let limit = trueDurationLimit,
           limit > 1,
           position >= limit - 0.08 {
            handleItemEnded(item: avPlayer.currentItem)
            return
        }

        if crossfadeSeconds > 0,
           isPlaying,
           repeatMode != .one,
           !sleepAtEndOfSong,
           partyTransport == nil,
           let cur = current,
           crossfadeStartedForSongId != cur.id,
           queue.indices.contains(index + 1),
           duration > Double(crossfadeSeconds) + 2,
           duration - position <= Double(crossfadeSeconds),
           duration - position > 0.2 {
            crossfadeStartedForSongId = cur.id
            startCrossfade(fadeSeconds: Double(crossfadeSeconds))
        }
    }

    // MARK: Lock screen, Control Center, headphones

    private func setupRemoteCommands() {
        let c = MPRemoteCommandCenter.shared()
        c.playCommand.addTarget { [weak self] _ in
            MainActor.assumeIsolated { if self?.isPlaying == false { self?.toggle() } }
            return .success
        }
        c.pauseCommand.addTarget { [weak self] _ in
            MainActor.assumeIsolated { if self?.isPlaying == true { self?.toggle() } }
            return .success
        }
        c.togglePlayPauseCommand.addTarget { [weak self] _ in
            MainActor.assumeIsolated { self?.toggle() }
            return .success
        }
        c.nextTrackCommand.addTarget { [weak self] _ in
            MainActor.assumeIsolated { self?.next() }
            return .success
        }
        c.previousTrackCommand.addTarget { [weak self] _ in
            MainActor.assumeIsolated { self?.previous() }
            return .success
        }
        c.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let e = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            MainActor.assumeIsolated {
                guard let self else { return }
                let maxTarget = self.duration > 0 ? max(0, self.duration - 0.1) : max(0, e.positionTime)
                let clamped = min(max(0, e.positionTime.isFinite ? e.positionTime : 0), maxTarget)
                self.seek(to: clamped)
            }
            return .success
        }
    }

    private func updateNowPlaying() {
        guard let song = current else {
            MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
            return
        }
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: song.title,
            MPMediaItemPropertyArtist: song.artist,
            MPMediaItemPropertyPlaybackDuration: duration,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: position,
            MPNowPlayingInfoPropertyPlaybackRate: isPlaying ? Double(rate) : 0.0,
        ]
        lastReportedNowPlayingDuration = duration
        if let album = song.album { info[MPMediaItemPropertyAlbumTitle] = album }
        if let art = artwork, art.id == song.id { info[MPMediaItemPropertyArtwork] = art.image }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
        if artwork?.id != song.id, let cover = song.coverUrl, let url = URL(string: cover) {
            Task { [weak self] in
                guard let (data, _) = try? await URLSession.shared.data(from: url), let image = UIImage(data: data) else { return }
                let art = Player.artwork(image)
                guard let self, self.current?.id == song.id else { return }
                self.artwork = (song.id, art)
                self.updateNowPlaying()
            }
        }
    }

    /// MediaPlayer asks for the image on a thread of its own: the closure must not belong to the
    /// main actor (Swift 6 traps when it runs elsewhere).
    nonisolated private static func artwork(_ image: UIImage) -> MPMediaItemArtwork {
        MPMediaItemArtwork(boundsSize: image.size) { @Sendable _ in image }
    }

    /// Runs muted end-to-end duration & EOF verification against real YouTube streams and a downloaded `.m4a`.
    func runDurationVerificationTest(core: Core, library: Library) async -> (passed: Bool, summary: String) {
        guard launchMuted else {
            return (false, "Skipped: launchMuted must be true")
        }

        let prevCrossfade = crossfadeSeconds
        let prevRepeat = repeatMode
        let prevRate = rate
        let prevLibrary = self.library
        let prevSource = playbackSource

        defer {
            avPlayer.pause()
            isPlaying = false
            crossfadeSeconds = prevCrossfade
            repeatMode = prevRepeat
            rate = prevRate
            self.library = prevLibrary
            if playbackSource != prevSource {
                playbackSource = prevSource
            }
        }

        crossfadeSeconds = 0
        repeatMode = .off
        rate = 1
        self.library = library

        func waitUntil(timeoutSeconds: Double, condition: () -> Bool) async -> Bool {
            let steps = Int(timeoutSeconds / 0.1)
            for _ in 0..<steps {
                if condition() { return true }
                try? await Task.sleep(for: .milliseconds(100))
            }
            return condition()
        }

        var reports: [String] = []
        var allPassed = true
        var m4aCandidate: (song: Song, next: Song, stream: AudioStream)?

        let queries = ["Coldplay Viva La Vida", "Daft Punk Get Lucky", "Billie Eilish Bad Guy"]
        for query in queries {
            do {
                let res = try await core.search(query: query)
                guard let song = res.songs.first(where: { $0.durationMs > 10_000 }) ?? res.songs.first else {
                    allPassed = false
                    reports.append("FAIL [\(query)]: no search results")
                    continue
                }
                let nextSong: Song? = if let second = res.songs.first(where: { $0.id != song.id }) {
                    second
                } else {
                    (try? await core.upNext(song: song))?.first(where: { $0.id != song.id })
                }
                guard let nextSong else {
                    allPassed = false
                    reports.append("FAIL [\(query)]: could not find a distinct nextSong")
                    continue
                }

                let stream = try await core.stream(song: song)
                if m4aCandidate == nil && Library.fileExtension(for: stream.mime) == "m4a" {
                    m4aCandidate = (song, nextSong, stream)
                }

                let refDuration: Double = if let ms = stream.durationMs, ms > 0 {
                    Double(ms) / 1000.0
                } else {
                    Double(song.durationMs) / 1000.0
                }

                play([song, nextSong], from: 0)
                let started = await waitUntil(timeoutSeconds: 8.0) {
                    self.current?.id == song.id && self.isPlaying && !self.isLoading && self.position > 0.5
                }
                guard started else {
                    allPassed = false
                    reports.append("FAIL [\(query)]: timed out waiting for playback start (loading=\(isLoading) pos=\(position) err=\(error ?? "nil"))")
                    continue
                }

                let durDiff = abs(duration - refDuration)
                let notDoubled = refDuration > 0 && duration < refDuration * 1.4
                let durOk = refDuration > 0 && durDiff <= 3.0 && notDoubled

                let p0 = livePosition()
                try? await Task.sleep(for: .seconds(2.0))
                let p1 = livePosition()
                let delta = p1 - p0
                let speedOk = (1.3...2.7).contains(delta)

                seek(to: max(0, duration - 3.0))
                let advanced = await waitUntil(timeoutSeconds: 7.0) {
                    self.current?.id == nextSong.id
                }

                let trackOk = durOk && speedOk && advanced
                if !trackOk { allPassed = false }
                reports.append(
                    String(
                        format: "%@ [%@]: dur=%.2fs ref=%.2fs delta2s=%.2fs advanced=%@",
                        trackOk ? "PASS" : "FAIL",
                        query,
                        duration,
                        refDuration,
                        delta,
                        advanced ? "yes" : "no(\(current?.id ?? "nil"))"
                    )
                )
            } catch {
                allPassed = false
                reports.append("FAIL [\(query)]: \(error.localizedDescription)")
            }
        }

        // Verify downloaded .m4a header patching and local playback EOF.
        do {
            let pair: (song: Song, next: Song, stream: AudioStream)
            if let existing = m4aCandidate {
                pair = existing
            } else {
                playbackSource = "YOUTUBE_MUSIC"
                let res = try await core.search(query: "Coldplay Viva La Vida")
                guard let song = res.songs.first else {
                    throw URLError(.cannotFindHost)
                }
                let next: Song? = if let second = res.songs.first(where: { $0.id != song.id }) {
                    second
                } else {
                    (try? await core.upNext(song: song))?.first(where: { $0.id != song.id })
                }
                guard let next else {
                    throw URLError(.cannotFindHost)
                }
                let stream = try await core.stream(song: song)
                pair = (song, next, stream)
            }

            guard let url = URL(string: pair.stream.url) else {
                throw URLError(.badURL)
            }
            let data = try await Library.fetch(url, userAgent: pair.stream.userAgent, cellular: true) { _ in }
            let tempURL = FileManager.default.temporaryDirectory.appending(path: "lfly-dur-test-\(UUID().uuidString).m4a")
            let tempSong = Song(
                id: "lfly_dur_verify_\(UUID().uuidString)",
                title: pair.song.title,
                artist: pair.song.artist,
                album: pair.song.album,
                durationMs: pair.song.durationMs,
                coverUrl: pair.song.coverUrl,
                isVideo: false,
                raw: pair.song.raw
            )
            let libURL = library.file(for: tempSong, ext: "m4a")
            defer {
                try? FileManager.default.removeItem(at: tempURL)
                try? FileManager.default.removeItem(at: libURL)
            }

            try data.write(to: tempURL, options: .atomic)
            Mp4DurationHelper.fixFragmentedHeaderIfNeeded(at: tempURL)
            let sidxDur = Mp4DurationHelper.trueDuration(of: tempURL)
            let assetDur = try await AVURLAsset(url: tempURL).load(.duration).seconds
            let expectedDur: Double = if let sidxDur, sidxDur > 0 {
                sidxDur
            } else if let ms = pair.stream.durationMs, ms > 0 {
                Double(ms) / 1000.0
            } else {
                Double(pair.song.durationMs) / 1000.0
            }
            let assetOk = assetDur.isFinite && expectedDur > 0 && abs(assetDur - expectedDur) <= 2.0

            try FileManager.default.copyItem(at: tempURL, to: libURL)
            play([tempSong, pair.next], from: 0)
            let started = await waitUntil(timeoutSeconds: 8.0) {
                self.current?.id == tempSong.id && self.isPlaying && !self.isLoading && self.position > 0.5
            }
            let localDurOk = started && abs(duration - expectedDur) <= 2.0
            var advanced = false
            if started {
                seek(to: max(0, duration - 3.0))
                advanced = await waitUntil(timeoutSeconds: 7.0) {
                    self.current?.id == pair.next.id
                }
            }

            let downloadOk = assetOk && started && localDurOk && advanced
            if !downloadOk { allPassed = false }
            reports.append(
                String(
                    format: "%@ [Download .m4a]: asset=%.2fs player=%.2fs expected=%.2fs started=%@ advanced=%@",
                    downloadOk ? "PASS" : "FAIL",
                    assetDur,
                    duration,
                    expectedDur,
                    started ? "yes" : "no",
                    advanced ? "yes" : "no"
                )
            )
        } catch {
            allPassed = false
            reports.append("FAIL [Download .m4a]: \(error.localizedDescription)")
        }

        return (allPassed, reports.joined(separator: "\n"))
    }
}
