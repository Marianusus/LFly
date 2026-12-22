import SwiftUI

/// A friend's profile, laid out as the phone's ChatProfileScreen: photo and numbers, name and bio,
/// what they are listening to, the buttons, then the most played songs in a grid. The songs show
/// only when they share their listening.
struct FriendProfileView: View {
    @Environment(AppModel.self) private var model
    @Environment(ChatStore.self) private var chat
    @Environment(Player.self) private var player
    @Environment(ListeningLog.self) private var listeningLog
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss

    let uid: String
    /// Opened from the conversation with them: "Message" goes back to it.
    var fromConversation = false
    var conversationOpen: Binding<Bool> = .constant(false)

    @State private var profile: FriendProfile?
    @State private var card: ProfileCard?
    @State private var friends: [FriendEntry]?
    @State private var moments: [ChatMoment]?
    @State private var listening: NowListening?
    /// What the server has answered so far: before that, nothing is said about what they share.
    @State private var cardKnown = false
    @State private var momentsKnown = false
    @State private var failed = false

    /// 0: most played, 1: moments. `-profileTab 1` opens the second (tests).
    @State private var tab = UserDefaults.standard.integer(forKey: "profileTab")
    @State private var mixing = false
    @State private var made: MadeMix?
    @State private var sentMix = false
    @State private var friendsOpen = false
    @State private var conversation: String?
    @State private var artist: Item?
    @State private var viewing: ChatMoment?

    private struct MadeMix: Identifiable {
        let id = UUID()
        let mix: FriendMix
    }

    /// Nil for someone reached from a friends list, with no conversation here.
    private var thread: ChatThread? { chat.threads.first { $0.peer.id == uid } }

