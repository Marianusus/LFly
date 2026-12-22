import CoreImage.CIFilterBuiltins
import PhotosUI
import SwiftUI
import UIKit

/// Chat tab root: inbox with search, All/Unread/Online filter pills, Instagram-style 24h Notes rail,
/// E2E thread rows, Add Friend (code/@username/QR + scanner), Profile & Moments, and non-blocking demo banner.
struct ChatInboxView: View {
    @Environment(ChatStore.self) private var chat
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme

    @Binding var conversationOpen: Bool

    @State private var search = ""
    @State private var filter: ChatFilter = .all
    /// `-thread <id>` opens a conversation at launch, as `-settingsPage` does for Settings.
    @State private var selectedThreadId: String? = UserDefaults.standard.string(forKey: "thread")
    @State private var addFriendOpen = false
    @State private var profileOpen = false
    @State private var myNoteComposerOpen = false
    @State private var viewingNote: ChatNote?
    @State private var infoThread: ChatThread?
    /// `-friend <uid>` opens a friend's profile at launch.
    @State private var selectedProfile: String? = UserDefaults.standard.string(forKey: "friend")

    init(conversationOpen: Binding<Bool> = .constant(false)) {
        _conversationOpen = conversationOpen
    }

    private var searchText: String { search.trimmingCharacters(in: .whitespacesAndNewlines) }

