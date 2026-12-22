import SwiftUI

/// The phone's shell over its dynamic canvas: 4 tabs (Home, Libreria, Chat, Cerca),
/// native iOS 26 Liquid Glass TabView + bottom accessory when enabled, flat PhoneTabBar +
/// PhoneMiniPlayer with TabMotion transitions when disabled, Settings sheet via top-right avatar,
/// Party deep-link observer, StandBy launch/rotate support, and all UI test launch arguments.
struct RootView: View {
    @Environment(AppModel.self) private var model
    @Environment(Player.self) private var player
    @Environment(ConnectModel.self) private var connect
    @Environment(PartyManager.self) private var party
    @Environment(ChatStore.self) private var chat
    @Environment(InterfaceChoices.self) private var interfaceChoices
    @Environment(L10n.self) private var l10n
    @Environment(PhoneTheme.self) private var theme

    @State private var showPlayer = false
    @State private var tab: PhoneTab = Self.initialTab()
    @State private var previousTab: PhoneTab = Self.initialTab()
    @State private var testArtist: Item?
    @State private var testItem: Item?
    @State private var showDevices = false
    @State private var showParty = false
    @State private var showProfile = false
    @State private var showJam = false
    /// `-collection favorites|history|downloads`: one of the Library's own pages.
    @State private var testCollection = ["favorites", "history", "downloads"].contains(UserDefaults.standard.string(forKey: "collection") ?? "")
    @State private var showMonth = false
    @State private var showSettings = Self.initialShowSettings()
    @State private var settingsPageArg: String? = UserDefaults.standard.string(forKey: "settingsPage")
    @State private var showStandBy = UserDefaults.standard.bool(forKey: "standby")
    @State private var chatConversationOpen = false
    @State private var isLandscape = false
    /// 0 → 1 as a freshly selected tab enters in the Liquid Glass shell (TabMotion there too).
    @State private var tabEntrance: CGFloat = 1

    private static func initialTab() -> PhoneTab {
        let raw = UserDefaults.standard.string(forKey: "tab") ?? ""
        return PhoneTab(rawValue: raw) ?? .home
    }

    private static func initialShowSettings() -> Bool {
        let d = UserDefaults.standard
        return d.string(forKey: "tab") == "settings" || d.string(forKey: "settingsPage") != nil
    }

    var body: some View {
        GeometryReader { geo in
            let landscape = geo.size.width > geo.size.height
            ZStack {
                PhoneBackground()
                if theme.liquidGlass { glassShell } else { flatShell }
                ToastHost()
            }
            .onChange(of: landscape, initial: true) { _, newVal in
                isLandscape = newVal
                if interfaceChoices.ambientOnRotate && showPlayer && newVal {
                    showStandBy = true
                }
            }
        }
        .preferredColorScheme(theme.preferredColorScheme)
        .tint(theme.accent)
        .task(id: player.current?.coverUrl) { await theme.follow(cover: player.current?.coverUrl) }
        .fullScreenCover(isPresented: $showPlayer) {
            ZStack {
                NowPlayingView()
                if showStandBy || (interfaceChoices.ambientOnRotate && isLandscape) {
                    StandByView { showStandBy = false }
                        .transition(.opacity)
                }
            }
            .animation(theme.fade(Motion.move(Motion.emphasized)), value: showStandBy || (interfaceChoices.ambientOnRotate && isLandscape))
        }
        .fullScreenCover(isPresented: Binding(
            get: { showStandBy && !showPlayer },
            set: { showStandBy = $0 }
        )) {
            StandByView { showStandBy = false }
        }
        .task { await testHooks() }
        .sheet(isPresented: $showDevices) { DevicesView() }
        .sheet(isPresented: $showParty) { NavigationStack { PartyView() } }
        .sheet(isPresented: $showSettings) {
            NavigationStack { SettingsView(initialPage: settingsPageArg) }
        }
        .sheet(isPresented: $showProfile) { NavigationStack { ChatProfileView() } }
        .sheet(isPresented: $showJam) {
            if let jam = chat.activeJam { JamSheet(threadId: jam.threadId) }
        }
        .sheet(isPresented: $testCollection) {
            NavigationStack {
                switch UserDefaults.standard.string(forKey: "collection") {
                case "history": LocalSongsView.history
                case "downloads": LocalSongsView.downloads
                default: LocalSongsView.favorites
                }
            }
        }
        .fullScreenCover(isPresented: $showMonth) { MonthRecapView() }
        .sheet(item: $testArtist) { a in
            NavigationStack {
                ArtistView(item: a).navigationDestination(for: Item.self) { ItemDestination(item: $0) }
            }
        }
        .sheet(item: $testItem) { item in
            NavigationStack {
                ItemDestination(item: item).navigationDestination(for: Item.self) { ItemDestination(item: $0) }
            }
        }
        .onChange(of: party.pendingOpenFromURL) { _, pending in
            if pending {
                showParty = true
                party.pendingOpenFromURL = false
            }
        }
        .onChange(of: tab) { old, new in
            previousTab = old
            if old != new { UISelectionFeedbackGenerator().selectionChanged() }
            enterTab(old: old, new: new)
        }
        .readsSystemReduceMotion()
    }