    private var name: String { thread?.peer.name ?? profile?.name ?? "" }
    private var photo: String? { profile?.photoUrl ?? thread?.peer.avatarUrl }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                head.padding(.horizontal, 16)
                ProfileTabs(tab: $tab)
                if tab == 0 { topGrid } else { momentsGrid }
            }
            .padding(.bottom, 16)
        }
        .refreshable { await load() }
        .phonePage()
        // Back after the conversation, which hides it.
        .toolbar(.visible, for: .tabBar)
        .task(id: uid) {
            if !momentsKnown { await load() }
            await openForTests()
        }
        .navigationTitle(profile.flatMap { $0.username.isEmpty ? nil : $0.username } ?? name)
        .navigationBarTitleDisplayMode(.inline)
        .navigationDestination(isPresented: $friendsOpen) { ChatFriendsView(uid: uid, conversationOpen: conversationOpen) }
        .navigationDestination(item: $conversation) { ChatConversationView(threadId: $0, conversationOpen: conversationOpen) }
        .navigationDestination(item: $artist) {
            ArtistView(item: $0).navigationDestination(for: Item.self) { ItemDestination(item: $0) }
        }
        .sheet(item: $made, onDismiss: {
            if sentMix {
                sentMix = false
                openConversation()
            }
        }) { mixSheet($0.mix) }
        .fullScreenCover(item: $viewing) {
            MomentViewer(moments: moments ?? [], start: $0.id, name: name, photo: photo, seed: uid)
        }
    }

    // MARK: Head

    private var head: some View {
        let now = Int64(Date.now.timeIntervalSince1970 * 1000)
        let heard = listening.flatMap { $0.isFresh(now) ? $0 : nil }
        return VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 18) {
                ChatAvatar(name: name, url: photo, seed: uid, size: 88, ring: heard != nil)
                HStack(spacing: 0) {
                    // The friends number opens the list, when there is one to see.
                    Button { friendsOpen = true } label: { ProfileStat(value: friends?.count ?? card?.friends, label: "amici") }
                        .disabled(friends == nil)
                    ProfileStat(value: card?.shared, label: "condivisi")
                    ProfileStat(value: card?.hours, label: "ore")
                }
            }
            Text(name).font(.system(size: 15, weight: .bold)).foregroundStyle(theme.ink).padding(.top, 10)
            if let bio = profile?.bio, !bio.isEmpty {
                Text(bio).font(.system(size: 14)).foregroundStyle(theme.ink)
            }
            if let artists = profile?.artists, !artists.isEmpty {
                TaggedArtistsRow(artists: artists, onOpen: open).padding(.top, 12)
            }
            if let heard {
                Button { player.play([heard.track]) } label: { ListeningCard(song: heard.track, live: heard.isLive(now)) }
                    .padding(.top, 12)
            }
            if thread != nil {
                HStack(spacing: 6) {
                    Button(action: openConversation) { ProfileButton(title: L10n.t("Messaggio"), strong: true) }
                    // Made from the songs they already share here.
                    if let theirs = card?.top, !theirs.isEmpty {
                        Button { Task { await makeMix(theirs) } } label: {
                            ProfileButton(title: L10n.t(mixing ? "Creo il mix…" : "Mix insieme"))
                        }
                        .disabled(mixing)
                    }
                }
                .padding(.top, 14)
            } else if !name.isEmpty {
                Text(L10n.tf("Per scrivere a %@ chiedigli il suo codice amico.", name))
                    .font(.system(size: 12)).foregroundStyle(theme.secondaryInk)
                    .padding(.top, 14)
            }
        }
        .buttonStyle(PressScale())
    }

    // MARK: Grids

    private static let columns = Array(repeating: GridItem(.flexible(), spacing: 2), count: 3)

    @ViewBuilder
    private var topGrid: some View {
        if let top = card?.top, !top.isEmpty {
            LazyVGrid(columns: Self.columns, spacing: 2) {
                ForEach(Array(top.enumerated()), id: \.offset) { _, song in
                    Button { player.play([song]) } label: {
                        Color.clear.aspectRatio(1, contentMode: .fit)
                            .overlay { Artwork(url: song.coverUrl, radius: 0) }
                            .clipped()
                    }
                    .buttonStyle(PressScale())
                    .accessibilityLabel("\(song.title), \(song.artist)")
                }
            }
        } else if card != nil {
            ProfileEmptyGrid(text: L10n.t("Ancora nessun brano"))
        } else {
            waiting(cardKnown, locked: L10n.tf("%@ non condivide i suoi ascolti", name))
        }
    }

    @ViewBuilder
    private var momentsGrid: some View {
        if let moments, !moments.isEmpty {
            LazyVGrid(columns: Self.columns, spacing: 2) {
                ForEach(moments) { m in
                    Button { viewing = m } label: { MomentCell(moment: m) }.buttonStyle(PressScale())
                }
            }
        } else if moments != nil {
            ProfileEmptyGrid(text: L10n.tf("%@ non ha ancora momenti.", name))
        } else {
            waiting(momentsKnown, locked: L10n.tf("Solo gli amici di %@ vedono i suoi momenti.", name))
        }
    }

    @ViewBuilder
    private func waiting(_ known: Bool, locked: String) -> some View {
        if known {
            ProfileEmptyGrid(text: locked, locked: true)
        } else if failed {
            ProfileEmptyGrid(text: L10n.t("Non riuscito. Riprova."))
        } else {
            ProgressView().frame(maxWidth: .infinity).padding(.vertical, 36)
        }
    }

    // MARK: Actions

    private func load() async {
        failed = false
        let chat = chat
        async let p = chat.profile(of: uid)
        async let c = chat.card(of: uid)
        async let f = chat.friends(of: uid)
        async let l = chat.listening(of: uid)
        do {
            profile = try await p
            card = try await c
            cardKnown = true
            friends = try await f
            listening = try await l
            moments = try await chat.moments(of: uid, name: name)
            momentsKnown = true
        } catch {
            if !Task.isCancelled { failed = true }
        }
    }

    private func openConversation() {
        if fromConversation { dismiss() } else { conversation = thread?.id }
    }

    private func open(_ a: TaggedArtist) {
        if a.hasPage {
            artist = Item(kind: .artist, id: a.id, title: a.name, subtitle: nil, coverUrl: a.image, song: nil)
        } else {
            Task { artist = await ArtistPhotos.find(a.name, core: model.core) }
        }
    }

    private func makeMix(_ theirs: [Song]) async {
        guard !mixing else { return }
        mixing = true
        defer { mixing = false }
        let core = model.core
        let mine = await listeningLog.store.mostPlayed().songs.prefix(30)
        do {
            let mix = try await FriendMixes.shared.get(
                friendUid: uid, mine: Array(mine), theirs: theirs, disliked: player.dislikedIds
            ) { seed in
                // The new songs of the mix.
                Array(((try? await core.upNext(song: seed)) ?? []).prefix(25))
            }
            if mix.tracks.isEmpty {
                ToastCenter.shared.show(L10n.t("Mix non riuscito. Riprova."), icon: "exclamationmark.triangle")
            } else {
                made = MadeMix(mix: mix)
            }
        } catch {
            // The account changed meanwhile: there is nothing to show.
        }
    }

    private func mixSheet(_ mix: FriendMix) -> some View {
        let subtitle = if mix.sharedSongs > 0 {
            L10n.count(mix.sharedSongs, one: "%@ brano in comune", many: "%@ brani in comune")
        } else if mix.sharedArtists > 0 {
            L10n.count(mix.sharedArtists, one: "%@ artista in comune", many: "%@ artisti in comune")
        } else {
            L10n.t("Cambia ogni giorno")
        }
        let list = SharedPlaylist(name: L10n.tf("Mix con %@", name), cover: nil, tracks: mix.tracks)
        return SharedPlaylistSheet(playlist: list, subtitle: subtitle, onSend: thread.map { t in { send(list, to: t.id) } })
    }

    /// In the chat it carries both names: "Mix with Giulia" would greet Giulia with their own.
    private func send(_ list: SharedPlaylist, to threadId: String) {
        let me = chat.myProfile.name.trimmingCharacters(in: .whitespaces)
        var list = list
        list.name = me.isEmpty ? L10n.t("Mix insieme") : L10n.tf("Mix di %@ e %@", me, name)
        chat.sendMessage(threadId: threadId, text: "", playlist: list)
        sentMix = true
    }

    /// `-chatOpen mix|sendmix|friends|moment` does at launch what a tap would.
    private func openForTests() async {
        guard UserDefaults.standard.string(forKey: "chatOpen") != nil else { return }
        // This page's own way in first: a push during a push is lost.
        try? await Task.sleep(for: .seconds(1.5))
        switch UserDefaults.standard.string(forKey: "chatOpen") {
        case "mix":
            if let theirs = card?.top { await makeMix(theirs) }
        case "sendmix":
            guard let theirs = card?.top, let t = thread else { return }
            await makeMix(theirs)
            guard let mix = made?.mix else { return }
            try? await Task.sleep(for: .seconds(1.5))
            send(SharedPlaylist(name: "", cover: nil, tracks: mix.tracks), to: t.id)
            made = nil
        case "friends": friendsOpen = true
        case "moment": viewing = moments?.first
        default: break
        }
    }
}

