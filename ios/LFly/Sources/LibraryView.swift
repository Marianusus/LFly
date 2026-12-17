import SwiftUI

/// Library screen: collapsing title + summary, Search / '+' menu (New playlist, Import Spotify/YouTube,
/// Merge playlists) / Settings avatar, Snapping Spotlight Carousel, quick-access pills, Sort (Recent/A-Z/Most songs)
/// + Grid/List toggle, Followed Artists, in-collection search, rename, drag-to-reorder, merge, clear history.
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

    @State private var searchOpen = false
    @State private var searchQuery = ""
    @State private var sort: SortMode = .recent
    @State private var isGrid = false
    @State private var naming = false
    @State private var newName = ""
    @State private var spotifySignIn = false
    @State private var ytImportOpen = false
    @State private var ytImportURL = ""
    @State private var ytImportBusy = false
    @State private var ytImportError: String?
    @State private var mergeOpen = false
    @State private var localSettings = false
    @State private var scrollOffset: CGFloat = 0

    private var sortedPlaylists: [LocalPlaylist] {
        let filtered = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? library.playlists
            : library.playlists.filter { $0.name.localizedCaseInsensitiveContains(searchQuery) }
        switch sort {
        case .recent: return filtered
        case .az: return filtered.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
        case .tracks: return filtered.sorted { $0.songs.count > $1.songs.count }
        }
    }

    private var collectionCount: Int {
        3 + library.playlists.count + account.playlists.count
    }

    var body: some View {
        ZStack(alignment: .top) {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 14) {
                    headerBlock

                    if searchOpen {
                        searchField
                    }

                    spotlightCarousel
                    quickAccessPills

                    playlistsHeader

                    if sortedPlaylists.isEmpty {
                        emptyPlaylistsCard
                    } else if isGrid {
                        playlistsGrid
                    } else {
                        playlistsList
                    }

                    if !account.playlists.isEmpty {
                        PhoneSectionHeader(title: L10n.t("Su YouTube Music")).padding(.top, 14)
                        ForEach(Array(account.playlists.enumerated()), id: \.offset) { _, item in
                            NavigationLink(value: item) {
                                PlaylistRow(cover: item.coverUrl, title: item.title, subtitle: item.subtitle ?? L10n.t("Playlist"))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .padding(.bottom, 24)
            }
            .scrollIndicators(.hidden)
            .onScrollGeometryChange(for: CGFloat.self) { $0.contentOffset.y + $0.contentInsets.top } action: { _, y in
                scrollOffset = y
            }

            if scrollOffset > 52 {
                HStack {
                    Text(L10n.t("La tua libreria"))
                        .font(.system(size: 17, weight: .bold))
                        .foregroundStyle(theme.ink)
                    Spacer()
                    headerToolbarButtons
                }
                .padding(.horizontal, Phone.gutter)
                .padding(.vertical, 8)
                .background(.ultraThinMaterial)
                .overlay(alignment: .bottom) { Divider().overlay(theme.glassBorder) }
                .transition(.opacity)
            }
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
        HStack(alignment: .top, spacing: 12) {
            VStack(alignment: .leading, spacing: 3) {
                Text(L10n.t("La tua libreria"))
                    .font(.system(size: 34, weight: .bold))
                    .tracking(-0.7)
                    .foregroundStyle(theme.ink)
                Text(L10n.tf("%d raccolte · %d preferiti", collectionCount, library.favorites.count))
                    .font(.system(size: 13.5, weight: .medium))
                    .foregroundStyle(theme.secondaryInk)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            headerToolbarButtons
        }
        .padding(.horizontal, Phone.gutter)
        .padding(.top, 12)
        .opacity(max(0, 1 - Double(scrollOffset) / 68.0))
    }

    private var headerToolbarButtons: some View {
        GlassEffectContainer(spacing: 8) {
            HStack(spacing: 8) {
                Button {
                    withAnimation(theme.reduceMotion ? nil : .easeInOut(duration: 0.2)) {
                        searchOpen.toggle()
                        if !searchOpen { searchQuery = "" }
                    }
                } label: {
                    Image(systemName: "magnifyingglass")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(searchOpen ? theme.accent : theme.ink)
                        .frame(width: 38, height: 38)
                        .phoneGlassCircle(interactive: true)
                }

                Menu {
                    Button { naming = true } label: {
                        Label(L10n.t("Nuova playlist"), systemImage: "plus")
                    }
                    Button {
                        if spotify.connected {
                            Task { await spotify.importNow() }
                        } else {
                            spotifySignIn = true
                        }
                    } label: {
                        Label(L10n.t("Importa da Spotify"), systemImage: "music.note.list")
                    }
                    Button { ytImportOpen = true } label: {
                        Label(L10n.t("Importa da YouTube"), systemImage: "play.rectangle")
                    }
                    if library.playlists.count >= 2 {
                        Button { mergeOpen = true } label: {
                            Label(L10n.t("Unisci playlist"), systemImage: "arrow.triangle.merge")
                        }
                    }
                } label: {
                    Image(systemName: "plus")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(theme.ink)
                        .frame(width: 38, height: 38)
                        .phoneGlassCircle(interactive: true)
                }
                .accessibilityLabel(L10n.t("Nuova playlist"))

                Button {
                    if let onSettings { onSettings() } else { localSettings = true }
                } label: {
                    ZStack {
                        if let avatar = account.profile?.avatarUrl {
                            Artwork(url: avatar, radius: 19)
                        } else {
                            Image(systemName: "person.fill")
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundStyle(theme.ink)
                        }
                    }
                    .frame(width: 38, height: 38)
                    .clipShape(.circle)
                    .phoneGlassCircle(interactive: true)
                }
                .accessibilityLabel(L10n.t("Impostazioni"))
            }
        }
        .buttonStyle(.plain)
    }

    private var searchField: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass").foregroundStyle(theme.secondaryInk)
            TextField(L10n.t("Cerca in questa raccolta…"), text: $searchQuery)
                .foregroundStyle(theme.ink)
                .autocorrectionDisabled()
            if !searchQuery.isEmpty {
                Button { searchQuery = "" } label: {
                    Image(systemName: "xmark.circle.fill").foregroundStyle(theme.secondaryInk)
                }
            }
        }
        .padding(.horizontal, 14)
        .frame(height: 44)
        .phoneGlassCapsule(interactive: false)
        .padding(.horizontal, Phone.gutter)
    }

    // MARK: Snapping Spotlight Carousel

    private var spotlightCarousel: some View {
        ScrollView(.horizontal) {
            LazyHStack(spacing: 12) {
                NavigationLink {
                    LocalSongsView(title: L10n.t("Brani preferiti"), songs: { $0.favorites })
                } label: {
                    SpotlightCard(
                        icon: "heart.fill",
                        title: L10n.t("Brani preferiti"),
                        subtitle: L10n.tf("I brani che ami · %d", library.favorites.count),
                        coverUrl: library.favorites.first?.coverUrl,
                        colors: [theme.accent, theme.accent.opacity(0.45)]
                    )
                }

                NavigationLink {
                    LocalSongsView(title: L10n.t("Cronologia"), canClearHistory: true, songs: { $0.history })
                } label: {
                    SpotlightCard(
                        icon: "clock.fill",
                        title: L10n.t("Cronologia"),
                        subtitle: "\(library.history.count)",
                        coverUrl: library.history.first?.coverUrl,
                        colors: [Color(red: 0.30, green: 0.49, blue: 1), Color(red: 0.16, green: 0.25, blue: 0.6)]
                    )
                }

                NavigationLink {
                    LocalSongsView(title: L10n.t("Brani offline"), songs: { $0.downloads })
                } label: {
                    SpotlightCard(
                        icon: "arrow.down.circle.fill",
                        title: L10n.t("Brani offline"),
                        subtitle: L10n.tf("Disponibili offline · %d", library.downloads.count),
                        coverUrl: library.downloads.first?.coverUrl,
                        colors: [Color(red: 0.11, green: 0.73, blue: 0.33), Color(red: 0.05, green: 0.4, blue: 0.2)]
                    )
                }

                ForEach(library.playlists.prefix(3)) { p in
                    NavigationLink { LocalPlaylistView(playlist: p) } label: {
                        SpotlightCard(
                            icon: "music.note.list",
                            title: p.name,
                            subtitle: L10n.tf("Playlist · %d brani", p.songs.count),
                            coverUrl: p.coverUrl,
                            colors: [Color(red: 0.52, green: 0.28, blue: 0.85), Color(red: 0.18, green: 0.12, blue: 0.32)]
                        )
                    }
                }
            }
            .scrollTargetLayout()
            .padding(.horizontal, Phone.gutter)
        }
        .scrollTargetBehavior(.viewAligned)
        .scrollIndicators(.hidden)
        .buttonStyle(.plain)
    }

    // MARK: Quick Access Pills

    private var quickAccessPills: some View {
        ScrollView(.horizontal) {
            HStack(spacing: 10) {
                NavigationLink {
                    LocalSongsView(title: L10n.t("Brani preferiti"), songs: { $0.favorites })
                } label: {
                    quickPill(icon: "heart.fill", title: L10n.t("Brani preferiti"), badge: library.favorites.count)
                }
                NavigationLink {
                    LocalSongsView(title: L10n.t("Cronologia"), canClearHistory: true, songs: { $0.history })
                } label: {
                    quickPill(icon: "clock.fill", title: L10n.t("Cronologia"), badge: library.history.count)
                }
                NavigationLink {
                    LocalSongsView(title: L10n.t("Brani offline"), songs: { $0.downloads })
                } label: {
                    quickPill(icon: "arrow.down.circle.fill", title: L10n.t("Brani offline"), badge: library.downloads.count)
                }
                NavigationLink {
                    FollowedArtistsView()
                } label: {
                    quickPill(icon: "star.fill", title: L10n.t("Artisti seguiti"), badge: library.followedArtists.count)
                }
                Button {
                    if spotify.connected {
                        Task { await spotify.importNow() }
                    } else {
                        spotifySignIn = true
                    }
                } label: {
                    quickPill(icon: "square.and.arrow.down", title: L10n.t("Importa"), badge: nil)
                }
            }
            .padding(.horizontal, Phone.gutter)
        }
        .scrollIndicators(.hidden)
        .buttonStyle(.plain)
    }

    private func quickPill(icon: String, title: String, badge: Int?) -> some View {
        HStack(spacing: 7) {
            Image(systemName: icon).font(.system(size: 13, weight: .semibold)).foregroundStyle(theme.accent)
            Text(title).font(.system(size: 13.5, weight: .semibold)).foregroundStyle(theme.ink)
            if let badge, badge > 0 {
                Text("\(badge)")
                    .font(.system(size: 11.5, weight: .bold))
                    .foregroundStyle(theme.secondaryInk)
            }
        }
        .padding(.horizontal, 14)
        .frame(height: 36)
        .phoneGlassCapsule(interactive: true)
    }

    // MARK: Playlists Section (Sort + Grid/List Toggle)

    private var playlistsHeader: some View {
        HStack(spacing: 10) {
            Text(L10n.t("Playlist"))
                .font(.system(size: 22, weight: .bold))
                .foregroundStyle(theme.ink)
            Spacer()
            Menu {
                Picker("", selection: $sort) {
                    ForEach(SortMode.allCases) { m in
                        Text(L10n.t(m.rawValue)).tag(m)
                    }
                }
            } label: {
                HStack(spacing: 4) {
                    Text(L10n.t(sort.rawValue)).font(.system(size: 13, weight: .semibold))
                    Image(systemName: "arrow.up.arrow.down").font(.system(size: 12))
                }
                .foregroundStyle(theme.accent)
                .padding(.horizontal, 10)
                .frame(height: 32)
                .phoneGlassCapsule(interactive: true)
            }

            Button {
                withAnimation(theme.reduceMotion ? nil : .easeInOut(duration: 0.2)) { isGrid.toggle() }
            } label: {
                Image(systemName: isGrid ? "list.bullet" : "square.grid.2x2")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(theme.ink)
                    .frame(width: 32, height: 32)
                    .phoneGlassCircle(interactive: true)
            }
        }
        .padding(.horizontal, Phone.gutter)
        .padding(.top, 8)
    }

    private var emptyPlaylistsCard: some View {
        VStack(spacing: 6) {
            Image(systemName: "music.note.list").font(.system(size: 26)).foregroundStyle(theme.accent)
            Text(L10n.t("Nessuna playlist")).font(.headline).foregroundStyle(theme.ink)
            Text(L10n.t("Crea una playlist o importa le tue canzoni da Spotify con 1 click."))
                .font(.subheadline)
                .foregroundStyle(theme.secondaryInk)
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .padding(16)
        .phoneGlass(radius: 24)
        .padding(.horizontal, Phone.gutter)
    }

    private var playlistsList: some View {
        LazyVStack(spacing: 4) {
            ForEach(sortedPlaylists) { p in
                NavigationLink { LocalPlaylistView(playlist: p) } label: {
                    PlaylistRow(cover: p.coverUrl, title: p.name, subtitle: L10n.tf("Playlist · %d brani", p.songs.count))
                }
                .buttonStyle(.plain)
                .contextMenu {
                    Button { player.play(p.songs) } label: { Label(L10n.t("Riproduci"), systemImage: "play.fill") }
                    Button(L10n.t("Elimina"), systemImage: "trash", role: .destructive) { library.delete(p) }
                }
            }
        }
    }

    private var playlistsGrid: some View {
        let cols = [GridItem(.flexible(), spacing: 14), GridItem(.flexible(), spacing: 14)]
        return LazyVGrid(columns: cols, spacing: 16) {
            ForEach(sortedPlaylists) { p in
                NavigationLink { LocalPlaylistView(playlist: p) } label: {
                    VStack(alignment: .leading, spacing: 6) {
                        Artwork(url: p.coverUrl, radius: 14)
                            .aspectRatio(1, contentMode: .fit)
                        Text(p.name)
                            .font(.system(size: 14.5, weight: .semibold))
                            .foregroundStyle(theme.ink)
                            .lineLimit(1)
                        Text(L10n.tf("Playlist · %d brani", p.songs.count))
                            .font(.system(size: 12))
                            .foregroundStyle(theme.secondaryInk)
                            .lineLimit(1)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .buttonStyle(.plain)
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

private struct SpotlightCard: View {
    @Environment(PhoneTheme.self) private var theme
    let icon: String
    let title: String
    let subtitle: String
    let coverUrl: String?
    let colors: [Color]

    var body: some View {
        ZStack(alignment: .bottomLeading) {
            if let coverUrl {
                Artwork(url: coverUrl, radius: 20)
                    .frame(width: 244, height: 148)
                    .overlay(
                        LinearGradient(
                            colors: [.clear, colors[0].opacity(0.65), .black.opacity(0.84)],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
            } else {
                LinearGradient(colors: colors, startPoint: .topLeading, endPoint: .bottomTrailing)
                    .frame(width: 244, height: 148)
            }

            VStack(alignment: .leading, spacing: 4) {
                Image(systemName: icon)
                    .font(.system(size: 20, weight: .bold))
                    .foregroundStyle(.white)
                Spacer()
                Text(title)
                    .font(.system(size: 17, weight: .bold))
                    .foregroundStyle(.white)
                    .lineLimit(1)
                Text(subtitle)
                    .font(.system(size: 12.5))
                    .foregroundStyle(Color.white.opacity(0.80))
                    .lineLimit(1)
            }
            .padding(14)
        }
        .frame(width: 244, height: 148)
        .clipShape(.rect(cornerRadius: 20))
        .overlay(RoundedRectangle(cornerRadius: 20).strokeBorder(theme.glassBorder, lineWidth: 0.5))
    }
}

private struct PlaylistRow: View {
    @Environment(PhoneTheme.self) private var theme
    let cover: String?
    let title: String
    let subtitle: String

    var body: some View {
        HStack(spacing: 14) {
            Artwork(url: cover, radius: 6).frame(width: 56, height: 56)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.system(size: 16, weight: .semibold)).foregroundStyle(theme.ink).lineLimit(1)
                Text(subtitle).font(.system(size: 13)).foregroundStyle(theme.secondaryInk).lineLimit(1)
            }
            Spacer()
        }
        .padding(.horizontal, Phone.gutter).padding(.vertical, 4)
        .contentShape(.rect)
    }
}

/// A list of local songs (liked, downloaded, recent) with in-collection search & clear history.
struct LocalSongsView: View {
    @Environment(Library.self) private var library
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme
    let title: String
    var canClearHistory: Bool = false
    let songs: (Library) -> [Song]

    @State private var query = ""
    @State private var confirmClear = false

    var body: some View {
        let all = songs(library)
        let filtered = query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? all
            : all.filter {
                $0.title.localizedCaseInsensitiveContains(query) || $0.artist.localizedCaseInsensitiveContains(query)
            }

        List {
            if !all.isEmpty {
                PlayShuffleButtons { player.play(filtered) } shuffle: { player.play(filtered.shuffled()) }
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
            }
            ForEach(Array(filtered.enumerated()), id: \.offset) { i, song in
                Button { player.play(filtered, from: i) } label: { SongRow(song: song) }
                    .buttonStyle(.plain)
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
            }
        }
        .listStyle(.plain)
        .searchable(text: $query, prompt: L10n.t("Cerca in questa raccolta…"))
        .phonePage()
        .overlay {
            if all.isEmpty {
                ContentUnavailableView(title, systemImage: "music.note.list", description: Text(L10n.t("Ancora niente qui.")))
            }
        }
        .navigationTitle(title)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if canClearHistory && !all.isEmpty {
                    Button(L10n.t("Svuota cronologia"), role: .destructive) { confirmClear = true }
                }
                if !filtered.isEmpty {
                    Button { player.play(filtered.shuffled()) } label: { Image(systemName: "shuffle") }
                        .accessibilityLabel(L10n.t("Casuale"))
                }
            }
        }
        .confirmationDialog(L10n.t("Svuota cronologia"), isPresented: $confirmClear, titleVisibility: .visible) {
            Button(L10n.t("Svuota cronologia"), role: .destructive) { library.clearHistory() }
        }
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
    @State private var reordering = false
    @State private var renaming = false
    @State private var draftName = ""
    @State private var sendToChatOpen = false

    var body: some View {
        let p = library.playlists.first { $0.id == playlist.id } ?? playlist
        let filtered = query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? p.songs
            : p.songs.filter { $0.title.localizedCaseInsensitiveContains(query) || $0.artist.localizedCaseInsensitiveContains(query) }
        let dl = library.collectionDownloadProgress(for: p.songs)

        List {
            if !p.songs.isEmpty {
                PlayShuffleButtons { player.play(filtered) } shuffle: { player.play(filtered.shuffled()) }
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
            }
            ForEach(Array(filtered.enumerated()), id: \.offset) { i, song in
                Button { player.play(filtered, from: i) } label: { SongRow(song: song) }
                    .buttonStyle(.plain)
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
            }
            .onDelete { idx in
                idx.map { filtered[$0] }.forEach { library.remove($0, from: p) }
            }
            .onMove { from, to in
                if query.isEmpty {
                    library.movePlaylistTrack(playlistId: p.id, from: from, to: to)
                }
            }
        }
        .listStyle(.plain)
        .environment(\.editMode, .constant(reordering ? .active : .inactive))
        .searchable(text: $query, prompt: L10n.t("Cerca in questa raccolta…"))
        .phonePage()
        .overlay {
            if p.songs.isEmpty {
                ContentUnavailableView(p.name, systemImage: "music.note.list", description: Text(L10n.t("Aggiungi brani dal menu di un brano: tieni premuto.")))
            }
        }
        .navigationTitle(p.name)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                Button {
                    if dl.done == dl.total && dl.total > 0 {
                        p.songs.forEach { library.removeDownload($0) }
                    } else {
                        library.downloadCollection(p.songs, using: model.core)
                    }
                } label: {
                    if dl.active {
                        ProgressView(value: Double(dl.done), total: Double(max(dl.total, 1)))
                            .progressViewStyle(.circular)
                            .controlSize(.small)
                    } else if dl.total > 0 && dl.done == dl.total {
                        Image(systemName: "checkmark.circle.fill").foregroundStyle(theme.accent)
                    } else {
                        Image(systemName: "arrow.down.circle")
                    }
                }
                .disabled(p.songs.isEmpty)

                Menu {
                    Button {
                        draftName = p.name
                        renaming = true
                    } label: { Label(L10n.t("Rinomina playlist"), systemImage: "pencil") }

                    Button {
                        reordering.toggle()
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
                            }
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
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

    var body: some View {
        List {
            ForEach(library.followedArtists) { a in
                NavigationLink(value: Item(kind: .artist, id: a.id, title: a.name, subtitle: nil, coverUrl: a.coverUrl, song: nil)) {
                    HStack(spacing: 12) {
                        Artwork(url: a.coverUrl, radius: 24).frame(width: 48, height: 48)
                        Text(a.name).font(.system(size: 16, weight: .semibold)).foregroundStyle(theme.ink)
                    }
                }
                .listRowBackground(Color.clear)
                .listRowSeparator(.hidden)
                .swipeActions {
                    Button(role: .destructive) {
                        library.toggleFollowArtist(id: a.id, name: a.name, coverUrl: a.coverUrl)
                    } label: {
                        Label(L10n.t("Elimina"), systemImage: "star.slash")
                    }
                }
            }
        }
        .listStyle(.plain)
        .phonePage()
        .overlay {
            if library.followedArtists.isEmpty {
                ContentUnavailableView(
                    L10n.t("Nessun artista seguito"),
                    systemImage: "star",
                    description: Text(L10n.t("Gli artisti che segui compariranno qui."))
                )
            }
        }
        .navigationTitle(L10n.t("Artisti seguiti"))
    }
}