    /// The user's TabMotion curve (nil under reduced motion): the same in both shells.
    private var tabAnim: Animation? {
        guard !theme.motionReduced else { return nil }
        switch interfaceChoices.tabMotion {
        case .fade: return .easeInOut(duration: 0.20)
        case .slide: return .easeOut(duration: 0.24)
        case .spring: return .spring(response: 0.34, dampingFraction: 0.78)
        }
    }

    /// Liquid Glass shell: the native TabView swaps instantly, so the new tab's page runs the
    /// chosen TabMotion entrance from (alpha 0, ±28 pt / +24 pt) to rest.
    private func enterTab(old: PhoneTab, new: PhoneTab) {
        guard theme.liquidGlass, old != new, let anim = tabAnim else { return }
        var t = Transaction()
        t.disablesAnimations = true
        withTransaction(t) { tabEntrance = 0 }
        DispatchQueue.main.async {
            withAnimation(anim) { tabEntrance = 1 }
        }
    }

    private func glassEntrance(_ t: PhoneTab) -> (opacity: CGFloat, x: CGFloat, y: CGFloat) {
        guard t == tab, tabEntrance < 1 else { return (1, 0, 0) }
        let rest = 1 - tabEntrance
        let oldIdx = PhoneTab.allCases.firstIndex(of: previousTab) ?? 0
        let newIdx = PhoneTab.allCases.firstIndex(of: tab) ?? 0
        switch interfaceChoices.tabMotion {
        case .fade: return (tabEntrance, 0, 0)
        case .slide: return (tabEntrance, (newIdx >= oldIdx ? 28 : -28) * rest, 0)
        case .spring: return (tabEntrance, 0, 24 * rest)
        }
    }

    private var glassShell: some View {
        let _ = l10n.effectiveCode
        return TabView(selection: $tab) {
            Tab(l10n.t("Home"), systemImage: PhoneTab.home.icon, value: PhoneTab.home) {
                stack {
                    HomeView(onSettings: { showSettings = true }, onSearch: { tab = .search })
                }
                .modifier(GlassTabEntrance(e: glassEntrance(.home)))
            }
            Tab(l10n.t("Libreria"), systemImage: PhoneTab.library.icon, value: PhoneTab.library) {
                stack {
                    LibraryView(onSettings: { showSettings = true })
                }
                .modifier(GlassTabEntrance(e: glassEntrance(.library)))
            }
            Tab(l10n.t("Chat"), systemImage: PhoneTab.chat.icon, value: PhoneTab.chat) {
                stack {
                    ChatInboxView(conversationOpen: $chatConversationOpen)
                }
                .modifier(GlassTabEntrance(e: glassEntrance(.chat)))
            }
            .badge(chat.totalUnread)

            Tab(l10n.t("Cerca"), systemImage: PhoneTab.search.icon, value: PhoneTab.search, role: .search) {
                stack { SearchView() }
                    .modifier(GlassTabEntrance(e: glassEntrance(.search)))
            }
        }
        .tabBarMinimizeBehavior(.onScrollDown)
        .modifier(MiniPlayerAccessory(
            // As on the phone: only with something playing or a Jam on, and never over a conversation.
            shown: (player.current != nil || chat.activeJam != nil) && !(tab == .chat && chatConversationOpen)
        ) {
            if player.current != nil { showPlayer = true } else { showJam = true }
        })
    }

    private var flatShell: some View {
        let _ = l10n.effectiveCode
        let showBars = !(tab == .chat && chatConversationOpen)
        return ZStack(alignment: .bottom) {
            ZStack {
                page(.home) {
                    HomeView(onSettings: { showSettings = true }, onSearch: { tab = .search })
                }
                page(.library) {
                    LibraryView(onSettings: { showSettings = true })
                }
                page(.chat) {
                    ChatInboxView(conversationOpen: $chatConversationOpen)
                }
                page(.search) { SearchView() }
            }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                Color.clear.frame(height: showBars ? Phone.bottomInset(miniPlayer: player.current != nil) : 0)
            }

            if showBars {
                VStack(spacing: Phone.stackGap) {
                    PhoneMiniPlayer { showPlayer = true }
                        .transition(.move(edge: .bottom).combined(with: .opacity))
                    PhoneTabBar(tab: $tab)
                }
                .padding(.horizontal, 16)
                .padding(.bottom, Phone.edge)
                .animation(theme.motionReduced ? nil : .spring(duration: 0.35), value: player.current == nil)
                .transition(theme.transition(.lflyEdge(.bottom)))
            }
        }
        .animation(theme.fade(Motion.smooth), value: showBars)
    }

    private func stack(@ViewBuilder _ content: () -> some View) -> some View {
        NavigationStack { content().phoneCanvas() }
    }

    private func page(_ t: PhoneTab, @ViewBuilder _ content: () -> some View) -> some View {
        let active = tab == t
        let oldIdx = PhoneTab.allCases.firstIndex(of: previousTab) ?? 0
        let newIdx = PhoneTab.allCases.firstIndex(of: tab) ?? 0
        let forward = newIdx >= oldIdx
        let slideOffset: CGFloat = {
            guard !theme.motionReduced, interfaceChoices.tabMotion == .slide, !active else { return 0 }
            let myIdx = PhoneTab.allCases.firstIndex(of: t) ?? 0
            return myIdx < newIdx ? -28 : 28
        }()
        let springOffset: CGFloat = (!theme.motionReduced && interfaceChoices.tabMotion == .spring && !active) ? 24 : 0
        let anim = tabAnim

        return stack(content)
            .opacity(active ? 1 : 0)
            .offset(x: slideOffset + (forward ? 0 : 0), y: springOffset)
            .animation(anim, value: tab)
            .allowsHitTesting(active)
            .accessibilityHidden(!active)
    }
}