// MARK: - Friends list

/// A friend's friends, or this listener's own ([uid] nil), as the phone's ChatFriendsScreen.
struct ChatFriendsView: View {
    @Environment(ChatStore.self) private var chat
    @Environment(PhoneTheme.self) private var theme

    let uid: String?
    var conversationOpen: Binding<Bool> = .constant(false)
    @State private var theirs: [FriendEntry]?
    @State private var ownerName = ""
    @State private var loaded = false
    @State private var query = ""
    @State private var person: String?

    private var list: [FriendEntry]? {
        uid == nil ? chat.threads.map { FriendEntry(uid: $0.peer.id, name: $0.peer.name, username: $0.peer.username) } : theirs
    }

    private var name: String { chat.threads.first { $0.peer.id == uid }?.peer.name ?? ownerName }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                if let list {
                    let q = query.trimmingCharacters(in: CharacterSet(charactersIn: "@ "))
                    let shown = list.filter { q.isEmpty || $0.name.localizedCaseInsensitiveContains(q) || $0.username.localizedCaseInsensitiveContains(q) }
                    HStack(spacing: 8) {
                        Image(systemName: "magnifyingglass").font(.system(size: 16)).foregroundStyle(theme.secondaryInk)
                        TextField("", text: $query, prompt: Text(L10n.t("Cerca")).foregroundStyle(theme.secondaryInk))
                            .foregroundStyle(theme.ink).tint(.chatPink)
                            .autocorrectionDisabled().textInputAutocapitalization(.never)
                    }
                    .padding(.horizontal, 12).padding(.vertical, 10)
                    .background(theme.ink.opacity(0.08), in: .rect(cornerRadius: 12))
                    .padding(.horizontal, 16).padding(.vertical, 6)
                    Text(L10n.count(list.count, one: "%@ amico", many: "%@ amici"))
                        .font(.system(size: 14, weight: .semibold)).foregroundStyle(theme.ink)
                        .padding(.leading, 20).padding(.top, 12).padding(.bottom, 4)
                    let mine = Set(chat.threads.map(\.peer.id))
                    ForEach(shown) { f in
                        Button { person = f.uid } label: {
                            FriendRow(entry: f, tag: f.uid == chat.myProfile.id ? L10n.t("Tu") : uid != nil && mine.contains(f.uid) ? L10n.t("In comune") : nil)
                        }
                        .buttonStyle(PressScale(scale: Motion.rowPressScale))
                    }
                } else if loaded {
                    ProfileEmptyGrid(text: L10n.tf("%@ non mostra i suoi amici.", name), locked: true).padding(.top, 24)
                } else {
                    ProgressView().frame(maxWidth: .infinity).padding(.vertical, 60)
                }
            }
            .padding(.bottom, 16)
        }
        .phonePage()
        // Back after the conversation, which hides it.
        .toolbar(.visible, for: .tabBar)
        .navigationTitle(L10n.t("Amici"))
        .navigationSubtitle(uid == nil ? "" : name)
        .navigationBarTitleDisplayMode(.inline)
        .navigationDestination(item: $person) { id in
            if id == chat.myProfile.id {
                ChatProfileView()
            } else {
                FriendProfileView(uid: id, conversationOpen: conversationOpen)
            }
        }
        .task {
            guard let uid else { return }
            theirs = (try? await chat.friends(of: uid)) ?? nil
            ownerName = ((try? await chat.profile(of: uid)) ?? nil)?.name ?? ""
            loaded = true
        }
    }
}

