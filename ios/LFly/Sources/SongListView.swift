import SwiftUI

/// An album or a playlist: dispatches across InterfaceChoices.PageStyle (Classic, FullCover, Luce sonora),
/// supports collection download progress ring, queue add, send to Chat, and saving YTM playlists locally.
struct SongListView: View {
    @Environment(AppModel.self) private var model
    @Environment(Player.self) private var player
    @Environment(Library.self) private var library
    @Environment(InterfaceChoices.self) private var interfaceChoices
    @Environment(PhoneTheme.self) private var theme

    let item: Item
    @State private var list: SongList?
    @State private var failed: String?
    @State private var artistDest: Item?
    @State private var sendToChatOpen = false
    @State private var savedNotice = false
    /// The title moves to the bar once the header has scrolled away.
    @State private var collapsed = false

    var body: some View {
        Group {
            if let list {
                switch interfaceChoices.pageStyle {
                case .luceSonora:
                    LuceSonoraCollectionView(
                        item: item,
                        list: list,
                        isAlbum: item.kind == .album,
                        isSaved: isSavedLocally(list),
                        onToggleSave: item.kind == .playlist ? { toggleSavePlaylist(list) } : nil,
                        onArtistTap: list.subtitle != nil ? { Task { await openArtist(list.subtitle) } } : nil,
                        onSendToChat: { sendToChatOpen = true }
                    )
                case .fullCover:
                    fullCoverBody(list)
                case .classic:
                    classicBody(list)
                }
            } else {
                Color.clear
                    .phonePage()
                    .overlay {
                        if let failed {
                            ContentUnavailableView(L10n.t("Non si apre"), systemImage: "exclamationmark.triangle", description: Text(failed))
                                .transition(theme.transition(.lflyAppear))
                        } else {
                            ProgressView().tint(theme.accent)
                                .transition(.opacity)
                        }
                    }
                    .animation(theme.fade(Motion.smooth), value: failed)
            }
        }
        // Loading → page: a short crossfade instead of a swap.
        .animation(theme.fade(Motion.smooth), value: list == nil)
        .navigationDestination(item: $artistDest) {
            ArtistView(item: $0).navigationDestination(for: Item.self) { ItemDestination(item: $0) }
        }
        .sheet(isPresented: $sendToChatOpen) {
            if let list {
                SendToChatSheet(track: list.songs.first, playlist: LocalPlaylist(id: item.id, name: list.title, songs: list.songs), cover: list.coverUrl)
            }
        }
        .task {
            do {
                list = item.kind == .album ? try await model.core.album(browseId: item.id) : try await model.core.playlist(id: item.id)
            } catch {
                failed = error.localizedDescription
            }
        }
    }

