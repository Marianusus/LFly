import Foundation
import Observation
import os

private let log = Logger(subsystem: "org.sonora.lfly", category: "library")

/// Reads and fixes fragmented MP4 (`moov/mvex` + `sidx`) durations so AVURLAsset
/// does not sum `mvhd`/`mdhd` and `sidx` durations into a doubled length.
enum Mp4DurationHelper {
    private static let headerReadLimit = 32 * 1024

    private struct ParsedHeader {
        var hasMvex = false
        var sidxDuration: Double?
        var durationPatches: [(offset: Int, length: Int)] = []
    }

    static func trueDuration(of fileURL: URL) -> Double? {
        guard let data = readHeaderPrefix(of: fileURL) else { return nil }
        let parsed = parseHeader(data)
        guard parsed.hasMvex else { return nil }
        return parsed.sidxDuration
    }

    static func fixFragmentedHeaderIfNeeded(at fileURL: URL) {
        guard let data = readHeaderPrefix(of: fileURL) else { return }
        let parsed = parseHeader(data)
        guard parsed.hasMvex,
              let sidxDur = parsed.sidxDuration, sidxDur > 0,
              !parsed.durationPatches.isEmpty else { return }
        guard let handle = try? FileHandle(forUpdating: fileURL) else { return }
        defer { try? handle.close() }
        for patch in parsed.durationPatches {
            do {
                try handle.seek(toOffset: UInt64(patch.offset))
                try handle.write(contentsOf: Data(count: patch.length))
            } catch {
                return
            }
        }
        try? handle.synchronize()
    }

    private static func readHeaderPrefix(of fileURL: URL) -> Data? {
        guard let handle = try? FileHandle(forReadingFrom: fileURL) else { return nil }
        defer { try? handle.close() }
        guard let data = try? handle.read(upToCount: headerReadLimit), !data.isEmpty else { return nil }
        return data
    }

    private static func parseHeader(_ data: Data) -> ParsedHeader {
        var out = ParsedHeader()
        let limit = data.count
        var offset = 0
        while let box = nextBox(in: data, at: offset, limit: limit) {
            if box.type == "moov" {
                parseMoov(in: data, from: box.payloadStart, to: box.boxEnd, out: &out)
            } else if box.type == "sidx", out.sidxDuration == nil {
                out.sidxDuration = parseSidxDuration(in: data, from: box.payloadStart, to: box.boxEnd)
            }
            if box.nextOffset <= offset { break }
            offset = box.nextOffset
        }
        return out
    }

    private static func parseMoov(in data: Data, from start: Int, to end: Int, out: inout ParsedHeader) {
        var offset = start
        while let box = nextBox(in: data, at: offset, limit: end) {
            switch box.type {
            case "mvex":
                out.hasMvex = true
            case "mvhd":
                collectDurationPatch(in: data, payloadStart: box.payloadStart, boxEnd: box.boxEnd, v0Offset: 16, v1Offset: 24, out: &out)
            case "trak":
                parseTrak(in: data, from: box.payloadStart, to: box.boxEnd, out: &out)
            default:
                break
            }
            if box.nextOffset <= offset { break }
            offset = box.nextOffset
        }
    }

    private static func parseTrak(in data: Data, from start: Int, to end: Int, out: inout ParsedHeader) {
        var offset = start
        while let box = nextBox(in: data, at: offset, limit: end) {
            switch box.type {
            case "tkhd":
                collectDurationPatch(in: data, payloadStart: box.payloadStart, boxEnd: box.boxEnd, v0Offset: 20, v1Offset: 28, out: &out)
            case "mdia":
                parseMdia(in: data, from: box.payloadStart, to: box.boxEnd, out: &out)
            default:
                break
            }
            if box.nextOffset <= offset { break }
            offset = box.nextOffset
        }
    }

    private static func parseMdia(in data: Data, from start: Int, to end: Int, out: inout ParsedHeader) {
        var offset = start
        while let box = nextBox(in: data, at: offset, limit: end) {
            if box.type == "mdhd" {
                collectDurationPatch(in: data, payloadStart: box.payloadStart, boxEnd: box.boxEnd, v0Offset: 16, v1Offset: 24, out: &out)
            }
            if box.nextOffset <= offset { break }
            offset = box.nextOffset
        }
    }