    private var visibleThreads: [ChatThread] {
        let q = searchText
        return chat.threads.filter { t in
            let matchesFilter: Bool = switch filter {
            case .all: true
            case .unread: t.unreadCount > 0
            case .online: t.peer.isOnline
            }
            guard matchesFilter || !q.isEmpty else { return false }
            if q.isEmpty { return true }
            return t.peer.name.localizedCaseInsensitiveContains(q)
                || t.peer.username.localizedCaseInsensitiveContains(q)
                || t.lastText.localizedCaseInsensitiveContains(q)
                || t.messages.contains {
                    $0.text.localizedCaseInsensitiveContains(q) || ($0.track?.title.localizedCaseInsensitiveContains(q) ?? false)
                        || ($0.playlist?.name.localizedCaseInsensitiveContains(q) ?? false)
                }
        }
    }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                headerRow
                searchBar
                if chat.isSignedIn || chat.isDemoMode {
                    if searchText.isEmpty { notesRail }
                } else {
                    setupBanner
                }
                Text(L10n.t("Messaggi")).font(.system(size: 16, weight: .bold)).foregroundStyle(theme.ink)
                    .accessibilityAddTraits(.isHeader)
                    .padding(.leading, 20).padding(.top, 14).padding(.bottom, 6)
                if !chat.threads.isEmpty, searchText.isEmpty { filterChips }
                threadsSection
            }
            .padding(.bottom, 24)
        }
        .scrollIndicators(.hidden)
        .toolbar(.hidden, for: .navigationBar)
        .navigationDestination(item: $selectedThreadId) { tid in
            ChatConversationView(threadId: tid, conversationOpen: $conversationOpen)
        }
        .navigationDestination(item: $selectedProfile) { uid in
            FriendProfileView(uid: uid, conversationOpen: $conversationOpen)
        }
        .sheet(isPresented: $addFriendOpen) { AddFriendSheet() }
        .sheet(isPresented: $profileOpen) { NavigationStack { ChatProfileView() } }
        .sheet(isPresented: $myNoteComposerOpen) { NoteComposerSheet() }
        .sheet(item: $infoThread) { ChatInfoSheet(thread: $0) { selectedProfile = $0 } }
        .sheet(item: $viewingNote) { note in
            NoteViewerSheet(note: note) { threadId in
                viewingNote = nil
                selectedThreadId = threadId
            } onOpenProfile: { uid in
                viewingNote = nil
                selectedProfile = uid
            }
        }
        .task {
            chat.loadFromFirestoreIfSignedIn()
        }
    }

    private var headerRow: some View {
        let signedIn = chat.isSignedIn || chat.isDemoMode
        return HStack(spacing: 0) {
            Text(signedIn && !chat.myProfile.username.isEmpty ? chat.myProfile.username : L10n.t("Chat"))
                .font(.system(size: 28, weight: .bold))
                .tracking(-0.3)
                .foregroundStyle(theme.ink)
                .lineLimit(1)
                .accessibilityAddTraits(.isHeader)
            Spacer()
            Button { addFriendOpen = true } label: {
                Image(systemName: "person.fill.badge.plus")
                    .font(.system(size: 20))
                    .foregroundStyle(theme.ink)
                    .frame(width: 48, height: 48)
                    .contentShape(.circle)
            }
            .accessibilityLabel(L10n.t("Aggiungi amico"))
            if signedIn {
                Button { profileOpen = true } label: {
                    ChatAvatar(name: chat.myProfile.name, url: chat.myProfile.avatarUrl, seed: chat.myProfile.id, size: 30)
                        .frame(width: 48, height: 48)
                        .contentShape(.circle)
                }
                .accessibilityLabel(L10n.t("Profilo"))
            }
        }
        .buttonStyle(PressScale(scale: Motion.glyphPressScale))
        .padding(.leading, 20)
        .padding(.trailing, 8)
        .padding(.top, 10)
        .padding(.bottom, 4)
    }

    private var setupBanner: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Image(systemName: "lock.shield.fill")
                    .foregroundStyle(theme.accent)
                Text(L10n.t("Account LFly"))
                    .font(.system(size: 16, weight: .bold))
                    .foregroundStyle(theme.ink)
            }
            Text(chat.firebaseConfigNote)
                .font(.system(size: 13))
                .foregroundStyle(theme.secondaryInk)
            Button {
                chat.enableDemoPreview()
            } label: {
                Text(L10n.t("Modalità anteprima"))
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(theme.onAccent)
                    .padding(.horizontal, 16)
                    .frame(height: 36)
                    .background(theme.accent, in: .capsule)
            }
            .buttonStyle(.plain)
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.chatPink.opacity(0.16), in: .rect(cornerRadius: 20))
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
    }

    private var searchBar: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass").foregroundStyle(theme.secondaryInk)
            TextField("", text: $search, prompt: Text(L10n.t("Cerca")).foregroundStyle(theme.secondaryInk))
                .font(.system(size: 15, weight: .medium))
                .foregroundStyle(theme.ink)
                .tint(.chatPink)
                .autocorrectionDisabled()
            if !search.isEmpty {
                Button { search = "" } label: {
                    Image(systemName: "xmark").font(.system(size: 14, weight: .medium)).foregroundStyle(theme.secondaryInk)
                }
                .accessibilityLabel(L10n.t("Cancella ricerca"))
            }
        }
        .padding(.horizontal, 12)
        .frame(height: 42)
        .background(theme.ink.opacity(0.08), in: .rect(cornerRadius: 16))
        .padding(.horizontal, 16)
        .padding(.vertical, 6)
    }

    private var filterChips: some View {
        let unread = chat.threads.filter { $0.unreadCount > 0 }.count, online = chat.threads.filter(\.peer.isOnline).count
        return HStack(spacing: 8) {
            filterChip(.all, title: L10n.t("Tutte"))
            filterChip(.unread, title: L10n.t("Non lette") + (unread > 0 ? " (\(unread))" : ""))
            filterChip(.online, title: L10n.t("Online") + (online > 0 ? " (\(online))" : ""), dot: online > 0)
        }
        .padding(.horizontal, 16)
        .padding(.bottom, 8)
    }

    private func filterChip(_ f: ChatFilter, title: String, dot: Bool = false) -> some View {
        let on = filter == f
        return Button { withAnimation(theme.fade(Motion.snappy)) { filter = f } } label: {
            HStack(spacing: 6) {
                if dot { Circle().fill(Color.onlineGreen).frame(width: 7, height: 7) }
                Text(title)
                    .font(.system(size: 12, weight: on ? .bold : .medium))
                    .foregroundStyle(on ? Color.chatPink : theme.ink)
            }
            .padding(.horizontal, 14)
            .frame(height: 31)
            .background(on ? Color.chatPink.opacity(0.22) : theme.ink.opacity(0.08), in: .capsule)
            .overlay(Capsule().strokeBorder(Color.chatPink.opacity(on ? 0.7 : 0), lineWidth: 1))
        }
        .buttonStyle(PressScale())
        .accessibilityAddTraits(on ? .isSelected : [])
        .sensoryFeedback(.selection, trigger: on) { _, now in now }
    }

    // MARK: 24h Notes Rail

    private var notesRail: some View {
        let mine = chat.notes.first { $0.userId == chat.myProfile.id }
        // What plays now stands for a note, for those who share it.
        let playing = chat.privacyShareNow ? player.current : nil
        return ScrollView(.horizontal) {
            HStack(alignment: .top, spacing: 10) {
                Button { myNoteComposerOpen = true } label: {
                    NoteItem(text: mine.map(noteText) ?? playing?.title ?? L10n.t("Lascia una nota"),
                             cover: mine?.coverUrl ?? (mine == nil ? playing?.coverUrl : nil),
                             faint: mine == nil && playing == nil, label: L10n.t("La tua nota")) {
                        ChatAvatar(name: chat.myProfile.name, url: chat.myProfile.avatarUrl, seed: chat.myProfile.id, size: 66, ring: mine != nil)
                            .overlay(alignment: .bottomTrailing) {
                                if mine == nil {
                                    Image(systemName: "plus").font(.system(size: 11, weight: .bold)).foregroundStyle(.white)
                                        .frame(width: 18, height: 18)
                                        .background(Color.chatPink, in: .circle)
                                        .padding(2)
                                        .background(theme.gradient.last ?? .black, in: .circle)
                                }
                            }
                    }
                }
                .buttonStyle(PressScale())

                ForEach(chat.notes.filter { $0.userId != chat.myProfile.id }) { note in
                    let peer = chat.threads.first { $0.peer.id == note.userId }?.peer
                    Button { viewingNote = note } label: {
                        NoteItem(text: noteText(note), cover: note.coverUrl, label: note.userName, sub: chatAgo(note.createdAtMs)) {
                            ChatAvatar(name: note.userName, url: note.avatarUrl, seed: note.userId, size: 66, ring: true)
                                .overlay(alignment: .bottomTrailing) { PresenceBadge(peer: peer, size: 18) }
                        }
                    }
                    .buttonStyle(PressScale())
                    .transition(theme.transition(.lflyPop))
                }
            }
            .animation(theme.fade(Motion.smooth), value: chat.notes.map(\.id))
            .padding(.horizontal, 14)
        }
        .scrollIndicators(.hidden)
        .padding(.top, 6)
        .padding(.bottom, 2)
    }

    private func noteText(_ n: ChatNote) -> String {
        "\(n.mood) \(n.text.isEmpty ? (n.songTitle ?? "") : n.text)".trimmingCharacters(in: .whitespaces)
    }

    // MARK: Threads List

    @ViewBuilder
    private var threadsSection: some View {
        if chat.threads.isEmpty {
            VStack(spacing: 0) {
                Text(L10n.t("Nessuna conversazione")).font(.system(size: 18, weight: .bold)).foregroundStyle(theme.ink)
                Text(L10n.t("Aggiungi un amico con il suo codice LFly e mandagli brani e messaggi."))
                    .font(.system(size: 13)).foregroundStyle(theme.secondaryInk).padding(.top, 6)
                Button { addFriendOpen = true } label: {
                    Text(L10n.t("Aggiungi amico")).font(.system(size: 14, weight: .semibold)).foregroundStyle(Color.chatPink)
                        .frame(height: 44).padding(.horizontal, 16).contentShape(.rect)
                }
                .buttonStyle(PressScale())
                .padding(.top, 10)
            }
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .padding(.horizontal, 32)
            .padding(.vertical, 36)
            .transition(theme.transition(.lflyAppear))
        } else if visibleThreads.isEmpty {
            Text(L10n.t(searchText.isEmpty ? "Nessuna chat in questo filtro" : "Nessun messaggio trovato"))
                .font(.system(size: 13)).foregroundStyle(theme.secondaryInk)
                .frame(maxWidth: .infinity)
                .padding(.horizontal, 32).padding(.vertical, 28)
                .transition(theme.transition(.lflyAppear))
        } else {
            LazyVStack(spacing: 0) {
                ForEach(visibleThreads) { threadRow($0) }
            }
            // A new message bumps its thread to the top: rows slide instead of jumping.
            .animation(theme.fade(Motion.smooth), value: visibleThreads.map(\.id))
            .transition(theme.transition(.lflyLift))
        }
    }

    private func threadRow(_ thread: ChatThread) -> some View {
        let unread = thread.unreadCount > 0
        return Button { selectedThreadId = thread.id } label: {
            HStack(spacing: 12) {
                ChatAvatar(name: thread.peer.name, url: thread.peer.avatarUrl, seed: thread.peer.id, size: 58,
                           ring: !(thread.peer.currentSongTitle ?? "").isEmpty)
                    .overlay(alignment: .bottomTrailing) { PresenceBadge(peer: thread.peer, size: 18) }

                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text(thread.peer.name).font(.system(size: 15, weight: unread ? .bold : .medium)).foregroundStyle(theme.ink)
                        if thread.muted {
                            Image(systemName: "bell.slash.fill").font(.system(size: 11)).foregroundStyle(theme.tertiaryInk)
                                .accessibilityLabel(L10n.t("Silenziata"))
                        }
                    }
                    Text(preview(thread)).font(.system(size: 14, weight: unread ? .semibold : .regular))
                        .foregroundStyle(unread ? theme.ink : theme.secondaryInk)
                }
                .lineLimit(1)
                Spacer(minLength: 0)
                if unread {
                    Text(thread.unreadCount > 9 ? "9+" : "\(thread.unreadCount)")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(.white)
                        .lflyNumeric(thread.unreadCount)
                        .padding(.horizontal, 6)
                        .frame(minWidth: 22, minHeight: 22)
                        .background(thread.muted ? theme.tertiaryInk : .chatPink, in: .capsule)
                        .transition(theme.transition(.lflyPop))
                }
            }
            .animation(theme.fade(Motion.snappy), value: unread)
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
            .contentShape(.rect)
        }
        .buttonStyle(PressScale(scale: Motion.rowPressScale, highlight: theme.pressHighlight))
        .contextMenu {
            Button { infoThread = thread } label: { Label(L10n.t("Info chat"), systemImage: "info.circle") }
            Button { chat.toggleMute(threadId: thread.id) } label: {
                Label(L10n.t(thread.muted ? "Attiva notifiche" : "Silenzia"), systemImage: thread.muted ? "bell.fill" : "bell.slash.fill")
            }
        }
    }

    /// "Tu: ci vediamo dopo · 4 h", or an invitation to say hello.
    private func preview(_ thread: ChatThread) -> String {
        guard let last = thread.messages.last else {
            return thread.lastText.isEmpty ? L10n.t("Saluta!") : "\(thread.lastText) · \(chatAgo(thread.lastAtMs))"
        }
        let body = if !last.text.isEmpty { last.text }
            else if last.imageDataUri != nil { L10n.t("📷 Foto") }
            else if let playlist = last.playlist { "🎵 \(playlist.name)" }
            else { last.track.map { "♪ \($0.title)" } ?? thread.lastText }
        let mine = last.fromUid == chat.myProfile.id || last.fromUid == "me"
        return "\(mine ? L10n.tf("Tu: %@", body) : body) · \(chatAgo(last.sentAtMs))"
    }
}

/// "ora", "5 min", "4 h", "2 g", "3 sett".
func chatAgo(_ ms: Int64) -> String {
    let s = Int(max(0, Int64(Date().timeIntervalSince1970 * 1000) - ms) / 1000)
    if s < 60 { return L10n.t("ora") }
    if s < 3600 { return L10n.tf("%d min", s / 60) }
    if s < 86400 { return L10n.tf("%d h", s / 3600) }
    if s < 7 * 86400 { return L10n.tf("%d g", s / 86400) }
    return L10n.tf("%d sett", s / (7 * 86400))
}

/// The green dot of a friend who is online, with a note while they listen.
private struct PresenceBadge: View {
    @Environment(PhoneTheme.self) private var theme
    let peer: ChatUser?
    let size: CGFloat

    var body: some View {
        let music = !(peer?.currentSongTitle ?? "").isEmpty
        ZStack {
            if let peer, peer.isOnline || music {
                Circle().fill(Color.onlineGreen)
                    .overlay {
                        if music, !peer.isOnline {
                            Image(systemName: "music.note").font(.system(size: size * 0.5, weight: .bold)).foregroundStyle(.white)
                        }
                    }
                    .padding(size / 7)
                    .background(theme.gradient.last ?? .black, in: .circle)
                    .frame(width: size, height: size)
                    .transition(theme.transition(.lflyPop))
            }
        }
        .animation(theme.fade(Motion.snappy), value: peer?.isOnline)
    }
}

