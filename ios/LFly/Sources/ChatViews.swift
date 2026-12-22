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
    @Namespace private var chipsNS

    init(conversationOpen: Binding<Bool> = .constant(false)) {
        _conversationOpen = conversationOpen
    }

    private var visibleThreads: [ChatThread] {
        let q = search.trimmingCharacters(in: .whitespacesAndNewlines)
        return chat.threads.filter { t in
            let matchesFilter: Bool = switch filter {
            case .all: true
            case .unread: t.unreadCount > 0
            case .online: t.peer.isOnline
            }
            guard matchesFilter else { return false }
            if q.isEmpty { return true }
            return t.peer.name.localizedCaseInsensitiveContains(q)
                || t.peer.username.localizedCaseInsensitiveContains(q)
                || t.lastText.localizedCaseInsensitiveContains(q)
        }
    }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 14) {
                headerRow

                if !chat.isSignedIn && !chat.isDemoMode {
                    setupBanner
                }

                searchBar
                filterChips
                notesRail
                threadsSection
            }
            .padding(.bottom, 24)
        }
        .scrollIndicators(.hidden)
        .toolbar(.hidden, for: .navigationBar)
        .navigationDestination(item: $selectedThreadId) { tid in
            ChatConversationView(threadId: tid)
                .onAppear { conversationOpen = true }
                .onDisappear { conversationOpen = false }
        }
        .sheet(isPresented: $addFriendOpen) { AddFriendSheet() }
        .sheet(isPresented: $profileOpen) { NavigationStack { ChatProfileView() } }
        .sheet(isPresented: $myNoteComposerOpen) { NoteComposerSheet() }
        .sheet(item: $viewingNote) { note in
            NoteViewerSheet(note: note) { threadId in
                viewingNote = nil
                selectedThreadId = threadId
            }
        }
        .task {
            chat.loadFromFirestoreIfSignedIn()
        }
    }

    private var headerRow: some View {
        HStack(spacing: 10) {
            Text(L10n.t("Chat"))
                .font(.system(size: 34, weight: .bold))
                .tracking(-0.7)
                .foregroundStyle(theme.ink)
            Spacer()
            GlassEffectContainer(spacing: 8) {
                HStack(spacing: 8) {
                    Button { addFriendOpen = true } label: {
                        Image(systemName: "person.badge.plus")
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(theme.ink)
                            .frame(width: 38, height: 38)
                            .phoneGlassCircle(interactive: true)
                    }
                    .accessibilityLabel(L10n.t("Aggiungi amico"))

                    Button { profileOpen = true } label: {
                        ZStack {
                            if let avatar = chat.myProfile.avatarUrl {
                                Artwork(url: avatar, radius: 19)
                            } else {
                                Image(systemName: "person.crop.circle.fill")
                                    .font(.system(size: 18))
                                    .foregroundStyle(theme.accent)
                            }
                        }
                        .frame(width: 38, height: 38)
                        .clipShape(.circle)
                        .phoneGlassCircle(interactive: true)
                    }
                    .accessibilityLabel(L10n.t("Profilo"))
                }
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, Phone.gutter)
        .padding(.top, 12)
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
        .phoneGlass(radius: 20)
        .padding(.horizontal, Phone.gutter)
    }

    private var searchBar: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass").foregroundStyle(theme.secondaryInk)
            TextField("", text: $search, prompt: Text(L10n.t("Cerca")).foregroundStyle(theme.tertiaryInk))
                .foregroundStyle(theme.ink)
                .autocorrectionDisabled()
            if !search.isEmpty {
                Button { search = "" } label: {
                    Image(systemName: "xmark.circle.fill").foregroundStyle(theme.secondaryInk)
                }
            }
        }
        .padding(.horizontal, 14)
        .frame(height: 44)
        .phoneGlassCapsule(interactive: false)
        .padding(.horizontal, Phone.gutter)
    }

    private var filterChips: some View {
        HStack(spacing: 8) {
            filterChip(.all, title: L10n.t("Tutte"))
            filterChip(.unread, title: L10n.t("Non lette"))
            filterChip(.online, title: L10n.t("Online"))
        }
        .padding(.horizontal, Phone.gutter)
    }

    private func filterChip(_ f: ChatFilter, title: String) -> some View {
        let on = filter == f
        return Button { withAnimation(theme.fade(Motion.snappy)) { filter = f } } label: {
            Text(title)
                .font(.system(size: 13.5, weight: on ? .semibold : .medium))
                .foregroundStyle(on ? theme.onAccent : theme.ink)
                .padding(.horizontal, 14)
                .frame(height: 34)
                .background { SlidingChipBackground(on: on, id: "chatFilter", namespace: chipsNS, place: title) }
        }
        .buttonStyle(PressScale())
        .sensoryFeedback(.selection, trigger: on) { _, now in now }
    }

    // MARK: 24h Notes Rail

    private var notesRail: some View {
        ScrollView(.horizontal) {
            LazyHStack(alignment: .top, spacing: 14) {
                Button { myNoteComposerOpen = true } label: {
                    VStack(spacing: 6) {
                        ZStack(alignment: .top) {
                            ChatAvatar(name: chat.myProfile.name, url: chat.myProfile.avatarUrl, size: 64)
                                .padding(.top, 18)
                                .overlay(alignment: .bottomTrailing) {
                                    Image(systemName: "plus.circle.fill")
                                        .font(.system(size: 20))
                                        .foregroundStyle(theme.accent)
                                        .background(Circle().fill(theme.isLight ? .white : .black))
                                }

                            let mine = chat.notes.first { $0.userId == chat.myProfile.id }
                            let bubbleText = mine.map { "\($0.mood) \($0.text.isEmpty ? ($0.songTitle ?? "") : $0.text)" }
                                ?? player.current?.title
                                ?? L10n.t("La tua nota")

                            Text(bubbleText)
                                .font(.system(size: 11, weight: .medium))
                                .foregroundStyle(theme.ink)
                                .lineLimit(2)
                                .padding(.horizontal, 9)
                                .padding(.vertical, 5)
                                .frame(maxWidth: 92)
                                .phoneGlass(radius: 12)
                        }
                        Text(L10n.t("La tua nota"))
                            .font(.system(size: 12))
                            .foregroundStyle(theme.secondaryInk)
                            .lineLimit(1)
                    }
                    .frame(width: 84)
                }
                .buttonStyle(PressScale())

                ForEach(chat.notes.filter { $0.userId != chat.myProfile.id }) { note in
                    Button { viewingNote = note } label: {
                        VStack(spacing: 6) {
                            ZStack(alignment: .top) {
                                ChatAvatar(name: note.userName, url: note.avatarUrl, size: 64, ringColor: theme.accent)
                                    .padding(.top, 18)
                                Text("\(note.mood) \(note.text.isEmpty ? (note.songTitle ?? "") : note.text)")
                                    .font(.system(size: 11, weight: .medium))
                                    .foregroundStyle(theme.ink)
                                    .lineLimit(2)
                                    .padding(.horizontal, 9)
                                    .padding(.vertical, 5)
                                    .frame(maxWidth: 92)
                                    .phoneGlass(radius: 12)
                            }
                            Text(note.userName)
                                .font(.system(size: 12, weight: .medium))
                                .foregroundStyle(theme.ink)
                                .lineLimit(1)
                        }
                        .frame(width: 84)
                    }
                    .buttonStyle(PressScale())
                    .transition(theme.transition(.lflyPop))
                }
            }
            .animation(theme.fade(Motion.smooth), value: chat.notes.map(\.id))
            .padding(.horizontal, Phone.gutter)
            .padding(.vertical, 4)
        }
        .scrollIndicators(.hidden)
    }

    // MARK: Threads List

    @ViewBuilder
    private var threadsSection: some View {
        if visibleThreads.isEmpty {
            VStack(spacing: 8) {
                Image(systemName: "bubble.left.and.bubble.right")
                    .font(.system(size: 32))
                    .foregroundStyle(theme.accent)
                    .lflyBounce(filter)
                Text(L10n.t("Nessuna conversazione"))
                    .font(.headline)
                    .foregroundStyle(theme.ink)
                Text(L10n.t("Aggiungi un amico con il suo codice LFly e mandagli brani e messaggi."))
                    .font(.subheadline)
                    .foregroundStyle(theme.secondaryInk)
                    .multilineTextAlignment(.center)
                Button { addFriendOpen = true } label: {
                    Label(L10n.t("Aggiungi amico"), systemImage: "person.badge.plus")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(theme.onAccent)
                        .padding(.horizontal, 16)
                        .frame(height: 38)
                        .background(theme.accent, in: .capsule)
                }
                .buttonStyle(PressScale())
                .padding(.top, 4)
            }
            .frame(maxWidth: .infinity)
            .padding(20)
            .phoneGlass(radius: 22)
            .padding(.horizontal, Phone.gutter)
            .padding(.top, 12)
            .transition(theme.transition(.lflyAppear))
        } else {
            LazyVStack(spacing: 0) {
                ForEach(Array(visibleThreads.enumerated()), id: \.element.id) { idx, thread in
                    threadRow(thread)
                    if idx < visibleThreads.count - 1 {
                        Divider().overlay(theme.glassBorder).padding(.leading, Phone.gutter + 54 + 12)
                    }
                }
            }
            // A new message bumps its thread to the top: rows slide instead of jumping.
            .animation(theme.fade(Motion.smooth), value: visibleThreads.map(\.id))
            .transition(theme.transition(.lflyLift))
        }
    }

    @ViewBuilder
    private func threadRow(_ thread: ChatThread) -> some View {
        Button { selectedThreadId = thread.id } label: {
            HStack(spacing: 12) {
                ZStack(alignment: .bottomTrailing) {
                    ChatAvatar(name: thread.peer.name, url: thread.peer.avatarUrl, size: 54)
                    if thread.peer.isOnline {
                        Circle()
                            .fill(Color(red: 0x2E / 255, green: 0xD5 / 255, blue: 0x73 / 255))
                            .frame(width: 14, height: 14)
                            .overlay(Circle().strokeBorder(theme.isLight ? .white : .black, lineWidth: 2))
                            .transition(theme.transition(.lflyPop))
                    }
                }
                .animation(theme.fade(Motion.snappy), value: thread.peer.isOnline)

                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 6) {
                        Text(thread.peer.name)
                            .font(.system(size: 16, weight: thread.unreadCount > 0 ? .bold : .semibold))
                            .foregroundStyle(theme.ink)
                            .lineLimit(1)
                        if thread.e2eEnabled {
                            Image(systemName: "lock.fill")
                                .font(.system(size: 10))
                                .foregroundStyle(theme.accent)
                        }
                        Spacer()
                        Text(relativeTime(ms: thread.lastAtMs))
                            .font(.system(size: 12))
                            .foregroundStyle(theme.tertiaryInk)
                    }

                    HStack(spacing: 6) {
                        if let songTitle = thread.peer.currentSongTitle, !songTitle.isEmpty {
                            Label(L10n.tf("Sta ascoltando %@", songTitle), systemImage: "waveform")
                                .font(.system(size: 13, weight: .medium))
                                .foregroundStyle(theme.accent)
                                .lineLimit(1)
                        } else {
                            let msgWeight: Font.Weight = thread.unreadCount > 0 ? .semibold : .regular
                            let msgColor = thread.unreadCount > 0 ? theme.ink : theme.secondaryInk
                            Text(thread.lastText)
                                .font(.system(size: 13.5, weight: msgWeight))
                                .foregroundStyle(msgColor)
                                .lineLimit(1)
                        }
                        Spacer()
                        if thread.unreadCount > 0 {
                            Text("\(thread.unreadCount)")
                                .font(.system(size: 11, weight: .bold))
                                .foregroundStyle(theme.onAccent)
                                .lflyNumeric(thread.unreadCount)
                                .padding(.horizontal, 7)
                                .frame(minWidth: 22, minHeight: 22)
                                .background(theme.accent, in: .capsule)
                                .transition(theme.transition(.lflyPop))
                        }
                    }
                    .animation(theme.fade(Motion.snappy), value: thread.unreadCount > 0)
                }
            }
            .padding(.horizontal, Phone.gutter)
            .padding(.vertical, 10)
            .contentShape(.rect)
        }
        .buttonStyle(PressScale(scale: Motion.rowPressScale, highlight: theme.pressHighlight))
    }

    private func relativeTime(ms: Int64) -> String {
        let diff = max(0, Int64(Date().timeIntervalSince1970 * 1000) - ms) / 1000
        if diff < 60 { return "ora" }
        if diff < 3600 { return "\(diff / 60)m" }
        if diff < 86400 { return "\(diff / 3600)h" }
        return "\(diff / 86400)g"
    }
}

