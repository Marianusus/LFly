import SwiftUI

// Playlists in the chat, as the phone's ui/chat/ChatPlaylists.kt.

private let sheetBackground = Color(red: 0x1C / 255, green: 0x1C / 255, blue: 0x1E / 255)
private let sheetSecondary = Color(white: 0xB3 / 255)

private extension View {
    /// The phone's chat sheets: always dark, whatever the theme.
    func chatSheet() -> some View {
        foregroundStyle(.white)
            .presentationBackground(sheetBackground)
            .presentationDragIndicator(.visible)
            .environment(\.colorScheme, .dark)
    }
}

/// The playlist's cover; without one, the first four songs' covers in a square, as on Spotify.
struct PlaylistArt: View {
    let cover: String?
    let tracks: [Song]
    let size: CGFloat
    let corner: CGFloat

    var body: some View {
        var seen = Set<String>()
        let covers = tracks.compactMap(\.coverUrl).filter { $0.hasPrefix("http") && seen.insert($0).inserted }
        LinearGradient(colors: [.chatPurple.opacity(0.6), .chatPink.opacity(0.6)], startPoint: .topLeading, endPoint: .bottomTrailing)
            .overlay {
                if let one = cover ?? (covers.count < 4 ? covers.first : nil) {
                    Artwork(url: one, radius: 0)
                } else if covers.count >= 4 {
                    VStack(spacing: 0) {
                        HStack(spacing: 0) { Artwork(url: covers[0], radius: 0); Artwork(url: covers[1], radius: 0) }
                        HStack(spacing: 0) { Artwork(url: covers[2], radius: 0); Artwork(url: covers[3], radius: 0) }
                    }
                } else {
                    Image(systemName: "music.note.list").font(.system(size: size * 0.36)).foregroundStyle(.white)
                }
            }
            .frame(width: size, height: size)
            .clipShape(.rect(cornerRadius: corner))
            .accessibilityHidden(true)
    }
}

/// A playlist in the conversation: its cover, name and size. A tap opens it, the button plays it.
struct PlaylistBubble: View {
    @Environment(PhoneTheme.self) private var theme
    let playlist: SharedPlaylist
    let mine: Bool
    let onOpen: () -> Void
    let onPlay: () -> Void
    let onDoubleTap: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            PlaylistArt(cover: playlist.cover, tracks: playlist.tracks, size: 230, corner: 0)
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 1) {
                    Text(playlist.name).font(.system(size: 16, weight: .semibold)).foregroundStyle(theme.ink)
                    Text("\(L10n.t("Playlist")) · \(songCount(playlist.tracks.count))").font(.system(size: 12)).foregroundStyle(theme.secondaryInk)
                }
                .lineLimit(1)
                Spacer(minLength: 0)
                Button(action: onPlay) {
                    Image(systemName: "play.fill").font(.system(size: 17)).foregroundStyle(.white)
                        .frame(width: 40, height: 40)
                        .background(Color.chatMine, in: .circle)
                }
                .buttonStyle(PressScale(scale: Motion.glyphPressScale))
                .disabled(playlist.tracks.isEmpty)
                .accessibilityLabel(L10n.t("Riproduci"))
            }
            .padding(.leading, 12).padding(.trailing, 8).padding(.vertical, 10)
        }
        .frame(width: 230)
        .background(theme.ink.opacity(mine ? 0.14 : 0.1))
        .clipShape(.rect(cornerRadius: 20))
        .contentShape(.rect)
        .onTapGesture(count: 2, perform: onDoubleTap)
        .onTapGesture(perform: onOpen)
        .accessibilityElement(children: .contain)
        .accessibilityAction(named: L10n.t("Apri"), onOpen)
    }
}

/// A playlist received (or sent): its songs, play from any of them, and save it in the library.
struct SharedPlaylistSheet: View {
    @Environment(Player.self) private var player
    @Environment(Library.self) private var library
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss

    let playlist: SharedPlaylist
    var from: String?
    /// Said under the name in place of who sent it.
    var subtitle: String?
    /// Sends it in the conversation; nil: no such button.
    var onSend: (() -> Void)?
    @State private var saved = false