/// A note above its author: the bubble with its two dots, the photo, the name.
private struct NoteItem<Avatar: View>: View {
    @Environment(PhoneTheme.self) private var theme
    let text: String
    var cover: String?
    var faint = false
    let label: String
    var sub: String?
    @ViewBuilder let avatar: Avatar

    var body: some View {
        VStack(spacing: 0) {
            VStack(spacing: 0) {
                HStack(spacing: 4) {
                    if let cover, !cover.isEmpty { Artwork(url: cover, radius: 4).frame(width: 16, height: 16) }
                    Text(text).font(.system(size: 11, weight: faint ? .regular : .medium)).lineLimit(2).multilineTextAlignment(.center)
                        .foregroundStyle(faint ? theme.secondaryInk : theme.ink)
                }
                .padding(.horizontal, 7).padding(.vertical, 5)
                .frame(minWidth: 56)
                .background(theme.ink.opacity(faint ? 0.06 : 0.13), in: .rect(cornerRadius: 16))
                .overlay(RoundedRectangle(cornerRadius: 16).strokeBorder(theme.ink.opacity(faint ? 0.08 : 0.16), lineWidth: 1))
                Circle().fill(theme.ink.opacity(faint ? 0.08 : 0.18)).frame(width: 7, height: 7).offset(x: -10, y: -1)
                Circle().fill(theme.ink.opacity(faint ? 0.06 : 0.14)).frame(width: 4, height: 4).offset(x: -6)
            }
            .frame(height: 50, alignment: .bottom)
            avatar.padding(.top, 2).padding(.bottom, 5)
            Text(label).font(.system(size: 11, weight: .medium)).foregroundStyle(theme.secondaryInk).lineLimit(1)
            if let sub { Text(sub).font(.system(size: 10)).foregroundStyle(theme.tertiaryInk).lineLimit(1) }
        }
        .frame(width: 88)
        .padding(.vertical, 2)
    }
}

// MARK: - ChatConversationView

struct ChatConversationView: View {
    @Environment(ChatStore.self) private var chat
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme

    let threadId: String
    /// Told when this page is on screen (the mini player makes room for the composer).
    var conversationOpen: Binding<Bool> = .constant(false)
    @State private var draft = ""
    @State private var attachedList: SharedPlaylist?
    @State private var pickingList = false
    @State private var opened: OpenedPlaylist?
    @State private var profileUid: String?
    @State private var replyingTo: ChatMessage?
    @State private var infoOpen = false
    @State private var jamSheetOpen = false
    @State private var attachSongOpen = false
    /// Messages already on screen: only a few new ones animate in (not a whole thread loading at once).
    @State private var shownCount = 0
    /// Per-message double-tap count, for the heart burst.
    @State private var heartBursts: [String: Int] = [:]
    @State private var sentCount = 0
    /// A tap on a message shows its time.
    @State private var timeShown: String?

    private var thread: ChatThread? {
        chat.threads.first { $0.id == threadId }
    }

    private struct OpenedPlaylist: Identifiable {
        let id = UUID()
        let playlist: SharedPlaylist
        let from: String?
    }

    var body: some View {
        VStack(spacing: 0) {
            if let thread {
                if let jam = chat.activeJam, jam.threadId == thread.id {
                    jamBanner(jam)
                        .transition(theme.transition(.lflyEdge(.top)))
                }

                let fewNew = thread.messages.count > shownCount && thread.messages.count - shownCount <= 3
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(spacing: 0) {
                            if thread.messages.isEmpty { intro(thread.peer) }
                            ForEach(Array(thread.messages.enumerated()), id: \.element.id) { i, msg in
                                let mine = isMine(msg)
                                // Messages of the same side, close in time, make one group.
                                let before = i > 0 ? thread.messages[i - 1] : nil
                                let after = i + 1 < thread.messages.count ? thread.messages[i + 1] : nil
                                let first = before.map { isMine($0) != mine || msg.sentAtMs - $0.sentAtMs > Self.groupMs } ?? true
                                let last = after.map { isMine($0) != mine || $0.sentAtMs - msg.sentAtMs > Self.groupMs } ?? true
                                if before.map({ msg.sentAtMs - $0.sentAtMs > Self.separatorMs }) ?? true {
                                    Text(separator(msg.sentAtMs)).font(.system(size: 11)).foregroundStyle(theme.tertiaryInk)
                                        .padding(.vertical, 10)
                                }
                                messageRow(msg, thread: thread, first: first, last: last)
                                    .id(msg.id)
                                    .transition(theme.transition(.asymmetric(
                                        insertion: .scale(scale: Motion.bubbleEnterScale, anchor: mine ? .bottomTrailing : .bottomLeading).combined(with: .opacity),
                                        removal: .opacity
                                    )))
                            }
                        }
                        .animation(fewNew ? theme.fade(Motion.bouncy) : nil, value: thread.messages.count)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 12)
                    }
                    .defaultScrollAnchor(.bottom)
                    .defaultScrollAnchor(.top, for: .alignment)
                    .scrollDismissesKeyboard(.interactively)
                    .onAppear { shownCount = thread.messages.count }
                    .onChange(of: thread.messages.count) { _, count in
                        shownCount = count
                        if let last = thread.messages.last {
                            withAnimation(theme.motionReduced ? nil : .easeOut(duration: 0.2)) {
                                proxy.scrollTo(last.id, anchor: .bottom)
                            }
                        }
                    }
                }

