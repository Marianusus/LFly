import SwiftUI

// The pieces every collection page shares, as on the phone (CollectionComponents.kt, PlaylistHero.kt):
// the header of an album or of a Library collection, a playlist's header, the song row, the empty state.

/// "1 brano", "12 brani".
func songCount(_ n: Int) -> String { L10n.count(n, one: "%@ brano", many: "%@ brani") }

/// "1 h 12 min", "24 min", "40 sec".
func collectionDuration(_ songs: [Song]) -> String {
    let s = Int(songs.reduce(Int64(0)) { $0 + max(0, $1.durationMs) } / 1000)
    if s >= 3600 { return "\(s / 3600) h \(s % 3600 / 60) min" }
    if s >= 60 || s == 0 { return "\(s / 60) min" }
    return "\(s) sec"
}

/// The facts of a collection: "12 brani · 41 min".
func collectionFacts(_ songs: [Song]) -> String { "\(songCount(songs.count)) · \(collectionDuration(songs))" }

/// Downloads a whole collection: an arrow, a ring while it goes, a check once it is all here.
struct CollectionDownloadButton: View {
    @Environment(AppModel.self) private var model
    @Environment(Library.self) private var library
    @Environment(PhoneTheme.self) private var theme
    let songs: [Song]
    var iconSize: CGFloat = 22

    var body: some View {
        let dl = library.collectionDownloadProgress(for: songs)
        let done = dl.total > 0 && dl.done == dl.total
        Button {
            if done { songs.forEach { library.removeDownload($0) } } else { library.downloadCollection(songs, using: model.core) }
        } label: {
            ZStack {
                if dl.active {
                    ProgressView(value: Double(dl.done), total: Double(max(dl.total, 1)))
                        .progressViewStyle(.circular).controlSize(.small).tint(theme.accent)
                        .transition(theme.transition(.lflyPop))
                } else {
                    Image(systemName: done ? "arrow.down.circle.fill" : "arrow.down.circle")
                        .font(.system(size: iconSize))
                        .foregroundStyle(done ? theme.accent : theme.secondaryInk)
                        .lflySymbolReplace()
                        .transition(theme.transition(.lflyPop))
                }
            }
            .frame(width: 48, height: 48)
            .contentShape(.circle)
            .animation(theme.fade(Motion.snappy), value: dl.active)
            .animation(theme.fade(Motion.snappy), value: done)
        }
        .buttonStyle(PressScale(scale: Motion.glyphPressScale))
        .disabled(songs.isEmpty)
        .sensoryFeedback(.success, trigger: done) { _, now in now }
        .accessibilityLabel(L10n.t("Scarica"))
    }
}

/// An album's or a Library collection's header: the sleeve, the facts, then Play, Shuffle and download.
struct CollectionHero<Art: View>: View {
    @Environment(PhoneTheme.self) private var theme
    let title: String
    var subtitle: String?
    /// Opens who the collection is by.
    var openSubtitle: (() -> Void)?
    let songs: [Song]
    var downloads = false
    let play: () -> Void
    let shuffle: () -> Void
    @ViewBuilder let artwork: Art

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ZStack {
                RoundedRectangle(cornerRadius: 20).fill(theme.ink.opacity(0.055))
                    .overlay(RoundedRectangle(cornerRadius: 20).strokeBorder(theme.glassBorder, lineWidth: 1))
                    .offset(x: 5, y: 5)
                artwork
                    .frame(width: 220, height: 220)
                    .background(theme.glassTint)
                    .clipShape(.rect(cornerRadius: 20))
                    .overlay(RoundedRectangle(cornerRadius: 20).strokeBorder(theme.glassBorder, lineWidth: 1))
            }
            .frame(width: 220, height: 220)
            .frame(maxWidth: .infinity)
            .padding(.bottom, 16)

