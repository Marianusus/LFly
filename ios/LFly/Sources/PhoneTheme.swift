import SwiftUI
import UIKit

/// Two accents from a cover: the vivid warm and the vivid cool pixels' averages (CoverPalette.accentFrom).
struct CoverAccent: Equatable {
    var primary: RGB
    var secondary: RGB

    static let fallback = CoverAccent(primary: RGB(0x1D, 0xB9, 0x54), secondary: RGB(0x4D, 0x7C, 0xFF))

    static func from(_ image: UIImage) -> CoverAccent {
        let side = 32
        guard let cg = image.cgImage,
              let ctx = CGContext(data: nil, width: side, height: side, bitsPerComponent: 8, bytesPerRow: side * 4,
                                  space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
        else { return .fallback }
        ctx.draw(cg, in: CGRect(x: 0, y: 0, width: side, height: side))
        guard let p = ctx.data?.assumingMemoryBound(to: UInt8.self) else { return .fallback }
        var warm = (0, 0, 0, 0), cool = (0, 0, 0, 0), all = (0, 0, 0, 0)
        for i in 0..<(side * side) {
            let o = i * 4
            if p[o + 3] < 32 { continue }
            let r = Int(p[o]), g = Int(p[o + 1]), b = Int(p[o + 2])
            let hi = max(r, g, b), lo = min(r, g, b)
            let sat = hi <= 0 ? 0 : Double(hi - lo) / Double(hi)
            let luma = (0.299 * Double(r) + 0.587 * Double(g) + 0.114 * Double(b)) / 255
            all = (all.0 + r, all.1 + g, all.2 + b, all.3 + 1)
            if sat >= 0.22, (0.10...0.94).contains(luma) {
                if r >= b { warm = (warm.0 + r, warm.1 + g, warm.2 + b, warm.3 + 1) } else { cool = (cool.0 + r, cool.1 + g, cool.2 + b, cool.3 + 1) }
            }
        }
        guard all.3 > 0 else { return .fallback }
        func avg(_ t: (Int, Int, Int, Int)) -> RGB { RGB(t.0 / t.3, t.1 / t.3, t.2 / t.3) }
        let primary = warm.3 > 0 ? avg(warm) : cool.3 > 0 ? avg(cool) : avg(all)
        let secondary = cool.3 > 0 ? avg(cool) : warm.3 > 0 ? avg(warm) : primary.mix(.white, 0.35)
        return CoverAccent(primary: primary, secondary: secondary)
    }
}

/// A colour as the phone's colour math wants it (0…1 channels).
struct RGB: Equatable, Hashable {
    var r: Double, g: Double, b: Double

    init(_ r: Int, _ g: Int, _ b: Int) { self.r = Double(r) / 255; self.g = Double(g) / 255; self.b = Double(b) / 255 }
    init(r: Double, g: Double, b: Double) { self.r = r; self.g = g; self.b = b }

    static let black = RGB(r: 0, g: 0, b: 0), white = RGB(r: 1, g: 1, b: 1)

    init?(hex: String) {
        let clean = hex.trimmingCharacters(in: CharacterSet.alphanumerics.inverted)
        guard clean.count == 6, let v = Int(clean, radix: 16) else { return nil }
        self.init(v >> 16 & 0xFF, v >> 8 & 0xFF, v & 0xFF)
    }

    var hex: String { String(format: "%02X%02X%02X", Int((r * 255).rounded()), Int((g * 255).rounded()), Int((b * 255).rounded())) }

    var luma: Double { min(max(0.299 * r + 0.587 * g + 0.114 * b, 0), 1) }
    var color: Color { Color(red: r, green: g, blue: b) }

    func mix(_ o: RGB, _ t: Double) -> RGB {
        let f = min(max(t, 0), 1)
        return RGB(r: r + (o.r - r) * f, g: g + (o.g - g) * f, b: b + (o.b - b) * f)
    }

    /// Toward black until luma ≤ max (clampLumaDark).
    func darkened(to maxLuma: Double) -> RGB { luma <= maxLuma || luma <= 0.0001 ? self : RGB.black.mix(self, maxLuma / luma) }
    /// Toward white until luma ≥ min (clampLumaLight).
    func lightened(to minLuma: Double) -> RGB { luma >= minLuma ? self : mix(.white, (minLuma - luma) / (1 - luma)) }
}

/// The resolved canvas, gradient stops, accent, ink and Liquid Glass colours across 5 modes.
@MainActor
@Observable
final class PhoneTheme {
    enum Mode: String, CaseIterable, Identifiable {
        case amoled, white, dynamicDark, dynamicLight, dynamicCover
        var id: String { rawValue }

