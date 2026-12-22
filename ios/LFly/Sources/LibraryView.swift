import SwiftUI

/// The Library as on the phone (LibraryScreen.kt): the large title with search, "+" and the account,
/// the list of categories, the followed artists, then the playlists as covers or as a plain list.
struct LibraryView: View {
    @Environment(AppModel.self) private var model
    @Environment(Library.self) private var library
    @Environment(Account.self) private var account
    @Environment(SpotifyModel.self) private var spotify
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme

    var onSettings: (() -> Void)? = nil

    enum SortMode: String, CaseIterable, Identifiable {
        case recent = "Recenti"
        case az = "A–Z"
        case tracks = "Più brani"
        var id: String { rawValue }
    }

    @AppStorage("libraryGrid") private var isGrid = true
    @State private var searchOpen = false
    @State private var searchQuery = ""
    @State private var sort: SortMode = .recent
    @State private var naming = false
    @State private var newName = ""
    @State private var spotifySignIn = false
    @State private var ytImportOpen = false
    @State private var ytImportURL = ""
    @State private var ytImportBusy = false
    @State private var ytImportError: String?
    @State private var mergeOpen = false
    @State private var localSettings = false
    /// 0 at the top, 1 once the large title has given way to the small one.
    @State private var collapse: CGFloat = 0
    /// A cover's colours wash the top of the page.
    @State private var wash: ArtworkGradient?
    @FocusState private var searchFocused: Bool
    /// Playlist covers morph between the list and the grid layout.
    @Namespace private var layoutNS

    private var query: String { searchQuery.trimmingCharacters(in: .whitespacesAndNewlines) }

    private var sortedPlaylists: [LocalPlaylist] {
        let q = query
        let filtered = q.isEmpty ? library.playlists : library.playlists.filter { p in
            p.name.localizedCaseInsensitiveContains(q)
                || p.songs.contains { $0.title.localizedCaseInsensitiveContains(q) || $0.artist.localizedCaseInsensitiveContains(q) }
        }
        switch sort {
        case .recent: return filtered
        case .az: return filtered.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
        case .tracks: return filtered.sorted { $0.songs.count > $1.songs.count }
        }
    }

    private var shownArtists: [FollowedArtist] {
        query.isEmpty ? library.followedArtists : library.followedArtists.filter { $0.name.localizedCaseInsensitiveContains(query) }
    }

    private var washCover: String? {
        library.favorites.lazy.compactMap(\.coverUrl).first ?? library.history.lazy.compactMap(\.coverUrl).first
            ?? library.playlists.lazy.compactMap(\.coverUrl).first
    }

    var body: some View {
        ZStack(alignment: .top) {
            if let wash {
                LinearGradient(stops: [.init(color: wash.top.opacity(theme.isLight ? 0.16 : 0.36), location: 0),
                                       .init(color: wash.bottom.opacity(theme.isLight ? 0.06 : 0.14), location: 0.55),
                                       .init(color: .clear, location: 1)], startPoint: .top, endPoint: .bottom)
                    .frame(height: 340)
                    .ignoresSafeArea(edges: .top)
                    .allowsHitTesting(false)
                    .transition(.opacity)
            }
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    headerBlock

                    if searchOpen {
                        searchField
                            .transition(theme.transition(.lflyEdge(.top)))
                    }

                    if query.isEmpty {
                        categories
                            .transition(.opacity)
                    }

                    if !shownArtists.isEmpty {
                        artistsRail
                    }

                    playlistsHeader

                    if sortedPlaylists.isEmpty {
                        emptyPlaylistsCard
                            .transition(theme.transition(.lflyAppear))
                    } else if isGrid {
                        playlistsGrid
                    } else {
                        playlistsList
                    }

                    if !account.playlists.isEmpty, query.isEmpty {
                        PhoneSectionHeader(title: L10n.t("Su YouTube Music")).padding(.top, 26).padding(.bottom, 8)
                        ForEach(Array(account.playlists.enumerated()), id: \.offset) { i, item in
                            NavigationLink(value: item) {
                                PlaylistRow(cover: AnyView(Artwork(url: item.coverUrl, radius: 0)), title: item.title,
                                            subtitle: item.subtitle ?? L10n.t("Playlist"), divider: i < account.playlists.count - 1)
                            }
                            .buttonStyle(PressScale(scale: Motion.rowPressScale, highlight: theme.pressHighlight))
                        }
                    }
                }
                .padding(.bottom, 24)
            }
            .scrollIndicators(.hidden)
            .onScrollGeometryChange(for: CGFloat.self) { [reduced = theme.motionReduced] g in
                let raw = min(max((g.contentOffset.y + g.contentInsets.top) / 50, 0), 1)
                return reduced ? (raw > 0.35 ? 1 : 0) : raw
            } action: { _, c in
                collapse = c
            }