            Text(title).font(.system(size: 24, weight: .bold)).foregroundStyle(theme.ink).lineLimit(3)
                .accessibilityAddTraits(.isHeader)
            if let subtitle, !subtitle.isEmpty {
                Button { openSubtitle?() } label: {
                    Text(subtitle).font(.system(size: 18, weight: .semibold)).foregroundStyle(theme.secondaryInk)
                        .lineLimit(2).multilineTextAlignment(.leading)
                }
                .buttonStyle(.plain)
                .allowsHitTesting(openSubtitle != nil)
                .padding(.top, 4)
            }
            Text(collectionFacts(songs)).font(.system(size: 14, weight: .semibold)).foregroundStyle(theme.secondaryInk)
                .padding(.top, 8)

            HStack(spacing: 8) {
                Button(action: play) {
                    HStack(spacing: 8) {
                        Image(systemName: "play.fill").font(.system(size: 15))
                        Text(L10n.t("Riproduci")).font(.system(size: 14, weight: .bold))
                    }
                    .foregroundStyle(theme.onAccent)
                    .frame(maxWidth: .infinity).frame(height: 48)
                    .background(theme.accent, in: .capsule)
                }
                Button(action: shuffle) {
                    HStack(spacing: 6) {
                        Image(systemName: "shuffle").font(.system(size: 15)).foregroundStyle(theme.secondaryInk)
                        Text(L10n.t("Mescola")).font(.system(size: 14, weight: .semibold)).foregroundStyle(theme.ink)
                    }
                    .padding(.horizontal, 20).frame(height: 48)
                    .background(theme.glassTint, in: .capsule)
                    .overlay(Capsule().strokeBorder(theme.glassBorder, lineWidth: 1))
                }
                if downloads { CollectionDownloadButton(songs: songs) }
            }
            .buttonStyle(PressScale())
            .disabled(songs.isEmpty)
            .opacity(songs.isEmpty ? 0.5 : 1)
            .padding(.top, 16)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
    }
}

/// A playlist's header: the cover, the name, whose it is and the facts, then download on the left and
/// shuffle with the big round Play on the right.
struct PlaylistHero: View {
    @Environment(PhoneTheme.self) private var theme
    let title: String
    let songs: [Song]
    var owner: String?
    let play: () -> Void
    let shuffle: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            PlaylistCover(songs: songs)
                .frame(width: 240, height: 240)
                .clipShape(.rect(cornerRadius: 4))
                .shadow(color: .black.opacity(0.4), radius: 20, y: 10)
                .frame(maxWidth: .infinity)
                .padding(.bottom, 24)
            Text(title).font(.system(size: 20, weight: .bold)).foregroundStyle(theme.ink).lineLimit(2)
                .accessibilityAddTraits(.isHeader)
            if let owner {
                HStack(spacing: 8) {
                    Image(systemName: "person.fill").font(.system(size: 12)).foregroundStyle(theme.onAccent)
                        .frame(width: 24, height: 24).background(theme.accent, in: .circle)
                    Text(owner).font(.system(size: 14, weight: .bold)).foregroundStyle(theme.ink)
                }
                .padding(.top, 8)
            }
            Text(collectionFacts(songs)).font(.system(size: 12)).foregroundStyle(theme.secondaryInk)
                .padding(.top, 4)
            HStack(spacing: 0) {
                CollectionDownloadButton(songs: songs, iconSize: 25)
                    .padding(.leading, -10)
                Spacer()
                Button(action: shuffle) {
                    Image(systemName: "shuffle").font(.system(size: 23)).foregroundStyle(theme.secondaryInk)
                        .frame(width: 48, height: 48).contentShape(.circle)
                }
                .buttonStyle(PressScale(scale: Motion.glyphPressScale))
                .accessibilityLabel(L10n.t("Mescola"))
                Button(action: play) {
                    Image(systemName: "play.fill").font(.system(size: 24)).foregroundStyle(theme.onAccent)
                        .frame(width: 56, height: 56)
                        .background(songs.isEmpty ? theme.glassTint : theme.accent, in: .circle)
                }
                .buttonStyle(PressScale())
                .padding(.leading, 8)
                .accessibilityLabel(L10n.t("Riproduci"))
            }
            .disabled(songs.isEmpty)
            .padding(.top, 8)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
    }
}