    private static func collectDurationPatch(
        in data: Data,
        payloadStart: Int,
        boxEnd: Int,
        v0Offset: Int,
        v1Offset: Int,
        out: inout ParsedHeader
    ) {
        guard payloadStart + 4 <= boxEnd else { return }
        let version = data[payloadStart]
        let relOffset: Int
        let length: Int
        if version == 0 {
            relOffset = v0Offset
            length = 4
        } else if version == 1 {
            relOffset = v1Offset
            length = 8
        } else {
            return
        }
        let absOffset = payloadStart + relOffset
        guard absOffset + length <= boxEnd else { return }
        if data[absOffset..<(absOffset + length)].contains(where: { $0 != 0 }) {
            out.durationPatches.append((offset: absOffset, length: length))
        }
    }

    private static func parseSidxDuration(in data: Data, from payloadStart: Int, to boxEnd: Int) -> Double? {
        guard payloadStart + 12 <= boxEnd else { return nil }
        let version = data[payloadStart]
        guard version == 0 || version == 1 else { return nil }
        let timescale = u32(data, at: payloadStart + 8)
        guard timescale > 0 else { return nil }

        let countOff = payloadStart + (version == 0 ? 22 : 30)
        let itemsOff = countOff + 2
        guard itemsOff <= boxEnd else { return nil }

        let refCount = Int(u16(data, at: countOff))
        var sum: UInt64 = 0
        for i in 0..<refCount {
            let entryOff = itemsOff + i * 12
            guard entryOff + 12 <= boxEnd else { break }
            let subseg = u32(data, at: entryOff + 4)
            sum += UInt64(subseg)
        }
        guard sum > 0 else { return nil }
        return Double(sum) / Double(timescale)
    }

    private static func nextBox(in data: Data, at offset: Int, limit: Int) -> (type: String, payloadStart: Int, boxEnd: Int, nextOffset: Int)? {
        guard offset + 8 <= limit else { return nil }
        let size32 = u32(data, at: offset)
        let type = fourCC(data, at: offset + 4)
        let headerSize: Int
        let boxEnd: Int
        if size32 == 1 {
            guard offset + 16 <= limit else { return nil }
            let size64 = u64(data, at: offset + 8)
            guard size64 >= 16 else { return nil }
            headerSize = 16
            let remaining = UInt64(limit - offset)
            boxEnd = size64 > remaining ? limit : offset + Int(size64)
        } else if size32 == 0 {
            headerSize = 8
            boxEnd = limit
        } else {
            guard size32 >= 8 else { return nil }
            headerSize = 8
            boxEnd = min(limit, offset + Int(size32))
        }
        let payloadStart = offset + headerSize
        guard payloadStart <= boxEnd else { return nil }
        return (type, payloadStart, boxEnd, boxEnd)
    }

    private static func u16(_ data: Data, at off: Int) -> UInt16 {
        (UInt16(data[off]) << 8) | UInt16(data[off + 1])
    }

    private static func u32(_ data: Data, at off: Int) -> UInt32 {
        (UInt32(data[off]) << 24)
            | (UInt32(data[off + 1]) << 16)
            | (UInt32(data[off + 2]) << 8)
            | UInt32(data[off + 3])
    }

    private static func u64(_ data: Data, at off: Int) -> UInt64 {
        (UInt64(u32(data, at: off)) << 32) | UInt64(u32(data, at: off + 4))
    }

    private static func fourCC(_ data: Data, at off: Int) -> String {
        String(bytes: data[off..<(off + 4)], encoding: .isoLatin1) ?? ""
    }
}

/// A playlist made in LFly (the phone's `Playlist`).
struct LocalPlaylist: Identifiable, Hashable {
    let id: String
    var name: String
    var songs: [Song]
    var coverUrl: String? { songs.first?.coverUrl }
}