            compactTitle
        }
        .task(id: washCover) {
            guard let washCover else { return }
            let g = await ArtworkCache.shared.gradient(washCover)
            withAnimation(theme.fade(Motion.smooth)) { wash = g }
        }
        .toolbar(.hidden, for: .navigationBar)
        .navigationDestination(for: Item.self) { ItemDestination(item: $0) }
        .alert(L10n.t("Nuova playlist"), isPresented: $naming) {
            TextField(L10n.t("La mia mix"), text: $newName)
            Button(L10n.t("Crea")) { library.createPlaylist(newName); newName = "" }
            Button(L10n.t("Annulla"), role: .cancel) { newName = "" }
        } message: {
            Text(L10n.t("Dai un nome alla tua playlist:"))
        }
        .alert(L10n.t("Importa da YouTube"), isPresented: $ytImportOpen) {
            TextField(L10n.t("Incolla link YouTube o ID playlist"), text: $ytImportURL)
            Button(L10n.t("Importa")) { Task { await importYouTubePlaylist() } }
            Button(L10n.t("Annulla"), role: .cancel) { ytImportURL = "" }
        }
        .alert(L10n.t("Importa playlist"), isPresented: Binding(get: { ytImportError != nil }, set: { if !$0 { ytImportError = nil } })) {
            Button(L10n.t("OK"), role: .cancel) {}
        } message: {
            Text(ytImportError ?? "")
        }
        .sheet(isPresented: $spotifySignIn) { SpotifySignInView() }
        .sheet(isPresented: $mergeOpen) { MergePlaylistsSheet() }
        .sheet(isPresented: $localSettings) { NavigationStack { SettingsView() } }
    }

    // MARK: Header

    private var headerBlock: some View {
        HStack(spacing: 10) {
            Text(L10n.t("Libreria"))
                .font(.system(size: 34, weight: .bold))
                .tracking(-0.5)
                .foregroundStyle(theme.ink)
                .lineLimit(1)
                .accessibilityAddTraits(.isHeader)
            Spacer(minLength: 0)

            // Search and "+" share one capsule, the account keeps its circle.
            HStack(spacing: 0) {
                Button {
                    withAnimation(theme.fade(Motion.smooth)) {
                        searchOpen.toggle()
                        if !searchOpen { searchQuery = "" }
                    }
                    searchFocused = searchOpen
                } label: {
                    Image(systemName: searchOpen ? "xmark" : "magnifyingglass")
                        .font(.system(size: 16, weight: .semibold))
                        .lflySymbolReplace()
                        .foregroundStyle(searchOpen ? theme.onAccent : theme.ink)
                        .frame(width: 34, height: 34)
                        .background(searchOpen ? theme.accent : .clear, in: .circle)
                        .contentShape(.circle)
                }
                .accessibilityLabel(L10n.t("Cerca playlist, artisti o brani…"))

                Rectangle().fill(theme.ink.opacity(0.16)).frame(width: 0.7, height: 16).padding(.horizontal, 2)

                Menu {
                    Button { naming = true } label: { Label(L10n.t("Nuova playlist"), systemImage: "plus") }
                    importButtons
                    if library.playlists.count >= 2 {
                        Button { mergeOpen = true } label: { Label(L10n.t("Unisci playlist"), systemImage: "arrow.triangle.merge") }
                    }
                } label: {
                    Image(systemName: "plus")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(theme.ink)
                        .frame(width: 34, height: 34)
                        .contentShape(.circle)
                }
                .accessibilityLabel(L10n.t("Nuova playlist"))
            }
            .padding(.horizontal, 4)
            .padding(.vertical, 3)
            .phoneGlassCapsule(interactive: true)

            Button { if let onSettings { onSettings() } else { localSettings = true } } label: {
                ZStack {
                    if let avatar = account.profile?.avatarUrl {
                        Artwork(url: avatar, radius: 18)
                    } else {
                        Image(systemName: "person.fill").font(.system(size: 16)).foregroundStyle(theme.ink)
                    }
                }
                .frame(width: 36, height: 36)
                .clipShape(.circle)
                .frame(width: 40, height: 40)
                .phoneGlassCircle(interactive: true)
            }
            .accessibilityLabel(L10n.t("Account"))
        }
        .buttonStyle(.plain)
        .padding(.horizontal, Phone.gutter)
        .padding(.top, 12)
        .opacity(max(0, 1 - collapse * 1.15))
        .offset(y: -collapse * 6)
    }

    @ViewBuilder private var importButtons: some View {
        Button {
            if spotify.connected { Task { await spotify.importNow() } } else { spotifySignIn = true }
        } label: {
            Label(L10n.t("Importa da Spotify"), systemImage: "music.note.list")
        }
        Button { ytImportOpen = true } label: {
            Label(L10n.t("Importa da YouTube"), systemImage: "play.rectangle")
        }
    }

    /// The large title's small form: a glass pill over a fading scrim.
    private var compactTitle: some View {
        let top = theme.gradient.first ?? .black
        return Text(L10n.t("Libreria"))
            .font(.system(size: 15, weight: .semibold))
            .foregroundStyle(theme.ink)
            .padding(.horizontal, 20)
            .padding(.vertical, 7)
            .phoneGlassCapsule(interactive: false)
            .frame(maxWidth: .infinity)
            .padding(.top, 6)
            .padding(.bottom, 10)
            .background {
                LinearGradient(stops: [.init(color: top.opacity(0.85), location: 0), .init(color: top.opacity(0.5), location: 0.75),
                                       .init(color: .clear, location: 1)], startPoint: .top, endPoint: .bottom)
                    .ignoresSafeArea(edges: .top)
            }
            .opacity(collapse)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
    }

    private var searchField: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass").foregroundStyle(theme.secondaryInk)
            TextField("", text: $searchQuery, prompt: Text(L10n.t("Cerca playlist, artisti o brani…")).foregroundStyle(theme.secondaryInk))
                .focused($searchFocused)
                .foregroundStyle(theme.ink)
                .autocorrectionDisabled()
            if !searchQuery.isEmpty {
                Button { searchQuery = "" } label: {
                    Image(systemName: "xmark.circle.fill").foregroundStyle(theme.secondaryInk)
                }
                .buttonStyle(PressScale(scale: Motion.glyphPressScale))
                .transition(theme.transition(.lflyPop))
            }
        }
        .animation(theme.fade(Motion.snappy), value: searchQuery.isEmpty)
        .padding(.horizontal, 14)
        .frame(height: 44)
        .phoneGlass(radius: 20)
        .padding(.horizontal, Phone.gutter)
        .padding(.vertical, 10)
    }

    // MARK: Categories

    /// Plain rows on the page: a tinted symbol, the name, how many and a chevron.
    private var categories: some View {
        VStack(spacing: 0) {
            NavigationLink { LocalSongsView.favorites } label: {
                categoryRow("heart.fill", 0xFF375F, L10n.t("Brani preferiti"), library.favorites.count)
            }
            NavigationLink { LocalSongsView.history } label: {
                categoryRow("clock.arrow.circlepath", 0xFF9500, L10n.t("Cronologia"), library.history.count)
            }
            NavigationLink { FollowedArtistsView() } label: {
                categoryRow("person.fill", 0xAF52DE, L10n.t("Artisti"), library.followedArtists.count)
            }
            if !library.downloads.isEmpty {
                NavigationLink { LocalSongsView.downloads } label: {
                    categoryRow("arrow.down.to.line", 0x34C759, L10n.t("Brani offline"), library.downloads.count)
                }
            }
            Menu { importButtons } label: {
                categoryRow("arrow.left.arrow.right", 0x0A84FF, L10n.t("Importa"), nil, divider: false)
            }
        }
        .buttonStyle(PressScale(scale: Motion.rowPressScale, highlight: theme.pressHighlight))
        .padding(.top, 6)
    }

    private func categoryRow(_ icon: String, _ tint: Int, _ label: String, _ count: Int?, divider: Bool = true) -> some View {
        HStack(spacing: 0) {
            Image(systemName: icon)
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(.white)
                .frame(width: 32, height: 32)
                .background(RGB(tint >> 16 & 0xFF, tint >> 8 & 0xFF, tint & 0xFF).color, in: .rect(cornerRadius: 8))
                .padding(.trailing, 14)
            Text(label).font(.system(size: 20)).foregroundStyle(theme.ink).lineLimit(1)
            Spacer(minLength: 8)
            if let count, count > 0 {
                Text("\(count)").font(.system(size: 16)).foregroundStyle(theme.secondaryInk)
                    .lflyNumeric(count)
                    .padding(.trailing, 10)
            }
            Image(systemName: "chevron.right").font(.system(size: 14, weight: .semibold)).foregroundStyle(theme.tertiaryInk)
        }
        .padding(.horizontal, Phone.gutter)
        .frame(height: 54)
        .contentShape(.rect)
        .overlay(alignment: .bottom) {
            if divider { Rectangle().fill(theme.ink.opacity(0.12)).frame(height: 0.5).padding(.leading, Phone.gutter + 46) }
        }
    }

    // MARK: Followed artists

    private var artistsRail: some View {
        VStack(alignment: .leading, spacing: 12) {
            NavigationLink { FollowedArtistsView() } label: {
                HStack(spacing: 4) {
                    Text(L10n.t("Artisti seguiti")).font(.system(size: 22, weight: .bold)).tracking(-0.2).foregroundStyle(theme.ink)
                    if query.isEmpty {
                        Image(systemName: "chevron.right").font(.system(size: 16, weight: .semibold)).foregroundStyle(theme.tertiaryInk)
                    }
                }
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .disabled(!query.isEmpty)
            .padding(.horizontal, Phone.gutter)

            ScrollView(.horizontal) {
                LazyHStack(alignment: .top, spacing: 14) {
                    ForEach(shownArtists) { a in
                        NavigationLink(value: Item(kind: .artist, id: a.id, title: a.name, subtitle: nil, coverUrl: a.coverUrl, song: nil)) {
                            VStack(spacing: 7) {
                                ArtistPortrait(url: a.coverUrl, size: 84)
                                Text(a.name).font(.system(size: 12, weight: .semibold)).foregroundStyle(theme.ink).lineLimit(1)
                            }
                            .frame(width: 88)
                        }
                        .buttonStyle(PressScale())
                    }
                }
                .padding(.horizontal, Phone.gutter)
            }
            .scrollIndicators(.hidden)
        }
        .padding(.top, 26)
    }

    // MARK: Playlists Section (Sort + Grid/List Toggle)

    private var playlistsHeader: some View {
        HStack(spacing: 0) {
            Text(L10n.t("Le tue playlist"))
                .font(.system(size: 22, weight: .bold))
                .tracking(-0.2)
                .foregroundStyle(theme.ink)
                .lineLimit(1)
            Spacer()
            Menu {
                Picker("", selection: $sort.animation(theme.fade(Motion.smooth))) {
                    ForEach(SortMode.allCases) { m in
                        Text(L10n.t(m.rawValue)).tag(m)
                    }
                }
            } label: {
                HStack(spacing: 4) {
                    Text(L10n.t(sort.rawValue)).font(.system(size: 15, weight: .medium))
                    Image(systemName: "arrow.up.arrow.down").font(.system(size: 12))
                }
                .foregroundStyle(theme.secondaryInk)
                .padding(.horizontal, 10)
                .frame(height: 44)
                .contentShape(.rect)
            }

            Button {
                withAnimation(theme.fade(Motion.smooth)) { isGrid.toggle() }
            } label: {
                Image(systemName: isGrid ? "list.bullet" : "square.grid.2x2")
                    .font(.system(size: 17))
                    .lflySymbolReplace()
                    .foregroundStyle(theme.secondaryInk)
                    .frame(width: 44, height: 44)
                    .contentShape(.circle)
            }
            .buttonStyle(PressScale(scale: Motion.glyphPressScale))
            .accessibilityLabel(L10n.t(isGrid ? "Vista elenco" : "Vista griglia"))
        }
        .padding(.leading, Phone.gutter)
        .padding(.trailing, 8)
        .padding(.top, 26)
        .padding(.bottom, 8)
    }

    @ViewBuilder private var emptyPlaylistsCard: some View {
        let searching = !query.isEmpty
        VStack(spacing: 0) {
            Image(systemName: searching ? "magnifyingglass" : "music.note.square.stack").font(.system(size: 38)).foregroundStyle(theme.tertiaryInk)
                .padding(.bottom, 12)
            Text(L10n.t(searching ? "Nessun risultato trovato" : "Nessuna playlist")).font(.system(size: 20, weight: .semibold)).foregroundStyle(theme.ink)
            if !searching {
                Text(L10n.t("Crea una playlist o importa le tue canzoni da Spotify con 1 click."))
                    .font(.system(size: 15)).foregroundStyle(theme.secondaryInk)
                    .padding(.top, 6)
                HStack(spacing: 12) {
                    Button { naming = true } label: {
                        Text(L10n.t("Crea")).font(.system(size: 16, weight: .semibold)).foregroundStyle(theme.onAccent)
                            .padding(.horizontal, 22).frame(height: 44).background(theme.accent, in: .capsule)
                    }
                    Menu { importButtons } label: {
                        Text(L10n.t("Importa")).font(.system(size: 16, weight: .semibold)).foregroundStyle(theme.accent)
                            .padding(.horizontal, 22).frame(height: 44).background(theme.ink.opacity(0.08), in: .capsule)
                    }
                }
                .buttonStyle(PressScale())
                .padding(.top, 18)
            }
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 32)
        .padding(.vertical, 28)
    }

    private func playlistFacts(_ p: LocalPlaylist) -> String { "Playlist • \(songCount(p.songs.count))" }

    private var playlistsList: some View {
        LazyVStack(spacing: 0) {
            ForEach(sortedPlaylists) { p in
                NavigationLink { LocalPlaylistView(playlist: p) } label: {
                    PlaylistRow(cover: AnyView(PlaylistCover(songs: p.songs)), title: p.name, subtitle: playlistFacts(p),
                                divider: p.id != sortedPlaylists.last?.id, coverMatch: (layoutID(p.id, grid: false), layoutNS))
                }
                .buttonStyle(PressScale(scale: Motion.rowPressScale, highlight: theme.pressHighlight))
                .contextMenu { playlistMenu(p) }
                .transition(theme.transition(.lflyRowRemoval))
            }
        }
    }

    @ViewBuilder private func playlistMenu(_ p: LocalPlaylist) -> some View {
        Button { player.play(p.songs) } label: { Label(L10n.t("Riproduci"), systemImage: "play.fill") }
        Button(L10n.t("Elimina"), systemImage: "trash", role: .destructive) {
            withAnimation(theme.fade(Motion.snappy)) { library.delete(p) }
        }
    }

    /// One id per playlist cover while motion is on (it morphs list ↔ grid); per layout when reduced.
    private func layoutID(_ id: String, grid: Bool) -> String {
        theme.motionReduced ? "\(id)-\(grid ? "g" : "l")" : id
    }

    private var playlistsGrid: some View {
        let cols = [GridItem(.flexible(), spacing: 16), GridItem(.flexible(), spacing: 16)]
        return LazyVGrid(columns: cols, spacing: 18) {
            ForEach(sortedPlaylists) { p in
                NavigationLink { LocalPlaylistView(playlist: p) } label: {
                    VStack(alignment: .leading, spacing: 1) {
                        Color.clear
                            .aspectRatio(1, contentMode: .fit)
                            .overlay { PlaylistCover(songs: p.songs) }
                            .clipShape(.rect(cornerRadius: 12))
                            .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(theme.ink.opacity(0.10), lineWidth: 0.5))
                            .matchedGeometryEffect(id: layoutID(p.id, grid: true), in: layoutNS)
                            .padding(.bottom, 7)
                        Text(p.name).font(.system(size: 15, weight: .medium)).foregroundStyle(theme.ink).lineLimit(1)
                        Text(playlistFacts(p)).font(.system(size: 13)).foregroundStyle(theme.secondaryInk).lineLimit(1)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .contextMenu { playlistMenu(p) }
                .buttonStyle(PressScale())
                .transition(theme.transition(.lflyRowRemoval))
            }
        }
        .padding(.horizontal, Phone.gutter)
    }

    private func importYouTubePlaylist() async {
        let raw = ytImportURL.trimmingCharacters(in: .whitespacesAndNewlines)
        ytImportURL = ""
        guard !raw.isEmpty else { return }
        let id: String = {
            if let comps = URLComponents(string: raw),
               let list = comps.queryItems?.first(where: { $0.name == "list" })?.value {
                return list
            }
            return raw
        }()
        ytImportBusy = true
        defer { ytImportBusy = false }
        do {
            let pl = try await model.core.playlist(id: id)
            library.createPlaylist(pl.title, songs: pl.songs)
        } catch {
            ytImportError = error.localizedDescription
        }
    }
}

private struct PlaylistRow: View {
    @Environment(PhoneTheme.self) private var theme
    let cover: AnyView
    let title: String
    let subtitle: String
    var divider = true
    /// Set when the cover takes part in the list ↔ grid morph.
    var coverMatch: (id: String, ns: Namespace.ID)? = nil

    var body: some View {
        HStack(spacing: 14) {
            Group {
                if let coverMatch { cover.matchedGeometryEffect(id: coverMatch.id, in: coverMatch.ns) } else { cover }
            }
            .frame(width: 60, height: 60)
            .clipShape(.rect(cornerRadius: 8))
            VStack(alignment: .leading, spacing: 1) {
                Text(title).font(.system(size: 17)).foregroundStyle(theme.ink)
                Text(subtitle).font(.system(size: 14)).foregroundStyle(theme.secondaryInk)
            }
            .lineLimit(1)
            Spacer(minLength: 0)
            Image(systemName: "chevron.right").font(.system(size: 14, weight: .semibold)).foregroundStyle(theme.tertiaryInk)
        }
        .padding(.horizontal, Phone.gutter).padding(.vertical, 8)
        .contentShape(.rect)
        .overlay(alignment: .bottom) {
            if divider { Rectangle().fill(theme.ink.opacity(0.12)).frame(height: 0.5).padding(.leading, Phone.gutter + 74) }
        }
    }
}

/// A round portrait, or a person where there is none.
private struct ArtistPortrait: View {
    @Environment(PhoneTheme.self) private var theme
    let url: String?
    let size: CGFloat

    var body: some View {
        ZStack {
            Circle().fill(theme.ink.opacity(0.08))
            if let url, !url.isEmpty {
                Artwork(url: url, radius: size / 2)
            } else {
                Image(systemName: "person.fill").font(.system(size: size / 3)).foregroundStyle(theme.secondaryInk)
            }
        }
        .frame(width: size, height: size)
    }
}

/// Songs of the Library (liked, recent, downloaded) or of a mix: the header with Play and Shuffle, then
/// the songs, with search inside.
struct LocalSongsView: View {
    @Environment(Library.self) private var library
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme
    let title: String
    var subtitle: String?
    /// The cover, or a symbol on its two colours.
    var coverUrl: String?
    var symbol = "music.note.list"
    var colors: [Color] = []
    var empty: (title: String, message: String)?
    var canClearHistory = false
    var downloads = false
    var onSave: (() -> Void)?
    let songs: (Library) -> [Song]

    static var favorites: LocalSongsView {
        LocalSongsView(title: L10n.t("Brani preferiti"), subtitle: L10n.t("I brani che ami"), symbol: "heart.fill",
                       colors: [RGB(0xFF, 0x37, 0x5F).color, RGB(0x9C, 0x27, 0xB0).color],
                       empty: (L10n.t("Nessun brano preferito"), L10n.t("Tocca il cuore su un brano per aggiungerlo qui.")),
                       downloads: true, songs: { $0.favorites })
    }

    static var history: LocalSongsView {
        LocalSongsView(title: L10n.t("Cronologia"), subtitle: L10n.t("Ascoltati di recente"), symbol: "clock.arrow.circlepath",
                       colors: [RGB(0xFF, 0x9F, 0x43).color, RGB(0xFF, 0x47, 0x57).color],
                       empty: (L10n.t("Nessuna cronologia"), L10n.t("I brani che ascolti appariranno qui.")),
                       canClearHistory: true, songs: { $0.history })
    }

    static var downloads: LocalSongsView {
        LocalSongsView(title: L10n.t("Brani offline"), subtitle: L10n.t("Disponibili offline"), symbol: "arrow.down.to.line",
                       colors: [RGB(0x2E, 0xD5, 0x73).color, RGB(0x1E, 0x90, 0xFF).color],
                       empty: (L10n.t("Nessun brano offline"), L10n.t("Scarica i brani che ami per ascoltarli anche senza connessione.")),
                       songs: { $0.downloads })
    }

    @State private var query = ""
    @State private var searchOpen = false
    @State private var confirmClear = false
    @State private var collapsed = false
    @State private var saved = false
    @FocusState private var focused: Bool

    var body: some View {
        let all = songs(library)
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let filtered = q.isEmpty ? all : all.filter {
            $0.title.localizedCaseInsensitiveContains(q) || $0.artist.localizedCaseInsensitiveContains(q)
                || ($0.album?.localizedCaseInsensitiveContains(q) ?? false)
        }

        ScrollView {
            LazyVStack(spacing: 0) {
                if searchOpen {
                    CollectionSearchField(text: $query).focused($focused)
                        .transition(theme.transition(.lflyEdge(.top)))
                }
                if q.isEmpty {
                    CollectionHero(title: title, subtitle: subtitle, songs: all, downloads: downloads) {
                        player.play(all)
                    } shuffle: {
                        player.play(all.shuffled())
                    } artwork: {
                        if colors.isEmpty {
                            Artwork(url: coverUrl, radius: 0)
                        } else {
                            LinearGradient(colors: colors, startPoint: .topLeading, endPoint: .bottomTrailing)
                                .overlay { Image(systemName: symbol).font(.system(size: 76)).foregroundStyle(.white) }
                        }
                    }
                }
                if filtered.isEmpty {
                    CollectionEmptyState(icon: q.isEmpty ? symbol : "magnifyingglass",
                                         title: q.isEmpty ? (empty?.title ?? title) : L10n.t("Nessun risultato trovato"),
                                         message: q.isEmpty ? (empty?.message ?? L10n.t("Ancora niente qui.")) : "")
                } else {
                    CollectionSectionHeader(title: L10n.tf("Brani (%d)", filtered.count), detail: collectionDuration(filtered))
                    // Stable ids (a song can repeat in history) so removals and filtering animate the right rows.
                    ForEach(stableEntries(filtered) { $0.id }) { entry in
                        CollectionTrackRow(song: entry.value) { player.play(filtered, from: entry.index) }
                            .transition(theme.transition(.lflyRowRemoval))
                    }
                }
            }
            .animation(theme.fade(Motion.smooth), value: filtered.map(\.id))
            .padding(.bottom, 24)
        }
        .scrollIndicators(.hidden)
        .scrollDismissesKeyboard(.immediately)
        .onScrollGeometryChange(for: Bool.self) { $0.contentOffset.y + $0.contentInsets.top > 260 } action: { _, c in collapsed = c }
        .phonePage()
        .navigationTitle(collapsed || searchOpen ? title : "")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if !all.isEmpty {
                    Button {
                        withAnimation(theme.fade(Motion.smooth)) {
                            searchOpen.toggle()
                            if !searchOpen { query = "" }
                        }
                        focused = searchOpen
                    } label: { Image(systemName: searchOpen ? "xmark" : "magnifyingglass") }
                    .accessibilityLabel(L10n.t("Cerca in questa raccolta…"))
                }
                if let onSave {
                    Button {
                        onSave()
                        saved = true
                        ToastCenter.shared.show(L10n.t("Salvata nella libreria"), icon: "checkmark.circle")
                    } label: { Image(systemName: saved ? "checkmark" : "plus") }
                    .disabled(saved)
                    .accessibilityLabel(L10n.t("Salva nella libreria"))
                }
                if canClearHistory, !all.isEmpty {
                    Button { confirmClear = true } label: { Image(systemName: "trash") }
                        .accessibilityLabel(L10n.t("Svuota cronologia"))
                }
            }
        }
        .confirmationDialog(L10n.t("Svuota cronologia"), isPresented: $confirmClear, titleVisibility: .visible) {
            Button(L10n.t("Svuota cronologia"), role: .destructive) {
                withAnimation(theme.fade(Motion.exit())) { library.clearHistory() }
            }
        }
    }
}