private struct FriendRow: View {
    @Environment(ChatStore.self) private var chat
    @Environment(PhoneTheme.self) private var theme
    let entry: FriendEntry
    let tag: String?
    /// From their own profile, as they chose it.
    @State private var photo: String?

    var body: some View {
        HStack(spacing: 12) {
            ChatAvatar(name: entry.name, url: photo, seed: entry.uid, size: 52)
            VStack(alignment: .leading, spacing: 1) {
                Text(entry.username.isEmpty ? entry.name : entry.username).font(.system(size: 15, weight: .semibold)).foregroundStyle(theme.ink)
                if !entry.username.isEmpty { Text(entry.name).font(.system(size: 14)).foregroundStyle(theme.secondaryInk) }
            }
            .lineLimit(1)
            Spacer(minLength: 0)
            if let tag {
                Text(tag).font(.system(size: 12, weight: .semibold)).foregroundStyle(theme.ink)
                    .padding(.horizontal, 12).padding(.vertical, 6)
                    .background(theme.ink.opacity(0.1), in: .rect(cornerRadius: 8))
            }
        }
        .padding(.horizontal, 16).padding(.vertical, 8)
        .contentShape(.rect)
        .task(id: entry.uid) {
            photo = chat.threads.first { $0.peer.id == entry.uid }?.peer.avatarUrl
            if photo == nil { photo = ((try? await chat.profile(of: entry.uid)) ?? nil)?.photoUrl }
        }
    }
}

// MARK: - Parts shared with this listener's own profile

struct ProfileStat: View {
    @Environment(PhoneTheme.self) private var theme
    let value: Int?
    let label: String

    var body: some View {
        VStack(spacing: 0) {
            Text(value.map(String.init) ?? "–").font(.system(size: 18, weight: .bold)).lflyNumeric(value ?? 0)
            Text(L10n.t(label)).font(.system(size: 12))
        }
        .foregroundStyle(theme.ink)
        .frame(maxWidth: .infinity)
        .contentShape(.rect)
        .accessibilityElement(children: .combine)
    }
}

struct ProfileButton: View {
    @Environment(PhoneTheme.self) private var theme
    let title: String
    var mono = false
    var strong = false

    var body: some View {
        Text(title).font(.system(size: 14, weight: .semibold, design: mono ? .monospaced : .default))
            .foregroundStyle(strong ? .white : theme.ink)
            .lineLimit(1).minimumScaleFactor(0.8)
            .frame(maxWidth: .infinity).frame(height: 38)
            .background(strong ? .chatPink : theme.ink.opacity(0.1), in: .rect(cornerRadius: 12))
    }
}

/// The two grids of a profile, as Instagram's tabs: most played songs, and moments.
struct ProfileTabs: View {
    @Environment(PhoneTheme.self) private var theme
    @Binding var tab: Int

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                button(0, "square.grid.3x3.fill", "I più ascoltati")
                button(1, "camera.fill", "Momenti")
            }
            Rectangle().fill(theme.ink.opacity(0.2)).frame(height: 0.5)
        }
        .padding(.horizontal, 16).padding(.top, 14).padding(.bottom, 2)
    }

    private func button(_ i: Int, _ icon: String, _ label: String) -> some View {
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
}

struct ProfileEmptyGrid: View {
    @Environment(PhoneTheme.self) private var theme
    let text: String
    var locked = false