// MARK: - ChatConversationView

struct ChatConversationView: View {
    @Environment(ChatStore.self) private var chat
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme

    let threadId: String
    @State private var draft = ""
    @State private var replyingTo: ChatMessage?
    @State private var infoOpen = false
    @State private var jamSheetOpen = false
    @State private var attachSongOpen = false
    /// Messages already on screen: only a few new ones animate in (not a whole thread loading at once).
    @State private var shownCount = 0
    /// Per-message double-tap count, for the heart burst.
    @State private var heartBursts: [String: Int] = [:]
    @State private var sentCount = 0

    private var thread: ChatThread? {
        chat.threads.first { $0.id == threadId }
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
                        LazyVStack(spacing: 10) {
                            ForEach(thread.messages) { msg in
                                let mine = msg.fromUid == chat.myProfile.id || msg.fromUid == "me"
                                messageBubble(msg, thread: thread)
                                    .id(msg.id)
                                    .transition(theme.transition(.asymmetric(
                                        insertion: .scale(scale: Motion.bubbleEnterScale, anchor: mine ? .bottomTrailing : .bottomLeading).combined(with: .opacity),
                                        removal: .opacity
                                    )))
                            }
                        }
                        .animation(fewNew ? theme.fade(Motion.bouncy) : nil, value: thread.messages.count)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 12)
                    }
                    .scrollDismissesKeyboard(.interactively)
                    .onChange(of: thread.messages.count, initial: true) { _, count in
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
                            ChatAvatar(name: peer.name, url: peer.avatarUrl, size: 30)
                            VStack(alignment: .leading, spacing: 1) {
                                Text(peer.name)
                                    .font(.system(size: 15, weight: .semibold))
                                    .foregroundStyle(theme.ink)
                                if let song = peer.currentSongTitle, !song.isEmpty {
                                    Text(L10n.tf("Sta ascoltando %@", song))
                                        .font(.system(size: 11))
                                        .foregroundStyle(theme.accent)
                                        .lineLimit(1)
                                } else {
                                    Text(peer.isOnline ? L10n.t("Online") : "@\(peer.username)")
                                        .font(.system(size: 11))
                                        .foregroundStyle(theme.secondaryInk)
                                }
                            }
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
                    Image(systemName: chat.activeJam?.threadId == threadId ? "person.2.wave.2.fill" : "headphones")
                        .foregroundStyle(chat.activeJam?.threadId == threadId ? theme.accent : theme.ink)
                }
                Button { infoOpen = true } label: {
                    Image(systemName: "info.circle")
                }
            }
        }
        .onAppear { chat.openThread(threadId) }
        .sheet(isPresented: $infoOpen) {
            if let thread { ChatInfoSheet(thread: thread) }
        }
        .sheet(isPresented: $jamSheetOpen) {
            JamSheet(threadId: threadId)
        }
    }

    private func jamBanner(_ jam: ChatJamState) -> some View {
        Button { jamSheetOpen = true } label: {
            HStack(spacing: 10) {
                Image(systemName: "person.2.wave.2.fill")
                    .foregroundStyle(theme.onAccent)
                VStack(alignment: .leading, spacing: 1) {
                    HStack(spacing: 4) {
                        Circle().fill(theme.onAccent).frame(width: 5, height: 5)
                            .lflyLivePulse()
                        Text(L10n.t("JAM LIVE"))
                            .font(.system(size: 10, weight: .black))
                            .tracking(0.8)
                            .foregroundStyle(theme.onAccent.opacity(0.85))
                    }
                    Text("\(jam.trackTitle) · \(jam.trackArtist)")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(theme.onAccent)
                        .lineLimit(1)
                }
                Spacer()
                Text(L10n.t("Jam"))
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(theme.accent)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(theme.onAccent, in: .capsule)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 9)
            .background(theme.accent, in: .rect(cornerRadius: 16))
            .padding(.horizontal, 12)
            .padding(.top, 6)
        }
        .buttonStyle(PressScale())
    }

    private func messageBubble(_ msg: ChatMessage, thread: ChatThread) -> some View {
        let mine = msg.fromUid == chat.myProfile.id || msg.fromUid == "me"
        let hearted = !msg.hearts.isEmpty

        return HStack {
            if mine { Spacer(minLength: 48) }

            VStack(alignment: mine ? .trailing : .leading, spacing: 4) {
                if let reply = msg.replyToText, !reply.isEmpty {
                    Text(reply)
                        .font(.caption)
                        .foregroundStyle(theme.secondaryInk)
                        .lineLimit(2)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(theme.glassTint, in: .rect(cornerRadius: 10))
                }

                VStack(alignment: .leading, spacing: 8) {
                    if let uri = msg.imageDataUri, let img = decodeDataUri(uri) {
                        Image(uiImage: img)
                            .resizable()
                            .scaledToFill()
                            .frame(maxWidth: 220, maxHeight: 220)
                            .clipShape(.rect(cornerRadius: 14))
                    }

                    if let track = msg.track {
                        Button { player.play([track]) } label: {
                            HStack(spacing: 10) {
                                Artwork(url: track.coverUrl, radius: 8).frame(width: 46, height: 46)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(track.title)
                                        .font(.system(size: 14, weight: .semibold))
                                        .foregroundStyle(mine ? theme.onAccent : theme.ink)
                                        .lineLimit(1)
                                    Text(track.artist)
                                        .font(.system(size: 12))
                                        .foregroundStyle(mine ? theme.onAccent.opacity(0.75) : theme.secondaryInk)
                                        .lineLimit(1)
                                }
                                Image(systemName: "play.circle.fill")
                                    .font(.system(size: 22))
                                    .foregroundStyle(mine ? theme.onAccent : theme.accent)
                            }
                            .padding(8)
                            .background((mine ? Color.black.opacity(0.14) : theme.glassTint), in: .rect(cornerRadius: 12))
                        }
                        .buttonStyle(.plain)
                    }

                    if let plTitle = msg.playlistTitle, !plTitle.isEmpty {
                        HStack(spacing: 8) {
                            Image(systemName: "music.note.list")
                                .foregroundStyle(mine ? theme.onAccent : theme.accent)
                            Text(plTitle)
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(mine ? theme.onAccent : theme.ink)
                        }
                        .padding(8)
                        .background((mine ? Color.black.opacity(0.14) : theme.glassTint), in: .rect(cornerRadius: 12))
                    }

                    if !msg.text.isEmpty {
                        Text(msg.text)
                            .font(.system(size: 15))
                            .foregroundStyle(mine ? theme.onAccent : theme.ink)
                    }

                    HStack(spacing: 4) {
                        if msg.isE2e {
                            Image(systemName: "lock.fill").font(.system(size: 9))
                        }
                        Text(Date(timeIntervalSince1970: Double(msg.sentAtMs) / 1000).formatted(date: .omitted, time: .shortened))
                            .font(.system(size: 10))
                    }
                    .foregroundStyle(mine ? theme.onAccent.opacity(0.65) : theme.tertiaryInk)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 9)
                .background(mine ? AnyShapeStyle(theme.accent) : AnyShapeStyle(theme.glassTint), in: .rect(cornerRadius: 18))
                .overlay(
                    RoundedRectangle(cornerRadius: 18)
                        .strokeBorder(mine ? Color.clear : theme.glassBorder, lineWidth: 0.7)
                )
                .lflyHeartBurst(heartBursts[msg.id, default: 0])
                .onTapGesture(count: 2) {
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    if !hearted { heartBursts[msg.id, default: 0] += 1 }
                    chat.toggleHeart(threadId: thread.id, messageId: msg.id)
                }
                .contextMenu {
                    Button { withAnimation(theme.fade(Motion.snappy)) { replyingTo = msg } } label: { Label("Rispondi", systemImage: "arrowshape.turn.up.left") }
                    Button { chat.toggleHeart(threadId: thread.id, messageId: msg.id) } label: {
                        Label(L10n.t("Mi piace"), systemImage: "heart")
                    }
                    Menu("Reazioni") {
                        ForEach(["❤️", "🔥", "😂", "😮", "👏"], id: \.self) { emoji in
                            Button(emoji) { chat.react(threadId: thread.id, messageId: msg.id, emoji: emoji) }
                        }
                    }
                    if !msg.text.isEmpty {
                        Button { UIPasteboard.general.string = msg.text } label: { Label("Copia", systemImage: "doc.on.doc") }
                    }
                }

                if hearted || !msg.reactions.isEmpty {
                    HStack(spacing: 4) {
                        if hearted {
                            Text("❤️ \(msg.hearts.count > 1 ? "\(msg.hearts.count)" : "")")
                                .font(.caption2)
                        }
                        ForEach(Array(Set(msg.reactions.values)), id: \.self) { emoji in
                            Text(emoji).font(.caption2)
                        }
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .phoneGlassCapsule(interactive: false)
                    .transition(theme.transition(.lflyPop))
                }
            }
            .animation(theme.fade(Motion.bouncy), value: hearted || !msg.reactions.isEmpty)

            if !mine { Spacer(minLength: 48) }
        }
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

            HStack(spacing: 8) {
                if let current = player.current {
                    Button {
                        chat.sendMessage(threadId: thread.id, text: "", track: current, playlistTitle: nil, replyTo: replyingTo)
                        replyingTo = nil
                    } label: {
                        Image(systemName: "music.note")
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(theme.accent)
                            .frame(width: 38, height: 38)
                            .phoneGlassCircle(interactive: true)
                    }
                    .accessibilityLabel("Condividi il brano in riproduzione")
                }

                TextField("", text: $draft, prompt: Text(L10n.t("Messaggio")).foregroundStyle(theme.tertiaryInk))
                    .foregroundStyle(theme.ink)
                    .padding(.horizontal, 14)
                    .frame(height: 40)
                    .phoneGlassCapsule(interactive: false)
                    .onSubmit { send(threadId: thread.id) }

                Button { send(threadId: thread.id) } label: {
                    Image(systemName: "paperplane.fill")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(theme.onAccent)
                        .lflyBounce(sentCount)
                        .frame(width: 38, height: 38)
                        .background(theme.accent, in: .circle)
                }
                .buttonStyle(PressScale(scale: Motion.glyphPressScale))
                .disabled(draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                .animation(theme.fade(Motion.crossfade), value: draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                .sensoryFeedback(.impact(weight: .light), trigger: sentCount)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
        }
        .animation(theme.fade(Motion.snappy), value: replyingTo?.id)
        .background(.ultraThinMaterial)
    }

    private func send(threadId: String) {
        let clean = draft.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return }
        chat.sendMessage(threadId: threadId, text: clean, track: nil, playlistTitle: nil, replyTo: replyingTo)
        sentCount += 1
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

    var body: some View {
        NavigationStack {
            List {
                Section {
                    HStack(spacing: 14) {
                        ChatAvatar(name: thread.peer.name, url: thread.peer.avatarUrl, size: 58)
                        VStack(alignment: .leading, spacing: 3) {
                            Text(thread.peer.name).font(.headline)
                            Text("@\(thread.peer.username)").font(.subheadline).foregroundStyle(.secondary)
                            if !thread.peer.bio.isEmpty {
                                Text(thread.peer.bio).font(.caption).foregroundStyle(.secondary)
                            }
                        }
                    }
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
                        Label(thread.muted ? "Attiva notifiche" : "Silenzia", systemImage: thread.muted ? "bell.fill" : "bell.slash.fill")
                    }
                }
            }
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
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss

    @State private var selectedPhoto: PhotosPickerItem?
    @State private var caption = ""
    @State private var pickedData: Data?
    @State private var composerOpen = false
    @State private var viewingMoment: ChatMoment?
    @State private var monthOpen = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                HStack(spacing: 16) {
                    ChatAvatar(name: chat.myProfile.name, url: chat.myProfile.avatarUrl, size: 74, ringColor: theme.accent)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(chat.myProfile.name)
                            .font(.system(size: 22, weight: .bold))
                            .foregroundStyle(theme.ink)
                        Text("@\(chat.myProfile.username)")
                            .font(.subheadline)
                            .foregroundStyle(theme.secondaryInk)
                        if !chat.myProfile.bio.isEmpty {
                            Text(chat.myProfile.bio).font(.caption).foregroundStyle(theme.secondaryInk)
                        }
                    }
                }
                .padding(.horizontal, Phone.gutter)

                if !chat.myProfile.favoriteArtists.isEmpty {
                    ScrollView(.horizontal) {
                        HStack(spacing: 8) {
                            ForEach(chat.myProfile.favoriteArtists, id: \.self) { a in
                                Text(a)
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundStyle(theme.ink)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6)
                                    .phoneGlassCapsule(interactive: false)
                            }
                        }
                        .padding(.horizontal, Phone.gutter)
                    }
                    .scrollIndicators(.hidden)
                }

                // Friend code card
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L10n.t("Il tuo codice amico")).font(.caption).foregroundStyle(theme.secondaryInk)
                        Text(chat.myFriendCode).font(.title3.monospaced().bold()).foregroundStyle(theme.ink)
                    }
                    Spacer()
                    Button {
                        UIPasteboard.general.string = chat.myFriendCode
                    } label: {
                        Label(L10n.t("Copia codice"), systemImage: "doc.on.doc")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(theme.onAccent)
                            .padding(.horizontal, 12)
                            .frame(height: 34)
                            .background(theme.accent, in: .capsule)
                    }
                    .buttonStyle(.plain)
                }
                .padding(14)
                .phoneGlass(radius: 18)
                .padding(.horizontal, Phone.gutter)

                Button { monthOpen = true } label: {
                    Text(L10n.t("Il tuo mese"))
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(theme.ink)
                        .frame(maxWidth: .infinity)
                        .frame(height: 38)
                        .background(theme.ink.opacity(0.1), in: .rect(cornerRadius: 12))
                }
                .buttonStyle(PressScale())
                .padding(.horizontal, Phone.gutter)

                // Moments 3:4 grid
                // Read on the main actor here: PhotosPicker's label closure is Sendable.
                let momentsAccent = theme.accent
                HStack {
                    Text(L10n.t("Momenti"))
                        .font(.system(size: 20, weight: .bold))
                        .foregroundStyle(theme.ink)
                    Spacer()
                    PhotosPicker(selection: $selectedPhoto, matching: .images) {
                        Label(L10n.t("Nuovo momento"), systemImage: "camera.fill")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(momentsAccent)
                    }
                }
                .padding(.horizontal, Phone.gutter)

                let cols = [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)]
                LazyVGrid(columns: cols, spacing: 10) {
                    ForEach(chat.moments) { m in
                        Button { viewingMoment = m } label: {
                            ZStack(alignment: .bottomLeading) {
                                if let img = decodeDataUri(m.imageDataUri) {
                                    Image(uiImage: img)
                                        .resizable()
                                        .scaledToFill()
                                } else {
                                    Rectangle().fill(theme.glassTint)
                                }
                                LinearGradient(colors: [.clear, .black.opacity(0.75)], startPoint: .center, endPoint: .bottom)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(m.userName).font(.caption2.bold()).foregroundStyle(.white)
                                    if let s = m.songTitle {
                                        Text(s).font(.caption2).foregroundStyle(.white.opacity(0.8)).lineLimit(1)
                                    }
                                }
                                .padding(8)
                            }
                            .aspectRatio(3 / 4, contentMode: .fit)
                            .clipShape(.rect(cornerRadius: 14))
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, Phone.gutter)
            }
            .padding(.vertical, 16)
        }
        .phonePage()
        .navigationTitle(L10n.t("Profilo"))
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
    @State private var reply = ""

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                ChatAvatar(name: note.userName, url: note.avatarUrl, size: 78, ringColor: theme.accent)
                Text(note.userName).font(.title3.bold())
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
                            chat.sendMessage(threadId: t.id, text: "Nota: \(note.text)\n\(clean)", track: nil, playlistTitle: nil, replyTo: nil)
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