                composer(thread: thread)
            } else {
                ContentUnavailableView(L10n.t("Nessuna conversazione"), systemImage: "bubble.left")
            }
        }
        .animation(theme.fade(Motion.smooth), value: chat.activeJam?.threadId == threadId)
        .phonePage()
        .toolbar(.hidden, for: .tabBar)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                if let peer = thread?.peer {
                    Button { infoOpen = true } label: {
                        HStack(spacing: 8) {
                            ChatAvatar(name: peer.name, url: peer.avatarUrl, seed: peer.id, size: 34, ring: !(peer.currentSongTitle ?? "").isEmpty)
                                .overlay(alignment: .bottomTrailing) { PresenceBadge(peer: peer, size: 13) }
                            VStack(alignment: .leading, spacing: 1) {
                                Text(peer.name)
                                    .font(.system(size: 16, weight: .bold))
                                    .foregroundStyle(theme.ink)
                                Text(status(peer)).font(.system(size: 12)).foregroundStyle(theme.secondaryInk)
                            }
                            .lineLimit(1)
                        }
                    }
                    .buttonStyle(.plain)
                }
            }
            ToolbarItemGroup(placement: .topBarTrailing) {
                Button {
                    if chat.activeJam?.threadId == threadId {
                        jamSheetOpen = true
                    } else {
                        chat.startJam(threadId: threadId, player: player)
                        jamSheetOpen = true
                    }
                } label: {
                    Image(systemName: "headphones")
                        .foregroundStyle(chat.activeJam?.threadId == threadId ? Color.chatPink : theme.ink)
                }
                Button { infoOpen = true } label: {
                    Image(systemName: "info.circle").foregroundStyle(theme.ink)
                }
            }
        }
        .onAppear {
            conversationOpen.wrappedValue = true
            chat.openThread(threadId)
        }
        .onDisappear { conversationOpen.wrappedValue = false }
        .task { openForTests() }
        .navigationDestination(item: $profileUid) { uid in
            FriendProfileView(uid: uid, fromConversation: true, conversationOpen: conversationOpen)
        }
        .sheet(isPresented: $infoOpen) {
            if let thread { ChatInfoSheet(thread: thread) { profileUid = $0 } }
        }
        .sheet(isPresented: $pickingList) {
            PlaylistPickerSheet { p in
                withAnimation(theme.fade(Motion.snappy)) { attachedList = SharedPlaylist(name: p.name, cover: nil, tracks: p.songs) }
            }
        }
        .sheet(item: $opened) { SharedPlaylistSheet(playlist: $0.playlist, from: $0.from) }
        .sheet(isPresented: $jamSheetOpen) {
            JamSheet(threadId: threadId)
        }
    }

    /// `-chatOpen profile|playlist|pick|info` opens that at launch, as a tap would.
    private func openForTests() {
        switch UserDefaults.standard.string(forKey: "chatOpen") {
        case "profile": profileUid = thread?.peer.id
        case "playlist": opened = thread?.messages.last { $0.playlist != nil }.flatMap { m in m.playlist.map { OpenedPlaylist(playlist: $0, from: thread?.peer.name) } }
        case "pick": pickingList = true
        case "info": infoOpen = true
        default: break
        }
    }

    private func jamBanner(_ jam: ChatJamState) -> some View {
        Button { jamSheetOpen = true } label: {
            HStack(spacing: 10) {
                Image(systemName: "headphones").font(.system(size: 17)).foregroundStyle(.white)
                    .frame(width: 38, height: 38)
                    .background(.white.opacity(0.16), in: .rect(cornerRadius: 8))
                VStack(alignment: .leading, spacing: 1) {
                    HStack(spacing: 6) {
                        Circle().fill(Color.onlineGreen).frame(width: 7, height: 7).lflyLivePulse()
                        Text(L10n.t("JAM LIVE")).font(.system(size: 11, weight: .bold)).foregroundStyle(.white.opacity(0.88))
                    }
                    Text(jam.trackTitle.isEmpty ? L10n.t("In attesa di un brano…") : "\(jam.trackTitle) · \(jam.trackArtist)")
                        .font(.system(size: 13, weight: .semibold)).foregroundStyle(.white)
                }
                .lineLimit(1)
                Spacer(minLength: 0)
                Text(L10n.t("Apri")).font(.system(size: 12, weight: .bold)).foregroundStyle(Color(red: 0.08, green: 0.08, blue: 0.09))
                    .padding(.horizontal, 14).padding(.vertical, 6)
                    .background(.white, in: .capsule)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 9)
            .background(LinearGradient(colors: [Color(red: 0.62, green: 0.26, blue: 0.38), Color(red: 0.33, green: 0.14, blue: 0.2)],
                                       startPoint: .leading, endPoint: .trailing), in: .rect(cornerRadius: 16))
            .overlay(RoundedRectangle(cornerRadius: 16).strokeBorder(.white.opacity(0.25), lineWidth: 1))
            .padding(.horizontal, 12)
            .padding(.vertical, 4)
        }
        .buttonStyle(PressScale())
    }

    /// Messages of one side closer than this share a group; a longer silence shows the time.
    private static let groupMs: Int64 = 5 * 60_000
    private static let separatorMs: Int64 = 60 * 60_000

    private func isMine(_ m: ChatMessage) -> Bool { m.fromUid == chat.myProfile.id || m.fromUid == "me" }

    private func separator(_ ms: Int64) -> String {
        let d = Date(timeIntervalSince1970: Double(ms) / 1000)
        let time = Date.FormatStyle(locale: L10n.locale)
        return Calendar.current.isDateInToday(d)
            ? d.formatted(time.hour().minute())
            : d.formatted(time.weekday(.abbreviated).day().month(.abbreviated).hour().minute())
    }

    private func status(_ peer: ChatUser) -> String {
        if let song = peer.currentSongTitle, !song.isEmpty {
            return peer.isOnline ? "\(L10n.t("Online")) · ♪ \(song)" : "♪ " + [song, peer.currentSongArtist ?? ""].filter { !$0.isEmpty }.joined(separator: " · ")
        }
        return peer.isOnline ? L10n.t("Online") : "@\(peer.username)"
    }

    /// Before the first message: who this is, big.
    private func intro(_ peer: ChatUser) -> some View {
        VStack(spacing: 0) {
            ChatAvatar(name: peer.name, url: peer.avatarUrl, seed: peer.id, size: 96).padding(.bottom, 10)
            Text(peer.name).font(.system(size: 20, weight: .bold)).foregroundStyle(theme.ink)
            if !peer.username.isEmpty {
                Text("@\(peer.username) · LFly").font(.system(size: 13)).foregroundStyle(theme.secondaryInk)
            }
            Button { infoOpen = true } label: {
                Text(L10n.t("Info chat")).font(.system(size: 14, weight: .semibold)).foregroundStyle(theme.ink)
                    .padding(.horizontal, 16).frame(height: 36)
                    .background(theme.ink.opacity(0.1), in: .rect(cornerRadius: 12))
            }
            .buttonStyle(PressScale())
            .padding(.top, 12)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 28)
    }

    private func messageRow(_ msg: ChatMessage, thread: ChatThread, first: Bool, last: Bool) -> some View {
        let mine = isMine(msg)
        // Hearts and other reactions together, each with how many.
        var counts: [String: Int] = [:]
        for uid in Set(msg.hearts).union(msg.reactions.keys) { counts[msg.reactions[uid] ?? "❤️", default: 0] += 1 }
        let reactions = counts.sorted { ($0.value, $1.key) > ($1.value, $0.key) }

        return VStack(alignment: mine ? .trailing : .leading, spacing: 0) {
            if let reply = msg.replyToText, !reply.isEmpty {
                Text(reply)
                    .font(.system(size: 12))
                    .foregroundStyle(theme.secondaryInk)
                    .lineLimit(2)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background(theme.ink.opacity(0.06), in: .rect(cornerRadius: 14))
                    .frame(maxWidth: 260, alignment: mine ? .trailing : .leading)
                    .padding(.leading, mine ? 0 : 36)
                    .padding(.bottom, 3)
            }
            HStack(alignment: .bottom, spacing: 8) {
                if !mine {
                    if last {
                        ChatAvatar(name: thread.peer.name, url: thread.peer.avatarUrl, seed: thread.peer.id, size: 28)
                    } else {
                        Color.clear.frame(width: 28, height: 1)
                    }
                }
                messageBody(msg, mine: mine, first: first, last: last)
                    .frame(maxWidth: 280, alignment: mine ? .trailing : .leading)
                    .fixedSize(horizontal: false, vertical: true)
                    .lflyHeartBurst(heartBursts[msg.id, default: 0])
                    .contentShape(.rect)
                    .onTapGesture(count: 2) { heart(msg) }
                    .onTapGesture { withAnimation(theme.fade(Motion.snappy)) { timeShown = timeShown == msg.id ? nil : msg.id } }
                    .contextMenu {
                        Button { withAnimation(theme.fade(Motion.snappy)) { replyingTo = msg } } label: { Label(L10n.t("Rispondi"), systemImage: "arrowshape.turn.up.left") }
                        Button { chat.toggleHeart(threadId: thread.id, messageId: msg.id) } label: {
                            Label(L10n.t("Mi piace"), systemImage: "heart")
                        }
                        Menu(L10n.t("Reazioni")) {
                            ForEach(["❤️", "🔥", "😂", "😮", "👏"], id: \.self) { emoji in
                                Button(emoji) { chat.react(threadId: thread.id, messageId: msg.id, emoji: emoji) }
                            }
                        }
                        if !msg.text.isEmpty {
                            Button { UIPasteboard.general.string = msg.text } label: { Label(L10n.t("Copia"), systemImage: "doc.on.doc") }
                        }
                    }
            }
            if !reactions.isEmpty {
                HStack(spacing: 4) {
                    ForEach(reactions, id: \.key) { Text($0.value > 1 ? "\($0.key) \($0.value)" : $0.key).font(.system(size: 12)) }
                }
                .foregroundStyle(theme.ink)
                .padding(.horizontal, 7)
                .padding(.vertical, 2)
                .background(theme.gradient.last ?? .black, in: .capsule)
                .overlay(Capsule().strokeBorder((theme.gradient.first ?? .gray).opacity(0.6), lineWidth: 1.2))
                .padding(.leading, mine ? 0 : 44)
                .padding(.trailing, 8)
                .offset(y: -6)
                .transition(theme.transition(.lflyPop))
            }
            if timeShown == msg.id {
                Text(Date(timeIntervalSince1970: Double(msg.sentAtMs) / 1000).formatted(date: .omitted, time: .shortened))
                    .font(.system(size: 11)).foregroundStyle(theme.tertiaryInk)
                    .padding(.leading, mine ? 0 : 44).padding(.trailing, 6).padding(.top, 2)
                    .transition(.opacity)
            }
            if mine, msg.id == thread.messages.last(where: isMine)?.id {
                Label(L10n.t("Inviato"), systemImage: "checkmark").labelStyle(.titleAndIcon)
                    .font(.system(size: 11)).foregroundStyle(theme.tertiaryInk)
                    .padding(.trailing, 6).padding(.top, 2)
            }
        }
        .animation(theme.fade(Motion.bouncy), value: reactions.map(\.key))
        .frame(maxWidth: .infinity, alignment: mine ? .trailing : .leading)
        .padding(.top, first ? 8 : 2)
    }

    private func heart(_ msg: ChatMessage) {
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        if !msg.hearts.contains(chat.myProfile.id) { heartBursts[msg.id, default: 0] += 1 }
        chat.toggleHeart(threadId: threadId, messageId: msg.id)
    }

    @ViewBuilder
    private func messageBody(_ msg: ChatMessage, mine: Bool, first: Bool, last: Bool) -> some View {
        VStack(alignment: mine ? .trailing : .leading, spacing: 3) {
            if let uri = msg.imageDataUri, let img = decodeDataUri(uri) {
                Image(uiImage: img)
                    .resizable()
                    .scaledToFit()
                    .frame(maxWidth: 230, maxHeight: 300)
                    .clipShape(.rect(cornerRadius: 20))
            }
            if let playlist = msg.playlist {
                PlaylistBubble(
                    playlist: playlist, mine: mine,
                    onOpen: { opened = OpenedPlaylist(playlist: playlist, from: mine ? nil : thread?.peer.name) },
                    onPlay: { player.play(playlist.tracks) },
                    onDoubleTap: { heart(msg) }
                )
            }
            if let track = msg.track { songCard(track, mine: mine) }
            if !msg.text.isEmpty {
                if msg.text.count <= 3, msg.text.unicodeScalars.allSatisfy({ $0.properties.isEmoji && !$0.isASCII || $0.properties.isJoinControl || $0.properties.isVariationSelector }) {
                    Text(msg.text).font(.system(size: 40))
                } else {
                    // The corners inside a group are tight, as links of a chain.
                    let shape = UnevenRoundedRectangle(topLeadingRadius: !mine && !first ? 5 : 20, bottomLeadingRadius: !mine && !last ? 5 : 20,
                                                       bottomTrailingRadius: mine && !last ? 5 : 20, topTrailingRadius: mine && !first ? 5 : 20)
                    Text(msg.text)
                        .font(.system(size: 15, weight: .medium))
                        .foregroundStyle(mine ? .white : theme.ink)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 9)
                        .background(mine ? AnyShapeStyle(Color.chatMine) : AnyShapeStyle(theme.ink.opacity(0.1)), in: shape)
                }
            }
        }
    }

    /// A song in the conversation: its cover to play, then the title and the artist.
    private func songCard(_ track: Song, mine: Bool) -> some View {
        let playing = player.current?.id == track.id
        return Button { if playing { player.toggle() } else { player.play([track]) } } label: {
            VStack(alignment: .leading, spacing: 0) {
                Color.black.opacity(0.25)
                    .frame(height: 216)
                    .overlay { Artwork(url: track.coverUrl, radius: 0) }
                    .clipped()
                    .overlay {
                        Group {
                            if playing {
                                AnimatedPlayingBars(color: .white, isPlaying: player.isPlaying)
                            } else {
                                Image(systemName: "play.fill").font(.system(size: 22)).foregroundStyle(.white)
                            }
                        }
                        .frame(width: 54, height: 54)
                        .background(playing ? Color.chatPink.opacity(0.9) : .black.opacity(0.5), in: .circle)
                    }
                    .overlay(alignment: .bottomTrailing) {
                        if track.durationMs > 0 {
                            Text(timeText(Double(track.durationMs) / 1000)).font(.system(size: 11, weight: .semibold)).foregroundStyle(.white)
                                .padding(.horizontal, 7).padding(.vertical, 2)
                                .background(.black.opacity(0.6), in: .rect(cornerRadius: 8))
                                .padding(8)
                        }
                    }
                VStack(alignment: .leading, spacing: 1) {
                    Text(track.title).font(.system(size: 16, weight: .semibold)).foregroundStyle(playing ? Color.chatPink : theme.ink)
                    Text(track.artist).font(.system(size: 12)).foregroundStyle(theme.secondaryInk)
                }
                .lineLimit(1)
                .padding(.horizontal, 12).padding(.vertical, 10)
            }
            .frame(width: 230)
            .background(theme.ink.opacity(mine ? 0.14 : 0.1))
            .clipShape(.rect(cornerRadius: 20))
            .overlay(RoundedRectangle(cornerRadius: 20).strokeBorder(playing ? Color.chatPink.opacity(0.85) : theme.ink.opacity(0.08), lineWidth: playing ? 1.5 : 1))
        }
        .buttonStyle(PressScale(scale: 0.98))
    }

    private func composer(thread: ChatThread) -> some View {
        VStack(spacing: 6) {
            if let reply = replyingTo {
                HStack {
                    Text(reply.text.isEmpty ? (reply.track?.title ?? "") : reply.text)
                        .font(.caption)
                        .foregroundStyle(theme.secondaryInk)
                        .lineLimit(1)
                    Spacer()
                    Button { withAnimation(theme.fade(Motion.snappy)) { replyingTo = nil } } label: {
                        Image(systemName: "xmark.circle.fill").foregroundStyle(theme.tertiaryInk)
                    }
                    .buttonStyle(PressScale(scale: Motion.glyphPressScale))
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 6)
                .background(theme.glassTint)
                .transition(theme.transition(.lflyEdge(.bottom)))
            }

            if let list = attachedList {
                HStack(spacing: 10) {
                    if let cover = list.shownCover { Artwork(url: cover, radius: 8).frame(width: 36, height: 36) }
                    VStack(alignment: .leading, spacing: 0) {
                        Text("🎵 \(list.name)").font(.system(size: 12, weight: .semibold)).foregroundStyle(theme.ink)
                        Text(L10n.t("Pronta da inviare")).font(.system(size: 12)).foregroundStyle(theme.secondaryInk)
                    }
                    .lineLimit(1)
                    Spacer(minLength: 0)
                    Button { withAnimation(theme.fade(Motion.snappy)) { attachedList = nil } } label: {
                        Image(systemName: "xmark").font(.system(size: 13, weight: .semibold)).foregroundStyle(theme.secondaryInk)
                            .frame(width: 44, height: 36).contentShape(.rect)
                    }
                    .buttonStyle(PressScale(scale: Motion.glyphPressScale))
                    .accessibilityLabel(L10n.t("Annulla"))
                }
                .padding(.leading, 12).padding(.vertical, 6)
                .background(theme.ink.opacity(0.07), in: .rect(cornerRadius: 16))
                .padding(.horizontal, 12)
                .transition(theme.transition(.lflyEdge(.bottom)))
            }

            HStack(spacing: 10) {
                Menu {
                    Button { pickingList = true } label: { Label(L10n.t("Invia una playlist"), systemImage: "music.note.list") }
                    Button {
                        guard let current = player.current else { return }
                        chat.sendMessage(threadId: thread.id, text: "", track: current, replyTo: replyingTo)
                        replyingTo = nil
                    } label: { Label(L10n.t("Brano in riproduzione"), systemImage: "music.note") }
                    .disabled(player.current == nil)
                } label: {
                    Image(systemName: "music.note")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 40, height: 40)
                        .background(Color.chatMine, in: .circle)
                }
                .accessibilityLabel(L10n.t("Condividi musica"))

                TextField("", text: $draft, prompt: Text(L10n.t("Messaggio")).foregroundStyle(theme.secondaryInk), axis: .vertical)
                    .lineLimit(1...5)
                    .font(.system(size: 15, weight: .medium))
                    .foregroundStyle(theme.ink)
                    .tint(.chatPink)
                    .padding(.vertical, 8)

                let empty = attachedList == nil && draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                Button { empty ? sendHeart(threadId: thread.id) : send(threadId: thread.id) } label: {
                    if empty {
                        Text("❤️").font(.system(size: 22)).padding(.horizontal, 8)
                            .accessibilityLabel(L10n.t("Mi piace"))
                    } else {
                        Text(L10n.t("Invia")).font(.system(size: 16, weight: .bold)).foregroundStyle(Color.chatPink)
                            .padding(.horizontal, 14).padding(.vertical, 10)
                    }
                }
                .buttonStyle(PressScale(scale: Motion.glyphPressScale))
                .animation(theme.fade(Motion.crossfade), value: empty)
                .sensoryFeedback(.impact(weight: .light), trigger: sentCount)
            }
            .padding(4)
            .background(theme.ink.opacity(0.08), in: .rect(cornerRadius: 28))
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
        }
        .animation(theme.fade(Motion.snappy), value: replyingTo?.id)
    }

    private func sendHeart(threadId: String) {
        chat.sendMessage(threadId: threadId, text: "❤️", replyTo: replyingTo)
        sentCount += 1
        replyingTo = nil
    }

    private func send(threadId: String) {
        let clean = draft.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty || attachedList != nil else { return }
        chat.sendMessage(threadId: threadId, text: clean, playlist: attachedList, replyTo: replyingTo)
        sentCount += 1
        attachedList = nil
        draft = ""
        replyingTo = nil
    }
}