/// The search field of a collection.
struct CollectionSearchField: View {
    @Environment(PhoneTheme.self) private var theme
    @Binding var text: String
    var hint = L10n.t("Cerca in questa raccolta…")

    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass").font(.system(size: 15)).foregroundStyle(theme.secondaryInk)
            TextField("", text: $text, prompt: Text(hint).foregroundStyle(theme.secondaryInk))
                .foregroundStyle(theme.ink)
                .autocorrectionDisabled()
            if !text.isEmpty {
                Button { text = "" } label: { Image(systemName: "xmark").font(.system(size: 14)).foregroundStyle(theme.secondaryInk) }
                    .buttonStyle(PressScale(scale: Motion.glyphPressScale))
            }
        }
        .padding(.horizontal, 12)
        .frame(height: 42)
        .phoneGlass(radius: 16)
        .padding(.horizontal, Phone.gutter)
        .padding(.vertical, 6)
    }
}

/// A local playlist: search inside, rename, reorder tracks, swipe to remove, send to Chat, download collection.
struct LocalPlaylistView: View {
    @Environment(AppModel.self) private var model
    @Environment(Library.self) private var library
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme
    let playlist: LocalPlaylist

    @State private var query = ""
    @State private var searchOpen = false
    @State private var collapsed = false
    @FocusState private var focused: Bool
    @State private var reordering = false
    @State private var renaming = false
    @State private var draftName = ""
    @State private var sendToChatOpen = false