    private var facts: String {
        let count = songCount(playlist.tracks.count)
        if let subtitle { return "\(subtitle) · \(count)" }
        return from.map { "\(L10n.tf("Da %@", $0)) · \(count)" } ?? count
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 14) {
                PlaylistArt(cover: playlist.cover, tracks: playlist.tracks, size: 84, corner: 10)
                VStack(alignment: .leading, spacing: 2) {
                    Text(playlist.name).font(.system(size: 20, weight: .bold)).lineLimit(2)
                        .accessibilityAddTraits(.isHeader)
                    Text(facts).font(.system(size: 13)).foregroundStyle(sheetSecondary)
                }
                Spacer(minLength: 0)
            }
            .padding(.top, 28)
            HStack(spacing: 10) {
                Button { play(0) } label: { label(L10n.t("Riproduci"), "play.fill", filled: true) }
                Button {
                    library.createPlaylist(playlist.name, songs: playlist.tracks, coverUrl: playlist.cover)
                    withAnimation(theme.fade(Motion.snappy)) { saved = true }
                    ToastCenter.shared.show(L10n.t("Salvata nella libreria"), icon: "checkmark")
                } label: {
                    label(L10n.t(saved ? "Salvata nella libreria" : "Salva"), saved ? "checkmark" : "plus.rectangle.on.rectangle", filled: false)
                }
                .disabled(saved)
            }
            .disabled(playlist.tracks.isEmpty)
            .padding(.top, 16)
            if let onSend {
                Button {
                    onSend()
                    dismiss()
                } label: { label(L10n.t("Invia in chat"), "paperplane.fill", filled: false) }
                    .disabled(playlist.tracks.isEmpty)
                    .padding(.top, 10)
            }
            ScrollView {
                LazyVStack(spacing: 0) {
                    ForEach(Array(playlist.tracks.enumerated()), id: \.offset) { i, song in
                        Button { play(i) } label: {
                            HStack(spacing: 12) {
                                Artwork(url: song.coverUrl, radius: 6).frame(width: 46, height: 46)
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(song.title).font(.system(size: 15))
                                    Text(song.artist).font(.system(size: 13)).foregroundStyle(sheetSecondary)
                                }
                                .lineLimit(1)
                                Spacer(minLength: 0)
                            }
                            .padding(.vertical, 7)
                            .contentShape(.rect)
                        }
                    }
                }
            }
            .scrollIndicators(.hidden)
            .padding(.top, 10)
        }
        .buttonStyle(PressScale(scale: Motion.rowPressScale))
        .padding(.horizontal, 20)
        .sensoryFeedback(.success, trigger: saved)
        // The root's toasts are behind this sheet.
        .overlay { ToastHost() }
        .chatSheet()
        .presentationDetents([.fraction(0.8), .large])
    }

    private func play(_ i: Int) {
        player.play(playlist.tracks, from: i)
        dismiss()
    }

    private func label(_ text: String, _ icon: String, filled: Bool) -> some View {
        HStack(spacing: 6) {
            Image(systemName: icon).font(.system(size: 15, weight: .semibold)).lflySymbolReplace()
            Text(text).font(.system(size: 15, weight: .semibold)).lineLimit(1)
        }
        .padding(.horizontal, 14)
        .frame(maxWidth: .infinity)
        .frame(height: 46)
        .background {
            if filled {
                Capsule().fill(LinearGradient(colors: [.chatPurple, .chatPink], startPoint: .leading, endPoint: .trailing))
            } else {
                Capsule().strokeBorder(.white.opacity(0.35), lineWidth: 1)
            }
        }
        .contentShape(.capsule)
    }
}

/// This listener's playlists, to send one in the conversation.
struct PlaylistPickerSheet: View {
    @Environment(Library.self) private var library
    @Environment(\.dismiss) private var dismiss
    let onPick: (LocalPlaylist) -> Void