/// Reusable sheet to share a song or playlist straight to a friend in Chat.
struct SendToChatSheet: View {
    @Environment(ChatStore.self) private var chat
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss

    let track: Song?
    let playlist: LocalPlaylist?

    var body: some View {
        NavigationStack {
            List {
                if chat.threads.isEmpty {
                    ContentUnavailableView(
                        L10n.t("Nessuna conversazione"),
                        systemImage: "bubble.left.and.bubble.right",
                        description: Text(L10n.t("Aggiungi un amico con il suo codice LFly e mandagli brani e messaggi."))
                    )
                } else {
                    ForEach(chat.threads) { t in
                        Button {
                            chat.sendMessage(
                                threadId: t.id,
                                text: "",
                                track: track,
                                playlistTitle: playlist?.name,
                                replyTo: nil
                            )
                            dismiss()
                        } label: {
                            HStack(spacing: 12) {
                                ChatAvatar(name: t.peer.name, url: t.peer.avatarUrl, size: 42)
                                VStack(alignment: .leading) {
                                    Text(t.peer.name).font(.headline)
                                    Text("@\(t.peer.username)").font(.caption).foregroundStyle(.secondary)
                                }
                                Spacer()
                                Image(systemName: "paperplane.fill").foregroundStyle(theme.accent)
                            }
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .navigationTitle(L10n.t("Invia in Chat"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L10n.t("Annulla")) { dismiss() } } }
        }
        .presentationDetents([.medium])
    }
}

private struct ChatAvatar: View {
    let name: String
    let url: String?
    let size: CGFloat
    var ringColor: Color? = nil

    var body: some View {
        ZStack {
            if let url, !url.isEmpty {
                Artwork(url: url, radius: size / 2)
            } else {
                Circle()
                    .fill(Color.secondary.opacity(0.28))
                    .overlay(
                        Text(String(name.prefix(1)).uppercased())
                            .font(.system(size: size * 0.42, weight: .bold))
                            .foregroundStyle(.white)
                    )
            }
        }
        .frame(width: size, height: size)
        .clipShape(.circle)
        .overlay {
            if let ringColor {
                Circle().strokeBorder(ringColor, lineWidth: 2)
            }
        }
    }
}

private func decodeDataUri(_ uri: String) -> UIImage? {
    if let range = uri.range(of: "base64,"),
       let data = Data(base64Encoded: String(uri[range.upperBound...])) {
        return UIImage(data: data)
    }
    return nil
}