    var body: some View {
        let p = library.playlists.first { $0.id == playlist.id } ?? playlist
        let filtered = query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? p.songs
            : p.songs.filter { $0.title.localizedCaseInsensitiveContains(query) || $0.artist.localizedCaseInsensitiveContains(query) }

        List {
            if query.isEmpty {
                PlaylistHero(title: p.name, songs: p.songs, owner: L10n.t("Creato da te")) { player.play(p.songs) } shuffle: {
                    player.play(p.songs.shuffled())
                }
                .listRowInsets(EdgeInsets())
                .listRowBackground(Color.clear)
                .listRowSeparator(.hidden)
            }
            if searchOpen {
                CollectionSearchField(text: $query).focused($focused)
                    .listRowInsets(EdgeInsets())
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
            }
            // Stable ids so swipe-delete, reorder and filtering animate the right rows.
            ForEach(stableEntries(filtered) { $0.id }) { entry in
                CollectionTrackRow(song: entry.value, compact: true) { player.play(filtered, from: entry.index) }
                    .listRowInsets(EdgeInsets())
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
            }
            .onDelete { idx in
                withAnimation(theme.fade(Motion.snappy)) {
                    idx.map { filtered[$0] }.forEach { library.remove($0, from: p) }
                }
            }
            .onMove { from, to in
                if query.isEmpty {
                    library.movePlaylistTrack(playlistId: p.id, from: from, to: to)
                }
            }
        }
        .listStyle(.plain)
        .environment(\.editMode, .constant(reordering ? .active : .inactive))
        .phonePage()
        .overlay {
            if p.songs.isEmpty {
                VStack {
                    Spacer()
                    CollectionEmptyState(icon: "music.note.list", title: L10n.t("Questa playlist è vuota"),
                                         message: L10n.t("Aggiungi brani dal menu di un brano: tieni premuto."))
                }
                .allowsHitTesting(false)
                .transition(theme.transition(.lflyAppear))
            }
        }
        .animation(theme.fade(Motion.smooth), value: p.songs.isEmpty)
        .onScrollGeometryChange(for: Bool.self) { $0.contentOffset.y + $0.contentInsets.top > 280 } action: { _, c in collapsed = c }
        .navigationTitle(reordering ? L10n.t("Riordina") : (collapsed || searchOpen ? p.name : ""))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if reordering {
                    Button { withAnimation(theme.fade(Motion.smooth)) { reordering = false } } label: { Image(systemName: "checkmark") }
                        .accessibilityLabel(L10n.t("Fine riordinamento"))
                }
                Menu {
                    if !p.songs.isEmpty {
                        Button {
                            withAnimation(theme.fade(Motion.smooth)) {
                                searchOpen.toggle()
                                if !searchOpen { query = "" }
                            }
                            focused = searchOpen
                        } label: { Label(L10n.t("Cerca in questa raccolta…"), systemImage: "magnifyingglass") }
                    }
                    Button {
                        draftName = p.name
                        renaming = true
                    } label: { Label(L10n.t("Rinomina playlist"), systemImage: "pencil") }

                    Button {
                        withAnimation(theme.fade(Motion.smooth)) { reordering.toggle() }
                    } label: {
                        Label(reordering ? L10n.t("Fine riordinamento") : L10n.t("Riordina"), systemImage: "line.3.horizontal")
                    }

                    Button { sendToChatOpen = true } label: {
                        Label(L10n.t("Invia in Chat"), systemImage: "paperplane")
                    }
                } label: {
                    Image(systemName: "ellipsis.circle")
                }
            }
        }
        .alert(L10n.t("Rinomina playlist"), isPresented: $renaming) {
            TextField(p.name, text: $draftName)
            Button(L10n.t("Salva")) {
                let clean = draftName.trimmingCharacters(in: .whitespacesAndNewlines)
                if !clean.isEmpty { library.renamePlaylist(p.id, to: clean) }
            }
            Button(L10n.t("Annulla"), role: .cancel) {}
        }
        .sheet(isPresented: $sendToChatOpen) {
            SendToChatSheet(track: p.songs.first, playlist: p)
        }
    }
}