/// An artist followed by the listener.
struct FollowedArtist: Codable, Identifiable, Equatable {
    let id: String
    let name: String
    let coverUrl: String?
    let addedAt: Int64
}

/// The listener's library on this iPhone, in the phone's and the computer's own files
/// (favorites.json, playlists.json, history.json: Gson's JSON of `List<Track>` and
/// `List<Playlist>`), so a library moves between them as it is. Tracks stay the JSON they came
/// in: fields this app does not know survive.
@MainActor
@Observable
final class Library {
    private(set) var favorites: [Song] = []
    private(set) var playlists: [LocalPlaylist] = []
    private(set) var history: [Song] = []
    private(set) var downloads: [Song] = []
    private(set) var followedArtists: [FollowedArtist] = []
    /// Downloads in progress, by song id (0…1).
    private(set) var downloading: [String: Double] = [:]

    private(set) var searchHistory: [String] = UserDefaults.standard.stringArray(forKey: "searchHistory") ?? []

    var downloadQuality: String = UserDefaults.standard.string(forKey: "downloadQuality") ?? "HIGH" {
        didSet { UserDefaults.standard.set(downloadQuality, forKey: "downloadQuality") }
    }

    var downloadLyricsWithSongs: Bool = UserDefaults.standard.object(forKey: "downloadLyricsWithSongs") as? Bool ?? true {
        didSet { UserDefaults.standard.set(downloadLyricsWithSongs, forKey: "downloadLyricsWithSongs") }
    }

    var onDownloadComplete: ((Song) -> Void)?

    private let dir: URL
    /// The date of each library file when it was last read or written here.
    @ObservationIgnored private var seen: [String: Date] = [:]
    private var batchQueue: [Song] = []
    private var batchRunning = false

    /// Called after every edit here (LFly Connect offers the library to the account's devices).
    var onEdit: (() -> Void)?