        var isLight: Bool { self == .white || self == .dynamicLight }
        var isDynamic: Bool { self == .dynamicDark || self == .dynamicLight || self == .dynamicCover }

        var titleKey: String {
            switch self {
            case .amoled: "Nero AMOLED"
            case .white: "Bianco"
            case .dynamicDark: "Dinamico scuro"
            case .dynamicLight: "Dinamico chiaro"
            case .dynamicCover: "Copertina dinamica"
            }
        }

        var subtitleKey: String {
            switch self {
            case .amoled: "Nero assoluto con vetro satinato e accento LFly"
            case .white: "Canvas chiaro, vetro avorio e testo scuro ad alto contrasto"
            case .dynamicDark: "Sfondo scuro derivato dalla copertina in riproduzione"
            case .dynamicLight: "Sfondo chiaro pastello derivato dalla copertina"
            case .dynamicCover: "La copertina in riproduzione, sfocata e in movimento, come sfondo dell'app"
            }
        }

        var title: String { L10n.t(titleKey) }
        var subtitle: String { L10n.t(subtitleKey) }

        static func parse(_ raw: String?) -> Mode? {
            guard let raw else { return nil }
            switch raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
            case "amoled", "amoled_black": return .amoled
            case "white", "pure_white": return .white
            case "dynamicdark", "dynamic_dark": return .dynamicDark
            case "dynamiclight", "dynamic_light": return .dynamicLight
            case "dynamiccover", "dynamic_cover": return .dynamicCover
            default: return Mode(rawValue: raw)
            }
        }
    }

    struct AccentSwatch: Identifiable, Equatable {
        let id: String
        let nameKey: String
        let rgb: RGB
        let isPremium: Bool
    }

    /// Exact 10 Standard + 10 Premium swatches from Android AccentPalette.kt.
    static let accents: [AccentSwatch] = [
        // Standard (10)
        AccentSwatch(id: "emerald", nameKey: "Smeraldo", rgb: RGB(0x1D, 0xB9, 0x54), isPremium: false),
        AccentSwatch(id: "blue", nameKey: "Blu", rgb: RGB(0x4D, 0x7C, 0xFF), isPremium: false),
        AccentSwatch(id: "indigo", nameKey: "Indaco", rgb: RGB(0x5B, 0x5B, 0xD6), isPremium: false),
        AccentSwatch(id: "violet", nameKey: "Viola", rgb: RGB(0x7C, 0x4D, 0xFF), isPremium: false),
        AccentSwatch(id: "pink", nameKey: "Rosa", rgb: RGB(0xFF, 0x2D, 0x78), isPremium: false),
        AccentSwatch(id: "red", nameKey: "Rosso", rgb: RGB(0xFF, 0x3B, 0x30), isPremium: false),
        AccentSwatch(id: "orange", nameKey: "Arancio", rgb: RGB(0xFF, 0x7A, 0x00), isPremium: false),
        AccentSwatch(id: "amber", nameKey: "Ambra", rgb: RGB(0xFF, 0xB3, 0x00), isPremium: false),
        AccentSwatch(id: "teal", nameKey: "Verde acqua", rgb: RGB(0x00, 0xBF, 0xA5), isPremium: false),
        AccentSwatch(id: "cyan", nameKey: "Ciano", rgb: RGB(0x00, 0xB8, 0xD9), isPremium: false),
        // Premium (10)
        AccentSwatch(id: "champagne_gold", nameKey: "Champagne", rgb: RGB(0xD4, 0xAF, 0x37), isPremium: true),
        AccentSwatch(id: "rose_gold", nameKey: "Oro rosa", rgb: RGB(0xB7, 0x6E, 0x79), isPremium: true),
        AccentSwatch(id: "platinum", nameKey: "Platino", rgb: RGB(0xC9, 0xCC, 0xD1), isPremium: true),
        AccentSwatch(id: "titanium", nameKey: "Titanio", rgb: RGB(0x5C, 0x66, 0x70), isPremium: true),
        AccentSwatch(id: "sapphire", nameKey: "Zaffiro", rgb: RGB(0x1F, 0x4F, 0xD8), isPremium: true),
        AccentSwatch(id: "midnight", nameKey: "Mezzanotte", rgb: RGB(0x20, 0x30, 0x4A), isPremium: true),
        AccentSwatch(id: "burgundy", nameKey: "Bordeaux", rgb: RGB(0x8E, 0x1B, 0x3A), isPremium: true),
        AccentSwatch(id: "bronze", nameKey: "Bronzo", rgb: RGB(0xA9, 0x71, 0x4B), isPremium: true),
        AccentSwatch(id: "obsidian", nameKey: "Ossidiana", rgb: RGB(0x3A, 0x3F, 0x44), isPremium: true),
        AccentSwatch(id: "sand", nameKey: "Sabbia", rgb: RGB(0xC2, 0xA8, 0x78), isPremium: true),
    ]