/// A playlist's cover: the first four different covers of its songs in a square, or the only one.
struct PlaylistCover: View {
    let songs: [Song]

    var body: some View {
        var seen = Set<String>()
        let covers = songs.lazy.compactMap(\.coverUrl).filter { seen.insert($0).inserted }.prefix(4).map { $0 }
        if covers.count == 4 {
            Grid(horizontalSpacing: 0, verticalSpacing: 0) {
                GridRow { tile(covers[0]); tile(covers[1]) }
                GridRow { tile(covers[2]); tile(covers[3]) }
            }
        } else {
            Artwork(url: covers.first, radius: 0)
        }
    }

    private func tile(_ url: String) -> some View {
        Color.clear.overlay { Artwork(url: url, radius: 0) }.clipped()
    }
}

struct CollectionSectionHeader: View {
    @Environment(PhoneTheme.self) private var theme
    let title: String
    var detail: String?

    var body: some View {
        HStack {
            Text(title).font(.system(size: 18, weight: .bold)).foregroundStyle(theme.ink)
                .accessibilityAddTraits(.isHeader)
            Spacer()
            if let detail { Text(detail).font(.system(size: 14, weight: .semibold)).foregroundStyle(theme.secondaryInk) }
        }
        .lineLimit(1)
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
    }
}

/// A song in a collection: its place or its cover, the time, the heart and the menu; [compact] keeps
/// only the menu, as in playlists.
struct CollectionTrackRow: View {
    @Environment(Player.self) private var player
    @Environment(Library.self) private var library
    @Environment(PhoneTheme.self) private var theme
    let song: Song
    var number: Int?
    var showArtist = true
    var compact = false
    let play: () -> Void

    var body: some View {
        let current = player.current?.id == song.id
        let liked = library.isFavorite(song)
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                Button(action: play) {
                    HStack(spacing: 0) {
                        if let number {
                            Group {
                                if current {
                                    AnimatedPlayingBars(isPlaying: player.isPlaying)
                                } else {
                                    Text("\(number)").font(.system(size: 14, weight: .medium)).monospacedDigit().foregroundStyle(theme.secondaryInk)
                                }
                            }
                            .frame(width: 24)
                            .padding(.trailing, 4)
                        }
                        Artwork(url: song.coverUrl, radius: 8)
                            .frame(width: number == nil ? 48 : 40, height: number == nil ? 48 : 40)
                            .overlay {
                                if current, number == nil {
                                    RoundedRectangle(cornerRadius: 8).fill(.black.opacity(0.48))
                                        .overlay { AnimatedPlayingBars(isPlaying: player.isPlaying) }
                                }
                            }
                            .padding(.trailing, 8)
                        VStack(alignment: .leading, spacing: 1) {
                            Text(song.title).font(.system(size: 15, weight: current ? .bold : .medium))
                                .foregroundStyle(current ? theme.accent : theme.ink).lineLimit(1)
                            if showArtist, !song.artist.isEmpty {
                                Text(song.artist).font(.system(size: 13)).foregroundStyle(theme.secondaryInk).lineLimit(1)
                            }
                        }
                        Spacer(minLength: 8)
                        if let p = library.downloading[song.id] {
                            ProgressView(value: p).progressViewStyle(.circular).controlSize(.mini).tint(theme.accent)
                        } else if library.isDownloaded(song) {
                            Image(systemName: "arrow.down.circle.fill").font(.system(size: 13)).foregroundStyle(theme.secondaryInk)
                                .accessibilityLabel(L10n.t("Scaricato"))
                        }
                        if !compact, song.durationMs > 0 {
                            Text(timeText(Double(song.durationMs) / 1000)).font(.system(size: 12, weight: .medium)).monospacedDigit()
                                .foregroundStyle(theme.secondaryInk)
                                .padding(.leading, 8)
                        }
                    }
                    .frame(minHeight: 60)
                    .contentShape(.rect)
                }
                .buttonStyle(PressScale(scale: Motion.rowPressScale))
                if !compact {
                    Button { library.toggleFavorite(song) } label: {
                        Image(systemName: liked ? "heart.fill" : "heart").font(.system(size: 18))
                            .foregroundStyle(liked ? theme.accent : theme.secondaryInk)
                            .lflyBounce(liked)
                            .frame(width: 44, height: 48).contentShape(.rect)
                    }
                    .buttonStyle(PressScale(scale: Motion.glyphPressScale))
                    .sensoryFeedback(.selection, trigger: liked)
                    .accessibilityLabel(L10n.t("Preferito"))
                }
                Menu { SongContextButtons(song: song) } label: {
                    Image(systemName: "ellipsis").rotationEffect(.degrees(90)).font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(theme.secondaryInk)
                        .frame(width: 40, height: 48).contentShape(.rect)
                }
                .accessibilityLabel(L10n.t("Altre opzioni"))
            }
            .padding(.leading, 16).padding(.trailing, 8).padding(.vertical, 4)
            .background(current ? theme.accent.opacity(0.08) : .clear)
            if !compact {
                Rectangle().fill(theme.glassBorder.opacity(0.35)).frame(height: 1)
                    .padding(.leading, number == nil ? 72 : 92).padding(.trailing, 16)
            }
        }
        .songMenu(song)
    }
}