private struct MergePlaylistsSheet: View {
    @Environment(Library.self) private var library
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss

    @State private var selected: Set<String> = []
    @State private var targetId: String?

    var body: some View {
        NavigationStack {
            List {
                Group {
                    Section(L10n.t("Seleziona almeno due playlist")) {
                        ForEach(library.playlists) { p in
                            let on = selected.contains(p.id)
                            Button {
                                if on {
                                    selected.remove(p.id)
                                    if targetId == p.id { targetId = selected.first }
                                } else {
                                    selected.insert(p.id)
                                    if targetId == nil { targetId = p.id }
                                }
                            } label: {
                                HStack {
                                    Artwork(url: p.coverUrl, radius: 6).frame(width: 40, height: 40)
                                    VStack(alignment: .leading) {
                                        Text(p.name).font(.headline)
                                        Text(L10n.tf("%d brani", p.songs.count)).font(.caption).foregroundStyle(.secondary)
                                    }
                                    Spacer()
                                    Image(systemName: on ? "checkmark.circle.fill" : "circle")
                                        .foregroundStyle(on ? theme.accent : .secondary)
                                        .lflySymbolReplace()
                                        .lflyBounce(on)
                                }
                            }
                            .buttonStyle(.plain)
                            .sensoryFeedback(.selection, trigger: on)
                        }
                    }
                }
                .listRowBackground(theme.glassTint)
            }
            .phonePage()
            .tint(theme.accent)
            .navigationTitle(L10n.t("Unisci playlist"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L10n.t("Annulla")) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L10n.t("Unisci")) {
                        if let target = targetId {
                            let sources = selected.filter { $0 != target }
                            library.mergePlaylists(into: target, from: Array(sources))
                            dismiss()
                        }
                    }
                    .disabled(selected.count < 2 || targetId == nil)
                }
            }
        }
    }
}