    private(set) var accentPair = CoverAccent.fallback
    private(set) var cover: String?
    private var cache: [String: CoverAccent] = [:]

    var mode: Mode {
        didSet { UserDefaults.standard.set(mode.rawValue, forKey: "appearance") }
    }

    var liquidGlass: Bool {
        didSet { UserDefaults.standard.set(liquidGlass, forKey: "liquidGlass") }
    }

    var reduceMotion: Bool {
        didSet { UserDefaults.standard.set(reduceMotion, forKey: "reduceMotion") }
    }

    /// iOS Settings > Accessibility > Reduce Motion, fed from RootView (not persisted).
    var systemReduceMotion = false

    /// The app's "Riduci animazioni" OR the system flag: every animation checks this.
    var motionReduced: Bool { reduceMotion || systemReduceMotion }

    var userAccent: RGB? {
        didSet {
            if let ua = userAccent {
                UserDefaults.standard.set(ua.hex, forKey: "accent")
            } else {
                UserDefaults.standard.removeObject(forKey: "accent")
            }
            if cover == nil || !mode.isDynamic {
                let resolved = resolvedUserAccent
                set(CoverAccent(primary: resolved, secondary: resolved))
            }
        }
    }

    init() {
        let d = UserDefaults.standard
        self.mode = Mode.parse(d.string(forKey: "appearance")) ?? .dynamicDark
        self.liquidGlass = d.object(forKey: "liquidGlass") as? Bool ?? true
        self.reduceMotion = d.bool(forKey: "reduceMotion")
        let savedAccent = RGB(hex: d.string(forKey: "accent") ?? "") ?? RGB(0x1D, 0xB9, 0x54)
        self.userAccent = savedAccent
        self.accentPair = CoverAccent(primary: savedAccent, secondary: savedAccent)
    }

    var resolvedUserAccent: RGB { userAccent ?? RGB(0x1D, 0xB9, 0x54) }

    var isLight: Bool { mode.isLight }
    var preferredColorScheme: ColorScheme { isLight ? .light : .dark }

    var ink: Color {
        isLight ? Color(red: 0x15 / 255, green: 0x15 / 255, blue: 0x1A / 255) : .white
    }

    var secondaryInk: Color {
        isLight ? Color(red: 0x15 / 255, green: 0x15 / 255, blue: 0x1A / 255).opacity(0.70) : Color.white.opacity(0.70)
    }

    var tertiaryInk: Color {
        isLight ? Color(red: 0x15 / 255, green: 0x15 / 255, blue: 0x1A / 255).opacity(0.50) : Color.white.opacity(0.45)
    }

    var glassTint: Color {
        switch mode {
        case .amoled, .dynamicDark, .dynamicCover:
            return Color.white.opacity(0x14 / 255.0)
        case .white:
            return Color.black.opacity(0x0F / 255.0)
        case .dynamicLight:
            return Color.white.opacity(0.72)
        }
    }

    var glassBorder: Color {
        switch mode {
        case .amoled, .dynamicDark, .dynamicCover:
            return Color.white.opacity(0x26 / 255.0)
        case .white:
            return Color.black.opacity(0x1F / 255.0)
        case .dynamicLight:
            return Color.black.opacity(0x18 / 255.0)
        }
    }

    var accent: Color {
        let base = (!mode.isDynamic || cover == nil) ? resolvedUserAccent : accentPair.primary
        return (isLight ? base.darkened(to: 0.55) : base.lightened(to: 0.55)).color
    }

    var accentSecondary: Color {
        let base = (!mode.isDynamic || cover == nil) ? resolvedUserAccent : accentPair.secondary
        return (isLight ? base.darkened(to: 0.55) : base.lightened(to: 0.55)).color
    }