    init() {
        dir = URL.documentsDirectory.appending(path: "library", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        try? FileManager.default.createDirectory(at: downloadsDir, withIntermediateDirectories: true)
        try? FileManager.default.createDirectory(at: lyricsDir, withIntermediateDirectories: true)
        reload()
        downloads = Self.songs(read("downloads.json")).filter { localFile(for: $0) != nil }
    }

    /// The folder LFly Connect syncs.
    var folder: URL { dir }

    /// The files a sync rewrites.
    private static let synced = ["favorites.json", "playlists.json", "history.json"]

    private func changedAt(_ name: String) -> Date? {
        let attributes = try? FileManager.default.attributesOfItem(atPath: dir.appending(path: name).path)
        return attributes?[.modificationDate] as? Date
    }

    /// Before an edit. A sync writes the files from its own thread and says so a moment later: an
    /// edit made meanwhile on the lists from before would put those back, and the next sync would
    /// take the songs just arrived for deleted, on every device of the account.
    private func catchUp() {
        if Self.synced.contains(where: { changedAt($0) != seen[$0] }) { reload() }
    }

    /// Reads the files again (a sync rewrote them).
    func reload() {
        for name in Self.synced { seen[name] = changedAt(name) }
        favorites = Self.songs(read("favorites.json"))
        history = Self.songs(read("history.json"))
        playlists = (read("playlists.json") ?? []).compactMap { p in
            guard let id = p["id"] as? String else { return nil }
            return LocalPlaylist(id: id, name: p["name"] as? String ?? "", songs: Self.songs(p["tracks"] as? [[String: Any]]))
        }
        if let data = try? Data(contentsOf: dir.appending(path: "followed_artists.json")),
           let decoded = try? JSONDecoder().decode([FollowedArtist].self, from: data) {
            followedArtists = decoded
        } else {
            followedArtists = []
        }
    }

    // MARK: Favourites

    func isFavorite(_ song: Song) -> Bool { favorites.contains { $0.id == song.id } }

    func toggleFavorite(_ song: Song) {
        catchUp()
        if let i = favorites.firstIndex(where: { $0.id == song.id }) {
            favorites.remove(at: i)
        } else {
            favorites.insert(song, at: 0)
        }
        write("favorites.json", favorites.map(Self.json))
    }

    /// Adds songs not there yet (YouTube Music's liked songs after signing in).
    func addFavorites(_ songs: [Song]) {
        catchUp()
        let have = Set(favorites.map(\.id))
        let new = songs.filter { !have.contains($0.id) }
        guard !new.isEmpty else { return }
        favorites.insert(contentsOf: new, at: 0)
        write("favorites.json", favorites.map(Self.json))
    }

    // MARK: Followed Artists

    func isFollowingArtist(_ id: String) -> Bool {
        followedArtists.contains { $0.id == id }
    }

    func toggleFollowArtist(id: String, name: String, coverUrl: String?) {
        if let idx = followedArtists.firstIndex(where: { $0.id == id }) {
            followedArtists.remove(at: idx)
        } else {
            let entry = FollowedArtist(
                id: id,
                name: name,
                coverUrl: coverUrl,
                addedAt: Int64(Date().timeIntervalSince1970 * 1000)
            )
            followedArtists.insert(entry, at: 0)
        }
        saveFollowedArtists()
    }

    func replaceFollowedArtists(_ artists: [FollowedArtist]) {
        followedArtists = artists
        saveFollowedArtists()
    }

    private func saveFollowedArtists() {
        guard let data = try? JSONEncoder().encode(followedArtists) else { return }
        try? data.write(to: dir.appending(path: "followed_artists.json"), options: .atomic)
    }

    // MARK: Search History

    func addSearchHistory(_ q: String) {
        let trimmed = q.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        searchHistory.removeAll { $0.caseInsensitiveCompare(trimmed) == .orderedSame }
        searchHistory.insert(trimmed, at: 0)
        if searchHistory.count > 20 {
            searchHistory.removeLast(searchHistory.count - 20)
        }
        UserDefaults.standard.set(searchHistory, forKey: "searchHistory")
    }

    func removeSearchHistory(_ q: String) {
        searchHistory.removeAll { $0 == q }
        UserDefaults.standard.set(searchHistory, forKey: "searchHistory")
    }

    func clearSearchHistory() {
        searchHistory.removeAll()
        UserDefaults.standard.removeObject(forKey: "searchHistory")
    }

    // MARK: Playlists

    @discardableResult
    func createPlaylist(_ name: String, songs: [Song] = [], coverUrl: String? = nil) -> LocalPlaylist {
        catchUp()
        let p = LocalPlaylist(id: UUID().uuidString, name: name.isEmpty ? "La mia playlist" : name, songs: songs)
        playlists.insert(p, at: 0)
        savePlaylists(coverOf: coverUrl.map { [p.id: $0] } ?? [:])
        return p
    }

    func renamePlaylist(_ id: String, to name: String) {
        catchUp()
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let i = playlists.firstIndex(where: { $0.id == id }) else { return }
        playlists[i].name = trimmed
        savePlaylists()
    }

    func movePlaylistTrack(playlistId: String, from: IndexSet, to: Int) {
        catchUp()
        guard let i = playlists.firstIndex(where: { $0.id == playlistId }),
              let last = from.last, last < playlists[i].songs.count, to <= playlists[i].songs.count else { return }
        playlists[i].songs.move(fromOffsets: from, toOffset: to)
        savePlaylists()
    }

    func mergePlaylists(into targetId: String, from sourceIds: [String]) {
        catchUp()
        guard let targetIdx = playlists.firstIndex(where: { $0.id == targetId }) else { return }
        var existingIds = Set(playlists[targetIdx].songs.map(\.id))
        for srcId in sourceIds where srcId != targetId {
            guard let src = playlists.first(where: { $0.id == srcId }) else { continue }
            for song in src.songs where existingIds.insert(song.id).inserted {
                playlists[targetIdx].songs.append(song)
            }
        }
        savePlaylists()
    }

    func add(_ song: Song, to playlist: LocalPlaylist) {
        catchUp()
        guard let i = playlists.firstIndex(where: { $0.id == playlist.id }), !playlists[i].songs.contains(where: { $0.id == song.id }) else { return }
        playlists[i].songs.append(song)
        savePlaylists()
    }

    func remove(_ song: Song, from playlist: LocalPlaylist) {
        catchUp()
        guard let i = playlists.firstIndex(where: { $0.id == playlist.id }) else { return }
        playlists[i].songs.removeAll { $0.id == song.id }
        savePlaylists()
    }

    func delete(_ playlist: LocalPlaylist) {
        catchUp()
        playlists.removeAll { $0.id == playlist.id }
        savePlaylists()
    }

    func upsertPlaylists(_ imported: [LocalPlaylist]) {
        catchUp()
        for item in imported {
            if let idx = playlists.firstIndex(where: { $0.id == item.id }) {
                var have = Set(playlists[idx].songs.map(\.id))
                for s in item.songs where have.insert(s.id).inserted {
                    playlists[idx].songs.append(s)
                }
            } else {
                playlists.append(item)
            }
        }
        savePlaylists()
    }

    /// [coverOf]: covers to write for new playlists. This app does not show them, the phone does.
    private func savePlaylists(coverOf: [String: String] = [:]) {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        // Fields of the phone's Playlist this app does not edit are kept from the file.
        let old = Dictionary((read("playlists.json") ?? []).compactMap { p in (p["id"] as? String).map { ($0, p) } }, uniquingKeysWith: { a, _ in a })
        let list: [[String: Any]] = playlists.map { p in
            var o = old[p.id] ?? ["createdAt": now, "schemaVersion": 2]
            // Only what changed takes a new date: when two devices sync the latest one wins, and a
            // playlist left alone here must not win over a change made on another.
            let unchanged = old[p.id] != nil && coverOf[p.id] == nil
                && (o["name"] as? String) == p.name
                && Self.songs(o["tracks"] as? [[String: Any]]).map(\.id) == p.songs.map(\.id)
            if unchanged { return o }
            o["id"] = p.id
            o["name"] = p.name
            o["tracks"] = p.songs.map(Self.json)
            o["updatedAt"] = now
            if let cover = coverOf[p.id] { o["coverUrl"] = cover }
            return o
        }
        write("playlists.json", list)
    }

    // MARK: History

    func played(_ song: Song) {
        catchUp()
        history.removeAll { $0.id == song.id }
        history.insert(song, at: 0)
        if history.count > 200 { history.removeLast(history.count - 200) }
        write("history.json", history.map(Self.json))
    }

    func addHistory(_ songs: [Song]) {
        catchUp()
        var have = Set(history.map(\.id))
        for s in songs where have.insert(s.id).inserted {
            history.append(s)
        }
        if history.count > 200 { history.removeLast(history.count - 200) }
        write("history.json", history.map(Self.json))
    }

    func clearHistory() {
        history.removeAll()
        write("history.json", [])
    }

    // MARK: Downloads

    private var downloadsDir: URL { URL.documentsDirectory.appending(path: "downloads", directoryHint: .isDirectory) }
    private static let supportedAudioExtensions = ["flac", "m4a", "mp3", "webm", "ogg"]

    nonisolated static func fileExtension(for mime: String) -> String {
        let m = mime.lowercased()
        if m.contains("flac") { return "flac" }
        if m.contains("mpeg") || m.contains("mp3") { return "mp3" }
        if m.contains("webm") { return "webm" }
        if m.contains("ogg") || m.contains("opus") { return "ogg" }
        return "m4a"
    }

    private func safeFilename(_ id: String) -> String {
        id.replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: ":", with: "_")
    }

