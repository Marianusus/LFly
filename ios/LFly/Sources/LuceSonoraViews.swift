import AVFoundation
import MediaPlayer
import NaturalLanguage
import SwiftUI
import Translation
import UIKit

// MARK: - GeminiArtworkMesh

struct GeminiMeshPalette: Equatable {
    var base: Color
    var c1: Color
    var c2: Color
    var c3: Color
    var c4: Color

    static func from(gradient: ArtworkGradient, hasCover: Bool, fallbackAccent: Color) -> GeminiMeshPalette {
        if !hasCover {
            let p = calibrate(fallbackAccent, maxLum: 0.22, minSat: 0.55)
            return GeminiMeshPalette(
                base: calibrate(fallbackAccent, maxLum: 0.045, minSat: 0.35),
                c1: p,
                c2: shiftHue(p, delta: 32, valueScale: 0.88, maxLum: 0.12),
                c3: shiftHue(p, delta: -38, valueScale: 0.75, maxLum: 0.10),
                c4: shiftHue(p, delta: 14, valueScale: 0.62, maxLum: 0.08)
            )
        }
        let c1 = calibrate(gradient.top, maxLum: 0.24, minSat: 0.55)
        let c2 = calibrate(gradient.bottom, maxLum: 0.18, minSat: 0.50)
        let c3 = shiftHue(c1, delta: 38, valueScale: 0.92, maxLum: 0.20)
        let c4 = shiftHue(c2, delta: -34, valueScale: 0.80, maxLum: 0.15)
        let base = calibrate(gradient.bottom, maxLum: 0.06, minSat: 0.40)
        return GeminiMeshPalette(base: base, c1: c1, c2: c2, c3: c3, c4: c4)
    }

    static func calibrate(_ source: Color, maxLum: Double, minSat: Double) -> Color {
        let hsv = source.hsvComponents
        let sat = hsv.s < 0.08 ? hsv.s : min(max(hsv.s, minSat), 0.92)
        var val = min(max(hsv.v, 0.22), 0.80)
        var color = Color(hue: hsv.h / 360.0, saturation: sat, brightness: val)
        var guardCount = 0
        while color.relativeLuminance > maxLum && val > 0.06 && guardCount < 28 {
            val -= 0.025
            color = Color(hue: hsv.h / 360.0, saturation: sat, brightness: val)
            guardCount += 1
        }
        return color
    }

    static func shiftHue(_ source: Color, delta: Double, valueScale: Double, maxLum: Double) -> Color {
        let hsv = source.hsvComponents
        let h = (hsv.h + delta + 360).truncatingRemainder(dividingBy: 360)
        let sat = hsv.s < 0.08 ? hsv.s : min(max(hsv.s, 0.38), 0.86)
        let val = min(max(hsv.v * valueScale, 0.12), 0.62)
        let shifted = Color(hue: h / 360.0, saturation: sat, brightness: val)
        return calibrate(shifted, maxLum: maxLum, minSat: 0.36)
    }
}

/// 4-color HSV-calibrated mesh gradient orbiting at 19s / 27s / 35s (frozen under Reduce Motion).
struct GeminiArtworkMesh: View {
    @Environment(PhoneTheme.self) private var theme
    let coverUrl: String?

    @State private var palette = GeminiMeshPalette.from(gradient: .fallback, hasCover: false, fallbackAccent: RGB(0x1D, 0xB9, 0x54).color)

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 24.0, paused: theme.motionReduced)) { tl in
            let now = tl.date.timeIntervalSinceReferenceDate
            let phaseA = theme.motionReduced ? 0.18 : (now.truncatingRemainder(dividingBy: 19.0) / 19.0)
            let phaseB = theme.motionReduced ? 0.62 : (now.truncatingRemainder(dividingBy: 27.0) / 27.0)
            let phaseC = theme.motionReduced ? 0.84 : (now.truncatingRemainder(dividingBy: 35.0) / 35.0)

            Canvas { ctx, size in
                let w = size.width
                let h = size.height
                let twoPi = 2.0 * Double.pi
                let maxDim = max(w, h)

                let baseGrad = Gradient(stops: [
                    .init(color: palette.base.mixed(with: palette.c1, 0.35), location: 0),
                    .init(color: palette.base, location: 0.55),
                    .init(color: Color(red: 6 / 255, green: 6 / 255, blue: 10 / 255).mixed(with: palette.base, 0.72), location: 1)
                ])
                ctx.fill(
                    Path(CGRect(origin: .zero, size: size)),
                    with: .linearGradient(baseGrad, startPoint: .zero, endPoint: CGPoint(x: 0, y: h))
                )

                let a = phaseA * twoPi
                let b = phaseB * twoPi
                let c = phaseC * twoPi

                func drawLobe(center: CGPoint, color: Color, innerAlpha: Double, outerAlpha: Double, radiusScale: CGFloat) {
                    let grad = Gradient(colors: [color.opacity(innerAlpha), color.opacity(outerAlpha), .clear])
                    ctx.fill(
                        Path(CGRect(origin: .zero, size: size)),
                        with: .radialGradient(grad, center: center, startRadius: 0, endRadius: maxDim * radiusScale)
                    )
                }

                drawLobe(
                    center: CGPoint(x: w * (0.24 + 0.22 * cos(a)), y: h * (0.20 + 0.14 * sin(b))),
                    color: palette.c1, innerAlpha: 0.92, outerAlpha: 0.38, radiusScale: 0.78
                )
                drawLobe(
                    center: CGPoint(x: w * (0.78 + 0.20 * sin(b)), y: h * (0.26 + 0.16 * cos(a))),
                    color: palette.c3, innerAlpha: 0.86, outerAlpha: 0.34, radiusScale: 0.74
                )
                drawLobe(
                    center: CGPoint(x: w * (0.28 + 0.24 * cos(c + 1.2)), y: h * (0.76 + 0.15 * sin(a + 0.7))),
                    color: palette.c2, innerAlpha: 0.88, outerAlpha: 0.34, radiusScale: 0.76
                )
                drawLobe(
                    center: CGPoint(x: w * (0.76 + 0.22 * sin(c + 2.1)), y: h * (0.72 + 0.16 * cos(b + 1.4))),
                    color: palette.c4, innerAlpha: 0.85, outerAlpha: 0.30, radiusScale: 0.72
                )

                let veil = Gradient(stops: [
                    .init(color: Color.black.opacity(0.22), location: 0),
                    .init(color: .clear, location: 0.22),
                    .init(color: .clear, location: 0.76),
                    .init(color: Color.black.opacity(0.28), location: 1)
                ])
                ctx.fill(
                    Path(CGRect(origin: .zero, size: size)),
                    with: .linearGradient(veil, startPoint: .zero, endPoint: CGPoint(x: 0, y: h))
                )
            }
        }
        .ignoresSafeArea()
        .task(id: coverUrl) {
            let g = await ArtworkCache.shared.gradient(coverUrl)
            let next = GeminiMeshPalette.from(gradient: g, hasCover: coverUrl != nil, fallbackAccent: theme.accent)
            withAnimation(theme.motionReduced ? nil : .easeInOut(duration: 0.95)) {
                palette = next
            }
        }
    }
}