    var body: some View {
        VStack(spacing: 12) {
            if locked {
                Image(systemName: "lock.fill").font(.system(size: 24)).foregroundStyle(theme.ink)
                    .frame(width: 64, height: 64)
                    .background(theme.ink.opacity(0.08), in: .circle)
                    .accessibilityHidden(true)
            }
            Text(text).font(.system(size: 14)).foregroundStyle(theme.secondaryInk).multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 40).padding(.vertical, 36)
    }
}

/// What is playing, on a profile: [live] now, or the last song heard.
struct ListeningCard: View {
    @Environment(PhoneTheme.self) private var theme
    let song: Song
    let live: Bool

    var body: some View {
        HStack(spacing: 10) {
            Artwork(url: song.coverUrl, radius: 8).frame(width: 44, height: 44)
            VStack(alignment: .leading, spacing: 0) {
                Text(L10n.t(live ? "STA ASCOLTANDO" : "ULTIMO ASCOLTO")).font(.system(size: 11, weight: .bold)).tracking(0.6).foregroundStyle(theme.secondaryInk)
                Text(song.title).font(.system(size: 14, weight: .semibold)).foregroundStyle(theme.ink)
                Text(song.artist).font(.system(size: 12)).foregroundStyle(theme.secondaryInk)
            }
            .lineLimit(1)
            Spacer(minLength: 0)
        }
        .padding(8)
        .background(theme.ink.opacity(0.07), in: .rect(cornerRadius: 16))
        .contentShape(.rect)
    }
}

/// The artists tagged on a profile, round as on Spotify; a tap opens the artist.
private struct TaggedArtistsRow: View {
    @Environment(PhoneTheme.self) private var theme
    let artists: [TaggedArtist]
    let onOpen: (TaggedArtist) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(L10n.t("ARTISTI")).font(.system(size: 12, weight: .bold)).tracking(0.4).foregroundStyle(theme.secondaryInk)
            ScrollView(.horizontal) {
                HStack(alignment: .top, spacing: 14) {
                    ForEach(artists) { a in
                        Button { onOpen(a) } label: {
                            VStack(spacing: 6) {
                                ArtistPicture(artist: a, size: 64)
                                Text(a.name).font(.system(size: 12, weight: .medium)).foregroundStyle(theme.ink).lineLimit(1)
                            }
                            .frame(width: 72)
                            .contentShape(.rect)
                        }
                    }
                }
            }
            .scrollIndicators(.hidden)
            .scrollClipDisabled()
        }
    }
}

/// An artist's round picture. One saved without it is looked up by name; their initial shows
/// meanwhile, and if nothing is found.
private struct ArtistPicture: View {
    @Environment(AppModel.self) private var model
    let artist: TaggedArtist
    let size: CGFloat
    @State private var found: String?

    var body: some View {
        ChatAvatar(name: artist.name, url: artist.image.map(ArtistPhotos.sharp) ?? found, seed: artist.id, size: size)
            .task(id: artist.id) {
                if artist.image == nil { found = await ArtistPhotos.find(artist.name, core: model.core)?.coverUrl.map(ArtistPhotos.sharp) }
            }
    }
}

/// Artists found by name, kept while the app runs.
@MainActor
private enum ArtistPhotos {
    private static var found: [String: Item] = [:]

    /// A YouTube picture at a size that stays sharp in a big circle.
    static func sharp(_ url: String) -> String {
        url.replacingOccurrences(of: "=w\\d+-h\\d+", with: "=w400-h400", options: .regularExpression)
    }

    static func find(_ name: String, core: Core) async -> Item? {
        let key = name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !key.isEmpty else { return nil }
        if let item = found[key] { return item }
        let list = (try? await core.search(query: name))?.artists ?? []
        let match = list.first { $0.title.lowercased() == key } ?? list.first
        if let match { found[key] = match }
        return match
    }
}

struct MomentCell: View {
    let moment: ChatMoment

    var body: some View {
        Color(white: 0.11)
            .aspectRatio(3 / 4, contentMode: .fit)
            // The photo as an overlay: a filling image would otherwise push the cell past its column.
            .overlay { if let img = decodeDataUri(moment.imageDataUri) { Image(uiImage: img).resizable().scaledToFill() } }
            .clipped()
            .overlay(alignment: .bottomLeading) {
                if let cover = moment.track?.coverUrl {
                    Artwork(url: cover, radius: 6)
                        .frame(width: 26, height: 26)
                        .overlay(RoundedRectangle(cornerRadius: 6).strokeBorder(.white, lineWidth: 1.5))
                        .padding(6)
                }
            }
            .contentShape(.rect)
            .accessibilityLabel(moment.caption.isEmpty ? L10n.t("Momenti") : moment.caption)
    }
}

