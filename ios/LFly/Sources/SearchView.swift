import SwiftUI

/// Search with live autocomplete suggestions, removable recent searches, popular searches,
/// 6 filter pills, fixed `SearchResult.top` "Risultato principale", and SongMenu on long press.
struct SearchView: View {
    @Environment(AppModel.self) private var model
    @Environment(Player.self) private var player
    @Environment(Library.self) private var library
    @Environment(PhoneTheme.self) private var theme

    @State private var query = ""
    @State private var result: SearchResult?
    @State private var searched = ""
    @State private var searching = false
    @State private var suggestions: [String] = []
    @State private var filter: Filter = .all
    @FocusState private var focused: Bool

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
                    .font(.system(size: 34, weight: .bold))
                    .tracking(-0.7)
                    .foregroundStyle(theme.ink)
                    .padding(.horizontal, Phone.gutter)
                    .padding(.top, 12)
                field
                chips
                content.padding(.top, 6)
            }
            .padding(.bottom, 16)
        }
        .scrollDismissesKeyboard(.immediately)
        .scrollIndicators(.hidden)
        .toolbar(.hidden, for: .navigationBar)
        .navigationDestination(for: Item.self) { ItemDestination(item: $0) }
        .task(id: query) { await fetchSuggestions() }
    }

    private var field: some View {
        HStack(spacing: 10) {
            Image(systemName: "magnifyingglass").foregroundStyle(theme.secondaryInk)
            TextField("", text: $query, prompt: Text(L10n.t("Brani, artisti, podcast, album...")).foregroundStyle(theme.tertiaryInk))
                .focused($focused)
                .submitLabel(.search)
                .autocorrectionDisabled()
                .foregroundStyle(theme.ink)
                .onSubmit { Task { await search() } }
            if !query.isEmpty {
                Button {
                    query = ""
                    result = nil
                    suggestions = []
                    focused = true
                } label: {
                    Image(systemName: "xmark.circle.fill").foregroundStyle(theme.secondaryInk)
                }
                .accessibilityLabel(L10n.t("Cancella ricerca"))
            }
        }
        .padding(.horizontal, 16)
        .frame(height: 52)
        .phoneGlassCapsule(interactive: false)
        .overlay(Capsule().strokeBorder(focused ? theme.accent.opacity(0.6) : .clear, lineWidth: 1))
        .padding(.horizontal, Phone.gutter)
    }

    private var chips: some View {
        ScrollView(.horizontal) {
            HStack(spacing: 8) {
                ForEach(Filter.allCases, id: \.self) { f in
                    let on = f == filter
                    Button { filter = f } label: {
                        Text(L10n.t(f.rawValue))
                            .font(.system(size: 15, weight: on ? .semibold : .medium))
                            .foregroundStyle(on ? theme.accent : theme.ink)
                            .padding(.horizontal, 18)
                            .frame(height: 40)
                            .background(on ? theme.accent.opacity(0.17) : theme.glassTint, in: .capsule)
                            .overlay(Capsule().strokeBorder(on ? theme.accent.opacity(0.4) : theme.glassBorder, lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(on ? .isSelected : [])
                }
            }
            .padding(.horizontal, Phone.gutter)
        }
        .scrollIndicators(.hidden)
        .animation(theme.reduceMotion ? nil : .easeOut(duration: 0.18), value: filter)
    }

    @ViewBuilder private var content: some View {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        if searching && result == nil {
            ProgressView().tint(theme.accent).frame(maxWidth: .infinity).padding(.top, 60)
        } else if let r = result, trimmed == searched || !focused {
            results(r)
        } else if !trimmed.isEmpty && !suggestions.isEmpty {
            suggestionsView(trimmed)
        } else {
            idleView
        }
    }

    private func suggestionsView(_ currentQuery: String) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Button {
                Task { await search() }
            } label: {
                HStack(spacing: 12) {
                    Image(systemName: "magnifyingglass").foregroundStyle(theme.accent).frame(width: 24)
                    Text(L10n.tf("Cerca \"%@\"", currentQuery))
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(theme.ink)
                    Spacer()
                }
                .padding(.horizontal, Phone.gutter)
                .padding(.vertical, 12)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)

            ForEach(suggestions, id: \.self) { sug in
                Divider().overlay(theme.glassBorder).padding(.leading, Phone.gutter + 36)
                Button {
                    query = sug
                    Task { await search() }
                } label: {
                    HStack(spacing: 12) {
                        Image(systemName: "arrow.up.left").font(.system(size: 13)).foregroundStyle(theme.secondaryInk).frame(width: 24)
                        Text(sug)
                            .font(.system(size: 15))
                            .foregroundStyle(theme.ink)
                            .lineLimit(1)
                        Spacer()
                    }
                    .padding(.horizontal, Phone.gutter)
                    .padding(.vertical, 12)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
            }
        }
    }

    @ViewBuilder
    private var idleView: some View {
        VStack(alignment: .leading, spacing: 24) {
            if !library.searchHistory.isEmpty {
                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        Text(L10n.t("Ricerche recenti"))
                            .font(.system(size: 20, weight: .bold))
                            .foregroundStyle(theme.ink)
                        Spacer()
                        Button(L10n.t("Cancella")) {
                            library.clearSearchHistory()
                        }
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(theme.accent)
                    }
                    .padding(.horizontal, Phone.gutter)

                    VStack(spacing: 0) {
                        ForEach(library.searchHistory, id: \.self) { entry in
                            HStack(spacing: 12) {
                                Button {
                                    query = entry
                                    Task { await search() }
                                } label: {
                                    HStack(spacing: 12) {
                                        Image(systemName: "clock.arrow.circlepath").foregroundStyle(theme.secondaryInk)
                                        Text(entry).font(.system(size: 15)).foregroundStyle(theme.ink).lineLimit(1)
                                        Spacer()
                                    }
                                    .contentShape(.rect)
                                }
                                .buttonStyle(.plain)

                                Button {
                                    library.removeSearchHistory(entry)
                                } label: {
                                    Image(systemName: "xmark")
                                        .font(.system(size: 12, weight: .semibold))
                                        .foregroundStyle(theme.tertiaryInk)
                                        .frame(width: 30, height: 30)
                                }
                                .buttonStyle(.plain)
                            }
                            .padding(.horizontal, Phone.gutter)
                            .padding(.vertical, 8)
                        }
                    }
                }
            }

            prompt
        }
    }

    private var prompt: some View {
        VStack(spacing: 8) {
            Image(systemName: "magnifyingglass").font(.system(size: 34, weight: .semibold)).foregroundStyle(theme.accent)
            Text(L10n.t("Trova la tua musica preferita")).font(.system(size: 20, weight: .bold)).foregroundStyle(theme.ink)
            Text(L10n.t("Cerca brani, artisti e album con streaming lossless e testi sincronizzati."))
                .font(.system(size: 14)).foregroundStyle(theme.secondaryInk).multilineTextAlignment(.center)
            Text(L10n.t("Ricerche popolari")).font(.system(size: 14, weight: .medium)).foregroundStyle(theme.secondaryInk).padding(.top, 10)
            HStack(spacing: 6) {
                ForEach(["The Weeknd", "Daft Punk", "Billie Eilish"], id: \.self) { s in
                    Button { query = s; Task { await search() } } label: {
                        Text(s)
                            .font(.system(size: 13, weight: .medium))
                            .foregroundStyle(theme.ink)
                            .lineLimit(1)
                            .fixedSize(horizontal: true, vertical: false)
                            .padding(.horizontal, 11)
                            .frame(height: 36)
                            .phoneGlassCapsule(interactive: true)
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .padding(16)
        .frame(maxWidth: .infinity)
        .phoneGlass(radius: 24)
        .padding(.horizontal, Phone.gutter + 8)
        .padding(.top, library.searchHistory.isEmpty ? 60 : 12)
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
            VStack(spacing: 6) {
                Text(L10n.t("Nessun risultato")).font(.headline).foregroundStyle(theme.ink)
                Text(L10n.tf("Nessun risultato trovato per \"%@\"", searched)).font(.subheadline).foregroundStyle(theme.secondaryInk)
            }
            .frame(maxWidth: .infinity).padding(.top, 60)
        } else {
            LazyVStack(alignment: .leading, spacing: 4) {
                switch filter {
                case .all:
                    if let top = r.top {
                        topResultItem(top, queue: r.songs)
                    } else if let firstSong = r.songs.first {
                        topResultSong(firstSong, queue: r.songs)
                    }
                    if !r.songs.isEmpty { header(L10n.t("Brani")); songRows(Array(r.songs.prefix(6)), queue: r.songs) }
                    if !r.artists.isEmpty { header(L10n.t("Artisti")); itemRows(Array(r.artists.prefix(4)), round: true) }
                    if !r.albums.isEmpty { header(L10n.t("Album")); itemRows(Array(r.albums.prefix(6))) }
                    if !r.playlists.isEmpty { header(L10n.t("Playlist")); itemRows(Array(r.playlists.prefix(6))) }
                case .songs: songRows(songs, queue: songs)
                case .videos: songRows(videos, queue: videos)
                case .artists: itemRows(r.artists, round: true)
                case .albums: itemRows(r.albums)
                case .playlists: itemRows(r.playlists)
                }
            }
        }
    }

    private func header(_ title: String) -> some View {
        Text(title).font(.system(size: 22, weight: .bold)).foregroundStyle(theme.ink)
            .padding(.horizontal, Phone.gutter).padding(.top, 18).padding(.bottom, 4)
    }

    @ViewBuilder
    private func topResultItem(_ top: Item, queue: [Song]) -> some View {
        if top.kind == .song, let song = top.song {
            topResultSong(song, queue: queue.isEmpty ? [song] : queue)
        } else {
            NavigationLink(value: top) {
                HStack(spacing: 14) {
                    Artwork(url: top.coverUrl, radius: top.kind == .artist ? 48 : 16).frame(width: 96, height: 96)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(L10n.t("RISULTATO PRINCIPALE")).font(.system(size: 11, weight: .black)).tracking(0.7).foregroundStyle(theme.accent)
                        Text(top.title).font(.system(size: 20, weight: .bold)).foregroundStyle(theme.ink).lineLimit(2)
                        let kindLabel: String = switch top.kind {
                        case .artist: L10n.t("Artisti")
                        case .album: L10n.t("Album")
                        case .playlist: L10n.t("Playlist")
                        case .song: L10n.t("Brani")
                        }
                        Text([kindLabel, top.subtitle].compactMap { $0 }.joined(separator: " • "))
                            .font(.system(size: 14)).foregroundStyle(theme.secondaryInk).lineLimit(1)
                    }
                    Spacer(minLength: 0)
                    Image(systemName: "chevron.right").font(.system(size: 16, weight: .semibold)).foregroundStyle(theme.secondaryInk)
                }
                .padding(12)
                .phoneGlass(radius: 24, interactive: true)
                .multilineTextAlignment(.leading)
            }
            .buttonStyle(PressScale(scale: 0.97))
            .padding(.horizontal, Phone.gutter)
        }
    }

    private func topResultSong(_ song: Song, queue: [Song]) -> some View {
        let start = queue.firstIndex { $0.id == song.id } ?? 0
        return Button { player.play(queue, from: start) } label: {
            HStack(spacing: 14) {
                Artwork(url: song.coverUrl, radius: 16).frame(width: 96, height: 96)
                VStack(alignment: .leading, spacing: 4) {
                    Text(L10n.t("RISULTATO PRINCIPALE")).font(.system(size: 11, weight: .black)).tracking(0.7).foregroundStyle(theme.accent)
                    Text(song.title).font(.system(size: 20, weight: .bold)).foregroundStyle(theme.ink).lineLimit(2)
                    Text(L10n.tf("Brano • %@", song.artist)).font(.system(size: 14)).foregroundStyle(theme.secondaryInk).lineLimit(1)
                }
                Spacer(minLength: 0)
                Image(systemName: "play.fill").font(.system(size: 18)).foregroundStyle(theme.onAccent)
                    .frame(width: 46, height: 46).background(theme.accent, in: .circle)
            }
            .padding(12)
            .phoneGlass(radius: 24, interactive: true)
            .multilineTextAlignment(.leading)
        }
        .buttonStyle(PressScale(scale: 0.97))
        .padding(.horizontal, Phone.gutter)
        .songMenu(song)
    }

    private func songRows(_ list: [Song], queue: [Song]) -> some View {
        ForEach(Array(list.enumerated()), id: \.offset) { _, song in
            Button { player.play(queue, from: queue.firstIndex { $0.id == song.id } ?? 0) } label: {
                SongRow(song: song).padding(.horizontal, Phone.gutter).padding(.vertical, 4)
            }
            .buttonStyle(.plain)
        }
    }

    private func itemRows(_ items: [Item], round: Bool = false) -> some View {
        ForEach(Array(items.enumerated()), id: \.offset) { _, item in
            NavigationLink(value: item) {
                HStack(spacing: 12) {
                    Artwork(url: item.coverUrl, radius: round ? 28 : 8).frame(width: 56, height: 56)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(item.title).font(.system(size: 15, weight: .semibold)).foregroundStyle(theme.ink).lineLimit(1)
                        if let s = item.subtitle {
                            Text(s).font(.system(size: 13)).foregroundStyle(theme.secondaryInk).lineLimit(1)
                        }
                    }
                    Spacer(minLength: 0)
                    Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).foregroundStyle(theme.tertiaryInk)
                }
                .padding(.horizontal, Phone.gutter).padding(.vertical, 4)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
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
        library.addSearchHistory(q)
        defer { searching = false }
        result = try? await model.core.search(query: q)
        searched = q
    }
}