    func file(for song: Song, ext: String = "m4a") -> URL {
        downloadsDir.appending(path: "\(safeFilename(song.id)).\(ext)")
    }

    /// The downloaded copy, when there is one (checks format-aware extensions and legacy `.m4a`).
    func localFile(for song: Song) -> URL? {
        let safe = safeFilename(song.id)
        for ext in Self.supportedAudioExtensions {
            let candidate = downloadsDir.appending(path: "\(safe).\(ext)")
            if FileManager.default.fileExists(atPath: candidate.path) {
                return candidate
            }
        }
        // Also check legacy sanitization (only replacing `/`).
        let legacySafe = song.id.replacingOccurrences(of: "/", with: "_")
        if legacySafe != safe {
            let legacy = downloadsDir.appending(path: "\(legacySafe).m4a")
            if FileManager.default.fileExists(atPath: legacy.path) {
                return legacy
            }
        }
        return nil
    }

    func isDownloaded(_ song: Song) -> Bool { downloads.contains { $0.id == song.id } }

    /// Downloads the full stream so the song plays without a network.
    func download(_ song: Song, core: Core) {
        guard !isDownloaded(song), downloading[song.id] == nil else { return }
        downloading[song.id] = 0
        Task {
            await performDownload(song, core: core)
        }
    }