extension RootView {
    /// A search for the hooks, once Home has had the time to load as when a listener searches.
    /// Says why when it fails, or the page would just not open.
    private func testSearch(_ q: String) async -> SearchResult? {
        try? await Task.sleep(for: .seconds(4))
        do {
            return try await model.core.search(query: q)
        } catch {
            print("LFLYTEST search failed: \(error)")
            return nil
        }
    }

    /// The page a hook asks for: a YouTube Music id opens as it is, anything else is searched.
    private func testPage(_ q: String, _ kind: ItemKind) async -> Item? {
        if ["UC", "MPRE", "VL", "PL", "RDCLAK", "OLAK"].contains(where: { q.hasPrefix($0) }), !q.contains(" ") {
            return Item(kind: kind, id: q, title: "", subtitle: nil, coverUrl: nil, song: nil)
        }
        let found = await testSearch(q)
        return switch kind {
        case .artist: found?.artists.first
        case .album: found?.albums.first
        default: found?.playlists.first
        }
    }

    private func testHooks() async {
        let d = UserDefaults.standard
        if d.bool(forKey: "chatDemo") {
            chat.enableDemoPreview()
        }
        if d.string(forKey: "tab") == "settings" || d.string(forKey: "settingsPage") != nil {
            showSettings = true
        }
        if let q = d.string(forKey: "autoplay"), let r = await testSearch(q), !r.songs.isEmpty {
            player.play(r.songs)
            if d.bool(forKey: "like"), !model.library.isFavorite(r.songs[0]) { model.library.toggleFavorite(r.songs[0]) }
            if d.bool(forKey: "download") { model.library.download(r.songs[0], core: model.core) }
        }
        // The same songs in the queue without playing them: the player's pages in silence.
        // `-queue history` takes the last songs played, with no search at all.
        if let q = d.string(forKey: "queue") {
            let songs = q == "history" ? model.library.history : await testSearch(q)?.songs ?? []
            if !songs.isEmpty {
                player.mirrorRemoteQueue(songs, index: 0)
                player.loadLyrics()
            }
        }
        if let q = d.string(forKey: "artist") { testArtist = await testPage(q, .artist) }
        if let q = d.string(forKey: "album") { testItem = await testPage(q, .album) }
        if let q = d.string(forKey: "playlist") { testItem = await testPage(q, .playlist) }
        if d.bool(forKey: "devices") { showDevices = true }
        if d.bool(forKey: "profile") { showProfile = true }
        if d.bool(forKey: "month") { showMonth = true }
        if let p = d.string(forKey: "party") {
            if p == "host" { party.startHosting() } else if p == "find" { party.startDiscovery() } else { party.join(code: p) }
            showParty = true
        }
        if let name = d.string(forKey: "follow") {
            for _ in 0..<20 where connect.following == nil {
                if let p = connect.peers.first(where: { $0.name.localizedCaseInsensitiveContains(name) }) {
                    connect.follow(p)
                    break
                }
                try? await Task.sleep(for: .seconds(1))
            }
        }
        let skip = d.integer(forKey: "skipAfter")
        if skip > 0 {
            try? await Task.sleep(for: .seconds(skip))
            print("LFLYTEST next at \(Date.now.timeIntervalSince1970)")
            player.next()
        }
        if d.bool(forKey: "showPlayer") {
            try? await Task.sleep(for: .seconds(1))
            showPlayer = true
        }
        if d.bool(forKey: "standby") {
            showStandBy = true
        }
    }
}

/// The mini player over the tab bar, gone when there is nothing to show in it.
private struct MiniPlayerAccessory: ViewModifier {
    let shown: Bool
    let open: () -> Void

    func body(content: Content) -> some View {
        if #available(iOS 26.1, *) {
            content.tabViewBottomAccessory(isEnabled: shown) { bar }
        } else {
            content.tabViewBottomAccessory { if shown { bar } }
        }
    }

    private var bar: some View {
        MiniPlayer().contentShape(.rect).onTapGesture(perform: open)
    }
}

/// The glass shell's tab entrance (opacity + offset only, so it stays on the GPU).
private struct GlassTabEntrance: ViewModifier {
    let e: (opacity: CGFloat, x: CGFloat, y: CGFloat)

    func body(content: Content) -> some View {
        content
            .opacity(e.opacity)
            .offset(x: e.x, y: e.y)
    }
}
