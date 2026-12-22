import SwiftUI

/// Home as on the phone (HomeScreen.kt): the large title "Home" with the account, "Scelte per te" with
/// mood chips, "Ascoltati di recente" (the first tile resumes), "Fatti per te" as a grid of mixes, the
/// DJ card, "Il tuo mese", "Brani per te" and "Classifiche".
struct HomeView: View {
    @Environment(AppModel.self) private var model
    @Environment(Player.self) private var player
    @Environment(Library.self) private var library
    @Environment(ListeningLog.self) private var listening
    @Environment(DjModel.self) private var dj
    @Environment(Account.self) private var account
    @Environment(L10n.self) private var l10n
    @Environment(PhoneTheme.self) private var theme

    var onSettings: (() -> Void)? = nil
    var onSearch: (() -> Void)? = nil

    enum Mood: String, CaseIterable, Identifiable {
        case all = "Tutto"
        case focus = "Focus"
        case energy = "Energia"
        case relax = "Relax"
        case workout = "Allenamento"
        case night = "Notte"
        var id: String { rawValue }
    }

    enum ChartTab: String, CaseIterable, Identifiable {
        case country, europe
        var id: String { rawValue }
    }

    @State private var shelves: [Shelf] = []
    @State private var charts: ChartsData?
    @State private var chartsLoading = false
    @State private var chartTab: ChartTab = .country
    @State private var mood: Mood = .all
    @State private var failed: String?
    @State private var localSettings = false
    /// 0 at the top, 1 once the large title has given way to the small one.
    @State private var collapse: CGFloat = 0
    @State private var allSongs = false
    /// The mixes are built once per change of favourites/history (not on every render, which reshuffled them).
    @State private var mixes: [LocalMix] = []
    /// "Il tuo mese", once the month has something to tell.
    @State private var monthRecap: MonthRecap?
    /// First-load stagger.
    @State private var revealed = false
    @Namespace private var chipsNS

    var body: some View {
        ZStack(alignment: .top) {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: Phone.sectionGap) {
                    headerSection
                        .lflyReveal(0, revealed: revealed)

                    if !picks.isEmpty {
                        topPicksSection
                            .lflyReveal(0, revealed: revealed)
                    } else if isLoadingFirst {
                        ProgressView().tint(theme.accent).frame(maxWidth: .infinity).padding(.top, 20)
                            .transition(.opacity)
                    }

                    if !recent.isEmpty {
                        recentlyPlayedSection
                            .lflyReveal(1, revealed: revealed)
                    }

                    if !madeForYou.isEmpty {
                        madeForYouSection
                            .lflyReveal(2, revealed: revealed)
                    }

                    djCard
                        .lflyReveal(3, revealed: revealed)

                    if let monthRecap {
                        HomeMonthCard(recap: monthRecap)
                            .lflyReveal(4, revealed: revealed)
                    }

                    if !songsForYou.isEmpty {
                        songsForYouSection
                            .lflyReveal(5, revealed: revealed)
                    }

                    if charts != nil || chartsLoading {
                        chartsSection
                            .lflyReveal(6, revealed: revealed)
                    }

                    if picks.isEmpty, recent.isEmpty, songsForYou.isEmpty, charts == nil, !chartsLoading, !isLoadingFirst {
                        emptyCard
                            .transition(theme.transition(.lflyAppear))
                    }
                }
                .animation(theme.fade(Motion.smooth), value: failed)
                .padding(.bottom, 20)
            }
            .scrollIndicators(.hidden)
            .onScrollGeometryChange(for: CGFloat.self) { [reduced = theme.motionReduced] g in
                let raw = min(max((g.contentOffset.y + g.contentInsets.top) / 50, 0), 1)
                return reduced ? (raw > 0.35 ? 1 : 0) : raw
            } action: { _, c in
                collapse = c
            }
            .refreshable { await loadAll() }

