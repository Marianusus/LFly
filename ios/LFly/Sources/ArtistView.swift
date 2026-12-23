import SwiftUI

/// What a card opens: an album or playlist page, or an artist's.
struct ItemDestination: View {
    let item: Item

    var body: some View {
        Group {
            switch item.kind {
            case .artist: ArtistView(item: item)
            default: SongListView(item: item)
            }
        }
        .phoneCanvas()
    }
}

/// Apple Music iOS 26 style Artist page: full-bleed square photo melting into HSV-calibrated pageColor,
/// Follow star button, Play/Shuffle glass capsules, Latest Release, 4-row horizontally paged Popular Songs
/// + "Vedi tutti" full page, Albums, Singles & EPs, Videos (16:9 tiles), and Bio.
struct ArtistView: View {
    @Environment(AppModel.self) private var model
    @Environment(Player.self) private var player
    @Environment(Library.self) private var library
    @Environment(PhoneTheme.self) private var theme

    let item: Item
    @State private var artist: Artist?
    @State private var failed: String?
    @State private var pageColor = RGB(0x16, 0x16, 0x1C).color

    var body: some View {
        ZStack {
            LinearGradient(
                stops: [
                    .init(color: pageColor, location: 0),
                    .init(color: pageColor.mixed(with: .black, 0.35), location: 0.55),
                    .init(color: Color(red: 0x09 / 255, green: 0x09 / 255, blue: 0x0C / 255), location: 1)
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            .ignoresSafeArea()

            ScrollView {
                if let a = artist {
                    let cover = a.coverUrl ?? item.coverUrl
                    let following = library.isFollowingArtist(item.id)
                    let videos = a.songs.filter(\.isVideo)
                    let audioSongs = a.songs.filter { !$0.isVideo }
                    let latest = a.singles.first ?? a.albums.first

                    VStack(alignment: .leading, spacing: 24) {
                        // Full-bleed square photo melting into pageColor
                        GeometryReader { geo in
                            ZStack(alignment: .bottomLeading) {
                                Artwork(url: cover, radius: 0)
                                    .frame(width: geo.size.width, height: geo.size.width)
                                    .overlay(
                                        LinearGradient(
                                            stops: [
                                                .init(color: .clear, location: 0.35),
                                                .init(color: pageColor.opacity(0.65), location: 0.78),
                                                .init(color: pageColor, location: 1.0)
                                            ],
                                            startPoint: .top,
                                            endPoint: .bottom
                                        )
                                    )
                                    .stretchyHeader(enabled: !theme.motionReduced)
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(a.name)
                                        .font(.system(size: 34, weight: .bold))
                                        .foregroundStyle(.white)
                                    if let sub = a.subtitle {
                                        Text(Self.localizedSubtitle(sub))
                                            .font(.subheadline.weight(.medium))
                                            .foregroundStyle(.white.opacity(0.82))
                                    }
                                }
                                .padding(.horizontal, Phone.gutter)
                                .padding(.bottom, 12)
                            }
                        }
                        .aspectRatio(1, contentMode: .fit)

                        // Play / Shuffle + Follow Star
                        GlassEffectContainer(spacing: 10) {
                            HStack(spacing: 10) {
                                Button { player.play(a.songs) } label: {
                                    Label(L10n.t("Riproduci"), systemImage: "play.fill")
                                        .font(.system(size: 16, weight: .bold))
                                        .foregroundStyle(theme.onAccent)
                                        .frame(maxWidth: .infinity)
                                        .frame(height: 48)
                                        .background(theme.accent, in: .capsule)
                                }
                                Button { player.play(a.songs.shuffled()) } label: {
                                    Label(L10n.t("Casuale"), systemImage: "shuffle")
                                        .font(.system(size: 16, weight: .semibold))
                                        .foregroundStyle(.white)
                                        .frame(maxWidth: .infinity)
                                        .frame(height: 48)
                                        .phoneGlassCapsule(interactive: true)
                                }
                                Button {
                                    UISelectionFeedbackGenerator().selectionChanged()
                                    library.toggleFollowArtist(id: item.id, name: a.name, coverUrl: cover)
                                } label: {
                                    Image(systemName: following ? "star.fill" : "star")
                                        .font(.system(size: 18, weight: .semibold))
                                        .foregroundStyle(following ? theme.accent : .white)
                                        .lflySymbolReplace()
                                        .lflyBounce(following)
                                        .frame(width: 48, height: 48)
                                        .phoneGlassCircle(interactive: true)
                                }
                                .accessibilityLabel(following ? L10n.t("Seguito") : L10n.t("Segui"))
                            }
                        }
                        .buttonStyle(PressScale(scale: 0.96))
                        .padding(.horizontal, Phone.gutter)
                        .disabled(a.songs.isEmpty)

                        // Latest Release
                        if let latest {
                            VStack(alignment: .leading, spacing: 10) {
                                Text(L10n.t("Ultima uscita"))
                                    .font(.system(size: 20, weight: .bold))
                                    .foregroundStyle(.white)
                                NavigationLink(value: latest) {
                                    HStack(spacing: 14) {
                                        Artwork(url: latest.coverUrl, radius: 12).frame(width: 84, height: 84)
                                        VStack(alignment: .leading, spacing: 4) {
                                            Text(latest.title)
                                                .font(.system(size: 17, weight: .semibold))
                                                .foregroundStyle(.white)
                                                .lineLimit(2)
                                            if let sub = latest.subtitle {
                                                Text(sub)
                                                    .font(.system(size: 13))
                                                    .foregroundStyle(.white.opacity(0.7))
                                                    .lineLimit(1)
                                            }
                                        }
                                        Spacer()
                                        Image(systemName: "chevron.right")
                                            .font(.footnote.weight(.semibold))
                                            .foregroundStyle(.white.opacity(0.5))
                                    }
                                    .padding(12)
                                    .background(Color.white.opacity(0.08), in: .rect(cornerRadius: 18))
                                }
                                .buttonStyle(PressScale(scale: 0.97))
                            }
                            .padding(.horizontal, Phone.gutter)
                        }

                        // Popular Songs (4-row horizontally paged + "Vedi tutti" full page)
                        if !audioSongs.isEmpty {
                            popularSongsPaged(allSongs: audioSongs, artistName: a.name)
                        } else if !a.songs.isEmpty {
                            popularSongsPaged(allSongs: a.songs, artistName: a.name)
                        }

                        shelf(L10n.t("Album"), a.albums)
                        shelf(L10n.t("Singoli ed EP"), a.singles)
                        if !videos.isEmpty {
                            videoShelf(videos)
                        }
                        shelf(L10n.t("Playlist"), a.playlists)

                        if let d = a.description, !d.isEmpty {
                            VStack(alignment: .leading, spacing: 6) {
                                Text(L10n.t("Informazioni"))
                                    .font(.title2.bold())
                                    .foregroundStyle(.white)
                                Text(d)
                                    .font(.subheadline)
                                    .foregroundStyle(.white.opacity(0.72))
                            }
                            .padding(.horizontal, Phone.gutter)
                        }
                    }
                    .padding(.bottom, 32)
                    .transition(theme.transition(.lflyLift))
                }
            }
            .ignoresSafeArea(edges: .top)
            .scrollIndicators(.hidden)
            .animation(theme.fade(Motion.enter(Motion.emphasized)), value: artist == nil)
        }
        .preferredColorScheme(.dark)
        .overlay {
            if artist == nil {
                if let failed {
                    ContentUnavailableView(L10n.t("Non si apre"), systemImage: "exclamationmark.triangle", description: Text(failed))
                        .transition(theme.transition(.lflyAppear))
                } else {
                    ProgressView().tint(theme.accent)
                        .transition(.opacity)
                }
            }
        }
        .animation(theme.fade(Motion.smooth), value: artist == nil)
        .animation(theme.fade(Motion.smooth), value: failed)
        .navigationBarTitleDisplayMode(.inline)
        .task {
            do {
                let loaded = try await model.core.artist(browseId: item.id)
                artist = loaded
                let grad = await ArtworkCache.shared.gradient(loaded.coverUrl ?? item.coverUrl)
                let calibrated = Self.artistPageColor(from: grad.top)
                withAnimation(theme.motionReduced ? nil : .easeInOut(duration: 0.5)) {
                    pageColor = calibrated
                }
            } catch {
                failed = error.localizedDescription
            }
        }
    }

    private func popularSongsPaged(allSongs: [Song], artistName: String) -> some View {
        let pages = stride(from: 0, to: min(allSongs.count, 16), by: 4).map {
            Array(allSongs[$0..<min($0 + 4, allSongs.count)])
        }
        return VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .firstTextBaseline) {
                Text(L10n.t("Brani popolari"))
                    .font(.system(size: 22, weight: .bold))
                    .foregroundStyle(.white)
                Spacer()
                NavigationLink {
                    ArtistAllSongsView(artistName: artistName, songs: allSongs)
                } label: {
                    Text(L10n.t("Vedi tutti"))
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(theme.accent)
                }
            }
            .padding(.horizontal, Phone.gutter)

            ScrollView(.horizontal) {
                LazyHStack(alignment: .top, spacing: 12) {
                    ForEach(Array(pages.enumerated()), id: \.offset) { pIdx, chunk in
                        VStack(spacing: 2) {
                            ForEach(Array(chunk.enumerated()), id: \.offset) { idx, song in
                                let globalIdx = pIdx * 4 + idx
                                Button { player.play(allSongs, from: globalIdx) } label: {
                                    HStack(spacing: 12) {
                                        Artwork(url: song.coverUrl, radius: 6).frame(width: 48, height: 48)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(song.title)
                                                .font(.system(size: 15, weight: .semibold))
                                                .foregroundStyle(player.current?.id == song.id ? theme.accent : .white)
                                                .lineLimit(1)
                                            Text(song.artist)
                                                .font(.system(size: 13))
                                                .foregroundStyle(.white.opacity(0.68))
                                                .lineLimit(1)
                                        }
                                        Spacer()
                                        if player.current?.id == song.id {
                                            AnimatedPlayingBars(color: theme.accent, isPlaying: player.isPlaying)
                                                .transition(theme.transition(.lflyPop))
                                        }
                                    }
                                    .animation(theme.fade(Motion.crossfade), value: player.current?.id == song.id)
                                    .padding(.vertical, 5)
                                    .contentShape(.rect)
                                }
                                .buttonStyle(PressScale(scale: Motion.rowPressScale))
                                .songMenu(song)
                            }
                        }
                        .frame(width: 310)
                        .scrollTransition(.interactive, axis: .horizontal) { [restScale = theme.motionReduced ? 1 : Motion.enterScale] c, phase in
                            c.scaleEffect(phase.isIdentity ? 1 : restScale, anchor: .leading).opacity(phase.isIdentity ? 1 : 0.7)
                        }
                    }
                }
                .padding(.horizontal, Phone.gutter)
            }
            .scrollTargetBehavior(.viewAligned)
            .scrollIndicators(.hidden)
        }
    }

    @ViewBuilder
    private func shelf(_ title: String, _ items: [Item]) -> some View {
        if !items.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                Text(title)
                    .font(.system(size: 22, weight: .bold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, Phone.gutter)
                ScrollView(.horizontal) {
                    LazyHStack(alignment: .top, spacing: 14) {
                        ForEach(Array(items.enumerated()), id: \.offset) { _, it in
                            NavigationLink(value: it) {
                                VStack(alignment: .leading, spacing: 6) {
                                    Artwork(url: it.coverUrl, radius: 14).frame(width: 156, height: 156)
                                    Text(it.title).font(.system(size: 14, weight: .semibold)).foregroundStyle(.white).lineLimit(1)
                                    if let sub = it.subtitle {
                                        Text(sub).font(.system(size: 12)).foregroundStyle(.white.opacity(0.7)).lineLimit(1)
                                    }
                                }
                                .frame(width: 156, alignment: .leading)
                            }
                            .buttonStyle(PressScale(scale: 0.96))
                        }
                    }
                    .padding(.horizontal, Phone.gutter)
                }
                .scrollIndicators(.hidden)
            }
        }
    }

    private func videoShelf(_ videos: [Song]) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(L10n.t("Video"))
                .font(.system(size: 22, weight: .bold))
                .foregroundStyle(.white)
                .padding(.horizontal, Phone.gutter)
            ScrollView(.horizontal) {
                LazyHStack(alignment: .top, spacing: 14) {
                    ForEach(Array(videos.enumerated()), id: \.offset) { idx, vid in
                        Button { player.play(videos, from: idx) } label: {
                            VStack(alignment: .leading, spacing: 6) {
                                Artwork(url: vid.coverUrl, radius: 12)
                                    .frame(width: 224, height: 126)
                                    .overlay(alignment: .bottomTrailing) {
                                        Image(systemName: "play.fill")
                                            .font(.caption)
                                            .foregroundStyle(.white)
                                            .padding(7)
                                            .background(Color.black.opacity(0.6), in: .circle)
                                            .padding(8)
                                    }
                                Text(vid.title).font(.system(size: 14, weight: .semibold)).foregroundStyle(.white).lineLimit(1)
                                Text(vid.artist).font(.system(size: 12)).foregroundStyle(.white.opacity(0.7)).lineLimit(1)
                            }
                            .frame(width: 224, alignment: .leading)
                        }
                        .buttonStyle(PressScale(scale: 0.96))
                        .songMenu(vid)
                    }
                }
                .padding(.horizontal, Phone.gutter)
            }
            .scrollIndicators(.hidden)
        }
    }

    private static func artistPageColor(from sample: Color) -> Color {
        let hsv = sample.hsvComponents
        let sat = hsv.s < 0.08 ? hsv.s : min(max(hsv.s, 0.45), 0.85)
        var val = min(hsv.v, 0.60)
        var color = Color(hue: hsv.h / 360, saturation: sat, brightness: val)
        var guardCount = 0
        while color.relativeLuminance > 0.08 && val > 0.04 && guardCount < 25 {
            val -= 0.03
            color = Color(hue: hsv.h / 360, saturation: sat, brightness: val)
            guardCount += 1
        }
        return color
    }

    /// Translates English fallback audience/subscriber labels while preserving native locale strings (e.g. Italian YTM responses).
    private static func localizedSubtitle(_ raw: String) -> String {
        if raw.range(of: "monthly audience", options: .caseInsensitive) != nil {
            return raw.replacingOccurrences(
                of: "monthly audience",
                with: L10n.t("ascoltatori mensili"),
                options: .caseInsensitive
            )
        }
        if raw.range(of: "subscribers", options: .caseInsensitive) != nil {
            return raw.replacingOccurrences(
                of: "subscribers",
                with: L10n.t("iscritti"),
                options: .caseInsensitive
            )
        }
        return raw
    }
}