/// The moments full screen, one after the other like stories: a tap on the right side for the
/// next, on the left for the one before, or swipe. The song plays from its sticker.
struct MomentViewer: View {
    @Environment(Player.self) private var player
    @Environment(\.dismiss) private var dismiss
    let moments: [ChatMoment]
    let name: String
    let photo: String?
    let seed: String
    @State private var shown: String

    init(moments: [ChatMoment], start: String, name: String, photo: String?, seed: String) {
        self.moments = moments
        self.name = name
        self.photo = photo
        self.seed = seed
        _shown = State(initialValue: start)
    }

    private var index: Int { moments.firstIndex { $0.id == shown } ?? 0 }

    var body: some View {
        TabView(selection: $shown) {
            ForEach(moments) { page($0).tag($0.id) }
        }
        .tabViewStyle(.page(indexDisplayMode: .never))
        .ignoresSafeArea()
        .overlay(alignment: .top) { top }
        .background(.black)
        .environment(\.colorScheme, .dark)
    }

    private func page(_ m: ChatMoment) -> some View {
        GeometryReader { area in
            ZStack {
                Color.black
                if let img = decodeDataUri(m.imageDataUri) { Image(uiImage: img).resizable().scaledToFit() }
                if !m.caption.isEmpty {
                    Text(m.caption).font(.system(size: 17)).foregroundStyle(.white).multilineTextAlignment(.center)
                        .padding(.horizontal, 16).padding(.vertical, 10)
                        .frame(maxWidth: .infinity)
                        .background(.black.opacity(0.55))
                }
            }
            .contentShape(.rect)
            .onTapGesture { point in
                let i = index
                if point.x > area.size.width / 3 {
                    if i + 1 < moments.count { withAnimation { shown = moments[i + 1].id } } else { dismiss() }
                } else if i > 0 {
                    withAnimation { shown = moments[i - 1].id }
                }
            }
            .overlay(alignment: .bottomLeading) {
                if let track = m.track { sticker(track).padding(18).padding(.bottom, 34) }
            }
        }
        .ignoresSafeArea()
    }

    private func sticker(_ track: Song) -> some View {
        Button { player.play([track]) } label: {
            HStack(spacing: 8) {
                Artwork(url: track.coverUrl, radius: 8).frame(width: 40, height: 40)
                VStack(alignment: .leading, spacing: 0) {
                    Text(track.title).font(.system(size: 13, weight: .bold)).foregroundStyle(.black)
                    Text(track.artist).font(.system(size: 12)).foregroundStyle(Color(white: 0.33))
                }
                .lineLimit(1)
                .frame(width: 150, alignment: .leading)
                Image(systemName: "play.fill").foregroundStyle(.black).accessibilityLabel(L10n.t("Riproduci"))
            }
            .padding(.leading, 6).padding(.trailing, 10).padding(.vertical, 6)
            .background(.white, in: .rect(cornerRadius: 16))
        }
        .buttonStyle(PressScale())
    }

    /// One bar per moment, who and when, and close.
    private var top: some View {
        VStack(spacing: 10) {
            HStack(spacing: 4) {
                ForEach(Array(moments.enumerated()), id: \.element.id) { i, _ in
                    Capsule().fill(.white.opacity(i <= index ? 1 : 0.35)).frame(height: 3)
                }
            }
            HStack(spacing: 10) {
                ChatAvatar(name: name, url: photo, seed: seed, size: 34)
                Text(name).font(.system(size: 15, weight: .bold)).foregroundStyle(.white)
                if moments.indices.contains(index) {
                    Text(chatAgo(moments[index].createdAtMs)).font(.system(size: 13)).foregroundStyle(.white.opacity(0.75))
                }
                Spacer(minLength: 0)
                Button { dismiss() } label: {
                    Image(systemName: "xmark").font(.system(size: 17, weight: .semibold)).foregroundStyle(.white)
                        .frame(width: 44, height: 44).contentShape(.rect)
                }
                .accessibilityLabel(L10n.t("Chiudi"))
            }
        }
        .padding(.horizontal, 10).padding(.vertical, 6)
        .background(alignment: .top) {
            LinearGradient(colors: [.black.opacity(0.6), .clear], startPoint: .top, endPoint: .bottom).ignoresSafeArea()
        }
    }
}