    /// Contrast-safe foreground on `accent` (black on bright emerald/amber, white on deep sapphire/bordeaux).
    var onAccent: Color {
        accent.relativeLuminance > 0.32 ? Color(red: 0x15 / 255, green: 0x15 / 255, blue: 0x1A / 255) : .white
    }

    var gradient: [Color] {
        switch mode {
        case .amoled:
            return [.black, .black, .black]
        case .white:
            return [.white, RGB(0xF7, 0xF7, 0xFB).color, RGB(0xF1, 0xF1, 0xF6).color]
        case .dynamicDark, .dynamicCover:
            return [
                RGB.black.mix(accentPair.primary, 0.55).darkened(to: 0.29).color,
                RGB.black.mix(accentPair.secondary, 0.34).darkened(to: 0.19).color,
                RGB(0x05, 0x05, 0x09).color
            ]
        case .dynamicLight:
            return [
                RGB.white.mix(accentPair.primary, 0.42).lightened(to: 0.82).color,
                RGB.white.mix(accentPair.secondary, 0.25).lightened(to: 0.88).color,
                RGB(0xFC, 0xFC, 0xFF).color
            ]
        }
    }

    var chromeTint: Color {
        switch mode {
        case .amoled:
            return RGB(0x0B, 0x0B, 0x12).color.opacity(0xF0 / 255.0)
        case .white:
            return RGB(0xF9, 0xF9, 0xFC).color.opacity(0.95)
        case .dynamicLight:
            return RGB(0xF7, 0xF7, 0xFC).mix(accentPair.primary.darkened(to: 0.55), 0.08).color.opacity(0.94)
        case .dynamicDark, .dynamicCover:
            return RGB(0x10, 0x10, 0x16).mix(accentPair.primary.lightened(to: 0.55), mode == .dynamicCover ? 0.16 : 0.10).color.opacity(mode == .dynamicCover ? 0.90 : 0.94)
        }
    }

    var chromeBorder: Color {
        isLight ? Color.black.opacity(0.12) : Color.white.opacity(0x30 / 255.0)
    }

    // Legacy static fallbacks kept only for non-theme-aware contexts
    static let chromeBorder = Color.white.opacity(0x30 / 255.0)
    static let glassTint = Color.white.opacity(0x14 / 255.0)
    static let glassBorder = Color.white.opacity(0x26 / 255.0)
    static let textSecondary = Color.white.opacity(0.70)
    static let textTertiary = Color.white.opacity(0.45)

    /// Follows the playing cover (the phone's dynamic theme).
    func follow(cover url: String?) async {
        cover = url
        guard let url, let u = URL(string: url) else {
            let resolved = resolvedUserAccent
            return set(CoverAccent(primary: resolved, secondary: resolved))
        }
        if let a = cache[url] { set(a); return }
        guard let image = await ArtworkCache.shared.image(url, u) else { return }
        let a = CoverAccent.from(image)
        if cache.count > 120 { cache.removeAll() }
        cache[url] = a
        set(a)
    }

    private func set(_ a: CoverAccent) {
        withAnimation(motionReduced ? nil : .easeInOut(duration: 0.38)) { accentPair = a }
    }
}

/// The canvas behind every tab: the vertical gradient, radial accent glow, or 3 orbiting cover layers.
struct PhoneBackground: View {
    @Environment(PhoneTheme.self) private var theme

    var body: some View {
        ZStack {
            LinearGradient(colors: theme.gradient, startPoint: .top, endPoint: .bottom)
            switch theme.mode {
            case .dynamicDark:
                RadialGradient(colors: [theme.accent.opacity(0.32), theme.accent.opacity(0.12), .clear],
                               center: .center, startRadius: 0, endRadius: 520)
            case .dynamicLight:
                RadialGradient(colors: [theme.accent.opacity(0.16), theme.accentSecondary.opacity(0.08), .clear],
                               center: .topLeading, startRadius: 0, endRadius: 560)
            case .dynamicCover:
                FlowingCoverBackdrop(coverUrl: theme.cover, reduceMotion: theme.motionReduced)
            case .amoled, .white:
                EmptyView()
            }
        }
        .ignoresSafeArea()
    }
}

/// 3 orbiting & counter-rotating blurred cover layers (`36s` loop, frozen under `reduceMotion`) + dark veil.
private struct FlowingCoverBackdrop: View {
    let coverUrl: String?
    let reduceMotion: Bool
    @State private var loadedImage: UIImage?