private struct ArtistAllSongsView: View {
    @Environment(Player.self) private var player
    let artistName: String
    let songs: [Song]

    var body: some View {
        List {
            ForEach(Array(songs.enumerated()), id: \.offset) { idx, song in
                Button { player.play(songs, from: idx) } label: {
                    SongRow(song: song)
                }
                .buttonStyle(PressScale(scale: Motion.rowPressScale))
                .listRowBackground(Color.clear)
                .listRowSeparator(.hidden)
            }
        }
        .listStyle(.plain)
        .phonePage()
        .navigationTitle(artistName)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button { player.play(songs.shuffled()) } label: { Image(systemName: "shuffle") }
            }
        }
    }
}

/// Reusable context menu buttons for any song row.
struct SongContextButtons: View {
    @Environment(AppModel.self) private var model
    @Environment(Library.self) private var library
    @Environment(Player.self) private var player
    @Environment(PartyManager.self) private var party
    let song: Song

    var body: some View {
        let toast = ToastCenter.shared
        Button {
            let wasFavorite = library.isFavorite(song)
            library.toggleFavorite(song)
            toast.show(wasFavorite ? L10n.t("Tolto dai Mi piace") : L10n.t("Aggiunto ai Mi piace"), icon: wasFavorite ? "heart.slash" : "heart.fill")
        } label: {
            library.isFavorite(song)
                ? Label(L10n.t("Togli da Mi piace"), systemImage: "heart.slash")
                : Label(L10n.t("Mi piace"), systemImage: "heart")
        }
        Button {
            player.playNext(song)
            toast.show(L10n.t("Subito dopo questo brano"), icon: "text.line.first.and.arrowtriangle.forward")
        } label: {
            Label(L10n.t("Riproduci dopo"), systemImage: "text.line.first.and.arrowtriangle.forward")
        }
        Button {
            player.addToQueue(song)
            toast.show(L10n.t("Aggiunto alla coda"), icon: "text.line.last.and.arrowtriangle.forward")
        } label: {
            Label(L10n.t("Aggiungi alla coda"), systemImage: "text.line.last.and.arrowtriangle.forward")
        }
        if party.inParty && party.allowQueueAdd {
            Button {
                party.guestAdd(song, next: false)
                toast.show(L10n.t("Aggiunto al Party"), icon: "person.3.fill")
            } label: {
                Label(L10n.t("Aggiungi al Party"), systemImage: "person.3.fill")
            }
        }
        Menu {
            Button {
                library.createPlaylist(song.title, songs: [song])
                toast.show(L10n.tf("Aggiunto a %@", song.title), icon: "text.badge.plus")
            } label: {
                Label(L10n.t("Nuova playlist"), systemImage: "plus")
            }
            ForEach(library.playlists) { p in
                Button(p.name) {
                    library.add(song, to: p)
                    toast.show(L10n.tf("Aggiunto a %@", p.name), icon: "text.badge.plus")
                }
            }
        } label: { Label(L10n.t("Aggiungi a una playlist"), systemImage: "text.badge.plus") }
        if library.isDownloaded(song) {
            Button(role: .destructive) {
                library.removeDownload(song)
                toast.show(L10n.t("Download rimosso"), icon: "trash")
            } label: {
                Label(L10n.t("Rimuovi download"), systemImage: "trash")
            }
        } else {
            Button {
                library.download(song, core: model.core)
                toast.show(L10n.t("Download avviato"), icon: "arrow.down.circle")
            } label: {
                Label(L10n.t("Scarica"), systemImage: "arrow.down.circle")
            }
        }
        Button { player.toggleDislike(song) } label: {
            Label(
                player.dislikedIds.contains(song.id) ? L10n.t("Rimuovi Non mi piace") : L10n.t("Non mi piace"),
                systemImage: "hand.thumbsdown"
            )
        }
    }
}

/// The long-press menu of a song: like, play next, queue, add to a playlist, download, dislike.
struct SongMenu: ViewModifier {
    let song: Song

    func body(content: Content) -> some View {
        content.contextMenu {
            SongContextButtons(song: song)
        }
    }
}

extension View {
    func songMenu(_ song: Song) -> some View { modifier(SongMenu(song: song)) }
}