// MARK: - JamSheet

struct JamSheet: View {
    @Environment(ChatStore.self) private var chat
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss

    let threadId: String

    var body: some View {
        NavigationStack {
            List {
                Group {
                    if let jam = chat.activeJam {
                        Section {
                            VStack(alignment: .leading, spacing: 8) {
                                Text(L10n.t("JAM LIVE"))
                                    .font(.caption2.bold())
                                    .tracking(1)
                                    .foregroundStyle(theme.accent)
                                Text(jam.trackTitle).font(.headline)
                                Text(jam.trackArtist).font(.subheadline).foregroundStyle(.secondary)
                                HStack {
                                    Label(L10n.t("Ascolta in sincrono"), systemImage: "person.2.wave.2.fill")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                    Spacer()
                                    Text("\(jam.queueCount) brani").font(.caption).foregroundStyle(.secondary)
                                }
                            }
                            .padding(.vertical, 4)
                        }

                        Section {
                            Button { player.toggle() } label: {
                                Label(player.isPlaying ? L10n.t("Pausa") : L10n.t("Riproduci"),
                                      systemImage: player.isPlaying ? "pause.fill" : "play.fill")
                            }
                            Button { player.next() } label: {
                                Label(L10n.t("Brano successivo"), systemImage: "forward.fill")
                            }
                        }

                        Section {
                            Button(L10n.t("Termina Jam"), role: .destructive) {
                                chat.stopJam()
                                dismiss()
                            }
                        }
                    } else {
                        Section {
                            Button {
                                chat.startJam(threadId: threadId, player: player)
                            } label: {
                                Label(L10n.t("Avvia una Jam"), systemImage: "person.2.wave.2.fill")
                            }
                        }
                    }
                }
                .listRowBackground(theme.glassTint)
            }
            .phonePage()
            .tint(theme.accent)
            .navigationTitle(L10n.t("Jam"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L10n.t("Fine")) { dismiss() } } }
        }
        .presentationDetents([.medium])
    }
}