    var body: some View {
        GeometryReader { g in
            ZStack {
                if let img = loadedImage ?? ArtworkCache.shared.cachedImage(coverUrl) {
                    TimelineView(.animation(minimumInterval: 1.0 / 24.0, paused: reduceMotion)) { tl in
                        let phase: Double = reduceMotion
                            ? 0.18 * 2 * .pi
                            : (tl.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 36.0) / 36.0) * 2 * .pi
                        let side = max(g.size.width, g.size.height)
                        ZStack {
                            coverLayer(img, size: g.size, side: side, t: phase, turns: 1, orbit: 0.16, phaseOffset: 0.0, scale: 1.9, alpha: 1.0)
                            coverLayer(img, size: g.size, side: side, t: phase, turns: -1, orbit: 0.22, phaseOffset: 2.1, scale: 1.7, alpha: 0.8)
                            coverLayer(img, size: g.size, side: side, t: phase, turns: 2, orbit: 0.26, phaseOffset: 4.2, scale: 1.6, alpha: 0.65)
                        }
                        .saturation(1.45)
                        .blur(radius: 58)
                    }
                    .transition(.opacity)
                }
                LinearGradient(
                    colors: [Color.black.opacity(0.22), Color.black.opacity(0.32), Color.black.opacity(0.58)],
                    startPoint: .top,
                    endPoint: .bottom
                )
            }
            .frame(width: g.size.width, height: g.size.height)
            .clipped()
        }
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.85), value: coverUrl)
        .task(id: coverUrl) {
            guard let coverUrl, let u = URL(string: coverUrl) else {
                loadedImage = nil
                return
            }
            loadedImage = await ArtworkCache.shared.image(coverUrl, u)
        }
    }

    private func coverLayer(_ img: UIImage, size: CGSize, side: CGFloat, t: Double, turns: Double, orbit: Double, phaseOffset: Double, scale: Double, alpha: Double) -> some View {
        let dim = side * scale
        let dx = cos(t + phaseOffset) * size.width * orbit
        let dy = sin(t * 2 + phaseOffset) * size.height * orbit * 0.6
        return Image(uiImage: img)
            .resizable()
            .scaledToFill()
            .frame(width: dim, height: dim)
            .rotationEffect(.radians(t * turns))
            .offset(x: dx, y: dy)
            .opacity(alpha)
    }
}

/// Spacing and sizes (Dimensions.kt, BottomChrome.kt, HomeTokens.kt).
enum Phone {
    static let barHeight: CGFloat = 64
    static let edge: CGFloat = 8
    static let stackGap: CGFloat = 8
    static let gutter: CGFloat = 20
    static let sectionGap: CGFloat = 32
    static let cardRadius: CGFloat = 20

    static func bottomInset(miniPlayer: Bool) -> CGFloat {
        edge + barHeight + (miniPlayer ? stackGap + barHeight + edge : 0) + 8
    }
}

private struct PhoneGlassModifier: ViewModifier {
    @Environment(PhoneTheme.self) private var theme
    let radius: CGFloat
    let interactive: Bool
    let tint: Color?

    func body(content: Content) -> some View {
        if theme.liquidGlass {
            let base = tint.map { Glass.regular.tint($0) } ?? Glass.regular
            content.glassEffect(interactive ? base.interactive() : base, in: .rect(cornerRadius: radius))
        } else {
            content
                .background(tint ?? theme.glassTint, in: .rect(cornerRadius: radius))
                .overlay(RoundedRectangle(cornerRadius: radius).strokeBorder(theme.glassBorder, lineWidth: 1))
        }
    }
}

private struct PhoneGlassCapsuleModifier: ViewModifier {
    @Environment(PhoneTheme.self) private var theme
    let interactive: Bool
    let tint: Color?

    func body(content: Content) -> some View {
        if theme.liquidGlass {
            let base = tint.map { Glass.regular.tint($0) } ?? Glass.regular
            content.glassEffect(interactive ? base.interactive() : base, in: .capsule)
        } else {
            content
                .background(tint ?? theme.glassTint, in: .capsule)
                .overlay(Capsule().strokeBorder(theme.glassBorder, lineWidth: 1))
        }
    }
}

private struct PhoneGlassCircleModifier: ViewModifier {
    @Environment(PhoneTheme.self) private var theme
    let interactive: Bool
    let tint: Color?