    func downloadCollection(_ songs: [Song], using core: Core) {
        for song in songs {
            guard !isDownloaded(song),
                  downloading[song.id] == nil,
                  !batchQueue.contains(where: { $0.id == song.id }) else { continue }
            batchQueue.append(song)
            downloading[song.id] = 0
        }
        guard !batchRunning, !batchQueue.isEmpty else { return }
        batchRunning = true
        Task {
            defer { batchRunning = false }
            while !batchQueue.isEmpty {
                let batch = Array(batchQueue.prefix(3))
                batchQueue.removeFirst(batch.count)
                await withTaskGroup(of: Void.self) { group in
                    for s in batch {
                        group.addTask { await self.performDownload(s, core: core) }
                    }
                }
            }
        }
    }

    func collectionDownloadProgress(for songs: [Song]) -> (done: Int, total: Int, active: Bool) {
        let total = songs.count
        let done = songs.filter { isDownloaded($0) }.count
        let active = songs.contains { downloading[$0.id] != nil }
        return (done, total, active)
    }

    private func performDownload(_ song: Song, core: Core) async {
        defer { downloading[song.id] = nil }
        await PoTokenProvider.shared.install(on: core, songId: song.id)
        defer { core.clearPoSession() }
        do {
            let stream = try await core.stream(song: song)
            log.info("download \(song.title, privacy: .public): \(stream.provider, privacy: .public) \(stream.mime, privacy: .public)")
            guard let url = URL(string: stream.url) else { return }
            let data = try await Self.fetch(
                url,
                userAgent: stream.userAgent,
                cellular: !UserDefaults.standard.bool(forKey: "downloadWifiOnly")
            ) { p in
                Task { @MainActor in
                    if self.downloading[song.id] != nil { self.downloading[song.id] = p }
                }
            }
            let ext = Self.fileExtension(for: stream.mime)
            let dest = file(for: song, ext: ext)
            try data.write(to: dest, options: .atomic)
            if ext == "m4a" || ext == "mp4" {
                Mp4DurationHelper.fixFragmentedHeaderIfNeeded(at: dest)
            }
            if !downloads.contains(where: { $0.id == song.id }) {
                downloads.insert(song, at: 0)
                write("downloads.json", downloads.map(Self.json))
            }
            if downloadLyricsWithSongs, offlineLyrics(for: song.id) == nil {
                if let lyrics = try? await core.lyrics(song: song, source: nil) {
                    saveOfflineLyrics(lyrics, for: song)
                }
            }
            onDownloadComplete?(song)
        } catch {
            log.error("download \(song.title, privacy: .public): \(error.localizedDescription, privacy: .public)")
        }
    }