// MARK: - ChatInfoSheet (with 24-digit E2E Safety Code)

private struct ChatInfoSheet: View {
    @Environment(ChatStore.self) private var chat
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss

    let thread: ChatThread
    let onOpenProfile: (String) -> Void

    var body: some View {
        NavigationStack {
            List {
                Group {
                    Section {
                        HStack(spacing: 14) {
                            ChatAvatar(name: thread.peer.name, url: thread.peer.avatarUrl, seed: thread.peer.id, size: 58)
                            VStack(alignment: .leading, spacing: 3) {
                                Text(thread.peer.name).font(.headline)
                                Text("@\(thread.peer.username)").font(.subheadline).foregroundStyle(.secondary)
                                if !thread.peer.bio.isEmpty {
                                    Text(thread.peer.bio).font(.caption).foregroundStyle(.secondary)
                                }
                            }
                        }
                    }

                    Section {
                        Button {
                            dismiss()
                            onOpenProfile(thread.peer.id)
                        } label: { Label(L10n.t("Profilo"), systemImage: "person.fill") }
                    }

                    Section(L10n.t("Codice di sicurezza E2E")) {
                        VStack(alignment: .leading, spacing: 8) {
                            Label(L10n.t("Cifratura end-to-end attiva"), systemImage: "lock.shield.fill")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(theme.accent)
                            Text(chat.safetyCode(for: thread.id))
                                .font(.title3.monospaced().bold())
                                .textSelection(.enabled)
                        }
                        .padding(.vertical, 4)
                    }
                    Section {
                        Button {
                            chat.toggleMute(threadId: thread.id)
                        } label: {
                            Label(L10n.t(thread.muted ? "Attiva notifiche" : "Silenzia"), systemImage: thread.muted ? "bell.fill" : "bell.slash.fill")
                        }
                    }
                }
                .listRowBackground(theme.glassTint)
            }
            .phonePage()
            .tint(theme.accent)
            .navigationTitle(L10n.t("Info chat"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L10n.t("Fine")) { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
    }
}

// MARK: - ChatProfileView & Moments

struct ChatProfileView: View {
    @Environment(ChatStore.self) private var chat
    @Environment(Player.self) private var player
    @Environment(ListeningLog.self) private var listening
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss

    @State private var selectedPhoto: PhotosPickerItem?
    @State private var caption = ""
    @State private var pickedData: Data?
    @State private var composerOpen = false
    @State private var viewingMoment: ChatMoment?
    @State private var monthOpen = false
    /// 0: most played, 1: moments. `-profileTab 1` opens the second (tests).
    @State private var tab = UserDefaults.standard.integer(forKey: "profileTab")
    @State private var topSongs: [Song] = []
    @State private var hours: Int?

    var body: some View {
        // Read on the main actor here: PhotosPicker's label closure is Sendable.
        let newMoment = L10n.t("Nuovo")
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                VStack(alignment: .leading, spacing: 0) {
                    let me = chat.myProfile
                    let playing = chat.privacyShareNow ? player.current : nil
                    HStack(spacing: 18) {
                        ChatAvatar(name: me.name, url: me.avatarUrl, seed: me.id, size: 88, ring: playing != nil)
                        HStack(spacing: 0) {
                            stat(chat.threads.count, "amici")
                            stat(chat.threads.reduce(0) { n, t in n + t.messages.filter { $0.fromUid == me.id && $0.track != nil }.count }, "condivisi")
                            stat(hours, "ore")
                        }
                    }
                    Text(me.name).font(.system(size: 15, weight: .bold)).foregroundStyle(theme.ink).padding(.top, 10)
                    if !me.bio.isEmpty { Text(me.bio).font(.system(size: 13)).foregroundStyle(theme.ink) }
                    if !me.favoriteArtists.isEmpty {
                        Text(me.favoriteArtists.joined(separator: " · ")).font(.system(size: 13, weight: .semibold)).foregroundStyle(theme.secondaryInk)
                            .padding(.top, 8)
                    }
                    if let playing { listeningCard(playing).padding(.top, 12) }
                    // The friend code stays in sight here: the phone keeps it behind "Share profile".
                    HStack(spacing: 6) {
                        ShareLink(item: L10n.tf("Aggiungimi su LFly! Il mio codice amico è %@", chat.myFriendCode)) {
                            profileButton(L10n.t("Condividi profilo"))
                        }
                        Button {
                            UIPasteboard.general.string = chat.myFriendCode
                            ToastCenter.shared.show(L10n.t("Codice copiato"), icon: "doc.on.doc")
                        } label: { profileButton(chat.myFriendCode, mono: true) }
                        .accessibilityLabel(L10n.t("Copia codice"))
                    }
                    .padding(.top, 14)
                    Button { monthOpen = true } label: { profileButton(L10n.t("Il tuo mese")) }
                        .padding(.top, 6)
                }
                .buttonStyle(PressScale())
                .padding(.horizontal, 16)

                HStack(spacing: 0) {
                    tabButton(0, "square.grid.3x3.fill", "I più ascoltati")
                    tabButton(1, "camera.fill", "Momenti")
                }
                .padding(.horizontal, 16)
                .padding(.top, 14)
                Rectangle().fill(theme.ink.opacity(0.2)).frame(height: 0.5).padding(.horizontal, 16).padding(.bottom, 2)

                let cols = Array(repeating: GridItem(.flexible(), spacing: 2), count: 3)
                let mine = chat.moments.filter { $0.userId == chat.myProfile.id }
                if tab == 0, topSongs.isEmpty {
                    emptyGrid("Ascolta un po' di musica: qui compariranno i brani che ascolti di più.")
                } else if tab == 0 {
                    LazyVGrid(columns: cols, spacing: 2) {
                        ForEach(topSongs, id: \.id) { song in
                            Button { player.play(topSongs, from: topSongs.firstIndex { $0.id == song.id } ?? 0) } label: {
                                Color.clear.aspectRatio(1, contentMode: .fit)
                                    .overlay { Artwork(url: song.coverUrl, radius: 0) }
                                    .clipped()
                            }
                            .buttonStyle(PressScale())
                            .accessibilityLabel("\(song.title), \(song.artist)")
                        }
                    }
                } else {
                    LazyVGrid(columns: cols, spacing: 2) {
                        PhotosPicker(selection: $selectedPhoto, matching: .images) { NewMomentCell(title: newMoment) }
                        ForEach(mine) { m in
                            Button { viewingMoment = m } label: { momentCell(m) }.buttonStyle(PressScale())
                        }
                    }
                    if mine.isEmpty { emptyGrid("Scatta un momento mentre ascolti: i tuoi amici lo vedranno con il brano che suonava.") }
                }
            }
            .padding(.vertical, 16)
        }
        .phonePage()
        .task(id: listening.revision) { await loadListening() }
        .navigationTitle(chat.myProfile.username.isEmpty ? L10n.t("Profilo") : chat.myProfile.username)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L10n.t("Fine")) { dismiss() } } }
        .onChange(of: selectedPhoto) { _, item in
            Task {
                if let data = try? await item?.loadTransferable(type: Data.self) {
                    pickedData = data
                    composerOpen = true
                }
            }
        }
        .sheet(isPresented: $composerOpen) {
            NavigationStack {
                VStack(spacing: 16) {
                    if let d = pickedData, let img = UIImage(data: d) {
                        Image(uiImage: img)
                            .resizable()
                            .scaledToFit()
                            .frame(maxHeight: 300)
                            .clipShape(.rect(cornerRadius: 16))
                    }
                    TextField(L10n.t("A cosa pensi?"), text: $caption)
                        .textFieldStyle(.roundedBorder)
                        .padding(.horizontal)
                    Spacer()
                }
                .padding(.top, 16)
                .navigationTitle(L10n.t("Nuovo momento"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button(L10n.t("Annulla")) { composerOpen = false } }
                    ToolbarItem(placement: .confirmationAction) {
                        Button(L10n.t("Pubblica")) {
                            if let d = pickedData {
                                chat.postMoment(imageData: d, caption: caption, track: player.current)
                            }
                            caption = ""
                            pickedData = nil
                            composerOpen = false
                        }
                    }
                }
            }
        }
        .fullScreenCover(isPresented: $monthOpen) { MonthRecapView() }
        // The root's toasts are behind this sheet.
        .overlay { ToastHost() }
        .fullScreenCover(item: $viewingMoment) { m in
            ZStack(alignment: .topTrailing) {
                Color.black.ignoresSafeArea()
                VStack(spacing: 16) {
                    Spacer()
                    if let img = decodeDataUri(m.imageDataUri) {
                        Image(uiImage: img)
                            .resizable()
                            .scaledToFit()
                            .clipShape(.rect(cornerRadius: 18))
                            .padding(.horizontal, 16)
                    }
                    Text(m.userName).font(.headline).foregroundStyle(.white)
                    if !m.caption.isEmpty {
                        Text(m.caption).font(.subheadline).foregroundStyle(.white.opacity(0.85))
                    }
                    if let s = m.songTitle {
                        Label("\(s) · \(m.songArtist ?? "")", systemImage: "music.note")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(theme.accent)
                    }
                    Spacer()
                }
                Button { viewingMoment = nil } label: {
                    Image(systemName: "xmark")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundStyle(.white)
                        .frame(width: 40, height: 40)
                        .background(.ultraThinMaterial, in: .circle)
                }
                .padding(20)
            }
        }
    }

    /// The most played songs and the hours, from the listening kept for "Il tuo mese".
    private func loadListening() async {
        var ms: [String: (song: Song, ms: Int64)] = [:]
        var total: Int64 = 0
        for month in await listening.store.months() {
            guard let m = await listening.store.load(month) else { continue }
            total += m.listenedMs
            for s in m.songs { ms[s.track.id, default: (s.track, 0)].ms += s.listenedMs }
        }
        topSongs = ms.values.sorted { ($0.ms, $1.song.id) > ($1.ms, $0.song.id) }.prefix(9).map(\.song)
        hours = Int(total / 3_600_000)
    }

    private func stat(_ value: Int?, _ label: String) -> some View {
        VStack(spacing: 0) {
            Text(value.map(String.init) ?? "–").font(.system(size: 18, weight: .bold)).lflyNumeric(value ?? 0)
            Text(L10n.t(label)).font(.system(size: 12))
        }
        .foregroundStyle(theme.ink)
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .combine)
    }

    private func profileButton(_ title: String, mono: Bool = false) -> some View {
        Text(title).font(.system(size: 14, weight: .semibold, design: mono ? .monospaced : .default)).foregroundStyle(theme.ink)
            .lineLimit(1).minimumScaleFactor(0.8)
            .frame(maxWidth: .infinity).frame(height: 38)
            .background(theme.ink.opacity(0.1), in: .rect(cornerRadius: 12))
    }

    private func tabButton(_ i: Int, _ icon: String, _ label: String) -> some View {
        Button { withAnimation(theme.fade(Motion.snappy)) { tab = i } } label: {
            VStack(spacing: 9) {
                HStack(spacing: 6) {
                    Image(systemName: icon).font(.system(size: 14))
                    Text(L10n.t(label)).font(.system(size: 14, weight: .semibold)).lineLimit(1)
                }
                .opacity(tab == i ? 1 : 0.45)
                Rectangle().frame(height: 2).scaleEffect(x: tab == i ? 1 : 0)
            }
            .foregroundStyle(theme.ink)
            .frame(maxWidth: .infinity)
            .padding(.top, 10)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(tab == i ? .isSelected : [])
    }

    private func emptyGrid(_ text: String) -> some View {
        Text(L10n.t(text)).font(.system(size: 13)).foregroundStyle(theme.secondaryInk).multilineTextAlignment(.center)
            .frame(maxWidth: .infinity).padding(.horizontal, 40).padding(.vertical, 36)
    }

    private func momentCell(_ m: ChatMoment) -> some View {
        Color(white: 0.11)
            .aspectRatio(3 / 4, contentMode: .fit)
            // The photo as an overlay: a filling image would otherwise push the cell past its column.
            .overlay { if let img = decodeDataUri(m.imageDataUri) { Image(uiImage: img).resizable().scaledToFill() } }
            .clipped()
            .overlay(alignment: .bottomLeading) {
                if let s = m.songTitle {
                    Label(s, systemImage: "music.note").font(.system(size: 11, weight: .semibold)).foregroundStyle(.white).lineLimit(1)
                        .shadow(radius: 3)
                        .padding(6)
                }
            }
            .contentShape(.rect)
            .accessibilityLabel(m.caption.isEmpty ? L10n.t("Momenti") : m.caption)
    }

    private func listeningCard(_ song: Song) -> some View {
        HStack(spacing: 10) {
            Artwork(url: song.coverUrl, radius: 8).frame(width: 44, height: 44)
            VStack(alignment: .leading, spacing: 0) {
                Text(L10n.t("STA ASCOLTANDO")).font(.system(size: 11, weight: .bold)).tracking(0.6).foregroundStyle(theme.secondaryInk)
                Text(song.title).font(.system(size: 13, weight: .semibold)).foregroundStyle(theme.ink)
                Text(song.artist).font(.system(size: 12)).foregroundStyle(theme.secondaryInk)
            }
            .lineLimit(1)
            Spacer(minLength: 0)
        }
        .padding(8)
        .background(theme.ink.opacity(0.07), in: .rect(cornerRadius: 16))
    }
}

