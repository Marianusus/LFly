import SwiftUI

/// Home screen: collapsing large title + Connect & Settings avatar, "Scelte per te" with mood
/// chips & snapping tall cards, "Ascoltati di recente" (RIPRENDI hero + recent rail), "Fatti per te"
/// local taste mixes, LFly DJ Liquid Glass card, "Brani per te" flat hairline list, "Classifiche"
/// (Country vs Europa via core.charts(country:)), and YTM shelves.
struct HomeView: View {
    @Environment(AppModel.self) private var model
    @Environment(Player.self) private var player
    @Environment(Library.self) private var library
    @Environment(DjModel.self) private var dj
    @Environment(L10n.self) private var l10n
    @Environment(PhoneTheme.self) private var theme

    var onDevices: (() -> Void)? = nil
    var onSettings: (() -> Void)? = nil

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
    @State private var localDevices = false
    @State private var localSettings = false
    @State private var scrollOffset: CGFloat = 0

    private var greeting: String {
        switch Calendar.current.component(.hour, from: .now) {
        case 5...11: L10n.t("Buongiorno")
        case 12...17: L10n.t("Buon pomeriggio")
        default: L10n.t("Buonasera")
        }
    }

    var body: some View {
        ZStack(alignment: .top) {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: Phone.sectionGap) {
                    headerSection

                    if !topPicksItems.isEmpty {
                        topPicksSection
                    }

                    if !library.history.isEmpty {
                        recentlyPlayedSection
                    }

                    if !localMixes.isEmpty {
                        madeForYouSection
                    }

                    djCard

                    if !songsForYou.isEmpty {
                        songsForYouSection
                    }

                    if charts != nil || chartsLoading {
                        chartsSection
                    }

                    ForEach(Array(shelves.enumerated()), id: \.offset) { _, shelf in
                        HomeRail(shelf: shelf)
                    }

                    if shelves.isEmpty {
                        if let failed {
                            VStack(spacing: 8) {
                                Image(systemName: "wifi.exclamationmark").font(.title).foregroundStyle(theme.ink)
                                Text(L10n.t("Home non disponibile")).font(.headline).foregroundStyle(theme.ink)
                                Text(failed).font(.footnote).foregroundStyle(theme.secondaryInk).multilineTextAlignment(.center)
                            }
                            .frame(maxWidth: .infinity)
                            .padding(16)
                            .phoneGlass(radius: 24)
                            .padding(.horizontal, Phone.gutter)
                        } else {
                            ProgressView().tint(theme.accent).frame(maxWidth: .infinity).padding(.top, 20)
                        }
                    }
                }
                .padding(.bottom, 20)
            }
            .scrollIndicators(.hidden)
            .onScrollGeometryChange(for: CGFloat.self) { $0.contentOffset.y + $0.contentInsets.top } action: { _, y in
                scrollOffset = y
            }
            .refreshable { await loadAll() }