    /// The whole file in 1 MiB `Range` requests, four at a time: googlevideo throttles one long
    /// request to a crawl, not ranged ones (the desktop's http.rs does the same).
    nonisolated static func fetch(_ url: URL, userAgent: String?, cellular: Bool = true, progress: @escaping @Sendable (Double) -> Void) async throws -> Data {
        let chunk = 1 << 20
        func get(_ from: Int, _ to: Int) async throws -> (Data, Int?) {
            var r = URLRequest(url: url)
            r.setValue("bytes=\(from)-\(to)", forHTTPHeaderField: "Range")
            // "Scarica solo in Wi-Fi": no mobile data.
            r.allowsCellularAccess = cellular
            if let ua = userAgent { r.setValue(ua, forHTTPHeaderField: "User-Agent") }
            let (data, response) = try await URLSession.shared.data(for: r)
            let http = response as? HTTPURLResponse
            guard let status = http?.statusCode, status < 400 else { throw URLError(.badServerResponse) }
            // "bytes a-b/total"; a server that ignores Range sends it all (200).
            let total = (http?.value(forHTTPHeaderField: "Content-Range")?.split(separator: "/").last).flatMap { Int($0) }
            return (data, status == 200 ? data.count : total)
        }
        let (first, total) = try await get(0, chunk - 1)
        guard let total, total > first.count else { return first }
        let count = (total + chunk - 1) / chunk
        var parts = [Int: Data]()
        parts[0] = first
        try await withThrowingTaskGroup(of: (Int, Data).self) { group in
            var next = 1
            func add() {
                guard next < count else { return }
                let i = next
                next += 1
                group.addTask { (i, try await get(i * chunk, min((i + 1) * chunk, total) - 1).0) }
            }
            for _ in 0..<4 { add() }
            while let (i, d) = try await group.next() {
                parts[i] = d
                progress(Double(parts.count) / Double(count))
                add()
            }
        }
        var out = Data(capacity: total)
        for i in 0..<count { out.append(parts[i] ?? Data()) }
        return out
    }