struct CollectionEmptyState: View {
    @Environment(PhoneTheme.self) private var theme
    let icon: String
    let title: String
    var message = ""

    var body: some View {
        VStack(spacing: 0) {
            Image(systemName: icon).font(.system(size: 26)).foregroundStyle(theme.secondaryInk)
                .frame(width: 64, height: 64)
                .background(theme.glassTint, in: .circle)
                .overlay(Circle().strokeBorder(theme.glassBorder, lineWidth: 1))
                .padding(.bottom, 16)
            Text(title).font(.system(size: 20, weight: .bold)).foregroundStyle(theme.ink)
            if !message.isEmpty {
                Text(message).font(.system(size: 13)).foregroundStyle(theme.secondaryInk).padding(.top, 8)
            }
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 24)
        .padding(.vertical, 32)
    }
}

/// "Now playing: …" above a collection's songs; a tap goes to the song.
struct NowPlayingThread: View {
    @Environment(PhoneTheme.self) private var theme
    let title: String
    let playing: Bool
    let go: () -> Void

    var body: some View {
        Button(action: go) {
            HStack(spacing: 8) {
                AnimatedPlayingBars(isPlaying: playing).frame(width: 18, height: 18)
                VStack(alignment: .leading, spacing: 0) {
                    Text(L10n.t("In riproduzione")).font(.system(size: 11, weight: .semibold)).foregroundStyle(theme.accent)
                    Text(title).font(.system(size: 13, weight: .medium)).foregroundStyle(theme.ink)
                }
                .lineLimit(1)
                Spacer(minLength: 0)
                Image(systemName: "chevron.down").font(.system(size: 13, weight: .semibold)).foregroundStyle(theme.secondaryInk)
            }
            .padding(.horizontal, 12).padding(.vertical, 8)
            .frame(minHeight: 52)
            .background(theme.accent.opacity(0.10), in: .rect(cornerRadius: 12))
            .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(theme.accent.opacity(0.24), lineWidth: 1))
            .contentShape(.rect)
        }
        .buttonStyle(PressScale(scale: Motion.rowPressScale))
        .padding(.horizontal, 16).padding(.vertical, 4)
    }
}