// MARK: - LuceSonoraCollectionView

/// Apple Music iOS 26 style album / playlist detail screen ("Luce sonora").
struct LuceSonoraCollectionView: View {
    @Environment(AppModel.self) private var model
    @Environment(Player.self) private var player
    @Environment(Library.self) private var library
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss

    let item: Item
    let list: SongList
    let isAlbum: Bool
    var descriptionText: String? = nil
    var isSaved: Bool = false
    var onToggleSave: (() -> Void)? = nil
    var onArtistTap: (() -> Void)? = nil
    var onSendToChat: (() -> Void)? = nil

    @State private var artworkGradient = ArtworkGradient.fallback
    @State private var scrollOffset: CGFloat = 0
    @State private var descExpanded = false

    private var vividAccent: Color {
        let hsv = theme.accent.hsvComponents
        let pick: Color = hsv.s >= 0.30 ? theme.accent : (theme.accentSecondary.hsvComponents.s >= 0.30 ? theme.accentSecondary : RGB(0x1D, 0xB9, 0x54).color)
        let rgb = RGB(r: Double(UIColor(pick).rgbaComponents.r), g: Double(UIColor(pick).rgbaComponents.g), b: Double(UIColor(pick).rgbaComponents.b))
        return (theme.isLight ? rgb.darkened(to: 0.55) : rgb.lightened(to: 0.55)).color
    }

    private var baseColor: Color {
        theme.gradient.last ?? (theme.isLight ? Color(red: 0.98, green: 0.98, blue: 0.99) : .black)
    }

    private var topWash: Color {
        if theme.isLight {
            return baseColor.mixed(with: artworkGradient.top, 0.20)
        }
        return baseColor.mixed(with: GeminiMeshPalette.calibrate(artworkGradient.top, maxLum: 0.20, minSat: 0.50), 0.88)
    }

    private var midWash: Color {
        if theme.isLight {
            return baseColor.mixed(with: artworkGradient.top, 0.08)
        }
        return baseColor.mixed(with: GeminiMeshPalette.calibrate(artworkGradient.bottom, maxLum: 0.12, minSat: 0.40), 0.55)
    }

    private var barCollapsed: Bool { scrollOffset > 230 }

    private var totalMinutesText: String? {
        guard !list.songs.isEmpty else { return nil }
        let totalSec = list.songs.reduce(Int64(0)) { $0 + $1.durationMs } / 1000
        let mins = max(1, Int(totalSec / 60))
        return "\(list.songs.count) brani, \(mins) min"
    }