private struct NewMomentCell: View {
    let title: String

    var body: some View {
        LinearGradient(colors: [.chatPink.opacity(0.35), .chatPurple.opacity(0.35)], startPoint: .topLeading, endPoint: .bottomTrailing)
            .aspectRatio(3 / 4, contentMode: .fit)
            .overlay {
                VStack(spacing: 8) {
                    Image(systemName: "camera.fill").font(.system(size: 18)).foregroundStyle(.black)
                        .frame(width: 46, height: 46).background(.white, in: .circle)
                    Text(title).font(.system(size: 13, weight: .bold)).foregroundStyle(.white)
                }
            }
            .contentShape(.rect)
    }
}

// MARK: - Notes & Add Friend & SendToChat Helpers

private struct NoteComposerSheet: View {
    @Environment(ChatStore.self) private var chat
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss

    @State private var text = ""
    @State private var mood = "🎧"
    @State private var includeSong = true

    var body: some View {
        NavigationStack {
            Form {
                Group {
                    Section(L10n.t("Lascia una nota")) {
                        HStack(spacing: 10) {
                            ForEach(["🎧", "🔥", "✨", "☕", "🌙", "🎸", "💀", "❤️"], id: \.self) { m in
                                Button { mood = m } label: {
                                    Text(m)
                                        .font(.title2)
                                        .padding(6)
                                        .background(mood == m ? theme.accent.opacity(0.25) : .clear, in: .circle)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        TextField(L10n.t("A cosa pensi?"), text: $text)
                    }
                    if let song = player.current {
                        Section {
                            Toggle(isOn: $includeSong) {
                                Label("\(song.title) – \(song.artist)", systemImage: "music.note")
                            }
                        }
                    }
                }
                .listRowBackground(theme.glassTint)
            }
            .phonePage()
            .tint(theme.accent)
            .navigationTitle(L10n.t("La tua nota"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L10n.t("Annulla")) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L10n.t("Condividi")) {
                        chat.postNote(text: text, track: includeSong ? player.current : nil, mood: mood)
                        dismiss()
                    }
                }
            }
        }
        .presentationDetents([.medium])
    }
}

private struct NoteViewerSheet: View {
    @Environment(ChatStore.self) private var chat
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss

