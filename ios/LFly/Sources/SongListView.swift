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
                        } else {
                            ProgressView().tint(theme.accent)
                        }
                    }
            }
        }
        .navigationDestination(item: $artistDest) {
            ArtistView(item: $0).navigationDestination(for: Item.self) { ItemDestination(item: $0) }
        }
        .sheet(isPresented: $sendToChatOpen) {
            if let list {
                SendToChatSheet(track: list.songs.first, playlist: LocalPlaylist(id: item.id, name: list.title, songs: list.songs))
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
        List {
            VStack(spacing: 12) {
                Artwork(url: list.coverUrl ?? item.coverUrl, radius: 12)
                    .frame(width: 240, height: 240)
                    .shadow(radius: 12, y: 6)
                Text(list.title)
                    .font(.system(size: 24, weight: .bold))
                    .foregroundStyle(theme.ink)
                    .multilineTextAlignment(.center)
                if let sub = list.subtitle {
                    Button { Task { await openArtist(sub) } } label: {
                        Text(sub).foregroundStyle(theme.accent)
                    }
                    .buttonStyle(.plain)
                }
                PlayShuffleButtons { player.play(list.songs) } shuffle: { player.play(list.songs.shuffled()) }
                    .disabled(list.songs.isEmpty)
            }
            .frame(maxWidth: .infinity)
            .listRowSeparator(.hidden)
            .listRowBackground(Color.clear)

            songRows(list.songs)
        }
        .listStyle(.plain)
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
                        .buttonStyle(.plain)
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

    private func songRows(_ songs: [Song]) -> some View {
        ForEach(Array(songs.enumerated()), id: \.offset) { i, song in
            Button { player.play(songs, from: i) } label: { SongRow(song: song) }
                .buttonStyle(.plain)
                .listRowBackground(Color.clear)
                .listRowSeparator(.hidden)
        }
    }

    @ToolbarContentBuilder
    private func collectionToolbar(_ list: SongList) -> some ToolbarContent {
        let dl = library.collectionDownloadProgress(for: list.songs)
        ToolbarItemGroup(placement: .topBarTrailing) {
            Button {
                if dl.done == dl.total && dl.total > 0 {
                    list.songs.forEach { library.removeDownload($0) }
                } else {
                    library.downloadCollection(list.songs, using: model.core)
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
            .disabled(list.songs.isEmpty)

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
        }
    }

    private func openArtist(_ name: String?) async {
        guard let name, !name.isEmpty else { return }
        if let r = try? await model.core.search(query: name), let a = r.artists.first {
            artistDest = a
        }
    }
}
