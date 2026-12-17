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
    @State private var showSettings = Self.initialShowSettings()
    @State private var settingsPageArg: String? = UserDefaults.standard.string(forKey: "settingsPage")
    @State private var showStandBy = UserDefaults.standard.bool(forKey: "standby")
    @State private var chatConversationOpen = false
    @State private var isLandscape = false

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
        }
    }

    private var glassShell: some View {
        let _ = l10n.effectiveCode
        return TabView(selection: $tab) {
            Tab(l10n.t("Home"), systemImage: PhoneTab.home.icon, value: PhoneTab.home) {
                stack {
                    HomeView(onDevices: { showDevices = true }, onSettings: { showSettings = true })
                }
            }
            Tab(l10n.t("Libreria"), systemImage: PhoneTab.library.icon, value: PhoneTab.library) {
                stack {
                    LibraryView(onSettings: { showSettings = true })
                }
            }
            Tab(l10n.t("Chat"), systemImage: PhoneTab.chat.icon, value: PhoneTab.chat) {
                stack {
                    ChatInboxView(conversationOpen: $chatConversationOpen)
                }
            }
            .badge(chat.totalUnread)

            Tab(value: PhoneTab.search, role: .search) {
                stack { SearchView() }
            }
        }
        .tabBarMinimizeBehavior(.onScrollDown)
        .tabViewBottomAccessory {
            MiniPlayer()
                .contentShape(.rect)
                .onTapGesture { if player.current != nil { showPlayer = true } }
        }
    }

    private var flatShell: some View {
        let _ = l10n.effectiveCode
        let showBars = !(tab == .chat && chatConversationOpen)
        return ZStack(alignment: .bottom) {
            ZStack {
                page(.home) {
                    HomeView(onDevices: { showDevices = true }, onSettings: { showSettings = true })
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
                .animation(theme.reduceMotion ? nil : .spring(duration: 0.35), value: player.current == nil)
            }
        }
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
            guard !theme.reduceMotion, interfaceChoices.tabMotion == .slide, !active else { return 0 }
            let myIdx = PhoneTab.allCases.firstIndex(of: t) ?? 0
            return myIdx < newIdx ? -28 : 28
        }()
        let springOffset: CGFloat = (!theme.reduceMotion && interfaceChoices.tabMotion == .spring && !active) ? 24 : 0
        let anim: Animation? = {
            guard !theme.reduceMotion else { return nil }
            switch interfaceChoices.tabMotion {
            case .fade: return .easeInOut(duration: 0.20)
            case .slide: return .easeOut(duration: 0.24)
            case .spring: return .spring(response: 0.34, dampingFraction: 0.78)
            }
        }()

        return stack(content)
            .opacity(active ? 1 : 0)
            .offset(x: slideOffset + (forward ? 0 : 0), y: springOffset)
            .animation(anim, value: tab)
            .allowsHitTesting(active)
            .accessibilityHidden(!active)
    }
}

extension RootView {
    private func testHooks() async {
        let d = UserDefaults.standard
        if d.bool(forKey: "chatDemo") {
            chat.enableDemoPreview()
        }
        if d.string(forKey: "tab") == "settings" || d.string(forKey: "settingsPage") != nil {
            showSettings = true
        }
        if let q = d.string(forKey: "autoplay"), let r = try? await model.core.search(query: q), !r.songs.isEmpty {
            player.play(r.songs)
            if d.bool(forKey: "like"), !model.library.isFavorite(r.songs[0]) { model.library.toggleFavorite(r.songs[0]) }
            if d.bool(forKey: "download") { model.library.download(r.songs[0], core: model.core) }
        }
        if let q = d.string(forKey: "artist"), let r = try? await model.core.search(query: q), let a = r.artists.first {
            testArtist = a
        }
        if let q = d.string(forKey: "album"), let r = try? await model.core.search(query: q), let alb = r.albums.first {
            testItem = alb
        }
        if let q = d.string(forKey: "playlist"), let r = try? await model.core.search(query: q), let pl = r.playlists.first {
            testItem = pl
        }
        if d.bool(forKey: "devices") { showDevices = true }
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