    private func classicBody(_ list: SongList) -> some View {
        let current = list.songs.contains { $0.id == player.current?.id }
        // As on the phone: an album's songs carry their number, and the artist only where it is not the album's.
        return ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(spacing: 0) {
                    CollectionHero(title: list.title, subtitle: list.subtitle, openSubtitle: { Task { await openArtist(list.subtitle) } },
                                   songs: list.songs, downloads: true) {
                        player.play(list.songs)
                    } shuffle: {
                        player.play(list.songs.shuffled())
                    } artwork: {
                        Artwork(url: list.coverUrl ?? item.coverUrl, radius: 0)
                    }
                    if list.songs.isEmpty {
                        CollectionEmptyState(icon: "music.note", title: L10n.t("Nessun brano disponibile"),
                                             message: L10n.t("Non ci sono brani disponibili per questa raccolta."))
                    } else {
                        CollectionSectionHeader(title: L10n.t("Brani"), detail: collectionFacts(list.songs))
                        if current, let song = player.current {
                            NowPlayingThread(title: song.title, playing: player.isPlaying) {
                                guard let at = list.songs.firstIndex(where: { $0.id == song.id }) else { return }
                                withAnimation(theme.fade(Motion.smooth)) { proxy.scrollTo(at, anchor: .center) }
                            }
                        }
                        ForEach(Array(list.songs.enumerated()), id: \.offset) { i, song in
                            CollectionTrackRow(song: song, number: i + 1, showArtist: item.kind != .album || song.artist != list.subtitle) {
                                player.play(list.songs, from: i)
                            }
                            .id(i)
                        }
                    }
                }
                .padding(.bottom, 24)
            }
        }
        .scrollIndicators(.hidden)
        .onScrollGeometryChange(for: Bool.self) { $0.contentOffset.y + $0.contentInsets.top > 240 } action: { _, c in collapsed = c }
        .navigationTitle(collapsed ? list.title : "")
        .phonePage()
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { collectionToolbar(list) }
    }

    private func fullCoverBody(_ list: SongList) -> some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 18) {
                GeometryReader { geo in
                    ZStack(alignment: .bottomLeading) {
                        Artwork(url: list.coverUrl ?? item.coverUrl, radius: 0)
                            .frame(width: geo.size.width, height: 340)
                            .overlay(
                                LinearGradient(
                                    colors: [.clear, .black.opacity(0.35), .black.opacity(0.82)],
                                    startPoint: .top,
                                    endPoint: .bottom
                                )
                            )
                            .stretchyHeader(enabled: !theme.motionReduced)
                        VStack(alignment: .leading, spacing: 4) {
                            Text(list.title)
                                .font(.system(size: 28, weight: .bold))
                                .foregroundStyle(.white)
                                .lineLimit(2)
                            if let sub = list.subtitle {
                                Button { Task { await openArtist(sub) } } label: {
                                    Text(sub).font(.subheadline.weight(.semibold)).foregroundStyle(theme.accent)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(Phone.gutter)
                    }
                }
                .frame(height: 340)

                PlayShuffleButtons { player.play(list.songs) } shuffle: { player.play(list.songs.shuffled()) }
                    .disabled(list.songs.isEmpty)
                    .padding(.horizontal, Phone.gutter)

                LazyVStack(spacing: 4) {
                    ForEach(Array(list.songs.enumerated()), id: \.offset) { i, song in
                        Button { player.play(list.songs, from: i) } label: {
                            SongRow(song: song)
                                .padding(.horizontal, Phone.gutter)
                                .padding(.vertical, 6)
                        }
                        .buttonStyle(PressScale(scale: Motion.rowPressScale, highlight: theme.pressHighlight))
                    }
                }
            }
            .padding(.bottom, 28)
        }
        .ignoresSafeArea(edges: .top)
        .scrollIndicators(.hidden)
        .phonePage()
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { collectionToolbar(list) }
    }

    @ToolbarContentBuilder
    private func collectionToolbar(_ list: SongList) -> some ToolbarContent {
        ToolbarItemGroup(placement: .topBarTrailing) {
            // The full cover has no download button of its own.
            if interfaceChoices.pageStyle == .fullCover { CollectionDownloadButton(songs: list.songs) }
            Menu {
                if item.kind == .playlist {
                    Button {
                        toggleSavePlaylist(list)
                    } label: {
                        Label(isSavedLocally(list) ? L10n.t("Salvata nella libreria") : L10n.t("Salva nella libreria"),
                              systemImage: isSavedLocally(list) ? "checkmark.circle" : "plus.circle")
                    }
                }
                Button {
                    list.songs.forEach { player.addToQueue($0) }
                    ToastCenter.shared.show(L10n.t("Aggiunto alla coda"), icon: "text.line.last.and.arrowtriangle.forward")
                } label: {
                    Label(L10n.t("Aggiungi alla coda"), systemImage: "text.line.last.and.arrowtriangle.forward")
                }
                Button { sendToChatOpen = true } label: {
                    Label(L10n.t("Invia in Chat"), systemImage: "paperplane")
                }
            } label: {
                Image(systemName: "ellipsis.circle")
            }
        }
    }

    private func isSavedLocally(_ list: SongList) -> Bool {
        library.playlists.contains { $0.name == list.title }
    }

    private func toggleSavePlaylist(_ list: SongList) {
        if let existing = library.playlists.first(where: { $0.name == list.title }) {
            library.delete(existing)
        } else {
            library.createPlaylist(list.title, songs: list.songs)
            savedNotice = true
            ToastCenter.shared.show(L10n.t("Salvata nella libreria"), icon: "checkmark.circle")
        }
    }

    private func openArtist(_ name: String?) async {
        guard let name, !name.isEmpty else { return }
        if let r = try? await model.core.search(query: name), let a = r.artists.first {
            artistDest = a
        }
    }
}