    var body: some View {
        let shown = library.playlists.filter { !$0.songs.isEmpty }
        VStack(alignment: .leading, spacing: 0) {
            Text(L10n.t("Invia una playlist")).font(.system(size: 20, weight: .bold))
                .accessibilityAddTraits(.isHeader)
                .padding(.horizontal, 20).padding(.top, 28).padding(.bottom, 6)
            if shown.isEmpty {
                Text(L10n.t("Non hai ancora playlist con dei brani")).foregroundStyle(sheetSecondary).padding(20)
            }
            ScrollView {
                LazyVStack(spacing: 0) {
                    ForEach(shown) { p in
                        Button {
                            onPick(p)
                            dismiss()
                        } label: {
                            HStack(spacing: 12) {
                                PlaylistArt(cover: nil, tracks: p.songs, size: 52, corner: 6)
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(p.name).font(.system(size: 16)).lineLimit(1)
                                    Text(songCount(p.songs.count)).font(.system(size: 13)).foregroundStyle(sheetSecondary)
                                }
                                Spacer(minLength: 0)
                            }
                            .padding(.horizontal, 20).padding(.vertical, 8)
                            .contentShape(.rect)
                        }
                        .buttonStyle(PressScale(scale: Motion.rowPressScale))
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .chatSheet()
        .presentationDetents([.medium, .large])
    }
}

/// From a song's or a playlist's page: send it to friends, as Instagram's share sheet. A message
/// can go with it; each friend's button turns into "Sent".
struct SendToChatSheet: View {
    @Environment(ChatStore.self) private var chat

    let track: Song?
    /// Sent whole, in place of [track].
    let playlist: LocalPlaylist?
    /// The playlist's own cover, when it has one.
    var cover: String?
    @State private var words = ""
    @State private var sent: Set<String> = []
    /// The order when the sheet opened: the list under the finger must not jump.
    @State private var order: [String] = []

    var body: some View {
        let threads = chat.threads.sorted { place($0.id) < place($1.id) }
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                if let playlist {
                    PlaylistArt(cover: cover, tracks: playlist.songs, size: 56, corner: 8)
                } else {
                    Artwork(url: track?.coverUrl, radius: 12).frame(width: 54, height: 54)
                }
                VStack(alignment: .leading, spacing: 1) {
                    Text(L10n.t("Invia agli amici")).font(.system(size: 13)).foregroundStyle(sheetSecondary)
                    Text(playlist?.name ?? track?.title ?? "").font(.system(size: 18, weight: .bold))
                    if playlist == nil, let track { Text(track.artist).font(.system(size: 13)).foregroundStyle(sheetSecondary) }
                }
                .lineLimit(1)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 20).padding(.top, 28)
            TextField("", text: $words, prompt: Text(L10n.t("Messaggio")).foregroundStyle(sheetSecondary), axis: .vertical)
                .lineLimit(1...4)
                .font(.system(size: 15))
                .tint(.white)
                .onChange(of: words) { _, w in if w.count > 500 { words = String(w.prefix(500)) } }
                .padding(.horizontal, 14).padding(.vertical, 12)
                .background(.white.opacity(0.08), in: .rect(cornerRadius: 16))
                .padding(.horizontal, 20).padding(.vertical, 12)
            if threads.isEmpty {
                Text(L10n.t(playlist == nil ? "Aggiungi un amico nella Chat per inviargli questo brano" : "Aggiungi un amico nella Chat per inviargli la playlist"))
                    .foregroundStyle(sheetSecondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 20).padding(.vertical, 12)
            }
            ScrollView {
                LazyVStack(spacing: 0) {
                    ForEach(threads) { t in row(t) }
                }
            }
        }
        .frame(maxHeight: .infinity, alignment: .top)
        .onAppear { if order.isEmpty { order = chat.threads.map(\.id) } }
        .chatSheet()
        .presentationDetents([.medium, .large])
    }

    private func place(_ id: String) -> Int { order.firstIndex(of: id) ?? .max }

    private func row(_ t: ChatThread) -> some View {
        let done = sent.contains(t.id)
        return HStack(spacing: 12) {
            ChatAvatar(name: t.peer.name, url: t.peer.avatarUrl, seed: t.peer.id, size: 46)
            Text(t.peer.name).font(.system(size: 16)).lineLimit(1)
            Spacer(minLength: 0)
            Button {
                chat.sendMessage(
                    threadId: t.id, text: words, track: playlist == nil ? track : nil,
                    playlist: playlist.map { SharedPlaylist(name: $0.name, cover: cover, tracks: $0.songs) }
                )
                sent.insert(t.id)
            } label: {
                Text(L10n.t(!done ? "Invia" : playlist == nil ? "Inviato" : "Inviata"))
                    .font(.system(size: 15, weight: .semibold))
                    .padding(.horizontal, 18).padding(.vertical, 8)
                    .background(
                        done ? AnyShapeStyle(.white.opacity(0.14))
                            : AnyShapeStyle(LinearGradient(colors: [.chatPurple, .chatPink], startPoint: .leading, endPoint: .trailing)),
                        in: .capsule
                    )
            }
            .buttonStyle(PressScale())
            .disabled(done)
        }
        .padding(.horizontal, 20).padding(.vertical, 8)
        .sensoryFeedback(.impact(weight: .light), trigger: done)
    }
}