            compactTitle
        }
        .onAppear { revealed = true }
        .task(id: mixesKey) { mixes = buildLocalMixes() }
        .task(id: listening.revision) { monthRecap = await listening.store.homeRecap() }
        .toolbar(.hidden, for: .navigationBar)
        .navigationDestination(for: Item.self) { ItemDestination(item: $0) }
        .navigationDestination(for: LocalMix.self) { mix in
            LocalSongsView(title: mix.title, subtitle: L10n.t("Fatti per te"), coverUrl: mix.songs.first?.coverUrl, onSave: {
                library.createPlaylist(mix.title, songs: mix.songs)
            }, songs: { _ in mix.songs })
        }
        .sheet(isPresented: $localSettings) { NavigationStack { SettingsView() } }
        .task { if shelves.isEmpty { await loadHome() } }
        .task(id: l10n.chartCountry) { await loadCharts() }
    }

    // MARK: Header

    private var headerSection: some View {
        HStack(spacing: 12) {
            Text(L10n.t("Home"))
                .font(.system(size: 34, weight: .bold))
                .tracking(-0.4)
                .foregroundStyle(theme.ink)
                .accessibilityAddTraits(.isHeader)
            Spacer(minLength: 0)
            Button { if let onSettings { onSettings() } else { localSettings = true } } label: {
                ZStack {
                    Circle().fill(theme.glassTint)
                    if let avatar = account.profile?.avatarUrl {
                        Artwork(url: avatar, radius: 17)
                    } else {
                        Image(systemName: "person.fill")
                            .font(.system(size: 16))
                            .foregroundStyle(theme.secondaryInk)
                    }
                }
                .frame(width: 34, height: 34)
                .clipShape(.circle)
                .frame(width: 48, height: 48)
                .contentShape(.circle)
            }
            .buttonStyle(PressScale(scale: Motion.glyphPressScale))
            .accessibilityLabel(L10n.t("Account"))
        }
        .padding(.horizontal, Phone.gutter)
        .padding(.top, 12)
        .opacity(max(0, 1 - collapse * 1.15))
        .offset(y: -collapse * 6)
    }

    /// The large title's small form, centred over a fading scrim so nothing slides bare under the clock.
    private var compactTitle: some View {
        let top = theme.gradient.first ?? .black
        return Text(L10n.t("Home"))
            .font(.system(size: 17, weight: .semibold))
            .foregroundStyle(theme.ink)
            .frame(maxWidth: .infinity)
            .padding(.top, 6)
            .padding(.bottom, 14)
            .background {
                LinearGradient(stops: [.init(color: top, location: 0), .init(color: top.opacity(0.92), location: 0.7),
                                       .init(color: .clear, location: 1)], startPoint: .top, endPoint: .bottom)
                    .ignoresSafeArea(edges: .top)
            }
            .opacity(collapse)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
    }

    // MARK: "Scelte per te" + Mood Chips + Snapping Tall Cards

    /// Albums and playlists of YouTube Music's home, each once.
    private var collections: [Item] {
        var seen = Set<String>()
        return shelves.flatMap(\.items).filter { ($0.kind == .album || $0.kind == .playlist) && seen.insert($0.id).inserted }
    }

    private var isLoadingFirst: Bool { shelves.isEmpty && failed == nil }

    /// Three from YouTube Music, completed by the listener's mixes; a mood fills the row with its own.
    private var picks: [TopPick] {
        let all = collections
        guard mood == .all else {
            let keyword = mood.rawValue.lowercased()
            let matched = all.filter {
                $0.title.localizedCaseInsensitiveContains(keyword)
                    || ($0.subtitle?.localizedCaseInsensitiveContains(keyword) ?? false)
            }
            if !matched.isEmpty { return matched.prefix(10).map(TopPick.item) }
            // Deterministic rotation by mood so every chip surfaces fresh picks even when titles lack English/Italian tags
            let offset = (Mood.allCases.firstIndex(of: mood) ?? 0) * 2
            guard !all.isEmpty else { return [] }
            return (0..<min(8, all.count)).map { TopPick.item(all[($0 + offset) % all.count]) }
        }
        let fromYouTube = all.prefix(3).map(TopPick.item)
        return fromYouTube + mixes.prefix(3 - fromYouTube.count).map(TopPick.mix)
    }

    /// The mixes the picks above do not already show.
    private var madeForYou: [LocalMix] {
        let shown = Set(picks.map(\.id))
        return mixes.filter { !shown.contains(TopPick.mix($0).id) }
    }

    private var topPicksSection: some View {
        VStack(alignment: .leading, spacing: 12) {
            PhoneSectionHeader(title: L10n.t("Scelte per te"))

            ScrollView(.horizontal) {
                HStack(spacing: 8) {
                    ForEach(Mood.allCases) { m in
                        let on = mood == m
                        Button {
                            withAnimation(theme.fade(Motion.snappy)) { mood = m }
                        } label: {
                            Text(L10n.t(m.rawValue))
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(on ? (theme.isLight ? .white : RGB(0x10, 0x10, 0x12).color) : theme.ink)
                                .padding(.horizontal, 14)
                                .frame(height: 36)
                                .background { SlidingChipBackground(on: on, id: "mood", namespace: chipsNS, place: m.rawValue, fill: theme.ink) }
                        }
                        .buttonStyle(PressScale())
                    }
                }
                .padding(.horizontal, Phone.gutter)
            }
            .scrollIndicators(.hidden)
            .sensoryFeedback(.selection, trigger: mood)

            ScrollView(.horizontal) {
                LazyHStack(alignment: .top, spacing: 14) {
                    // Keyed by item (not position) so a mood change visibly reshuffles the cards.
                    let picks = picks
                    let restScale = theme.motionReduced ? 1 : Motion.enterScale
                    ForEach(stableEntries(picks) { $0.id }) { entry in
                        TopPickCard(pick: entry.value, mood: mood == .all ? nil : L10n.t(mood.rawValue))
                            .containerRelativeFrame(.horizontal) { w, _ in (w - Phone.gutter * 2) * 0.86 }
                            .transition(theme.transition(.lflyAppear))
                            .scrollTransition(.interactive, axis: .horizontal) { c, phase in
                                c.scaleEffect(phase.isIdentity ? 1 : restScale)
                                    .opacity(phase.isIdentity ? 1 : 0.8)
                            }
                    }
                }
                .scrollTargetLayout()
                .padding(.horizontal, Phone.gutter)
            }
            .scrollTargetBehavior(.viewAligned)
            .scrollIndicators(.hidden)
        }
    }

    // MARK: "Ascoltati di recente"

    private var recent: [Song] {
        var seen = Set<String>()
        return Array(library.history.filter { !player.dislikedIds.contains($0.id) && seen.insert($0.id).inserted }.prefix(12))
    }

    private var recentlyPlayedSection: some View {
        let recent = recent
        return VStack(alignment: .leading, spacing: 12) {
            PhoneSectionHeader(title: L10n.t("Ascoltati di recente"))
            ScrollView(.horizontal) {
                LazyHStack(alignment: .top, spacing: 12) {
                    ForEach(Array(recent.enumerated()), id: \.element.id) { idx, song in
                        Button { player.play(recent, from: idx) } label: {
                            VStack(alignment: .leading, spacing: 0) {
                                Artwork(url: song.coverUrl, radius: 16)
                                    .frame(width: 148, height: 148)
                                    .overlay(alignment: .bottomLeading) { recentBadge(song, first: idx == 0) }
                                    .padding(.bottom, 8)
                                Text(song.title).font(.system(size: 14, weight: .semibold)).foregroundStyle(theme.ink).lineLimit(1)
                                Text(song.artist).font(.system(size: 13)).foregroundStyle(theme.secondaryInk).lineLimit(1)
                            }
                            .frame(width: 148, alignment: .leading)
                        }
                        .buttonStyle(PressScale())
                        .songMenu(song)
                    }
                }
                .padding(.horizontal, Phone.gutter)
            }
            .scrollIndicators(.hidden)
        }
    }

    /// The playing bars on the current song, or "RIPRENDI" on the last one when nothing plays.
    @ViewBuilder private func recentBadge(_ song: Song, first: Bool) -> some View {
        if player.current?.id == song.id {
            AnimatedPlayingBars(isPlaying: player.isPlaying)
                .padding(5)
                .background(.black.opacity(0.55), in: .circle)
                .padding(8)
        } else if first, player.current == nil {
            HStack(spacing: 4) {
                Image(systemName: "play.fill").font(.system(size: 10))
                Text(L10n.t("RIPRENDI")).font(.system(size: 11, weight: .bold)).lineLimit(1)
            }
            .foregroundStyle(.white)
            .padding(.leading, 8).padding(.trailing, 10).padding(.vertical, 5)
            .background(.black.opacity(0.55), in: .capsule)
            .padding(8)
        }
    }

    // MARK: "Fatti per te" (Local Taste Mixes)

    /// Rebuild the mixes when favourites, history or the app language change (the shuffle happens once per change).
    private var mixesKey: String { "\(l10n.effectiveCode)|\(library.favorites.count)|\(library.history.count)|\(library.history.first?.id ?? "")" }

    private func buildLocalMixes() -> [LocalMix] {
        var out: [LocalMix] = []
        if !library.favorites.isEmpty {
            out.append(LocalMix(
                id: "mix_favorites",
                title: L10n.t("Brani preferiti"),
                songs: Array(library.favorites.shuffled().prefix(25))
            ))
        }
        if library.history.count >= 4 {
            out.append(LocalMix(
                id: "mix_discovery",
                title: L10n.t("Scelte rapide"),
                songs: Array((library.history.suffix(12) + library.favorites.prefix(8)).uniquedById().prefix(25))
            ))
        }
        let artistGroups = Dictionary(grouping: library.history + library.favorites) { $0.artist }
            .filter { !$0.key.isEmpty && $0.value.count >= 2 }
            .sorted { $0.value.count > $1.value.count }
            .prefix(3)
        for (idx, group) in artistGroups.enumerated() {
            out.append(LocalMix(
                id: "mix_artist_\(idx)",
                title: "Mix · \(group.key)",
                songs: group.value.uniquedById()
            ))
        }
        return out
    }

    /// Every mix as a large square, two per row, no sideways scrolling.
    private var madeForYouSection: some View {
        VStack(alignment: .leading, spacing: 12) {
            PhoneSectionHeader(title: L10n.t("Fatti per te"))
            LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], spacing: 12) {
                ForEach(madeForYou) { mix in
                    NavigationLink(value: mix) {
                        Color.clear
                            .aspectRatio(1, contentMode: .fit)
                            .overlay { Artwork(url: mix.songs.first?.coverUrl, radius: 0) }
                            .overlay {
                                LinearGradient(stops: [.init(color: .clear, location: 0.45), .init(color: .black.opacity(0.72), location: 1)],
                                               startPoint: .top, endPoint: .bottom)
                            }
                            .overlay(alignment: .bottomLeading) {
                                VStack(alignment: .leading, spacing: 0) {
                                    Text(mix.title).font(.system(size: 16, weight: .bold)).foregroundStyle(.white)
                                        .lineLimit(2).multilineTextAlignment(.leading)
                                    Text(L10n.tf("%d brani", mix.songs.count)).font(.system(size: 12)).foregroundStyle(.white.opacity(0.75)).lineLimit(1)
                                }
                                .padding(12)
                            }
                            .clipShape(.rect(cornerRadius: 20))
                            .contentShape(.rect(cornerRadius: 20))
                    }
                    .buttonStyle(PressScale())
                    .contextMenu {
                        Button { player.play(mix.songs) } label: { Label(L10n.t("Riproduci"), systemImage: "play.fill") }
                        Button { library.createPlaylist(mix.title, songs: mix.songs) } label: {
                            Label(L10n.t("Salva nella libreria"), systemImage: "plus.circle")
                        }
                    }
                }
            }
            .padding(.horizontal, Phone.gutter)
        }
    }

    // MARK: LFly DJ Liquid Glass Card

    private var djCard: some View {
        let running = dj.isActive || dj.isBuilding
        let eyebrow = dj.isActive && dj.caption != nil ? djBlockLabel(dj.blockKind) : nil
        let caption: String = {
            if dj.isBuilding { return L10n.t("Il DJ sta preparando la selezione…") }
            if dj.isActive { return dj.caption ?? djBlockLabel(dj.blockKind) }
            return L10n.t("La tua musica, scelta e presentata per te")
        }()

        return Button {
            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
            dj.toggle(player: player, library: library, core: model.core)
        } label: {
            HStack(spacing: 14) {
                ZStack {
                    if dj.isActive && player.isPlaying && !theme.motionReduced {
                        // A soft breathing ring while the DJ plays (stops when paused or reduced).
                        Circle().stroke(theme.accent, lineWidth: 2).frame(width: 48, height: 48)
                            .phaseAnimator([false, true]) { ring, on in
                                ring.scaleEffect(on ? Motion.breatheScale : 1).opacity(on ? 0 : 0.5)
                            } animation: { _ in Motion.breathe }
                    }
                    Circle().fill(theme.accent).frame(width: 48, height: 48)
                    if dj.isActive && player.isPlaying {
                        AnimatedPlayingBars(color: theme.onAccent, isPlaying: true)
                            .transition(theme.transition(.lflyPop))
                    } else {
                        Image(systemName: "headphones")
                            .font(.system(size: 20, weight: .semibold))
                            .foregroundStyle(theme.onAccent)
                            .transition(theme.transition(.lflyPop))
                    }
                }

                VStack(alignment: .leading, spacing: 2) {
                    if let eyebrow {
                        HStack(spacing: 6) {
                            Circle().fill(theme.accent).frame(width: 6, height: 6)
                            Text(eyebrow)
                                .font(.system(size: 11, weight: .bold))
                                .tracking(0.8)
                                .foregroundStyle(theme.secondaryInk)
                                .lineLimit(1)
                                .contentTransition(.opacity)
                        }
                        .transition(theme.transition(.lflyEdge(.top)))
                    }
                    Text(L10n.t("DJ"))
                        .font(.system(size: 22, weight: .bold))
                        .tracking(-0.4)
                        .foregroundStyle(theme.ink)
                    Text(caption)
                        .font(.system(size: 14))
                        .foregroundStyle(theme.secondaryInk)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)
                        .contentTransition(.opacity)
                }

                Spacer(minLength: 4)

                ZStack {
                    if dj.isBuilding {
                        ProgressView().tint(theme.accent)
                            .transition(theme.transition(.lflyPop))
                    } else {
                        Image(systemName: dj.isActive ? "stop.fill" : "play.fill")
                            .font(.system(size: 18, weight: .bold))
                            .foregroundStyle(theme.ink)
                            .lflySymbolReplace()
                            .transition(theme.transition(.lflyPop))
                    }
                }
                .frame(width: 48, height: 48)
                .phoneGlassCircle(interactive: true)
            }
            .animation(theme.fade(Motion.smooth), value: running)
            .animation(theme.fade(Motion.smooth), value: dj.isActive && player.isPlaying)
            .animation(theme.fade(Motion.crossfade), value: caption)
            .padding(14)
            .phoneGlass(radius: 24, interactive: true)
            .padding(.horizontal, Phone.gutter)
            .contentShape(.rect)
        }
        .buttonStyle(PressScale(scale: 0.97))
        .accessibilityLabel(running ? L10n.t("Ferma il DJ") : L10n.t("Avvia il DJ"))
    }

    private func djBlockLabel(_ kind: String) -> String {
        switch kind.lowercased() {
        case "flow": return L10n.t("Un flow dai tuoi più ascoltati")
        case "più ascoltati", "top_played": return L10n.t("I brani che ascolti di più")
        case "artista seguito", "followed_artist": return L10n.t("Dagli artisti che segui")
        case "scoperta", "discovery": return L10n.t("Nuove scoperte per te")
        case "ricordi", "throwback": return L10n.t("Preferiti che non senti da un po'")
        case "mix": return L10n.t("Dai tuoi mix")
        default: return kind.isEmpty ? L10n.t("Un flow dai tuoi più ascoltati") : kind
        }
    }

    // MARK: "Brani per te" (Flat Hairline List)

    /// Songs the row above does not already show: five at first, ten when opened.
    private var songsForYou: [Song] {
        let shown = Set(recent.map(\.id))
        let shelfSongs = shelves.flatMap { $0.items.compactMap(\.song) }
        return Array((library.favorites.prefix(4) + shelfSongs).uniquedById()
            .filter { !shown.contains($0.id) && !player.dislikedIds.contains($0.id) }.prefix(10))
    }

    private var songsForYouSection: some View {
        let list = songsForYou
        let shown = allSongs ? list : Array(list.prefix(5))
        return VStack(alignment: .leading, spacing: 4) {
            PhoneSectionHeader(title: L10n.t("Brani per te"))
            VStack(alignment: .leading, spacing: 0) {
                ForEach(Array(shown.enumerated()), id: \.element.id) { idx, song in
                    HomeSongRow(song: song) { player.play(list, from: idx) }
                    if idx < shown.count - 1 { HomeHairline(inset: 52 + 12) }
                }
                if list.count > 5 {
                    Button { withAnimation(theme.fade(Motion.smooth)) { allSongs.toggle() } } label: {
                        Text(allSongs ? L10n.t("Mostra meno") : L10n.t("Mostra altri"))
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(theme.accent)
                            .frame(minHeight: 48)
                            .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .padding(.top, 4)
                }
            }
            .padding(.horizontal, Phone.gutter)
        }
    }

    // MARK: "Classifiche" (Country vs Europa)

    private var chartsSection: some View {
        VStack(alignment: .leading, spacing: 12) {
            PhoneSectionHeader(title: L10n.t("Classifiche"))

            if charts.map({ !$0.songs.isEmpty && !$0.europe.isEmpty }) ?? false {
                chartTabs.padding(.horizontal, Phone.gutter)
            }

            if chartsLoading && charts == nil {
                ProgressView().tint(theme.accent).frame(maxWidth: .infinity).padding(.vertical, 20)
                    .transition(.opacity)
            } else if let charts {
                if charts.europe.isEmpty || (chartTab == .country && !charts.songs.isEmpty) {
                    let top = Array(charts.songs.prefix(5))
                    VStack(spacing: 0) {
                        ForEach(Array(top.enumerated()), id: \.offset) { idx, song in
                            HomeSongRow(song: song, rank: idx + 1) { player.play(charts.songs, from: idx) }
                            if idx < top.count - 1 { HomeHairline(inset: 28 + 52 + 12) }
                        }
                    }
                    .padding(.horizontal, Phone.gutter)
                    .transition(theme.transition(.opacity.combined(with: .offset(x: -Motion.slideOffset))))
                } else {
                    ScrollView(.horizontal) {
                        LazyHStack(alignment: .top, spacing: 12) {
                            ForEach(Array(charts.europe.enumerated()), id: \.offset) { _, entry in
                                if let topSong = entry.songs.first {
                                    Button { player.play(entry.songs) } label: {
                                        VStack(alignment: .leading, spacing: 2) {
                                            ZStack(alignment: .topLeading) {
                                                Artwork(url: topSong.coverUrl, radius: Phone.cardRadius)
                                                    .frame(width: 160, height: 160)
                                                Text("\(entry.flag) \(entry.name)")
                                                    .font(.system(size: 11, weight: .bold))
                                                    .foregroundStyle(.white)
                                                    .padding(.horizontal, 8)
                                                    .padding(.vertical, 4)
                                                    .background(.black.opacity(0.5), in: .capsule)
                                                    .padding(8)
                                            }
                                            .padding(.bottom, 6)
                                            Text(topSong.title)
                                                .font(.system(size: 15, weight: .semibold))
                                                .foregroundStyle(theme.ink)
                                                .lineLimit(2)
                                                .multilineTextAlignment(.leading)
                                            Text(topSong.artist)
                                                .font(.system(size: 12))
                                                .foregroundStyle(theme.secondaryInk)
                                                .lineLimit(1)
                                        }
                                        .frame(width: 160, alignment: .leading)
                                    }
                                    .buttonStyle(PressScale(scale: 0.96))
                                    .songMenu(topSong)
                                }
                            }
                        }
                        .padding(.horizontal, Phone.gutter)
                    }
                    .scrollIndicators(.hidden)
                    .transition(theme.transition(.opacity.combined(with: .offset(x: Motion.slideOffset))))
                }
            }
        }
        .animation(theme.fade(Motion.smooth), value: charts == nil)
        .sensoryFeedback(.selection, trigger: chartTab)
    }

    /// The phone's segmented control: one track, the chosen half filled with the accent.
    private var chartTabs: some View {
        HStack(spacing: 0) {
            ForEach(ChartTab.allCases) { t in
                let on = chartTab == t
                Button { withAnimation(theme.fade(Motion.snappy)) { chartTab = t } } label: {
                    Text(t == .country ? l10n.chartCountryName : L10n.t("Europa"))
                        .font(.system(size: 14, weight: on ? .bold : .medium))
                        .foregroundStyle(on ? theme.onAccent : theme.secondaryInk)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .background {
                            if on {
                                Capsule().fill(theme.accent)
                                    .matchedGeometryEffect(id: theme.motionReduced ? "chart-\(t.rawValue)" : "chart", in: chipsNS)
                            }
                        }
                        .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .padding(4)
        .frame(height: 44)
        .background(theme.ink.opacity(0.10), in: .capsule)
    }

    private var emptyCard: some View {
        VStack(spacing: 0) {
            Image(systemName: failed == nil ? "music.note" : "wifi.exclamationmark").font(.system(size: 28)).foregroundStyle(theme.secondaryInk)
                .padding(.bottom, 10)
            Text(L10n.t("La tua musica inizia qui")).font(.system(size: 18, weight: .bold)).foregroundStyle(theme.ink)
                .padding(.bottom, 4)
            Text(failed ?? L10n.t("Cerca un brano o esplora le classifiche per iniziare."))
                .font(.system(size: 14)).foregroundStyle(theme.secondaryInk)
            if let onSearch {
                Button(action: onSearch) {
                    Text(L10n.t("Cerca musica")).font(.system(size: 15, weight: .semibold)).foregroundStyle(theme.onAccent)
                        .padding(.horizontal, 24).frame(height: 48).background(theme.accent, in: .capsule)
                }
                .buttonStyle(PressScale())
                .padding(.top, 14)
            }
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(16)
        .phoneGlass(radius: 24)
        .padding(.horizontal, Phone.gutter)
    }

    // MARK: Loaders

    private func loadAll() async {
        async let h: () = loadHome()
        async let c: () = loadCharts()
        _ = await (h, c)
    }

    private func loadHome() async {
        do {
            shelves = try await model.core.home()
            failed = nil
        } catch {
            failed = error.localizedDescription
        }
    }

    private func loadCharts() async {
        chartsLoading = true
        defer { chartsLoading = false }
        let found = await CountryCharts.load(model.core, country: l10n.chartCountry)
        if !Task.isCancelled { charts = found }
    }
}

/// One of the mixes made from the listener's own songs.
struct LocalMix: Identifiable, Hashable {
    let id: String
    let title: String
    let songs: [Song]

    static func == (a: LocalMix, b: LocalMix) -> Bool { a.id == b.id && a.songs.map(\.id) == b.songs.map(\.id) }
    func hash(into h: inout Hasher) { h.combine(id) }
}

/// One card of "Scelte per te": a mix, or an album or playlist of YouTube Music.
private enum TopPick: Identifiable {
    case mix(LocalMix)
    case item(Item)

    var id: String {
        switch self {
        case .mix(let m): m.id
        case .item(let i): "yt_\(i.id)"
        }
    }
}

/// A tall card tinted by its cover: what it is, the cover, the name and who it is by.
private struct TopPickCard: View {
    @Environment(PhoneTheme.self) private var theme
    let pick: TopPick
    let mood: String?
    @State private var colors: [Color] = [RGB(0x22, 0x22, 0x2A).color, RGB(0x12, 0x12, 0x16).color]

    var body: some View {
        Group {
            switch pick {
            case .mix(let mix):
                NavigationLink(value: mix) {
                    card(eyebrow: L10n.t("IL TUO MIX"), title: mix.title, subtitle: mix.songs.prefix(3).map(\.artist).joined(separator: ", "),
                         cover: mix.songs.first?.coverUrl)
                }
            case .item(let item):
                NavigationLink(value: item) {
                    let kind = item.kind == .album ? L10n.t("Album") : L10n.t("Playlist")
                    card(eyebrow: [kind, mood].compactMap { $0 }.joined(separator: " · ").uppercased(), title: item.title,
                         subtitle: item.subtitle ?? "", cover: item.coverUrl)
                }
            }
        }
        .buttonStyle(PressScale())
        .task(id: pick.id) {
            let url: String? = switch pick {
            case .mix(let m): m.songs.first?.coverUrl
            case .item(let i): i.coverUrl
            }
            let started = Date.now
            let g = await ArtworkCache.shared.gradient(url)
            // Cached colours (scrolling back) apply at once; a fresh one from the network fades in.
            let fresh = Date.now.timeIntervalSince(started) > Motion.micro / 2
            withAnimation(fresh ? theme.fade(Motion.smooth) : nil) { colors = [g.top, g.top.mixed(with: .black, 0.45)] }
        }
    }

    private func card(eyebrow: String, title: String, subtitle: String, cover: String?) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(eyebrow).font(.system(size: 11, weight: .bold)).tracking(0.8).foregroundStyle(.white.opacity(0.78)).lineLimit(1)
                .padding(.bottom, 10)
            Color.clear
                .aspectRatio(1, contentMode: .fit)
                .overlay { Artwork(url: cover, radius: 16) }
                .padding(.bottom, 12)
            Text(title).font(.system(size: 20, weight: .bold)).foregroundStyle(.white).lineLimit(1)
            Text(subtitle.isEmpty ? " " : subtitle).font(.system(size: 14)).foregroundStyle(.white.opacity(0.72)).lineLimit(1)
        }
        .padding(16)
        .background(LinearGradient(colors: colors, startPoint: .top, endPoint: .bottom))
        .clipShape(.rect(cornerRadius: 28))
        .contentShape(.rect(cornerRadius: 28))
    }
}

/// A plain song row of Home, with its place in a chart when it has one.
private struct HomeSongRow: View {
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme
    let song: Song
    var rank: Int?
    let play: () -> Void

    var body: some View {
        let current = player.current?.id == song.id
        Button(action: play) {
            HStack(spacing: 0) {
                if let rank {
                    Text("\(rank)").font(.system(size: 14, weight: .black)).monospacedDigit()
                        .foregroundStyle(current ? theme.ink : theme.secondaryInk)
                        .frame(width: 28, alignment: .leading)
                }
                Artwork(url: song.coverUrl, radius: 12)
                    .frame(width: 52, height: 52)
                    .overlay {
                        if current, rank == nil {
                            RoundedRectangle(cornerRadius: 12).fill(.black.opacity(0.45))
                                .overlay { AnimatedPlayingBars(isPlaying: player.isPlaying) }
                        }
                    }
                    .padding(.trailing, 12)
                VStack(alignment: .leading, spacing: 2) {
                    Text(song.title).font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(current && rank == nil ? theme.accent : theme.ink).lineLimit(1)
                    Text(song.artist).font(.system(size: rank == nil ? 13 : 12)).foregroundStyle(theme.secondaryInk).lineLimit(1)
                }
                Spacer(minLength: 8)
                if rank != nil {
                    Image(systemName: current ? "waveform" : "play.fill").font(.system(size: 14))
                        .foregroundStyle(current ? theme.accent : theme.secondaryInk)
                }
            }
            .padding(.vertical, rank == nil ? 4 : 8)
            .contentShape(.rect)
        }
        .buttonStyle(PressScale(scale: Motion.rowPressScale))
        .songMenu(song)
    }
}

private struct HomeHairline: View {
    @Environment(PhoneTheme.self) private var theme
    let inset: CGFloat

    var body: some View {
        Rectangle().fill(theme.ink.opacity(0.12)).frame(height: 0.5).padding(.leading, inset)
    }
}

private extension Array where Element == Song {
    func uniquedById() -> [Song] {
        var seen = Set<String>()
        return filter { seen.insert($0.id).inserted }
    }
}