            if scrollOffset > 52 {
                compactStickyHeader
                    .transition(.opacity)
            }
        }
        .toolbar(.hidden, for: .navigationBar)
        .navigationDestination(for: Item.self) { ItemDestination(item: $0) }
        .sheet(isPresented: $localDevices) { DevicesView() }
        .sheet(isPresented: $localSettings) { NavigationStack { SettingsView() } }
        .task { if shelves.isEmpty { await loadHome() } }
        .task(id: l10n.chartCountry) { await loadCharts() }
    }

    // MARK: Header

    private var headerSection: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack(alignment: .top, spacing: 12) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(greeting)
                        .font(.system(size: 34, weight: .bold))
                        .tracking(-0.7)
                        .foregroundStyle(theme.ink)
                        .lineLimit(2)
                    Text(L10n.t("Continua ad ascoltare, continua a migliorare -Miau"))
                        .font(.system(size: 13.5, weight: .medium))
                        .foregroundStyle(theme.secondaryInk)
                        .lineLimit(2)
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                TopHeaderActions(
                    onDevices: { if let onDevices { onDevices() } else { localDevices = true } },
                    onSettings: { if let onSettings { onSettings() } else { localSettings = true } }
                )
            }
            .padding(.horizontal, Phone.gutter)
            .padding(.top, 12)
            .opacity(max(0, 1 - Double(scrollOffset) / 68.0))

            if player.current == nil, let last = library.history.first {
                HomeHero(song: last) { player.play(library.history, from: 0) }
            }
        }
    }

    private var compactStickyHeader: some View {
        HStack {
            Text(L10n.t("Home"))
                .font(.system(size: 17, weight: .bold))
                .foregroundStyle(theme.ink)
            Spacer()
            TopHeaderActions(
                onDevices: { if let onDevices { onDevices() } else { localDevices = true } },
                onSettings: { if let onSettings { onSettings() } else { localSettings = true } }
            )
        }
        .padding(.horizontal, Phone.gutter)
        .padding(.vertical, 8)
        .background(.ultraThinMaterial)
        .overlay(alignment: .bottom) { Divider().overlay(theme.glassBorder) }
    }

    // MARK: "Scelte per te" + Mood Chips + Snapping Tall Cards

    private var topPicksItems: [Item] {
        let all = shelves.flatMap(\.items).filter { $0.kind != .artist }
        if mood == .all { return Array(all.prefix(12)) }
        let keyword = mood.rawValue.lowercased()
        let matched = all.filter {
            $0.title.localizedCaseInsensitiveContains(keyword)
                || ($0.subtitle?.localizedCaseInsensitiveContains(keyword) ?? false)
        }
        if !matched.isEmpty { return Array(matched.prefix(10)) }
        // Deterministic rotation by mood so every chip surfaces fresh picks even when titles lack English/Italian tags
        let offset = (Mood.allCases.firstIndex(of: mood) ?? 0) * 2
        guard !all.isEmpty else { return [] }
        return (0..<min(8, all.count)).map { all[($0 + offset) % all.count] }
    }

    private var topPicksSection: some View {
        VStack(alignment: .leading, spacing: 12) {
            PhoneSectionHeader(title: L10n.t("Scelte per te"))

            ScrollView(.horizontal) {
                HStack(spacing: 8) {
                    ForEach(Mood.allCases) { m in
                        let on = mood == m
                        Button {
                            withAnimation(theme.reduceMotion ? nil : .easeOut(duration: 0.18)) { mood = m }
                        } label: {
                            Text(L10n.t(m.rawValue))
                                .font(.system(size: 13.5, weight: on ? .semibold : .medium))
                                .foregroundStyle(on ? theme.onAccent : theme.ink)
                                .padding(.horizontal, 14)
                                .frame(height: 34)
                                .background(on ? theme.accent : theme.glassTint, in: .capsule)
                                .overlay(Capsule().strokeBorder(on ? Color.clear : theme.glassBorder, lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, Phone.gutter)
            }
            .scrollIndicators(.hidden)

            ScrollView(.horizontal) {
                LazyHStack(alignment: .top, spacing: 14) {
                    ForEach(Array(topPicksItems.enumerated()), id: \.offset) { _, item in
                        TopPickTallCard(item: item, siblings: topPicksItems)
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

    private var recentlyPlayedSection: some View {
        let recent = Array(library.history.prefix(12))
        return VStack(alignment: .leading, spacing: 12) {
            PhoneSectionHeader(
                title: L10n.t("Ascoltati di recente"),
                subtitle: L10n.t("In base ai tuoi ascolti recenti"),
                action: recent.count > 1 ? (L10n.t("Riproduci tutto"), { player.play(recent) }) : nil
            )
            ScrollView(.horizontal) {
                LazyHStack(alignment: .top, spacing: 12) {
                    ForEach(Array(recent.enumerated()), id: \.offset) { idx, song in
                        Button { player.play(recent, from: idx) } label: {
                            VStack(alignment: .leading, spacing: 6) {
                                Artwork(url: song.coverUrl, radius: 14)
                                    .frame(width: 132, height: 132)
                                    .overlay(alignment: .bottomTrailing) {
                                        if player.current?.id == song.id {
                                            AnimatedPlayingBars(color: .white, isPlaying: player.isPlaying)
                                                .padding(8)
                                                .background(theme.accent, in: .circle)
                                                .padding(8)
                                        }
                                    }
                                Text(song.title).font(.system(size: 13.5, weight: .semibold)).foregroundStyle(theme.ink).lineLimit(1)
                                Text(song.artist).font(.system(size: 12)).foregroundStyle(theme.secondaryInk).lineLimit(1)
                            }
                            .frame(width: 132, alignment: .leading)
                        }
                        .buttonStyle(PressScale(scale: 0.96))
                        .songMenu(song)
                    }
                }
                .padding(.horizontal, Phone.gutter)
            }
            .scrollIndicators(.hidden)
        }
    }

    // MARK: "Fatti per te" (Local Taste Mixes)

    private struct LocalMix: Identifiable {
        let id: String
        let eyebrow: String
        let title: String
        let songs: [Song]
        let tint: Color
    }

    private var localMixes: [LocalMix] {
        var out: [LocalMix] = []
        if !library.favorites.isEmpty {
            out.append(LocalMix(
                id: "mix_favorites",
                eyebrow: L10n.t("IL TUO MIX"),
                title: L10n.t("Brani preferiti"),
                songs: Array(library.favorites.shuffled().prefix(25)),
                tint: theme.accent
            ))
        }
        if library.history.count >= 4 {
            out.append(LocalMix(
                id: "mix_discovery",
                eyebrow: L10n.t("SCELTO PER TE"),
                title: L10n.t("Scelte rapide"),
                songs: Array((library.history.suffix(12) + library.favorites.prefix(8)).uniquedById().prefix(25)),
                tint: Color(red: 0.30, green: 0.49, blue: 1.0)
            ))
        }
        let artistGroups = Dictionary(grouping: library.history + library.favorites) { $0.artist }
            .filter { !$0.key.isEmpty && $0.value.count >= 2 }
            .sorted { $0.value.count > $1.value.count }
            .prefix(3)
        let hues: [Color] = [
            Color(red: 0.65, green: 0.25, blue: 0.85),
            Color(red: 0.95, green: 0.42, blue: 0.20),
            Color(red: 0.08, green: 0.72, blue: 0.65)
        ]
        for (idx, group) in artistGroups.enumerated() {
            out.append(LocalMix(
                id: "mix_artist_\(idx)",
                eyebrow: L10n.t("IL TUO MIX"),
                title: "Mix · \(group.key)",
                songs: group.value.uniquedById(),
                tint: hues[idx % hues.count]
            ))
        }
        return out
    }

    private var madeForYouSection: some View {
        VStack(alignment: .leading, spacing: 12) {
            PhoneSectionHeader(
                title: L10n.t("Fatti per te"),
                subtitle: L10n.t("Generati dai tuoi ascolti. Salvali in libreria quando vuoi.")
            )
            ScrollView(.horizontal) {
                LazyHStack(spacing: 14) {
                    ForEach(localMixes) { mix in
                        VStack(alignment: .leading, spacing: 8) {
                            ZStack(alignment: .bottomLeading) {
                                Artwork(url: mix.songs.first?.coverUrl, radius: 18)
                                    .frame(width: 172, height: 172)
                                LinearGradient(
                                    colors: [.clear, mix.tint.opacity(0.68), .black.opacity(0.84)],
                                    startPoint: .top,
                                    endPoint: .bottom
                                )
                                .clipShape(.rect(cornerRadius: 18))

                                VStack(alignment: .leading, spacing: 2) {
                                    Text(mix.eyebrow)
                                        .font(.system(size: 10, weight: .black))
                                        .tracking(0.8)
                                        .foregroundStyle(.white.opacity(0.85))
                                    Text(mix.title)
                                        .font(.system(size: 16, weight: .bold))
                                        .foregroundStyle(.white)
                                        .lineLimit(2)
                                    Text(L10n.tf("%d brani", mix.songs.count))
                                        .font(.system(size: 12))
                                        .foregroundStyle(.white.opacity(0.75))
                                }
                                .padding(12)
                            }
                            .onTapGesture { player.play(mix.songs) }
                            .contextMenu {
                                Button { player.play(mix.songs) } label: { Label(L10n.t("Riproduci"), systemImage: "play.fill") }
                                Button { library.createPlaylist(mix.title, songs: mix.songs) } label: {
                                    Label(L10n.t("Salva nella libreria"), systemImage: "plus.circle")
                                }
                            }
                        }
                        .frame(width: 172)
                    }
                }
                .padding(.horizontal, Phone.gutter)
            }
            .scrollIndicators(.hidden)
        }
    }

    // MARK: LFly DJ Liquid Glass Card

    private var djCard: some View {
        let running = dj.isActive || dj.isBuilding
        let eyebrow = dj.isActive ? djBlockLabel(dj.blockKind) : nil
        let caption: String = {
            if dj.isBuilding { return L10n.t("Il DJ sta preparando la selezione…") }
            if dj.isActive { return dj.caption ?? eyebrow ?? L10n.t("La tua musica, scelta e presentata per te") }
            return L10n.t("La tua musica, scelta e presentata per te")
        }()

        return Button {
            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
            dj.toggle(player: player, library: library, core: model.core)
        } label: {
            HStack(spacing: 14) {
                ZStack {
                    Circle().fill(theme.accent).frame(width: 48, height: 48)
                    if dj.isActive && player.isPlaying {
                        AnimatedPlayingBars(color: theme.onAccent, isPlaying: true)
                    } else {
                        Image(systemName: "headphones")
                            .font(.system(size: 20, weight: .semibold))
                            .foregroundStyle(theme.onAccent)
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
                        }
                    }
                    Text(L10n.t("DJ"))
                        .font(.system(size: 22, weight: .bold))
                        .foregroundStyle(theme.ink)
                    Text(caption)
                        .font(.system(size: 13.5))
                        .foregroundStyle(theme.secondaryInk)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)
                }

                Spacer(minLength: 4)

                ZStack {
                    if dj.isBuilding {
                        ProgressView().tint(theme.accent)
                    } else {
                        Image(systemName: dj.isActive ? "stop.fill" : "play.fill")
                            .font(.system(size: 18, weight: .bold))
                            .foregroundStyle(theme.ink)
                    }
                }
                .frame(width: 46, height: 46)
                .phoneGlassCircle(interactive: true)
            }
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

    private var songsForYou: [Song] {
        let shelfSongs = shelves.flatMap { $0.items.compactMap(\.song) }
        let combined = (library.favorites.prefix(4) + library.history.prefix(6) + shelfSongs).uniquedById()
        return Array(combined.prefix(6))
    }

    private var songsForYouSection: some View {
        let list = songsForYou
        return VStack(alignment: .leading, spacing: 12) {
            PhoneSectionHeader(
                title: L10n.t("Brani per te"),
                subtitle: L10n.t("Mix e brani scelti dai tuoi ascolti"),
                action: list.count > 1 ? (L10n.t("Riproduci tutto"), { player.play(list) }) : nil
            )
            LazyVStack(spacing: 0) {
                ForEach(Array(list.enumerated()), id: \.offset) { idx, song in
                    Button { player.play(list, from: idx) } label: {
                        SongRow(song: song)
                            .padding(.horizontal, Phone.gutter)
                            .padding(.vertical, 8)
                    }
                    .buttonStyle(.plain)
                    if idx < list.count - 1 {
                        Divider().overlay(theme.glassBorder).padding(.leading, Phone.gutter + 48 + 12)
                    }
                }
            }
        }
    }

    // MARK: "Classifiche" (Country vs Europa)

    private var chartsSection: some View {
        VStack(alignment: .leading, spacing: 12) {
            PhoneSectionHeader(title: L10n.t("Classifiche"))

            HStack(spacing: 8) {
                chartPill(.country, title: l10n.chartCountryName)
                chartPill(.europe, title: L10n.t("Europa"))
            }
            .padding(.horizontal, Phone.gutter)

            if chartsLoading && charts == nil {
                ProgressView().tint(theme.accent).frame(maxWidth: .infinity).padding(.vertical, 20)
            } else if let charts {
                if chartTab == .country {
                    let top = Array(charts.songs.prefix(5))
                    LazyVStack(spacing: 0) {
                        ForEach(Array(top.enumerated()), id: \.offset) { idx, song in
                            Button { player.play(charts.songs, from: idx) } label: {
                                HStack(spacing: 12) {
                                    Text("\(idx + 1)")
                                        .font(.system(size: 16, weight: .bold))
                                        .monospacedDigit()
                                        .foregroundStyle(idx == 0 ? theme.accent : theme.secondaryInk)
                                        .frame(width: 24)
                                    Artwork(url: song.coverUrl, radius: 6).frame(width: 48, height: 48)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(song.title)
                                            .font(.system(size: 15, weight: .semibold))
                                            .foregroundStyle(player.current?.id == song.id ? theme.accent : theme.ink)
                                            .lineLimit(1)
                                        Text(song.artist)
                                            .font(.system(size: 13))
                                            .foregroundStyle(theme.secondaryInk)
                                            .lineLimit(1)
                                    }
                                    Spacer()
                                }
                                .padding(.horizontal, Phone.gutter)
                                .padding(.vertical, 8)
                                .contentShape(.rect)
                            }
                            .buttonStyle(.plain)
                            .songMenu(song)
                            if idx < top.count - 1 {
                                Divider().overlay(theme.glassBorder).padding(.leading, Phone.gutter + 24 + 12 + 48 + 12)
                            }
                        }
                    }
                } else {
                    ScrollView(.horizontal) {
                        LazyHStack(alignment: .top, spacing: 12) {
                            ForEach(Array(charts.europe.enumerated()), id: \.offset) { _, entry in
                                if let topSong = entry.songs.first {
                                    Button { player.play(entry.songs) } label: {
                                        VStack(alignment: .leading, spacing: 6) {
                                            ZStack(alignment: .topLeading) {
                                                Artwork(url: topSong.coverUrl, radius: 16)
                                                    .frame(width: 152, height: 152)
                                                Text("\(entry.flag) \(entry.name)")
                                                    .font(.system(size: 11, weight: .bold))
                                                    .foregroundStyle(.white)
                                                    .padding(.horizontal, 8)
                                                    .padding(.vertical, 4)
                                                    .background(.black.opacity(0.65), in: .capsule)
                                                    .padding(8)
                                            }
                                            Text(topSong.title)
                                                .font(.system(size: 14, weight: .semibold))
                                                .foregroundStyle(theme.ink)
                                                .lineLimit(1)
                                            Text(topSong.artist)
                                                .font(.system(size: 12))
                                                .foregroundStyle(theme.secondaryInk)
                                                .lineLimit(1)
                                        }
                                        .frame(width: 152, alignment: .leading)
                                    }
                                    .buttonStyle(PressScale(scale: 0.96))
                                    .songMenu(topSong)
                                }
                            }
                        }
                        .padding(.horizontal, Phone.gutter)
                    }
                    .scrollIndicators(.hidden)
                }
            }
        }
    }

    private func chartPill(_ target: ChartTab, title: String) -> some View {
        let on = chartTab == target
        return Button {
            withAnimation(theme.reduceMotion ? nil : .easeOut(duration: 0.18)) { chartTab = target }
        } label: {
            Text(title)
                .font(.system(size: 14, weight: on ? .semibold : .medium))
                .foregroundStyle(on ? theme.onAccent : theme.ink)
                .padding(.horizontal, 16)
                .frame(height: 36)
                .background(on ? theme.accent : theme.glassTint, in: .capsule)
                .overlay(Capsule().strokeBorder(on ? Color.clear : theme.glassBorder, lineWidth: 1))
        }
        .buttonStyle(.plain)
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
        charts = try? await model.core.charts(country: l10n.chartCountry)
    }
}

private struct TopPickTallCard: View {
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme
    let item: Item
    let siblings: [Item]
    @State private var topColor: Color = RGB(0x22, 0x22, 0x2A).color

    var body: some View {
        Group {
            if item.kind == .song, let song = item.song {
                Button {
                    let songs = siblings.compactMap(\.song)
                    let idx = songs.firstIndex { $0.id == song.id } ?? 0
                    player.play(songs.isEmpty ? [song] : songs, from: idx)
                } label: { cardBody }
                .songMenu(song)
            } else {
                NavigationLink(value: item) { cardBody }
            }
        }
        .buttonStyle(PressScale(scale: 0.96))
        .task(id: item.coverUrl) {
            let g = await ArtworkCache.shared.gradient(item.coverUrl)
            topColor = g.top
        }
    }

    private var cardBody: some View {
        ZStack(alignment: .bottomLeading) {
            LinearGradient(
                colors: [topColor, topColor.mixed(with: .black, 0.45)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            VStack(alignment: .leading, spacing: 10) {
                Artwork(url: item.coverUrl, radius: 14)
                    .frame(width: 184, height: 184)
                    .shadow(color: .black.opacity(0.35), radius: 12, y: 6)
                VStack(alignment: .leading, spacing: 2) {
                    Text(item.title)
                        .font(.system(size: 15, weight: .bold))
                        .foregroundStyle(.white)
                        .lineLimit(1)
                    if let sub = item.subtitle {
                        Text(sub)
                            .font(.system(size: 12.5))
                            .foregroundStyle(Color.white.opacity(0.75))
                            .lineLimit(1)
                    }
                }
            }
            .padding(14)
        }
        .frame(width: 212, height: 266)
        .clipShape(.rect(cornerRadius: 22))
        .overlay(RoundedRectangle(cornerRadius: 22).strokeBorder(Color.white.opacity(0.14), lineWidth: 0.5))
    }
}

/// The phone's hero: a glass card with the cover, a dot and "RIPRENDI", title and artist, and play.
private struct HomeHero: View {
    @Environment(PhoneTheme.self) private var theme
    let song: Song
    let play: () -> Void

    var body: some View {
        Button(action: play) {
            HStack(spacing: 14) {
                Artwork(url: song.coverUrl, radius: Phone.cardRadius).frame(width: 104, height: 104)
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 6) {
                        Circle().fill(theme.accent).frame(width: 6, height: 6)
                        Text(L10n.t("RIPRENDI")).font(.system(size: 11, weight: .black)).tracking(0.7).foregroundStyle(theme.accent)
                    }
                    Text(song.title).font(.system(size: 21, weight: .bold)).foregroundStyle(theme.ink).lineLimit(2)
                    Text(song.artist).font(.system(size: 14)).foregroundStyle(theme.secondaryInk).lineLimit(1)
                }
                Spacer(minLength: 0)
                Image(systemName: "play.fill")
                    .font(.system(size: 20))
                    .foregroundStyle(theme.onAccent)
                    .frame(width: 48, height: 48)
                    .background(theme.accent, in: .circle)
            }
            .padding(12)
            .phoneGlass(radius: 24, interactive: true)
            .contentShape(.rect)
        }
        .buttonStyle(PressScale(scale: 0.96))
        .padding(.horizontal, Phone.gutter)
        .accessibilityLabel(L10n.tf("Riprendi %@ di %@", song.title, song.artist))
    }
}

/// A YouTube Music shelf as the phone's rail: header, then 160 pt cards.
private struct HomeRail: View {
    @Environment(Player.self) private var player
    let shelf: Shelf

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            let songs = shelf.items.compactMap(\.song)
            PhoneSectionHeader(title: shelf.title, action: songs.count > 1 ? (L10n.t("Riproduci tutto"), { player.play(songs) }) : nil)
            ScrollView(.horizontal) {
                LazyHStack(alignment: .top, spacing: 12) {
                    ForEach(Array(shelf.items.enumerated()), id: \.offset) { _, item in
                        ItemLink(item: item, siblings: shelf.items)
                    }
                }
                .padding(.horizontal, Phone.gutter)
            }
            .scrollIndicators(.hidden)
        }
    }
}

/// Opens what a card stands for: a song plays (with its shelf as the queue), the rest opens.
struct ItemLink: View {
    @Environment(Player.self) private var player
    let item: Item
    var siblings: [Item] = []

    var body: some View {
        switch item.kind {
        case .song:
            Button {
                let songs = siblings.compactMap(\.song)
                let start = songs.firstIndex { $0.id == item.id } ?? 0
                player.play(songs.isEmpty ? [item.song].compactMap { $0 } : songs, from: start)
            } label: { ItemCard(item: item) }
            .buttonStyle(PressScale(scale: 0.96))
            .modifier(OptionalSongMenu(song: item.song))
        case .album, .playlist, .artist:
            NavigationLink(value: item) { ItemCard(item: item) }.buttonStyle(PressScale(scale: 0.96))
        }
    }
}

private struct OptionalSongMenu: ViewModifier {
    let song: Song?
    func body(content: Content) -> some View {
        if let song { content.songMenu(song) } else { content }
    }
}

private extension Array where Element == Song {
    func uniquedById() -> [Song] {
        var seen = Set<String>()
        return filter { seen.insert($0.id).inserted }
    }
}