    /// The bytes the downloaded songs take.
    var downloadsBytes: Int64 {
        downloads.compactMap(localFile(for:)).reduce(Int64(0)) { sum, url in
            sum + Int64((try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
        }
    }

    /// "Elimina tutti i download".
    func removeAllDownloads() {
        downloads.forEach(removeDownload)
    }

    func removeDownload(_ song: Song) {
        let safe = safeFilename(song.id)
        for ext in Self.supportedAudioExtensions {
            try? FileManager.default.removeItem(at: downloadsDir.appending(path: "\(safe).\(ext)"))
        }
        let legacySafe = song.id.replacingOccurrences(of: "/", with: "_")
        if legacySafe != safe {
            try? FileManager.default.removeItem(at: downloadsDir.appending(path: "\(legacySafe).m4a"))
        }
        downloads.removeAll { $0.id == song.id }
        write("downloads.json", downloads.map(Self.json))
    }

    // MARK: Offline Lyrics Store

    private var lyricsDir: URL { dir.appending(path: "lyrics", directoryHint: .isDirectory) }

    private struct OfflineWordDTO: Codable {
        let text: String
        let startMs: Int64
        let endMs: Int64
    }

    private struct OfflineLineDTO: Codable {
        let timeMs: Int64
        let endMs: Int64?
        let text: String
        let words: [OfflineWordDTO]
        let background: String?
    }

    private struct OfflineLyricsDTO: Codable {
        let songId: String
        let songTitle: String?
        let songArtist: String?
        let songAlbum: String?
        let songDurationMs: Int64?
        let songCoverUrl: String?
        let songIsVideo: Bool?
        let songRaw: String?
        let lines: [OfflineLineDTO]
        let plain: String?
        let source: String
    }

    private func lyricsFile(for songId: String) -> URL {
        lyricsDir.appending(path: "\(safeFilename(songId)).json")
    }

    func offlineLyrics(for songId: String) -> SongLyrics? {
        offlineLyricsEntry(for: songId)?.lyrics
    }

    func saveOfflineLyrics(_ lyrics: SongLyrics, for song: Song) {
        let dto = OfflineLyricsDTO(
            songId: song.id,
            songTitle: song.title,
            songArtist: song.artist,
            songAlbum: song.album,
            songDurationMs: song.durationMs,
            songCoverUrl: song.coverUrl,
            songIsVideo: song.isVideo,
            songRaw: song.raw,
            lines: lyrics.lines.map { line in
                OfflineLineDTO(
                    timeMs: line.timeMs,
                    endMs: line.endMs,
                    text: line.text,
                    words: line.words.map { OfflineWordDTO(text: $0.text, startMs: $0.startMs, endMs: $0.endMs) },
                    background: line.background
                )
            },
            plain: lyrics.plain,
            source: lyrics.source
        )
        guard let data = try? JSONEncoder().encode(dto) else { return }
        try? data.write(to: lyricsFile(for: song.id), options: .atomic)
    }

    func deleteOfflineLyrics(for songId: String) {
        try? FileManager.default.removeItem(at: lyricsFile(for: songId))
    }

    func allOfflineLyricsIds() -> [String] {
        guard let files = try? FileManager.default.contentsOfDirectory(at: lyricsDir, includingPropertiesForKeys: nil) else {
            return []
        }
        return files.filter { $0.pathExtension == "json" }.compactMap { url in
            guard let data = try? Data(contentsOf: url),
                  let dto = try? JSONDecoder().decode(OfflineLyricsDTO.self, from: data) else {
                return nil
            }
            return dto.songId
        }
    }

    func offlineLyricsEntry(for songId: String) -> (song: Song?, lyrics: SongLyrics)? {
        guard let data = try? Data(contentsOf: lyricsFile(for: songId)),
              let dto = try? JSONDecoder().decode(OfflineLyricsDTO.self, from: data) else {
            return nil
        }
        let song: Song? = if let title = dto.songTitle {
            downloads.first(where: { $0.id == dto.songId })
                ?? Song(
                    id: dto.songId,
                    title: title,
                    artist: dto.songArtist ?? "",
                    album: dto.songAlbum,
                    durationMs: dto.songDurationMs ?? 0,
                    coverUrl: dto.songCoverUrl,
                    isVideo: dto.songIsVideo ?? false,
                    raw: dto.songRaw ?? "{}"
                )
        } else {
            downloads.first(where: { $0.id == dto.songId })
        }
        let lyrics = SongLyrics(
            lines: dto.lines.map { line in
                LyricLine(
                    timeMs: line.timeMs,
                    endMs: line.endMs,
                    text: line.text,
                    words: line.words.map { LyricWord(text: $0.text, startMs: $0.startMs, endMs: $0.endMs) },
                    background: line.background
                )
            },
            plain: dto.plain,
            source: dto.source
        )
        return (song, lyrics)
    }

    func downloadMissingLyrics(using core: Core) async {
        for song in downloads where offlineLyrics(for: song.id) == nil {
            if let lyrics = try? await core.lyrics(song: song, source: nil) {
                saveOfflineLyrics(lyrics, for: song)
            }
        }
    }

    // MARK: Files

    private func read(_ name: String) -> [[String: Any]]? {
        guard let data = try? Data(contentsOf: dir.appending(path: name)) else { return nil }
        return (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]]
    }

    private func write(_ name: String, _ list: [[String: Any]]) {
        guard let data = try? JSONSerialization.data(withJSONObject: list) else { return }
        try? data.write(to: dir.appending(path: name), options: .atomic)
        if Self.synced.contains(name) { seen[name] = changedAt(name) }
        if name != "downloads.json" { onEdit?() }
    }

    /// The track's own JSON (as lfly-yt and the phone write it).
    nonisolated static func json(_ song: Song) -> [String: Any] {
        (try? JSONSerialization.jsonObject(with: Data(song.raw.utf8))) as? [String: Any] ?? [
            "id": song.id, "title": song.title, "artist": song.artist, "durationMs": song.durationMs,
        ]
    }

    nonisolated static func songs(_ list: [[String: Any]]?) -> [Song] {
        (list ?? []).compactMap(song)
    }

    nonisolated static func song(_ o: [String: Any]) -> Song? {
        guard let id = o["id"] as? String, let title = o["title"] as? String else { return nil }
        let raw = (try? JSONSerialization.data(withJSONObject: o)).flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
        return Song(
            id: id,
            title: title,
            artist: o["artist"] as? String ?? "",
            album: o["album"] as? String,
            durationMs: (o["durationMs"] as? NSNumber)?.int64Value ?? 0,
            coverUrl: o["coverUrl"] as? String,
            isVideo: o["isVideo"] as? Bool ?? false,
            raw: raw
        )
    }
}
