import SwiftUI

/// Search as on the phone (SearchScreen.kt): recent and popular searches while the field is empty,
/// suggestions while typing, then the results with their categories.
struct SearchView: View {
    @Environment(AppModel.self) private var model
    @Environment(Player.self) private var player
    @Environment(Library.self) private var library
    @Environment(PhoneTheme.self) private var theme

    /// `-query` opens the results at launch (tests).
    @State private var query = UserDefaults.standard.string(forKey: "query") ?? ""
    @State private var result: SearchResult?
    @State private var searched = ""
    @State private var searching = false
    @State private var suggestions: [String] = []
    /// `-searchFilter Album` picks the category at launch (tests).
    @State private var filter = Filter(rawValue: UserDefaults.standard.string(forKey: "searchFilter") ?? "") ?? .all
    @FocusState private var focused: Bool
    @Namespace private var chipsNS
    /// Results stagger in (first rows only) each time a new result arrives.
    @State private var resultsRevealed = false

    enum Filter: String, CaseIterable {
        case all = "Tutto"
        case songs = "Brani"
        case videos = "Video"
        case artists = "Artisti"
        case albums = "Album"
        case playlists = "Playlist"
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text(L10n.t("Cerca"))
                    .font(.system(size: 24, weight: .bold))
                    .foregroundStyle(theme.ink)
                    .padding(.horizontal, Phone.gutter)
                    .padding(.top, 16)
                    .accessibilityAddTraits(.isHeader)
                field.padding(.top, -6)
                if contentState <= 1 {
                    chips.transition(.opacity)
                }
                content
                    .animation(theme.fade(Motion.snappy), value: contentState)
                    .animation(theme.fade(Motion.snappy), value: filter)
            }
            .padding(.bottom, 16)
        }
        .scrollDismissesKeyboard(.immediately)
        .scrollIndicators(.hidden)
        .toolbar(.hidden, for: .navigationBar)
        .navigationDestination(for: Item.self) { ItemDestination(item: $0) }
        .task(id: query) { await fetchSuggestions() }
        .task { if !query.isEmpty, result == nil { await search() } }
        .onChange(of: result == nil) { _, isNil in resultsRevealed = !isNil }
    }

    private var typed: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }

    /// Which of searching / results / suggestions / idle is on screen (they crossfade).
    private var contentState: Int {
        if typed.isEmpty { return 3 }
        if searching && result == nil { return 0 }
        return result != nil && typed == searched ? 1 : 2
    }

    private var field: some View {
        HStack(spacing: 10) {
            Image(systemName: "magnifyingglass").font(.system(size: 16, weight: .medium))
                .foregroundStyle(query.isEmpty ? theme.secondaryInk : theme.accent)
                .symbolEffect(.pulse, isActive: searching && !theme.motionReduced)
            TextField("", text: $query, prompt: Text(L10n.t("Brani, artisti, podcast, album...")).foregroundStyle(theme.tertiaryInk))
                .focused($focused)
                .submitLabel(.search)
                .autocorrectionDisabled()
                .font(.system(size: 15, weight: .medium))
                .foregroundStyle(theme.ink)
                .onSubmit { Task { await search() } }
            if !query.isEmpty {
                Button {
                    query = ""
                    result = nil
                    suggestions = []
                    focused = true
                } label: {
                    Image(systemName: "xmark").font(.system(size: 15, weight: .medium)).foregroundStyle(theme.secondaryInk)
                }
                .accessibilityLabel(L10n.t("Cancella ricerca"))
                .buttonStyle(PressScale(scale: Motion.glyphPressScale))
                .transition(theme.transition(.lflyPop))
            }
        }
        .animation(theme.fade(Motion.snappy), value: query.isEmpty)
        .padding(.horizontal, 16)
        .frame(height: 48)
        .phoneGlass(radius: 28)
        .padding(.horizontal, Phone.gutter)
    }

    private var chips: some View {
        ScrollView(.horizontal) {
            HStack(spacing: 8) {
                ForEach(Filter.allCases, id: \.self) { f in
                    let on = f == filter
                    Button { withAnimation(theme.fade(Motion.snappy)) { filter = f } } label: {
                        Text(L10n.t(f.rawValue))
                            .font(.system(size: 15, weight: on ? .semibold : .medium))
                            .foregroundStyle(on ? theme.accent : theme.ink)
                            .padding(.horizontal, 18)
                            .frame(height: 40)
                            .background {
                                SlidingChipBackground(on: on, id: "filter", namespace: chipsNS, place: f.rawValue,
                                                      fill: theme.accent.opacity(0.17), stroke: theme.accent.opacity(0.4))
                            }
                    }
                    .buttonStyle(PressScale())
                    .accessibilityAddTraits(on ? .isSelected : [])
                }
            }
            .padding(.horizontal, Phone.gutter)
        }
        .scrollIndicators(.hidden)
        .sensoryFeedback(.selection, trigger: filter)
    }

    @ViewBuilder private var content: some View {
        switch contentState {
        case 0:
            VStack(spacing: 12) {
                ForEach(0..<6, id: \.self) { _ in
                    RoundedRectangle(cornerRadius: 12).fill(theme.ink.opacity(0.08)).frame(height: 68)
                }
            }
            .phaseAnimator([1, 0.5]) { rows, o in rows.opacity(theme.motionReduced ? 1 : o) } animation: { _ in .easeInOut(duration: 0.8) }
            .padding(.horizontal, Phone.gutter)
            .transition(.opacity)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(L10n.t("Caricamento…"))
        case 1:
            if let result { results(result).transition(theme.transition(.lflyLift)) }
        case 2: suggestionsView.transition(theme.transition(.lflyLift))
        default: idleView.transition(theme.transition(.lflyLift))
        }
    }

    private var suggestionsView: some View {
        let recents = library.searchHistory.filter { $0.localizedCaseInsensitiveContains(typed) }.prefix(2)
        let terms = suggestions.filter { $0.caseInsensitiveCompare(typed) != .orderedSame }.prefix(4)
        return VStack(alignment: .leading, spacing: 1) {
            Button { Task { await search() } } label: {
                HStack(spacing: 14) {
                    Image(systemName: "magnifyingglass").font(.system(size: 18)).foregroundStyle(theme.accent).frame(width: 22)
                    Text(L10n.tf("Cerca \"%@\"", typed)).font(.system(size: 18, weight: .semibold)).foregroundStyle(theme.ink).lineLimit(1)
                    Spacer(minLength: 0)
                    Image(systemName: "chevron.right").font(.system(size: 14, weight: .semibold)).foregroundStyle(theme.tertiaryInk)
                }
                .padding(12)
                .contentShape(.rect)
            }
            .buttonStyle(PressScale(scale: Motion.rowPressScale, highlight: theme.pressHighlight))

            ForEach(terms, id: \.self) { term in
                HStack(spacing: 0) {
                    Button { submit(term) } label: {
                        HStack(spacing: 14) {
                            Image(systemName: "magnifyingglass").font(.system(size: 18)).foregroundStyle(theme.secondaryInk).frame(width: 22)
                            Text(term).font(.system(size: 18, weight: .medium)).foregroundStyle(theme.ink).lineLimit(1)
                            Spacer(minLength: 0)
                        }
                        .frame(height: 48)
                        .contentShape(.rect)
                    }
                    .buttonStyle(PressScale(scale: Motion.rowPressScale, highlight: theme.pressHighlight))
                    Button { query = term } label: {
                        Image(systemName: "arrow.up.left").font(.system(size: 15)).foregroundStyle(theme.secondaryInk)
                            .frame(width: 40, height: 40).contentShape(.circle)
                    }
                    .buttonStyle(PressScale(scale: Motion.glyphPressScale))
                    .accessibilityLabel(L10n.tf("Usa \"%@\"", term))
                }
                .padding(.leading, 12).padding(.trailing, 4)
            }

            if !recents.isEmpty {
                Text(L10n.t("Dai recenti")).font(.system(size: 12, weight: .semibold)).foregroundStyle(theme.secondaryInk)
                    .padding(.horizontal, 16).padding(.top, 14).padding(.bottom, 4)
                ForEach(recents, id: \.self) { recentRow($0, removable: false) }
            }
            if terms.isEmpty && recents.isEmpty {
                Text(L10n.t("Nessun suggerimento. Premi Cerca per cercare comunque."))
                    .font(.system(size: 12)).foregroundStyle(theme.tertiaryInk)
                    .padding(.horizontal, 16).padding(.vertical, 14)
            }
        }
        .padding(.horizontal, 8)
    }

    private var idleView: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text(L10n.t("Ricerche recenti")).font(.system(size: 18, weight: .bold)).foregroundStyle(theme.ink)
                    .accessibilityAddTraits(.isHeader)
                Spacer()
                if !library.searchHistory.isEmpty {
                    Button(L10n.t("Cancella")) {
                        withAnimation(theme.fade(Motion.exit())) { library.clearSearchHistory() }
                    }
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(theme.accent)
                }
            }
            .padding(.horizontal, Phone.gutter)
            .padding(.vertical, 8)

            if library.searchHistory.isEmpty {
                Text(L10n.t("Nessuna ricerca recente")).font(.system(size: 12)).foregroundStyle(theme.tertiaryInk)
                    .padding(.horizontal, Phone.gutter).padding(.vertical, 4)
            }
            ForEach(library.searchHistory, id: \.self) { entry in
                recentRow(entry, removable: true)
                    .transition(theme.transition(.lflyRowRemoval))
            }

            Text(L10n.t("Ricerche popolari")).font(.system(size: 12, weight: .semibold)).foregroundStyle(theme.secondaryInk)
                .padding(.horizontal, Phone.gutter).padding(.top, 12)
            HStack(spacing: 8) {
                ForEach(["The Weeknd", "Daft Punk", "Billie Eilish"], id: \.self) { name in
                    Button { submit(name) } label: {
                        Text(name)
                            .font(.system(size: 14, weight: .medium))
                            .foregroundStyle(theme.ink)
                            .lineLimit(1)
                            .fixedSize()
                            .padding(.horizontal, 14)
                            .frame(height: 36)
                            .phoneGlassCapsule(interactive: true)
                    }
                    .buttonStyle(.plain) // interactive glass already gives the press response
                }
            }
            .padding(.horizontal, Phone.gutter)
            .padding(.top, 8)

            if library.searchHistory.isEmpty {
                Text(L10n.t("Cerca brani, artisti e album con streaming lossless e testi sincronizzati."))
                    .font(.system(size: 12)).foregroundStyle(theme.tertiaryInk)
                    .padding(.horizontal, Phone.gutter).padding(.vertical, 16)
            }
        }
    }

    private func recentRow(_ entry: String, removable: Bool) -> some View {
        HStack(spacing: 0) {
            Button { submit(entry) } label: {
                HStack(spacing: 12) {
                    Image(systemName: "magnifyingglass").font(.system(size: 18)).foregroundStyle(theme.secondaryInk)
                        .frame(width: 48, height: 48)
                        .background(theme.ink.opacity(0.08), in: .rect(cornerRadius: 8))
                    Text(entry).font(.system(size: 16, weight: .semibold)).foregroundStyle(theme.ink).lineLimit(1)
                    Spacer(minLength: 0)
                }
                .contentShape(.rect)
            }
            .buttonStyle(PressScale(scale: Motion.rowPressScale))
            if removable {
                Button {
                    withAnimation(theme.fade(Motion.snappy)) { library.removeSearchHistory(entry) }
                } label: {
                    Image(systemName: "xmark").font(.system(size: 13, weight: .semibold)).foregroundStyle(theme.secondaryInk)
                        .frame(width: 38, height: 38).contentShape(.circle)
                }
                .buttonStyle(PressScale(scale: Motion.glyphPressScale))
                .accessibilityLabel(L10n.tf("Rimuovi %@", entry))
            }
        }
        .padding(.leading, removable ? Phone.gutter : 12)
        .padding(.trailing, 6)
        .padding(.vertical, 4)
    }

    private func submit(_ text: String) {
        query = text
        Task { await search() }
    }

    /// "Nessun brano" and "Nessun brano trovato per …", said for the category that is empty.
    private var emptyText: (title: String, message: String) {
        switch filter {
        case .all: (L10n.t("Nessun risultato"), L10n.tf("Nessun risultato trovato per \"%@\"", searched))
        case .songs: (L10n.t("Nessun brano"), L10n.tf("Nessun brano trovato per \"%@\"", searched))
        case .videos: (L10n.t("Nessun video"), L10n.tf("Nessun video trovato per \"%@\"", searched))
        case .artists: (L10n.t("Nessun artista"), L10n.tf("Nessun artista trovato per \"%@\"", searched))
        case .albums: (L10n.t("Nessun album"), L10n.tf("Nessun album trovato per \"%@\"", searched))
        case .playlists: (L10n.t("Nessuna playlist"), L10n.tf("Nessuna playlist trovata per \"%@\"", searched))
        }
    }

    @ViewBuilder private func results(_ r: SearchResult) -> some View {
        let songs = r.songs.filter { !$0.isVideo }, videos = r.songs.filter(\.isVideo)
        let empty: Bool = switch filter {
        case .all: r.top == nil && r.songs.isEmpty && r.artists.isEmpty && r.albums.isEmpty && r.playlists.isEmpty
        case .songs: songs.isEmpty
        case .videos: videos.isEmpty
        case .artists: r.artists.isEmpty
        case .albums: r.albums.isEmpty
        case .playlists: r.playlists.isEmpty
        }
        if empty {
            VStack(spacing: 0) {
                Image(systemName: "magnifyingglass").font(.system(size: 32)).foregroundStyle(theme.tertiaryInk).padding(.bottom, 8)
                Text(emptyText.title).font(.system(size: 18, weight: .bold)).foregroundStyle(theme.ink)
                Text(emptyText.message).font(.system(size: 12)).foregroundStyle(theme.secondaryInk).padding(.top, 4)
            }
            .multilineTextAlignment(.center)
            .padding(24)
            .frame(maxWidth: .infinity)
            .phoneGlass(radius: 20)
            .padding(.horizontal, Phone.gutter)
            .padding(.top, 100)
            .transition(theme.transition(.lflyAppear))
        } else {
            LazyVStack(alignment: .leading, spacing: 0) {
                switch filter {
                case .all:
                    // The first song is the card when YouTube Music has no top result of its own.
                    let rows = Array((r.top == nil ? Array(songs.dropFirst()) : songs).prefix(5))
                    if let top = r.top {
                        header("Risultato principale")
                        topResultItem(top, queue: songs).lflyReveal(0, revealed: resultsRevealed)
                    } else if let first = songs.first {
                        header("Risultato principale")
                        topResultSong(first, queue: songs).lflyReveal(0, revealed: resultsRevealed)
                    }
                    if !rows.isEmpty { header("Brani", gap: true); songRows(rows, queue: songs) }
                    if !r.artists.isEmpty {
                        header("Artisti", gap: true)
                        rail(r.artists, spacing: 16) { artistCard($0).frame(width: 104) }
                    }
                    if !r.albums.isEmpty {
                        header("Album", gap: true)
                        rail(r.albums, spacing: 12) { coverCard($0).frame(width: 148) }
                    }
                    if !r.playlists.isEmpty {
                        header("Playlist", gap: true)
                        rail(r.playlists, spacing: 12) { coverCard($0, titleLines: 2).frame(width: 148) }
                    }
                case .songs: header("Brani"); songRows(songs, queue: songs)
                case .videos: header("Video"); songRows(videos, queue: videos)
                case .artists:
                    header("Artisti")
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3), spacing: 14) {
                        links(r.artists) { artistCard($0) }
                    }
                    .padding(.horizontal, 12)
                case .albums:
                    header("Album")
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 12), count: 2), spacing: 16) {
                        links(r.albums) { coverCard($0) }
                    }
                    .padding(.horizontal, 14)
                case .playlists:
                    header("Playlist")
                    VStack(spacing: 10) { links(r.playlists) { playlistRow($0) } }
                        .padding(.horizontal, 12)
                }
            }
        }
    }

    private func header(_ title: String, gap: Bool = false) -> some View {
        Text(L10n.t(title)).font(.system(size: 18, weight: .semibold)).foregroundStyle(theme.ink)
            .accessibilityAddTraits(.isHeader)
            .padding(.horizontal, Phone.gutter).padding(.top, gap ? 24 : 0).padding(.bottom, 8)
    }

    private func links(_ items: [Item], @ViewBuilder card: @escaping (Item) -> some View) -> some View {
        ForEach(Array(items.enumerated()), id: \.offset) { i, item in
            NavigationLink(value: item) { card(item) }
                .buttonStyle(PressScale())
                .lflyReveal(i + 1, revealed: resultsRevealed)
        }
    }

    private func rail(_ items: [Item], spacing: CGFloat, @ViewBuilder card: @escaping (Item) -> some View) -> some View {
        ScrollView(.horizontal) {
            HStack(alignment: .top, spacing: spacing) { links(items, card: card) }
                .padding(.horizontal, Phone.gutter)
        }
        .scrollIndicators(.hidden)
    }

    private var badge: some View {
        Text("YouTube").font(.system(size: 9, weight: .bold)).foregroundStyle(theme.accent)
            .padding(.horizontal, 6).padding(.vertical, 2)
            .background(theme.accent.opacity(0.18), in: .rect(cornerRadius: 6))
    }

    private func artistCard(_ a: Item) -> some View {
        VStack(spacing: 4) {
            Artwork(url: a.coverUrl, radius: 42).frame(width: 84, height: 84).padding(.bottom, 4)
            badge
            Text(a.title).font(.system(size: 12, weight: .semibold)).foregroundStyle(theme.ink)
            if let sub = a.subtitle, !sub.isEmpty { Text(sub).font(.system(size: 11)).foregroundStyle(theme.tertiaryInk) }
        }
        .lineLimit(1)
        .padding(8)
        .frame(maxWidth: .infinity)
        .phoneGlass(radius: 12)
    }

    private func coverCard(_ item: Item, titleLines: Int = 1) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Color.clear.aspectRatio(1, contentMode: .fit)
                .overlay { Artwork(url: item.coverUrl, radius: 0) }
                .clipShape(.rect(cornerRadius: 12))
                .overlay(alignment: .topLeading) { badge.padding(6) }
                .padding(.bottom, 7)
            Text(item.title).font(.system(size: 13, weight: .semibold)).foregroundStyle(theme.ink).lineLimit(titleLines)
            if let sub = item.subtitle, !sub.isEmpty {
                Text(sub).font(.system(size: 11)).foregroundStyle(theme.tertiaryInk).lineLimit(1)
            }
        }
        .multilineTextAlignment(.leading)
        .padding(8)
        .frame(maxWidth: .infinity, alignment: .leading)
        .phoneGlass(radius: 12)
    }

    private func playlistRow(_ item: Item) -> some View {
        HStack(spacing: 12) {
            Artwork(url: item.coverUrl, radius: 12).frame(width: 60, height: 60)
            VStack(alignment: .leading, spacing: 2) {
                Text(item.title).font(.system(size: 13, weight: .semibold)).foregroundStyle(theme.ink).lineLimit(2)
                if let sub = item.subtitle, !sub.isEmpty { Text(sub).font(.system(size: 11)).foregroundStyle(theme.tertiaryInk).lineLimit(1) }
            }
            .multilineTextAlignment(.leading)
            Spacer(minLength: 0)
            badge
            Image(systemName: "chevron.right").font(.system(size: 14, weight: .semibold)).foregroundStyle(theme.tertiaryInk)
        }
        .padding(12)
        .phoneGlass(radius: 12)
    }

    @ViewBuilder
    private func topResultItem(_ top: Item, queue: [Song]) -> some View {
        if top.kind == .song, let song = top.song {
            topResultSong(song, queue: queue.isEmpty ? [song] : queue)
        } else {
            NavigationLink(value: top) {
                HStack(spacing: 12) {
                    Artwork(url: top.coverUrl, radius: top.kind == .artist ? 38 : 12).frame(width: 76, height: 76)
                    let kind: String = switch top.kind {
                    case .artist: L10n.t("Artista")
                    case .album: L10n.t("Album")
                    case .playlist: L10n.t("Playlist")
                    case .song: L10n.t("Brano")
                    }
                    topText(top.title, top.kind == .artist ? kind : [kind, top.subtitle].compactMap { $0 }.joined(separator: " • "))
                    Spacer(minLength: 0)
                    Image(systemName: "chevron.right").font(.system(size: 15, weight: .semibold)).foregroundStyle(theme.tertiaryInk)
                }
                .padding(12)
                .phoneGlass(radius: 20, interactive: true)
                .multilineTextAlignment(.leading)
            }
            .buttonStyle(PressScale(scale: 0.97))
            .padding(.horizontal, Phone.gutter)
        }
    }

    private func topResultSong(_ song: Song, queue: [Song]) -> some View {
        let start = queue.firstIndex { $0.id == song.id } ?? 0
        return Button { player.play(queue, from: start) } label: {
            HStack(spacing: 12) {
                Artwork(url: song.coverUrl, radius: 12).frame(width: 76, height: 76)
                topText(song.title, L10n.tf("Brano • %@", song.artist))
                Spacer(minLength: 0)
                Image(systemName: "play.fill").font(.system(size: 18)).foregroundStyle(theme.onAccent)
                    .frame(width: 46, height: 46).background(theme.accent, in: .circle)
            }
            .padding(12)
            .phoneGlass(radius: 20, interactive: true)
            .multilineTextAlignment(.leading)
        }
        .buttonStyle(PressScale(scale: 0.97))
        .padding(.horizontal, Phone.gutter)
        .songMenu(song)
    }

    private func topText(_ title: String, _ detail: String) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(L10n.t("RISULTATO PRINCIPALE")).font(.system(size: 10, weight: .bold)).foregroundStyle(theme.accent)
                .padding(.horizontal, 8).padding(.vertical, 3)
                .background(theme.accent.opacity(0.15), in: .rect(cornerRadius: 8))
                .padding(.bottom, 3)
            Text(title).font(.system(size: 18, weight: .bold)).foregroundStyle(theme.ink)
            Text(detail).font(.system(size: 12)).foregroundStyle(theme.secondaryInk)
        }
        .lineLimit(1)
    }

    private func songRows(_ list: [Song], queue: [Song]) -> some View {
        ForEach(Array(list.enumerated()), id: \.offset) { idx, song in
            TrackResultRow(song: song) { player.play(queue, from: queue.firstIndex { $0.id == song.id } ?? 0) }
                .lflyReveal(idx + 1, revealed: resultsRevealed)
        }
    }

    private func fetchSuggestions() async {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty, q != searched else {
            suggestions = []
            return
        }
        try? await Task.sleep(for: .milliseconds(220))
        guard !Task.isCancelled else { return }
        suggestions = (try? await model.core.searchSuggestions(query: q)) ?? []
    }

    private func search() async {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return }
        focused = false
        searching = true
        result = nil
        suggestions = []
        if UserDefaults.standard.string(forKey: "query") != q { library.addSearchHistory(q) }
        defer { searching = false }
        do {
            // `-query UC…` fills the page from an artist's own, for when YouTube turns searches away.
            result = q.hasPrefix("UC") && UserDefaults.standard.string(forKey: "query") == q
                ? try await sampleResult(q) : try await model.core.search(query: q)
        } catch {
            print("[SEARCH] \(error)")
            // A failed search says so, as on the phone, instead of going back to the empty page.
            result = SearchResult(top: nil, songs: [], albums: [], artists: [], playlists: [])
        }
        searched = q
    }

    private func sampleResult(_ id: String) async throws -> SearchResult {
        let a = try await model.core.artist(browseId: id)
        let me = Item(kind: .artist, id: id, title: a.name, subtitle: a.subtitle, coverUrl: a.coverUrl, song: nil)
        return SearchResult(top: me, songs: a.songs, albums: a.albums, artists: [me], playlists: a.playlists)
    }
}