    func body(content: Content) -> some View {
        if theme.liquidGlass {
            let base = tint.map { Glass.regular.tint($0) } ?? Glass.regular
            content.glassEffect(interactive ? base.interactive() : base, in: .circle)
        } else {
            content
                .background(tint ?? theme.glassTint, in: .circle)
                .overlay(Circle().strokeBorder(theme.glassBorder, lineWidth: 1))
        }
    }
}

extension View {
    /// Liquid Glass card in iOS 26 (or clean flat tinted card when disabled).
    func phoneGlass(radius: CGFloat = Phone.cardRadius, interactive: Bool = false, tint: Color? = nil) -> some View {
        modifier(PhoneGlassModifier(radius: radius, interactive: interactive, tint: tint))
    }

    /// Liquid Glass capsule in iOS 26 (or clean flat tinted capsule when disabled).
    func phoneGlassCapsule(interactive: Bool = false, tint: Color? = nil) -> some View {
        modifier(PhoneGlassCapsuleModifier(interactive: interactive, tint: tint))
    }

    /// Liquid Glass circle in iOS 26 (or clean flat tinted circle when disabled).
    func phoneGlassCircle(interactive: Bool = true, tint: Color? = nil) -> some View {
        modifier(PhoneGlassCircleModifier(interactive: interactive, tint: tint))
    }

    /// The phone's canvas as this page's navigation background.
    func phoneCanvas() -> some View {
        containerBackground(for: .navigation) { PhoneBackground() }
    }

    /// A tab's root page on the canvas: no system bar background, lists see through.
    func phonePage() -> some View {
        scrollContentBackground(.hidden)
            .toolbarBackground(.hidden, for: .navigationBar)
            .phoneCanvas()
    }
}

/// A section title with its subtitle and an optional trailing action (HomeSectionHeader).
struct PhoneSectionHeader: View {
    @Environment(PhoneTheme.self) private var theme
    let title: String
    var subtitle: String?
    var action: (String, () -> Void)?

    var body: some View {
        HStack(alignment: .firstTextBaseline) {
            VStack(alignment: .leading, spacing: 4) {
                Text(title).font(.system(size: 22, weight: .bold)).tracking(-0.3).foregroundStyle(theme.ink)
                    .accessibilityAddTraits(.isHeader)
                if let subtitle {
                    Text(subtitle).font(.system(size: 14)).foregroundStyle(theme.secondaryInk).lineLimit(2)
                }
            }
            Spacer()
            if let action {
                Button(action.0, action: action.1).font(.system(size: 15, weight: .semibold)).foregroundStyle(theme.accent)
            }
        }
        .padding(.horizontal, Phone.gutter)
    }
}

/// A tab's big title (the phone's screen headers: 34 pt bold).
struct PhoneTitle: View {
    @Environment(PhoneTheme.self) private var theme
    let title: String
    var subtitle: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(title).font(.system(size: 34, weight: .bold)).tracking(-0.7).foregroundStyle(theme.ink).lineLimit(2)
            if let subtitle {
                Text(subtitle).font(.system(size: 13.5, weight: .medium)).foregroundStyle(theme.secondaryInk).lineLimit(2)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, Phone.gutter)
        .padding(.top, 12)
    }
}

// MARK: Bottom chrome

enum PhoneTab: String, CaseIterable {
    case home, library, chat, search

    var title: String {
        switch self {
        case .home: L10n.t("Home")
        case .library: L10n.t("Libreria")
        case .chat: L10n.t("Chat")
        case .search: L10n.t("Cerca")
        }
    }

    var icon: String {
        switch self {
        case .home: "house.fill"
        case .library: "music.note.square.stack.fill"
        case .chat: "bubble.left.and.bubble.right.fill"
        case .search: "magnifyingglass"
        }
    }
}

/// The floating tab bar for the non-Liquid-Glass flat mode: one accent pill sliding across four tabs.
struct PhoneTabBar: View {
    @Environment(PhoneTheme.self) private var theme
    @Environment(ChatStore.self) private var chat
    @Environment(L10n.self) private var l10n
    @Binding var tab: PhoneTab
    @GestureState private var drag: CGFloat = 0
    /// Per-tab selection count: only the newly selected icon bounces.
    @State private var selections: [PhoneTab: Int] = [:]