    let note: ChatNote
    let onOpenChat: (String) -> Void
    let onOpenProfile: (String) -> Void
    @State private var reply = ""

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                Button { onOpenProfile(note.userId) } label: {
                    VStack(spacing: 16) {
                        ChatAvatar(name: note.userName, url: note.avatarUrl, seed: note.userId, size: 78, ring: true)
                        Text(note.userName).font(.title3.bold())
                    }
                }
                .buttonStyle(PressScale())
                .disabled(note.userId == chat.myProfile.id)
                Text("\(note.mood) \(note.text)")
                    .font(.title3)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal)

                if let s = note.songTitle {
                    Label("\(s) · \(note.songArtist ?? "")", systemImage: "music.note")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(theme.accent)
                }

                HStack {
                    TextField(L10n.t("Messaggio"), text: $reply)
                        .textFieldStyle(.roundedBorder)
                    Button(L10n.t("Invia")) {
                        let clean = reply.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard !clean.isEmpty else { return }
                        if let t = chat.threads.first(where: { $0.peer.id == note.userId }) {
                            chat.sendMessage(threadId: t.id, text: "Nota: \(note.text)\n\(clean)")
                            onOpenChat(t.id)
                        } else {
                            dismiss()
                        }
                    }
                    .buttonStyle(.borderedProminent)
                }
                .padding(.horizontal)
                Spacer()
            }
            .padding(.top, 24)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L10n.t("Chiudi")) { dismiss() } } }
        }
        .presentationDetents([.medium])
    }
}

private struct AddFriendSheet: View {
    @Environment(ChatStore.self) private var chat
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss

    @State private var codeOrUser = ""
    @State private var busy = false
    @State private var failed = false
    @State private var scanning = false

    var body: some View {
        NavigationStack {
            List {
                Group {
                    Section(L10n.t("Aggiungi amico")) {
                        TextField("@username o codice amico", text: $codeOrUser)
                            .autocorrectionDisabled()
                            .textInputAutocapitalization(.never)
                        Button {
                            Task { await add() }
                        } label: {
                            HStack {
                                Text(L10n.t("Aggiungi"))
                                Spacer()
                                if busy { ProgressView() }
                            }
                        }
                        .disabled(codeOrUser.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || busy)

                        Button { scanning = true } label: {
                            Label(L10n.t("Scansiona QR"), systemImage: "qrcode.viewfinder")
                        }
                    }

                    Section(L10n.t("Il tuo codice amico")) {
                        VStack(spacing: 12) {
                            if let qr = Self.qr("lfly://friend?code=\(chat.myFriendCode)") {
                                Image(uiImage: qr)
                                    .interpolation(.none)
                                    .resizable()
                                    .frame(width: 160, height: 160)
                                    .padding(10)
                                    .background(.white, in: .rect(cornerRadius: 12))
                            }
                            Text(chat.myFriendCode)
                                .font(.title2.monospaced().bold())
                                .textSelection(.enabled)
                            Button(L10n.t("Copia codice")) {
                                UIPasteboard.general.string = chat.myFriendCode
                            }
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                    }
                }
                .listRowBackground(theme.glassTint)
            }
            .phonePage()
            .tint(theme.accent)
            .navigationTitle(L10n.t("Aggiungi amico"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L10n.t("Chiudi")) { dismiss() } } }
            .alert("LFly", isPresented: $failed) {
                Button(L10n.t("OK"), role: .cancel) {}
            } message: {
                Text("Nessun account LFly con questo codice.")
            }
            .sheet(isPresented: $scanning) {
                QRScannerSheet { scanned in
                    scanning = false
                    if let url = URLComponents(string: scanned),
                       let code = url.queryItems?.first(where: { $0.name == "code" })?.value {
                        codeOrUser = code
                    } else {
                        codeOrUser = scanned
                    }
                    Task { await add() }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }

    private func add() async {
        busy = true
        let ok = await chat.addFriend(codeOrUsername: codeOrUser.trimmingCharacters(in: .whitespacesAndNewlines))
        busy = false
        if ok { dismiss() } else { failed = true }
    }

    private static func qr(_ text: String) -> UIImage? {
        let f = CIFilter.qrCodeGenerator()
        f.message = Data(text.utf8)
        f.correctionLevel = "M"
        guard let out = f.outputImage, let cg = CIContext().createCGImage(out, from: out.extent) else { return nil }
        return UIImage(cgImage: cg)
    }
}

extension Color {
    static let chatPurple = Color(red: 0xA6 / 255, green: 0x6B / 255, blue: 1)
    static let onlineGreen = Color(red: 0x2E / 255, green: 0xD5 / 255, blue: 0x73 / 255)
    /// This listener's own bubbles.
    static let chatMine = LinearGradient(colors: [chatPurple, chatPink], startPoint: .topLeading, endPoint: .bottomTrailing)
}

extension ShapeStyle where Self == Color {
    static var chatPink: Color { .init(red: 1, green: 0x6B / 255, blue: 0x9A / 255) }
}

/// A photo, or the initial on a colour of its own; with [ring] the gradient of who left a note or is listening.
struct ChatAvatar: View {
    let name: String
    let url: String?
    /// Decides the colour behind the initial, the same as on the phone.
    let seed: String
    let size: CGFloat
    var ring = false

    var body: some View {
        let line: CGFloat = size >= 60 ? 3 : 2
        ZStack {
            if let url, let photo = decodeDataUri(url) {
                Image(uiImage: photo).resizable().scaledToFill()
            } else if let url, !url.isEmpty {
                Artwork(url: url, radius: size / 2)
            } else {
                // Java's String.hashCode, then hsl(hue, 45%, 42%).
                let hash = seed.utf16.reduce(Int32(0)) { $0 &* 31 &+ Int32($1) }
                Color(hue: Double(Int(hash & 0x7FFF_FFFF) % 360) / 360, saturation: 0.6207, brightness: 0.609)
                    .overlay {
                        Text(name.isEmpty ? "?" : name.prefix(1).uppercased())
                            .font(.system(size: size / 2.5, weight: .bold))
                            .foregroundStyle(.white)
                    }
            }
        }
        .clipShape(.circle)
        .padding(ring ? line + 2 : 0)
        .overlay {
            if ring {
                Circle().strokeBorder(LinearGradient(colors: [.chatPink, .chatPurple, Color(red: 0x6B / 255, green: 1, blue: 0xD8 / 255)],
                                                     startPoint: .topLeading, endPoint: .bottomTrailing), lineWidth: line)
            }
        }
        .frame(width: size, height: size)
    }
}

func decodeDataUri(_ uri: String) -> UIImage? {
    if let range = uri.range(of: "base64,"),
       let data = Data(base64Encoded: String(uri[range.upperBound...])) {
        return UIImage(data: data)
    }
    return nil
}