    var body: some View {
        ZStack(alignment: .top) {
            LinearGradient(
                stops: [
                    .init(color: topWash, location: 0),
                    .init(color: midWash, location: 0.42),
                    .init(color: baseColor, location: 0.78),
                    .init(color: baseColor, location: 1)
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            .ignoresSafeArea()

            GeometryReader { geo in
                let coverSide = min(max(geo.size.width * 0.66, 196), 290)
                ScrollView {
                    LazyVStack(spacing: 0) {
                        headerBlock(coverSide: coverSide)
                            .padding(.top, 58)
                            .padding(.horizontal, Phone.gutter)

                        trackRows

                        if let summary = totalMinutesText {
                            Text(summary)
                                .font(.system(size: 13))
                                .foregroundStyle(theme.secondaryInk)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(.horizontal, Phone.gutter)
                                .padding(.vertical, 20)
                        }
                    }
                    .padding(.bottom, 32)
                }
                .scrollIndicators(.hidden)
                .onScrollGeometryChange(for: CGFloat.self) { $0.contentOffset.y + $0.contentInsets.top } action: { _, y in
                    scrollOffset = y
                }
            }

            topBar
        }
        .toolbar(.hidden, for: .navigationBar)
        .task(id: list.coverUrl ?? item.coverUrl) {
            let g = await ArtworkCache.shared.gradient(list.coverUrl ?? item.coverUrl)
            withAnimation(theme.motionReduced ? nil : .easeInOut(duration: 0.5)) {
                artworkGradient = g
            }
        }
    }

    private var topBar: some View {
        let dl = library.collectionDownloadProgress(for: list.songs)
        return VStack(spacing: 0) {
            HStack(spacing: 8) {
                Button { dismiss() } label: {
                    Image(systemName: "chevron.left")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(vividAccent)
                        .frame(width: 40, height: 40)
                        .phoneGlassCircle(interactive: true)
                }
                .accessibilityLabel(L10n.t("Indietro"))

                Spacer()

                Text(list.title)
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(theme.ink)
                    .lineLimit(1)
                    .opacity(barCollapsed ? 1 : 0)
                    .animation(theme.motionReduced ? nil : .easeInOut(duration: 0.18), value: barCollapsed)

                Spacer()

                GlassEffectContainer(spacing: 8) {
                    HStack(spacing: 8) {
                        Button {
                            if dl.done == dl.total && dl.total > 0 {
                                list.songs.forEach { library.removeDownload($0) }
                            } else {
                                library.downloadCollection(list.songs, using: model.core)
                            }
                        } label: {
                            ZStack {
                                if dl.active {
                                    ProgressView(value: Double(dl.done), total: Double(max(dl.total, 1)))
                                        .progressViewStyle(.circular)
                                        .controlSize(.small)
                                        .tint(vividAccent)
                                        .transition(theme.transition(.lflyPop))
                                } else if dl.total > 0 && dl.done == dl.total {
                                    Image(systemName: "checkmark.circle.fill")
                                        .font(.system(size: 20))
                                        .foregroundStyle(vividAccent)
                                        .lflyBounce(dl.done == dl.total)
                                        .transition(theme.transition(.lflyPop))
                                } else {
                                    Image(systemName: "arrow.down.circle")
                                        .font(.system(size: 20))
                                        .foregroundStyle(vividAccent)
                                        .transition(theme.transition(.lflyPop))
                                }
                            }
                            .animation(theme.fade(Motion.snappy), value: dl.active)
                            .animation(theme.fade(Motion.snappy), value: dl.total > 0 && dl.done == dl.total)
                            .frame(width: 38, height: 38)
                            .phoneGlassCircle(interactive: true)
                        }
                        .disabled(list.songs.isEmpty)
                        .sensoryFeedback(.success, trigger: dl.total > 0 && dl.done == dl.total) { _, done in done }

                        Menu {
                            if let onToggleSave {
                                Button {
                                    onToggleSave()
                                } label: {
                                    Label(isSaved ? L10n.t("Salvata nella libreria") : L10n.t("Salva nella libreria"),
                                          systemImage: isSaved ? "checkmark.circle" : "plus.circle")
                                }
                            }
                            Button {
                                list.songs.forEach { player.addToQueue($0) }
                                ToastCenter.shared.show(L10n.t("Aggiunto alla coda"), icon: "text.line.last.and.arrowtriangle.forward")
                            } label: {
                                Label(L10n.t("Aggiungi alla coda"), systemImage: "text.line.last.and.arrowtriangle.forward")
                            }
                            if let onSendToChat {
                                Button(action: onSendToChat) {
                                    Label(L10n.t("Invia in Chat"), systemImage: "paperplane")
                                }
                            }
                        } label: {
                            Image(systemName: "ellipsis")
                                .font(.system(size: 18, weight: .semibold))
                                .foregroundStyle(vividAccent)
                                .frame(width: 38, height: 38)
                                .phoneGlassCircle(interactive: true)
                        }
                    }
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 6)
            .background(.ultraThinMaterial.opacity(barCollapsed ? 1 : 0))
            if barCollapsed {
                Divider().overlay(theme.glassBorder)
                    .transition(.opacity)
            }
        }
        .animation(theme.fade(Motion.crossfade), value: barCollapsed)
    }

    private func headerBlock(coverSide: CGFloat) -> some View {
        VStack(spacing: 0) {
            Artwork(url: list.coverUrl ?? item.coverUrl, radius: 10)
                .frame(width: coverSide, height: coverSide)
                .shadow(color: .black.opacity(theme.isLight ? 0.22 : 0.48), radius: 22, y: 12)
                .shrinksOnScrollAway(enabled: !theme.motionReduced)

            Spacer().frame(height: 20)

            Text(list.title)
                .font(.system(size: 22, weight: .semibold))
                .foregroundStyle(theme.ink)
                .multilineTextAlignment(.center)
                .lineLimit(3)

            if let sub = list.subtitle, !sub.isEmpty {
                Spacer().frame(height: 2)
                if let onArtistTap {
                    Button(action: onArtistTap) {
                        Text(sub)
                            .font(.system(size: 22, weight: .regular))
                            .foregroundStyle(vividAccent)
                            .multilineTextAlignment(.center)
                            .lineLimit(2)
                    }
                    .buttonStyle(.plain)
                } else {
                    Text(sub)
                        .font(.system(size: 22, weight: .regular))
                        .foregroundStyle(vividAccent)
                        .multilineTextAlignment(.center)
                        .lineLimit(2)
                }
            }

            if let desc = descriptionText, !desc.isEmpty {
                Spacer().frame(height: 10)
                VStack(spacing: 4) {
                    Text(desc)
                        .font(.system(size: 14))
                        .foregroundStyle(theme.secondaryInk)
                        .multilineTextAlignment(.center)
                        .lineLimit(descExpanded ? nil : 2)
                    Button {
                        withAnimation(theme.motionReduced ? nil : .easeInOut(duration: 0.2)) {
                            descExpanded.toggle()
                        }
                    } label: {
                        Text(L10n.t(descExpanded ? "MENO" : "ALTRO"))
                            .font(.system(size: 12, weight: .bold))
                            .tracking(0.4)
                            .foregroundStyle(theme.ink)
                    }
                    .buttonStyle(.plain)
                }
            }

            Spacer().frame(height: 18)

            GlassEffectContainer(spacing: 12) {
                HStack(spacing: 12) {
                    Button { player.play(list.songs) } label: {
                        Label(L10n.t("Riproduci"), systemImage: "play.fill")
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(vividAccent)
                            .frame(maxWidth: .infinity)
                            .frame(height: 48)
                            .phoneGlassCapsule(interactive: true)
                    }
                    Button { player.play(list.songs.shuffled()) } label: {
                        Label(L10n.t("Casuale"), systemImage: "shuffle")
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(vividAccent)
                            .frame(maxWidth: .infinity)
                            .frame(height: 48)
                            .phoneGlassCapsule(interactive: true)
                    }
                }
            }
            .buttonStyle(PressScale(scale: 0.96))
            .disabled(list.songs.isEmpty)

            Spacer().frame(height: 18)
        }
    }

    private var trackRows: some View {
        let hairline = theme.isLight ? Color.black.opacity(0.11) : Color.white.opacity(0.11)
        return LazyVStack(spacing: 0) {
            ForEach(Array(list.songs.enumerated()), id: \.offset) { idx, song in
                let isCurrent = player.current?.id == song.id
                let leadingOffset: CGFloat = isAlbum ? (Phone.gutter + 28 + 12) : (Phone.gutter + 44 + 12)
                VStack(spacing: 0) {
                    Button { player.play(list.songs, from: idx) } label: {
                        HStack(spacing: 12) {
                            if isAlbum {
                                ZStack {
                                    if isCurrent {
                                        AnimatedPlayingBars(color: vividAccent, isPlaying: player.isPlaying)
                                    } else {
                                        Text("\(idx + 1)")
                                            .font(.system(size: 15))
                                            .monospacedDigit()
                                            .foregroundStyle(theme.secondaryInk)
                                    }
                                }
                                .frame(width: 28)
                            } else {
                                ZStack {
                                    Artwork(url: song.coverUrl ?? list.coverUrl, radius: 6)
                                        .frame(width: 44, height: 44)
                                    if isCurrent {
                                        RoundedRectangle(cornerRadius: 6)
                                            .fill(Color.black.opacity(0.46))
                                            .frame(width: 44, height: 44)
                                        AnimatedPlayingBars(color: .white, isPlaying: player.isPlaying)
                                    }
                                }
                            }

                            VStack(alignment: .leading, spacing: 2) {
                                Text(song.title)
                                    .font(.system(size: 16, weight: isCurrent ? .semibold : .regular))
                                    .foregroundStyle(isCurrent ? vividAccent : theme.ink)
                                    .lineLimit(1)
                                    .animation(theme.fade(Motion.crossfade), value: isCurrent)
                                if !isAlbum && !song.artist.isEmpty {
                                    Text(song.artist)
                                        .font(.system(size: 13))
                                        .foregroundStyle(theme.secondaryInk)
                                        .lineLimit(1)
                                }
                            }

                            Spacer(minLength: 8)

                            if let p = library.downloading[song.id] {
                                ProgressView(value: p).progressViewStyle(.circular).controlSize(.small).tint(vividAccent)
                            } else if library.isDownloaded(song) {
                                Image(systemName: "arrow.down.circle.fill")
                                    .font(.system(size: 15))
                                    .foregroundStyle(theme.secondaryInk)
                            }

                            Menu {
                                SongContextButtons(song: song)
                            } label: {
                                Image(systemName: "ellipsis")
                                    .font(.system(size: 16))
                                    .foregroundStyle(theme.secondaryInk)
                                    .frame(width: 36, height: 36)
                            }
                        }
                        .padding(.leading, Phone.gutter)
                        .padding(.trailing, 10)
                        .padding(.vertical, 7)
                        .frame(minHeight: isAlbum ? 50 : 58)
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .songMenu(song)

                    if idx < list.songs.count - 1 {
                        Rectangle()
                            .fill(hairline)
                            .frame(height: 0.5)
                            .padding(.leading, leadingOffset)
                    }
                }
            }
        }
    }
}

// MARK: - LuceSonoraPlayerView

/// Apple Music iOS 26 "Luce sonora" player sharing GeminiArtworkMesh across Now Playing, Lyrics, and Queue.
struct LuceSonoraPlayerView: View {
    enum Mode { case nowPlaying, lyrics, queue }

    @Environment(Player.self) private var player
    @Environment(Library.self) private var library
    @Environment(LyricsPrefs.self) private var lyricsPrefs
    @Environment(ConnectModel.self) private var connect
    @Environment(PartyManager.self) private var party
    @Environment(ChatStore.self) private var chat
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss

    @State private var mode: Mode
    @State private var dragDismissY: CGFloat = 0
    @State private var menuOpen = false
    @State private var devicesOpen = false
    @State private var partyOpen = false
    @State private var sourcesOpen = false
    @State private var languagesOpen = false
    @State private var syncBarOpen = false
    @State private var translations: [Int: String] = [:]
    @State private var translationConfig: TranslationSession.Configuration?
    /// The big cover flies into the compact header (and back) when the mode changes.
    @Namespace private var coverNS

    init() {
        let d = UserDefaults.standard
        if d.bool(forKey: "showLyrics") {
            _mode = State(initialValue: .lyrics)
        } else if d.bool(forKey: "showQueue") {
            _mode = State(initialValue: .queue)
        } else {
            _mode = State(initialValue: .nowPlaying)
        }
    }

    var body: some View {
        GeometryReader { geo in
            ZStack {
                GeminiArtworkMesh(coverUrl: player.current?.coverUrl)

                VStack(spacing: 0) {
                    grabber

                    Group {
                        switch mode {
                        case .nowPlaying:
                            nowPlayingBody(width: geo.size.width, height: geo.size.height)
                        case .lyrics:
                            VStack(spacing: 0) {
                                compactHeader(isLyrics: true)
                                if syncBarOpen {
                                    LyricsSyncOffsetBar()
                                        .padding(.horizontal, 22)
                                        .padding(.top, 8)
                                        .transition(theme.transition(.lflyEdge(.top)))
                                }
                                lyricsBody
                                    .frame(maxHeight: .infinity)
                                    .animation(theme.fade(Motion.smooth), value: lyricsState)
                                compactPlaybackDeck
                            }
                            .animation(theme.fade(Motion.snappy), value: syncBarOpen)
                        case .queue:
                            VStack(spacing: 0) {
                                compactHeader(isLyrics: false)
                                queueBody
                                    .frame(maxHeight: .infinity)
                                compactPlaybackDeck
                            }
                        }
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .animation(theme.fade(Motion.emphasizedSpring), value: mode)

                    bottomBar
                        .padding(.bottom, max(geo.safeAreaInsets.bottom, 10))
                }
                .padding(.top, geo.safeAreaInsets.top)
                .ignoresSafeArea(edges: .bottom)
            }
            .offset(y: max(0, dragDismissY))
        }
        .preferredColorScheme(.dark)
        .sheet(isPresented: $menuOpen) {
            if let song = player.current { TrackActionsSheet(song: song) }
        }
        .sheet(isPresented: $devicesOpen) { DevicesView() }
        .sheet(isPresented: $partyOpen) { NavigationStack { PartyView() } }
        .sheet(isPresented: $sourcesOpen) { LyricsSourceSheet() }
        .sheet(isPresented: $languagesOpen) { LyricsLanguageSheet() }
        .translationTask(translationConfig) { session in await translate(session) }
        .task(id: translationKey) { prepareTranslation() }
    }

    private var grabber: some View {
        Button {
            switch mode {
            case .queue, .lyrics: mode = .nowPlaying
            case .nowPlaying: dismiss()
            }
        } label: {
            Capsule()
                .fill(Color.white.opacity(0.36))
                .frame(width: 38, height: 5)
                .frame(width: 120, height: 34)
                .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(L10n.t("Chiudi il lettore"))
        .gesture(
            DragGesture(minimumDistance: 8)
                .onChanged { v in
                    if v.translation.height > 0 { dragDismissY = v.translation.height }
                }
                .onEnded { v in
                    if v.translation.height > Motion.dismissDistance || v.predictedEndTranslation.height > Motion.dismissFlick {
                        dismiss()
                    } else {
                        withAnimation(theme.fade(Motion.release(velocity: v.velocity.height, distance: -dragDismissY))) {
                            dragDismissY = 0
                        }
                    }
                }
        )
    }

    // MARK: Now Playing Body

    private func nowPlayingBody(width: CGFloat, height: CGFloat) -> some View {
        let coverSide = max(180, min(width - 64, height - 390))
        let scale: CGFloat = player.isPlaying ? 1.0 : 0.85

        return VStack(spacing: 0) {
            Spacer(minLength: 4)
            SwipeableSquareCover(coverSide: coverSide, scale: scale, coverNS: coverNS, matchID: coverMatchID("big"))
            Spacer(minLength: 14)

            if let song = player.current {
                metaRow(song: song)
            }

            Spacer().frame(height: 16)
            LuceSeekBar()
            Spacer().frame(height: 20)
            LuceTransportControls(playSize: 52, skipSize: 38)
            Spacer().frame(height: 20)
            LuceVolumeBar()

            if let f = connect.following {
                Button { devicesOpen = true } label: {
                    Label(f.name, systemImage: "hifispeaker.fill")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(Color(red: 0x1D / 255, green: 0xB9 / 255, blue: 0x54 / 255))
                        .padding(.horizontal, 14)
                        .padding(.vertical, 6)
                        .phoneGlassCapsule(interactive: true)
                }
                .buttonStyle(.plain)
                .padding(.top, 10)
            } else if let jam = chat.activeJam {
                Label("Jam · \(jam.hostName)", systemImage: "person.2.wave.2.fill")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(theme.accent)
                    .padding(.top, 10)
            }

            Spacer(minLength: 8)
        }
        .padding(.horizontal, 28)
    }

    /// One shared id while motion is on (the cover flies between the two places); distinct ids
    /// under reduced motion, so the change is a plain crossfade.
    private func coverMatchID(_ place: String) -> String { theme.motionReduced ? "cover-\(place)" : "cover" }

    /// Which lyrics state is on screen, so loading → lines → "not found" crossfade.
    private var lyricsState: Int {
        if player.lyricsLoading && player.lyrics == nil { return 0 }
        if let l = player.lyrics, !l.lines.isEmpty { return 1 }
        if let plain = player.lyrics?.plain, !plain.isEmpty { return 2 }
        return 3
    }

    private func metaRow(song: Song) -> some View {
        let fav = library.isFavorite(song)
        return HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                Text(song.title)
                    .font(.system(size: 20, weight: .semibold))
                    .foregroundStyle(.white)
                    .lineLimit(1)
                Text(song.artist)
                    .font(.system(size: 20))
                    .foregroundStyle(Color.white.opacity(0.60))
                    .lineLimit(1)
            }
            .id(song.id)
            .transition(.opacity)
            .animation(theme.fade(Motion.crossfade), value: song.id)
            .frame(maxWidth: .infinity, alignment: .leading)

            GlassEffectContainer(spacing: 8) {
                HStack(spacing: 8) {
                    Button { library.toggleFavorite(song) } label: {
                        Image(systemName: fav ? "heart.fill" : "heart")
                            .font(.system(size: 17, weight: .semibold))
                            .foregroundStyle(fav ? theme.accent : .white)
                            .lflySymbolReplace()
                            .lflyBounce(fav)
                            .frame(width: 36, height: 36)
                            .phoneGlassCircle(interactive: true)
                    }
                    .accessibilityLabel(fav ? L10n.t("Rimuovi dai preferiti") : L10n.t("Aggiungi ai preferiti"))
                    .sensoryFeedback(.impact(weight: .light), trigger: fav)

                    Button { menuOpen = true } label: {
                        Image(systemName: "ellipsis")
                            .font(.system(size: 17, weight: .semibold))
                            .foregroundStyle(.white)
                            .frame(width: 36, height: 36)
                            .phoneGlassCircle(interactive: true)
                    }
                    .accessibilityLabel(L10n.t("Opzioni del brano"))
                }
            }
            .buttonStyle(.plain)
        }
    }

    // MARK: Compact Header (Lyrics & Queue)

    private func compactHeader(isLyrics: Bool) -> some View {
        HStack(spacing: 12) {
            Button { mode = .nowPlaying } label: {
                HStack(spacing: 12) {
                    Artwork(url: player.current?.coverUrl, radius: 6)
                        .matchedGeometryEffect(id: coverMatchID(isLyrics ? "lyrics" : "queue"), in: coverNS)
                        .frame(width: 44, height: 44)
                    VStack(alignment: .leading, spacing: 1) {
                        Text(player.current?.title ?? "")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(.white)
                            .lineLimit(1)
                        Text(player.current?.artist ?? "")
                            .font(.system(size: 14))
                            .foregroundStyle(Color.white.opacity(0.65))
                            .lineLimit(1)
                    }
                    .id(player.current?.id)
                    .transition(.opacity)
                    .animation(theme.fade(Motion.crossfade), value: player.current?.id)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)

            GlassEffectContainer(spacing: 8) {
                HStack(spacing: 8) {
                    if let song = player.current {
                        let fav = library.isFavorite(song)
                        Button { library.toggleFavorite(song) } label: {
                            Image(systemName: fav ? "heart.fill" : "heart")
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundStyle(fav ? theme.accent : .white)
                                .lflySymbolReplace()
                                .lflyBounce(fav)
                                .frame(width: 36, height: 36)
                                .phoneGlassCircle(interactive: true)
                        }
                        .sensoryFeedback(.impact(weight: .light), trigger: fav)
                    }

                    if isLyrics {
                        LyricsOptionsMenu(sourcesOpen: $sourcesOpen, languagesOpen: $languagesOpen, syncBarOpen: $syncBarOpen)
                            .frame(width: 36, height: 36)
                            .phoneGlassCircle(interactive: true)
                    } else {
                        Button { menuOpen = true } label: {
                            Image(systemName: "ellipsis")
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundStyle(.white)
                                .frame(width: 36, height: 36)
                                .phoneGlassCircle(interactive: true)
                        }
                    }
                }
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 22)
        .padding(.top, 4)
        .padding(.bottom, 8)
    }

    // MARK: Lyrics Body

    @ViewBuilder
    private var lyricsBody: some View {
        if player.lyricsLoading && player.lyrics == nil {
            VStack(spacing: 14) {
                ProgressView().tint(.white).controlSize(.large)
                Text(L10n.t("Caricamento testi sincronizzati..."))
                    .font(.subheadline)
                    .foregroundStyle(Color.white.opacity(0.7))
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .transition(theme.transition(.lflyAppear))
        } else if let l = player.lyrics, !l.lines.isEmpty {
            SyncedLyricsList(
                lines: l.lines,
                translations: translations,
                highlight: lyricsPrefs.highlight,
                romanize: lyricsPrefs.romanize,
                syncOffsetMs: lyricsPrefs.syncOffsetMs,
                fontSize: 33,
                focalY: 0.28
            )
            .mask(
                LinearGradient(
                    stops: [
                        .init(color: .clear, location: 0),
                        .init(color: .black, location: 0.08),
                        .init(color: .black, location: 0.90),
                        .init(color: .clear, location: 1)
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
            )
            .transition(theme.transition(.lflyAppear))
        } else if let plain = player.lyrics?.plain, !plain.isEmpty {
            ScrollView {
                let rom = lyricsPrefs.romanize ? LyricsTiming.romanizeText(plain) : ""
                let text = rom.isEmpty ? plain : rom
                Text(text)
                    .font(.system(size: 24, weight: .semibold))
                    .foregroundStyle(.white)
                    .lineSpacing(12)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 24)
                    .padding(.vertical, 20)
            }
            .transition(theme.transition(.lflyAppear))
        } else {
            VStack(spacing: 8) {
                Image(systemName: "music.note").font(.system(size: 42)).foregroundStyle(Color.white.opacity(0.4))
                Text(L10n.t("Nessun testo trovato per questo brano"))
                    .font(.headline)
                    .foregroundStyle(Color.white.opacity(0.7))
                    .multilineTextAlignment(.center)
            }
            .padding(.horizontal, 28)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .transition(theme.transition(.lflyAppear))
        }
    }

    // MARK: Queue Body

    private var queueBody: some View {
        VStack(spacing: 12) {
            GlassEffectContainer(spacing: 10) {
                HStack(spacing: 10) {
                    queueModeCapsule(icon: "shuffle", label: L10n.t("Casuale"), active: player.shuffle) {
                        player.toggleShuffle()
                    }
                    queueModeCapsule(
                        icon: player.repeatMode == .one ? "repeat.1" : "repeat",
                        label: L10n.t("Ripeti"),
                        active: player.repeatMode != .off
                    ) {
                        player.cycleRepeat()
                    }
                    queueModeCapsule(icon: "infinity", label: L10n.t("Riproduzione automatica"), active: player.autoplay) {
                        player.toggleAutoplay()
                    }
                    queueModeCapsule(icon: "person.3.fill", label: L10n.t("LFly Party"), active: party.isActive) {
                        partyOpen = true
                    }
                }
            }
            .padding(.horizontal, 22)

            List {
                Section {
                    if player.index + 1 >= player.queue.count {
                        Text(L10n.t("Nessun brano successivo"))
                            .font(.subheadline)
                            .foregroundStyle(Color.white.opacity(0.55))
                            .listRowBackground(Color.clear)
                            .listRowSeparator(.hidden)
                    } else {
                        // Stable per-entry ids (a song can be queued twice) so rows animate correctly.
                        ForEach(stableEntries(player.queue) { $0.id }) { entry in
                            let i = entry.index, song = entry.value
                            if i >= player.index {
                                Button { player.jump(to: i) } label: {
                                    HStack(spacing: 12) {
                                        Artwork(url: song.coverUrl, radius: 6).frame(width: 44, height: 44)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(song.title)
                                                .font(.system(size: 15, weight: i == player.index ? .semibold : .regular))
                                                .foregroundStyle(i == player.index ? theme.accent : .white)
                                                .lineLimit(1)
                                            Text(song.artist)
                                                .font(.system(size: 13))
                                                .foregroundStyle(Color.white.opacity(0.62))
                                                .lineLimit(1)
                                        }
                                        Spacer()
                                        if i == player.index {
                                            AnimatedPlayingBars(color: theme.accent, isPlaying: player.isPlaying)
                                                .transition(theme.transition(.lflyPop))
                                        }
                                    }
                                    .animation(theme.fade(Motion.crossfade), value: i == player.index)
                                    .contentShape(.rect)
                                }
                                .buttonStyle(.plain)
                                .listRowBackground(Color.clear)
                                .listRowSeparatorTint(Color.white.opacity(0.12))
                            }
                        }
                        .onDelete { offsets in
                            withAnimation(theme.fade(Motion.snappy)) { player.removeFromQueue(at: offsets) }
                        }
                        .onMove { from, to in
                            player.moveInQueue(from: from, to: to)
                        }
                    }
                } header: {
                    HStack {
                        Text(L10n.t("Successivi"))
                            .font(.system(size: 17, weight: .semibold))
                            .foregroundStyle(.white)
                            .textCase(nil)
                        Spacer()
                        if player.index + 1 < player.queue.count {
                            Button(L10n.t("Svuota successivi")) {
                                withAnimation(theme.fade(Motion.snappy)) { player.clearUpcoming() }
                            }
                            .font(.system(size: 14, weight: .medium))
                            .foregroundStyle(Color.white.opacity(0.75))
                            .textCase(nil)
                        }
                    }
                }

                Section {
                    if !player.autoplay {
                        Text(L10n.t("Attiva ∞ per continuare con brani simili al termine della coda."))
                            .font(.subheadline)
                            .foregroundStyle(Color.white.opacity(0.55))
                            .listRowBackground(Color.clear)
                            .listRowSeparator(.hidden)
                    } else {
                        Label(L10n.t("Continua la riproduzione con brani simili al termine della coda"), systemImage: "infinity")
                            .font(.subheadline)
                            .foregroundStyle(Color.white.opacity(0.72))
                            .listRowBackground(Color.clear)
                            .listRowSeparator(.hidden)
                    }
                } header: {
                    Text(L10n.t("Riproduzione automatica"))
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(.white)
                        .textCase(nil)
                }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            .environment(\.editMode, .constant(.active))
        }
    }

    private func queueModeCapsule(icon: String, label: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon)
                .font(.system(size: 18, weight: .semibold))
                .foregroundStyle(active ? theme.onAccent : .white)
                .frame(maxWidth: .infinity)
                .frame(height: 44)
                .background(active ? theme.accent : Color.white.opacity(0.14), in: .capsule)
                .lflyBounce(active)
                .animation(theme.fade(Motion.snappy), value: active)
        }
        .buttonStyle(PressScale())
        .accessibilityLabel(label)
        .accessibilityAddTraits(active ? .isSelected : [])
        .sensoryFeedback(.selection, trigger: active)
    }

    private var compactPlaybackDeck: some View {
        VStack(spacing: 12) {
            LuceSeekBar()
            LuceTransportControls(playSize: 38, skipSize: 28)
        }
        .padding(.horizontal, 26)
        .padding(.top, 8)
        .padding(.bottom, 6)
    }

    // MARK: Bottom 3-Icon Bar

    private var bottomBar: some View {
        HStack {
            Button {
                mode = (mode == .lyrics) ? .nowPlaying : .lyrics
            } label: {
                Image(systemName: mode == .lyrics ? "quote.bubble.fill" : "quote.bubble")
                    .font(.system(size: 20, weight: .semibold))
                    .lflySymbolReplace()
                    .foregroundStyle(mode == .lyrics ? .white : Color.white.opacity(0.65))
                    .frame(width: 48, height: 48)
                    .background(mode == .lyrics ? Color.white.opacity(0.18) : .clear, in: .circle)
            }
            .accessibilityLabel(L10n.t("Testo"))

            Spacer()

            HStack(spacing: 16) {
                RoutePicker(tint: UIColor(Color.white.opacity(0.75)), active: UIColor(theme.accent))
                    .frame(width: 44, height: 44)
                    .accessibilityLabel(L10n.t("Dove si ascolta"))

                Button { devicesOpen = true } label: {
                    Image(systemName: connect.following != nil ? "hifispeaker.2.fill" : "hifispeaker.2")
                        .font(.system(size: 20, weight: .semibold))
                        .foregroundStyle(connect.following != nil ? theme.accent : Color.white.opacity(0.75))
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel(L10n.t("Dispositivi"))
            }

            Spacer()

            Button {
                mode = (mode == .queue) ? .nowPlaying : .queue
            } label: {
                Image(systemName: "list.bullet")
                    .font(.system(size: 20, weight: .semibold))
                    .foregroundStyle(mode == .queue ? .white : Color.white.opacity(0.65))
                    .frame(width: 48, height: 48)
                    .background(mode == .queue ? Color.white.opacity(0.18) : .clear, in: .circle)
            }
            .accessibilityLabel(L10n.t("Coda"))
        }
        .buttonStyle(PressScale(scale: Motion.glyphPressScale))
        .animation(theme.fade(Motion.snappy), value: mode)
        .sensoryFeedback(.selection, trigger: mode)
        .padding(.horizontal, 34)
        .padding(.top, 4)
    }

    // MARK: Translation Helpers

    private var translationKey: String {
        "\(lyricsPrefs.translate)|\(lyricsPrefs.targetLang)|\(player.current?.id ?? "")|\(player.lyrics?.source ?? "")|\(player.lyrics?.lines.count ?? 0)"
    }

    private func prepareTranslation() {
        translations = [:]
        guard lyricsPrefs.translate, let lines = player.lyrics?.lines, !lines.isEmpty else {
            translationConfig = nil
            return
        }
        let sample = lines.prefix(40).map(\.text).joined(separator: " ")
        let r = NLLanguageRecognizer()
        r.processString(sample)
        guard let detected = r.dominantLanguage?.rawValue, detected != "und", detected != lyricsPrefs.targetLang else {
            translationConfig = nil
            return
        }
        translationConfig = .init(source: Locale.Language(identifier: detected), target: Locale.Language(identifier: lyricsPrefs.targetLang))
    }

    private func translate(_ session: TranslationSession) async {
        guard let lines = player.lyrics?.lines else { return }
        let requests = lines.enumerated().compactMap { i, l in
            l.text.trimmingCharacters(in: .whitespaces).isEmpty ? nil : TranslationSession.Request(sourceText: l.text, clientIdentifier: String(i))
        }
        guard let responses = try? await session.translations(from: requests) else { return }
        var out: [Int: String] = [:]
        for r in responses {
            if let id = r.clientIdentifier, let i = Int(id), r.targetText.caseInsensitiveCompare(lines[i].text) != .orderedSame {
                out[i] = r.targetText
            }
        }
        withAnimation(theme.motionReduced ? nil : .easeOut(duration: 0.3)) { translations = out }
    }
}

private struct SwipeableSquareCover: View {
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme
    let coverSide: CGFloat
    let scale: CGFloat
    let coverNS: Namespace.ID
    let matchID: String
    @State private var dragX: CGFloat = 0

    var body: some View {
        let peek: Song? = dragX > 0 ? player.queue[safe: player.index - 1] : dragX < 0 ? player.queue[safe: player.index + 1] : nil
        let progress = min(abs(dragX) / max(coverSide, 1), 1)
        ZStack {
            if let peek, progress > 0.05 {
                Artwork(url: peek.coverUrl, radius: 12)
                    .opacity(progress * 0.65)
            }
            Artwork(url: player.current?.coverUrl, radius: 12)
                .id(player.current?.coverUrl)
                .transition(.opacity)
                .animation(theme.motionReduced ? nil : .easeInOut(duration: 0.45), value: player.current?.coverUrl)
                .offset(x: dragX)
        }
        .clipShape(.rect(cornerRadius: 12))
        // Inside the fixed frame, so the cover itself resizes while flying to/from the header.
        .matchedGeometryEffect(id: matchID, in: coverNS)
        .frame(width: coverSide, height: coverSide)
        .shadow(color: .black.opacity(player.isPlaying ? 0.52 : 0.28), radius: player.isPlaying ? 26 : 12, y: player.isPlaying ? 14 : 6)
        .scaleEffect(scale)
        .animation(theme.motionReduced ? nil : .spring(response: 0.38, dampingFraction: 0.72), value: scale)
        .gesture(
            DragGesture(minimumDistance: 12)
                .onChanged { v in
                    let forward = v.translation.width < 0
                    let can = forward ? (player.index + 1 < player.queue.count || player.autoplay) : player.index > 0
                    if can {
                        dragX = max(-coverSide * 0.45, min(coverSide * 0.45, v.translation.width * 0.65))
                    }
                }
                .onEnded { v in
                    if abs(dragX) > coverSide * 0.22 {
                        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                        if dragX < 0 { player.next() } else { player.previous() }
                    }
                    withAnimation(theme.fade(Motion.release(velocity: v.velocity.width * 0.65, distance: -dragX))) {
                        dragX = 0
                    }
                }
        )
    }
}

private struct LuceSeekBar: View {
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme
    @State private var seeking: Double?

    var body: some View {
        let duration = max(player.duration, 1)
        let fraction = min(max((seeking ?? player.position) / duration, 0), 1)
        VStack(spacing: 4) {
            GeometryReader { g in
                ZStack(alignment: .leading) {
                    Capsule().fill(Color.white.opacity(0.20))
                    Capsule().fill(Color.white.opacity(0.92)).frame(width: g.size.width * fraction)
                }
                .frame(height: seeking == nil ? 4.5 : 8)
                .scaleEffect(x: seeking == nil ? 1 : Motion.seekGrow, y: 1, anchor: .center)
                .frame(maxHeight: .infinity)
                .contentShape(.rect)
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { v in seeking = min(max(v.location.x / g.size.width, 0), 1) * duration }
                        .onEnded { _ in
                            if let s = seeking { player.seek(to: s) }
                            seeking = nil
                        }
                )
                .animation(theme.motionReduced ? nil : .spring(duration: 0.22), value: seeking == nil)
                .sensoryFeedback(.selection, trigger: seeking == nil)
            }
            .frame(height: 24)

            HStack {
                Text(timeText(seeking ?? player.position))
                Spacer()
                if let p = player.currentStreamInfo ?? player.provider {
                    Text(p).font(.system(size: 10)).foregroundStyle(Color.white.opacity(0.55)).lineLimit(1)
                }
                Spacer()
                Text("-" + timeText(max(duration - (seeking ?? player.position), 0)))
            }
            .font(.system(size: 11).monospacedDigit())
            .foregroundStyle(Color.white.opacity(0.60))
        }
    }
}

private struct LuceTransportControls: View {
    @Environment(Player.self) private var player
    let playSize: CGFloat
    let skipSize: CGFloat
    @State private var prevTaps = 0
    @State private var nextTaps = 0
    @State private var playTaps = 0

    var body: some View {
        HStack {
            Spacer()
            Button { prevTaps += 1; player.previous() } label: {
                Image(systemName: "backward.fill").font(.system(size: skipSize)).lflyBounce(prevTaps).frame(width: 58, height: 58)
            }
            .accessibilityLabel(L10n.t("Brano precedente"))
            Spacer()
            ZStack {
                if player.isLoading {
                    ProgressView().tint(.white).controlSize(.large)
                } else {
                    Button { playTaps += 1; player.toggle() } label: {
                        Image(systemName: player.isPlaying ? "pause.fill" : "play.fill")
                            .font(.system(size: playSize))
                            .contentTransition(.symbolEffect(.replace))
                            .frame(width: 72, height: 72)
                    }
                    .accessibilityLabel(player.isPlaying ? L10n.t("Pausa") : L10n.t("Riproduci"))
                }
            }
            Spacer()
            Button { nextTaps += 1; player.next() } label: {
                Image(systemName: "forward.fill").font(.system(size: skipSize)).lflyBounce(nextTaps).frame(width: 58, height: 58)
            }
            .accessibilityLabel(L10n.t("Brano successivo"))
            Spacer()
        }
        .foregroundStyle(.white)
        .buttonStyle(PressScale(scale: Motion.glyphPressScale))
        .sensoryFeedback(.impact(weight: .medium), trigger: playTaps)
        .sensoryFeedback(.selection, trigger: prevTaps + nextTaps)
    }
}

/// Live system volume bar synced via MPVolumeView's UISlider + AVAudioSession.outputVolume,
/// with a visible custom track so both real hardware and Simulator display the bar cleanly.
private struct LuceVolumeBar: View {
    @Environment(PhoneTheme.self) private var theme
    @State private var volume: Float = AVAudioSession.sharedInstance().outputVolume
    @State private var dragging = false
    @State private var hiddenSlider: UISlider?

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: volume <= 0.01 ? "speaker.slash.fill" : "speaker.fill")
                .font(.system(size: 13))
                .foregroundStyle(Color.white.opacity(0.62))
                .lflySymbolReplace()
                .lflyBounce(volume <= 0.01)

            GeometryReader { geo in
                let w = max(geo.size.width, 1)
                let h: CGFloat = dragging ? 8 : 5
                let frac = CGFloat(min(max(volume, 0), 1))
                ZStack(alignment: .leading) {
                    Capsule()
                        .fill(Color.white.opacity(0.22))
                        .frame(height: h)
                    Capsule()
                        .fill(Color.white.opacity(0.86))
                        .frame(width: max(h, w * frac), height: h)
                }
                .frame(maxHeight: .infinity)
                .contentShape(.rect)
                .animation(theme.motionReduced ? nil : .spring(duration: 0.22), value: dragging)
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { g in
                            dragging = true
                            let v = Float(min(max(g.location.x / w, 0), 1))
                            volume = v
                            hiddenSlider?.setValue(v, animated: false)
                        }
                        .onEnded { _ in
                            dragging = false
                        }
                )
            }
            .frame(height: 24)
            .background(
                SystemVolumeBridge(volume: $volume, sliderRef: $hiddenSlider)
                    .frame(width: 1, height: 1)
                    .opacity(0.01)
                    .allowsHitTesting(false)
            )

            Image(systemName: "speaker.wave.3.fill")
                .font(.system(size: 13))
                .foregroundStyle(Color.white.opacity(0.62))
        }
        .onReceive(NotificationCenter.default.publisher(for: Notification.Name("SystemVolumeDidChange"))) { _ in
            if !dragging {
                volume = AVAudioSession.sharedInstance().outputVolume
            }
        }
    }
}

private struct SystemVolumeBridge: UIViewRepresentable {
    @Binding var volume: Float
    @Binding var sliderRef: UISlider?

    func makeUIView(context: Context) -> MPVolumeView {
        let view = MPVolumeView(frame: CGRect(x: 0, y: 0, width: 1, height: 1))
        view.showsVolumeSlider = true
        if let slider = view.subviews.compactMap({ $0 as? UISlider }).first {
            slider.addTarget(context.coordinator, action: #selector(Coordinator.changed(_:)), for: .valueChanged)
            DispatchQueue.main.async { sliderRef = slider }
        }
        return view
    }

    func updateUIView(_ uiView: MPVolumeView, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(volume: $volume) }

    final class Coordinator: NSObject {
        @Binding var volume: Float
        init(volume: Binding<Float>) { _volume = volume }
        @objc func changed(_ sender: UISlider) {
            volume = sender.value
        }
    }
}

private extension UIColor {
    var rgbaComponents: (r: CGFloat, g: CGFloat, b: CGFloat, a: CGFloat) {
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        getRed(&r, green: &g, blue: &b, alpha: &a)
        return (r, g, b, a)
    }
}