    var body: some View {
        let _ = l10n.effectiveCode
        GeometryReader { geo in
            let tabs = PhoneTab.allCases
            let gap: CGFloat = 6
            let width = (geo.size.width - gap * CGFloat(tabs.count - 1)) / CGFloat(tabs.count)
            let step = width + gap
            let selected = CGFloat(tabs.firstIndex(of: tab) ?? 0)
            let position = min(max(selected + drag / step, 0), CGFloat(tabs.count - 1))
            ZStack(alignment: .leading) {
                Capsule()
                    .fill(theme.accent.opacity(0.17))
                    .overlay(Capsule().strokeBorder(theme.accent.opacity(0.26), lineWidth: 1))
                    .frame(width: width)
                    .offset(x: position * step)
                    .animation(theme.motionReduced ? nil : .spring(response: 0.38, dampingFraction: 0.72), value: position)
                HStack(spacing: gap) {
                    ForEach(tabs, id: \.self) { t in
                        tabButton(t, width: width)
                    }
                }
            }
            .gesture(
                DragGesture(minimumDistance: 10)
                    .updating($drag) { v, s, _ in s = v.translation.width }
                    .onEnded { v in
                        let target = Int((selected + v.translation.width / step).rounded())
                        tab = tabs[min(max(target, 0), tabs.count - 1)]
                    }
            )
        }
        .padding(6)
        .frame(height: Phone.barHeight)
        .background(theme.chromeTint, in: .capsule)
        .overlay(Capsule().strokeBorder(theme.chromeBorder, lineWidth: 1))
        .animation(theme.motionReduced ? nil : .easeOut(duration: 0.2), value: tab)
        .onChange(of: tab) { _, new in selections[new, default: 0] += 1 }
    }