private struct FollowedArtistsView: View {
    @Environment(Library.self) private var library
    @Environment(PhoneTheme.self) private var theme
    @State private var query = ""
    @State private var searchOpen = false
    @FocusState private var focused: Bool

    var body: some View {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let shown = q.isEmpty ? library.followedArtists : library.followedArtists.filter { $0.name.localizedCaseInsensitiveContains(q) }
        ScrollView {
            LazyVStack(spacing: 0) {
                if searchOpen {
                    CollectionSearchField(text: $query).focused($focused)
                        .transition(theme.transition(.lflyEdge(.top)))
                }
                if shown.isEmpty {
                    CollectionEmptyState(icon: q.isEmpty ? "person.fill" : "magnifyingglass",
                                         title: L10n.t(q.isEmpty ? "Nessun artista seguito" : "Nessun risultato trovato"),
                                         message: q.isEmpty ? L10n.t("Gli artisti che segui compariranno qui.") : "")
                }
                ForEach(shown) { a in
                    NavigationLink(value: Item(kind: .artist, id: a.id, title: a.name, subtitle: nil, coverUrl: a.coverUrl, song: nil)) {
                        HStack(spacing: 14) {
                            ArtistPortrait(url: a.coverUrl, size: 52)
                            Text(a.name).font(.system(size: 16, weight: .medium)).foregroundStyle(theme.ink).lineLimit(1)
                            Spacer(minLength: 0)
                            Image(systemName: "chevron.right").font(.system(size: 14, weight: .semibold)).foregroundStyle(theme.tertiaryInk)
                        }
                        .padding(.horizontal, Phone.gutter).padding(.vertical, 8)
                        .contentShape(.rect)
                        .overlay(alignment: .bottom) {
                            if a.id != shown.last?.id {
                                Rectangle().fill(theme.ink.opacity(0.12)).frame(height: 0.5).padding(.leading, Phone.gutter + 66)
                            }
                        }
                    }
                    .buttonStyle(PressScale(scale: Motion.rowPressScale, highlight: theme.pressHighlight))
                    .contextMenu {
                        Button(L10n.t("Elimina"), systemImage: "star.slash", role: .destructive) {
                            withAnimation(theme.fade(Motion.snappy)) {
                                library.toggleFollowArtist(id: a.id, name: a.name, coverUrl: a.coverUrl)
                            }
                        }
                    }
                    .transition(theme.transition(.lflyRowRemoval))
                }
            }
            .animation(theme.fade(Motion.smooth), value: shown.map(\.id))
            .padding(.bottom, 24)
        }
        .scrollIndicators(.hidden)
        .phonePage()
        .navigationTitle(L10n.t("Artisti seguiti"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if !library.followedArtists.isEmpty {
                Button {
                    withAnimation(theme.fade(Motion.smooth)) {
                        searchOpen.toggle()
                        if !searchOpen { query = "" }
                    }
                    focused = searchOpen
                } label: { Image(systemName: searchOpen ? "xmark" : "magnifyingglass") }
            }
        }
    }
}