/// A song in a list of results (TrackItem.kt): cover, artist and album, the time, download, heart and menu.
struct TrackResultRow: View {
    @Environment(AppModel.self) private var model
    @Environment(Player.self) private var player
    @Environment(Library.self) private var library
    @Environment(PhoneTheme.self) private var theme
    let song: Song
    let play: () -> Void

    var body: some View {
        let current = player.current?.id == song.id
        let liked = library.isFavorite(song), here = library.isDownloaded(song)
        HStack(spacing: 0) {
            Button(action: play) {
                HStack(spacing: 0) {
                    Artwork(url: song.coverUrl, radius: 12).frame(width: 50, height: 50)
                        .overlay {
                            if current {
                                RoundedRectangle(cornerRadius: 12).fill(.black.opacity(0.5))
                                    .overlay { AnimatedPlayingBars(isPlaying: player.isPlaying) }
                            }
                        }
                        .padding(.trailing, 12)
                    VStack(alignment: .leading, spacing: 1) {
                        Text(song.title).font(.system(size: 15, weight: current ? .bold : .medium))
                            .foregroundStyle(current ? theme.accent : theme.ink)
                        HStack(spacing: 0) {
                            Text(song.artist).foregroundStyle(theme.secondaryInk).layoutPriority(1)
                            if let album = song.album, !album.isEmpty, album != song.title {
                                Text(" • \(album)").foregroundStyle(theme.tertiaryInk)
                            }
                        }
                        .font(.system(size: 13))
                    }
                    .lineLimit(1)
                    Spacer(minLength: 8)
                    if song.durationMs > 0 {
                        Text(timeText(Double(song.durationMs) / 1000)).font(.system(size: 12)).monospacedDigit().foregroundStyle(theme.tertiaryInk)
                    }
                }
                .contentShape(.rect)
            }
            .buttonStyle(PressScale(scale: Motion.rowPressScale))
            Button {
                if here { library.removeDownload(song) } else { library.download(song, core: model.core) }
            } label: {
                ZStack {
                    if let p = library.downloading[song.id] {
                        ProgressView(value: p).progressViewStyle(.circular).controlSize(.mini).tint(theme.accent)
                    } else {
                        Image(systemName: here ? "arrow.down.circle.fill" : "arrow.down.circle").font(.system(size: 17))
                            .foregroundStyle(here ? theme.accent : theme.secondaryInk)
                            .lflySymbolReplace()
                    }
                }
                .frame(width: 34, height: 40).contentShape(.rect)
            }
            .accessibilityLabel(L10n.t("Scarica"))
            .padding(.leading, 4)
            Button { library.toggleFavorite(song) } label: {
                Image(systemName: liked ? "heart.fill" : "heart").font(.system(size: 17))
                    .foregroundStyle(liked ? theme.accent : theme.secondaryInk)
                    .lflyBounce(liked)
                    .frame(width: 34, height: 40).contentShape(.rect)
            }
            .sensoryFeedback(.selection, trigger: liked)
            .accessibilityLabel(L10n.t("Preferito"))
            Menu { SongContextButtons(song: song) } label: {
                Image(systemName: "ellipsis").rotationEffect(.degrees(90)).font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(theme.secondaryInk)
                    .frame(width: 30, height: 40).contentShape(.rect)
            }
            .accessibilityLabel(L10n.t("Altre opzioni"))
        }
        .buttonStyle(PressScale(scale: Motion.glyphPressScale))
        .padding(.leading, 12).padding(.trailing, 6).padding(.vertical, 8)
        .background {
            if current {
                RoundedRectangle(cornerRadius: 12).fill(theme.ink.opacity(0.07))
                    .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(theme.accent.opacity(0.30), lineWidth: 1))
            }
        }
        .padding(.horizontal, 8)
        .songMenu(song)
    }
}