    @ViewBuilder
    private func tabButton(_ t: PhoneTab, width: CGFloat) -> some View {
        let on = t == tab
        Button {
            // The selection haptic fires once, from RootView's onChange(of: tab).
            tab = t
        } label: {
            VStack(spacing: 2) {
                ZStack(alignment: .topTrailing) {
                    Image(systemName: t.icon)
                        .font(.system(size: 20, weight: .semibold))
                        .scaleEffect(on ? 1.08 : 1)
                        .lflyBounce(selections[t, default: 0])
                        .frame(height: 25)
                    if t == .chat && chat.totalUnread > 0 {
                        let badge = chat.totalUnread > 9 ? "9+" : "\(chat.totalUnread)"
                        Text(badge)
                            .font(.system(size: 9, weight: .bold))
                            .foregroundStyle(theme.onAccent)
                            .padding(.horizontal, 4)
                            .frame(minWidth: 15, minHeight: 15)
                            .background(theme.accent, in: .capsule)
                            .lflyNumeric(chat.totalUnread)
                            .offset(x: 10, y: -3)
                            .transition(theme.transition(.lflyPop))
                    }
                }
                Text(t.title)
                    .font(.system(size: 11, weight: on ? .bold : .medium))
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
            .foregroundStyle(on ? theme.accent : theme.secondaryInk)
            .animation(theme.fade(Motion.snappy), value: chat.totalUnread > 0)
            .frame(width: width)
            .frame(maxHeight: .infinity)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}

/// The floating mini player pill for the flat chrome mode.
struct PhoneMiniPlayer: View {
    @Environment(Player.self) private var player
    @Environment(Library.self) private var library
    @Environment(PhoneTheme.self) private var theme
    @Environment(ConnectModel.self) private var connect
    @Environment(ChatStore.self) private var chat
    var open: () -> Void
    /// The horizontal skip drag: the content follows the finger at half speed and fades.
    @State private var dragX: CGFloat = 0
    /// Direction of the last track change, so the new title pushes in from the right side.
    @State private var forward = true
    @State private var playTaps = 0
    @State private var skips = 0

    var body: some View {
        if let song = player.current {
            let fav = library.isFavorite(song)
            TimelineView(.periodic(from: .now, by: 0.5)) { _ in
                let progress = player.duration > 0 ? min(max(player.position / player.duration, 0), 1) : 0
                VStack(spacing: 0) {
                    GeometryReader { g in
                        ZStack(alignment: .leading) {
                            Rectangle().fill(theme.ink.opacity(0.14))
                            Rectangle().fill(theme.accent).frame(width: g.size.width * progress)
                                .lflyProgressGlide(progress, tick: 0.5)
                        }
                    }
                    .frame(height: 2)
                    HStack(spacing: 10) {
                        HStack(spacing: 10) {
                        Artwork(url: song.coverUrl, radius: 8)
                            .frame(width: 42, height: 42)
                            .overlay(RoundedRectangle(cornerRadius: 8).strokeBorder(theme.chromeBorder.opacity(0.45), lineWidth: 1))
                        VStack(alignment: .leading, spacing: 1) {
                            Text(song.title).font(.system(size: 14, weight: .semibold)).foregroundStyle(theme.ink).lineLimit(1)
                            if let jam = chat.activeJam {
                                Label("Jam · \(jam.hostName)", systemImage: "person.2.wave.2.fill")
                                    .font(.system(size: 12, weight: .medium))
                                    .foregroundStyle(theme.accent)
                                    .lineLimit(1)
                            } else if let f = connect.following {
                                Label(f.name, systemImage: "hifispeaker.fill").font(.system(size: 12, weight: .medium))
                                    .foregroundStyle(Color(red: 0x1D / 255, green: 0xB9 / 255, blue: 0x54 / 255)).lineLimit(1)
                            } else {
                                Text(song.artist).font(.system(size: 12)).foregroundStyle(theme.secondaryInk).lineLimit(1)
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        }
                        .id(song.id)
                        .transition(theme.transition(.push(from: forward ? .trailing : .leading)))
                        .offset(x: dragX * 0.5)
                        .opacity(1 - min(abs(dragX) / 300, 0.6))
                        Button { library.toggleFavorite(song) } label: {
                            Image(systemName: fav ? "heart.fill" : "heart").font(.system(size: 18))
                                .foregroundStyle(fav ? theme.accent : theme.secondaryInk)
                                .lflySymbolReplace()
                                .lflyBounce(fav)
                                .frame(width: 36, height: 36)
                        }
                        .sensoryFeedback(.impact(weight: .light), trigger: fav)
                        .accessibilityLabel(fav ? L10n.t("Togli dai preferiti") : L10n.t("Aggiungi ai preferiti"))
                        Group {
                            if player.isLoading {
                                ProgressView().tint(theme.accent)
                            } else {
                                Button { playTaps += 1; player.toggle() } label: {
                                    Image(systemName: player.isPlaying ? "pause.fill" : "play.fill").font(.system(size: 26))
                                        .contentTransition(.symbolEffect(.replace))
                                        .frame(width: 40, height: 40)
                                }
                                .accessibilityLabel(player.isPlaying ? L10n.t("Pausa") : L10n.t("Riproduci"))
                                .sensoryFeedback(.impact(weight: .light), trigger: playTaps)
                            }
                        }
                        .frame(width: 40, height: 40)
                        Button { skips += 1; player.next() } label: {
                            Image(systemName: "forward.end.fill").font(.system(size: 20)).lflyBounce(skips).frame(width: 40, height: 40)
                        }
                        .accessibilityLabel(L10n.t("Brano successivo"))
                    }
                    .foregroundStyle(theme.ink)
                    .buttonStyle(PressScale(scale: Motion.glyphPressScale))
                    .animation(theme.fade(Motion.snappy), value: song.id)
                    .padding(.horizontal, 12)
                    .frame(maxHeight: .infinity)
                }
            }
            .frame(height: Phone.barHeight)
            .background(theme.chromeTint)
            .clipShape(.capsule)
            .overlay(Capsule().strokeBorder(chat.activeJam != nil ? theme.accent.opacity(0.65) : theme.chromeBorder, lineWidth: chat.activeJam != nil ? 1.2 : 0.5))
            .contentShape(.capsule)
            .onTapGesture(perform: open)
            .gesture(
                DragGesture(minimumDistance: 16)
                    .onChanged { v in
                        let dx = v.translation.width, dy = v.translation.height
                        if abs(dx) > abs(dy) { dragX = dx }
                    }
                    .onEnded { v in
                        let dx = v.translation.width, dy = v.translation.height
                        if dy < -40, abs(dx) < -dy * 1.5 { open() }
                        else if abs(dx) > 72, abs(dx) > abs(dy) {
                            UISelectionFeedbackGenerator().selectionChanged()
                            let before = player.index
                            forward = dx < 0
                            if dx < 0 { player.next() } else { player.previous() }
                            // "Previous" past 3 s only rewinds: no track change, so keep the default direction.
                            if player.index == before { forward = true }
                        }
                        withAnimation(theme.fade(Motion.release(velocity: v.velocity.width * 0.5, distance: -dragX * 0.5))) { dragX = 0 }
                    }
            )
            // After any change (already transitioned) the default direction is forward again.
            .onChange(of: player.index) { _, _ in forward = true }
        }
    }
}
