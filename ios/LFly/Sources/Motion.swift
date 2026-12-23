import SwiftUI

/// LFly's motion language in one place: durations, curves, springs, transitions and the press style.
/// Call sites pick a token; they never invent their own numbers. Every animation goes through
/// `PhoneTheme.anim(_:)` / `PhoneTheme.fade(_:)` so the in-app "Riduci animazioni" switch and
/// the system Reduce Motion flag both turn movement into short fades.
enum Motion {
    // MARK: Durations (seconds)

    /// Press feedback, tiny state flips (120–160 ms).
    static let micro: Double = 0.14
    /// Most UI changes: chips, toggles, crossfades (220–260 ms).
    static let standard: Double = 0.24
    /// Navigation-sized moves: panels, headers, bars (350–450 ms).
    static let emphasized: Double = 0.4
    /// Content crossfades (title, artwork, counters).
    static let crossfadeDuration: Double = 0.2
    /// Exits run at ~70% of the matching enter.
    static let exitFactor: Double = 0.7

    // MARK: Curves

    /// Enter: ease-out cubic (0.23, 1, 0.32, 1).
    static func enter(_ duration: Double = standard) -> Animation {
        .timingCurve(0.23, 1, 0.32, 1, duration: duration)
    }

    /// Exit: the same ease-out, 70% of the enter.
    static func exit(_ duration: Double = standard) -> Animation {
        .timingCurve(0.23, 1, 0.32, 1, duration: duration * exitFactor)
    }

    /// On-screen move or morph: ease-in-out (0.77, 0, 0.175, 1).
    static func move(_ duration: Double = standard) -> Animation {
        .timingCurve(0.77, 0, 0.175, 1, duration: duration)
    }

    /// Content crossfade (track title, artwork, page states).
    static let crossfade: Animation = .easeInOut(duration: crossfadeDuration)

    /// The short fade that replaces movement under reduced motion.
    static let reducedFade: Animation = .easeOut(duration: micro)

    /// Progress that must glide between periodic ticks (linear by design).
    static func progress(_ tick: Double) -> Animation { .linear(duration: tick) }

    // MARK: Springs

    /// Press-down / release: fast and critically damped-ish.
    static let press: Animation = .spring(duration: 0.16, bounce: 0.12)
    /// Small touchable things: chips, toggles, pills (Compose spring(0.9, 700)).
    static let snappy: Animation = .snappy(duration: 0.22)
    /// Larger surfaces: lists reflowing, bars, sheets of content (Compose spring(0.86, 380)).
    static let smooth: Animation = .smooth(duration: 0.34)
    /// Navigation-sized morphs (cover flying into a header, the player panel).
    static let emphasizedSpring: Animation = .spring(response: 0.42, dampingFraction: 0.86)
    /// Celebratory moments only (like, send, success): bounce <= 0.25.
    static let bouncy: Animation = .spring(duration: 0.34, bounce: 0.25)

    // MARK: Loops (ambient, repeat while a state lasts)

    /// A ring breathing out around something that is live (the DJ card while it plays)…
    static let breathe: Animation = .easeOut(duration: 1.6)
    /// …growing to this scale as it fades.
    static let breatheScale: CGFloat = 1.18
    /// The QR viewfinder's slow pulse while it waits for a code.
    static let viewfinderPulse: Animation = .easeInOut(duration: 1.4)
    /// The "live" dot blink next to LIVE / JAM labels.
    static let livePulse: Animation = .easeInOut(duration: 0.9)

    /// The settle after a drag, carrying the finger's velocity (`velocity` in points/second).
    static func release(velocity: CGFloat, distance: CGFloat) -> Animation {
        let v = distance == 0 ? 0 : Double(velocity / distance)
        return .interpolatingSpring(duration: 0.34, bounce: 0, initialVelocity: min(max(v, -12), 12))
    }

    // MARK: Geometry

    /// Default press scale for cards, rows and buttons.
    static let pressScale: CGFloat = 0.96
    /// Big icon-only transport glyphs shrink more (the player's existing feel).
    static let glyphPressScale: CGFloat = 0.88
    /// Rows in long lists barely move.
    static let rowPressScale: CGFloat = 0.985
    /// "Nothing appears from nothing": enter from this scale…
    static let enterScale: CGFloat = 0.95
    /// …and this vertical offset.
    static let enterOffset: CGFloat = 8
    /// Selected tab / chip emphasis.
    static let selectedScale: CGFloat = 1.08
    /// A slider thumb grows while it is dragged.
    static let thumbGrow: CGFloat = 1.18
    /// A seek bar thickens a little while it is scrubbed (x scale).
    static let seekGrow: CGFloat = 1.02
    /// A network image settles from this scale as it fades in.
    static let imageSettleScale: CGFloat = 1.02
    /// A new chat bubble grows from this scale, anchored at its tail.
    static let bubbleEnterScale: CGFloat = 0.85
    /// Sideways shift for content that swaps with a direction (list ↔ rail pages).
    static let slideOffset: CGFloat = enterOffset * 3

    // MARK: Lists

    /// First-load stagger: first ~8 items, 35 ms apart (group <= ~300 ms).
    static let staggerStep: Double = 0.035
    static let staggerLimit = 8

    static func stagger(_ index: Int) -> Double { Double(min(index, staggerLimit)) * staggerStep }

    // MARK: Gestures

    /// Pull distance that dismisses a full-screen panel.
    static let dismissDistance: CGFloat = 120
    /// Predicted end translation that dismisses even under the distance (a flick).
    static let dismissFlick: CGFloat = 300
    /// Points of pull per unit of scale the panel loses while dragged down (300 pt -> 0.9).
    static let dismissShrink: CGFloat = 3000
}

// MARK: Transitions

extension AnyTransition {
    /// Appear from scale 0.95 + alpha 0 + 8 pt below; leave with a plain, quicker fade.
    static var lflyAppear: AnyTransition {
        .asymmetric(
            insertion: .opacity.combined(with: .scale(scale: Motion.enterScale)).combined(with: .offset(y: Motion.enterOffset)),
            removal: .opacity
        )
    }

    /// A bar or banner that drops in from its edge.
    static func lflyEdge(_ edge: Edge) -> AnyTransition {
        .asymmetric(insertion: .move(edge: edge).combined(with: .opacity), removal: .opacity)
    }

    /// Content that swaps in place (page states, lists): fade + lift 8 pt; leaves with a fade.
    static var lflyLift: AnyTransition {
        .asymmetric(insertion: .opacity.combined(with: .offset(y: Motion.enterOffset)), removal: .opacity)
    }

    /// A row being removed slides a little toward the trailing edge while fading.
    static var lflyRowRemoval: AnyTransition {
        .asymmetric(insertion: .opacity, removal: .opacity.combined(with: .offset(x: Motion.enterOffset * 3)))
    }

    /// Small badges, checks, dots: pop from 0.6.
    static var lflyPop: AnyTransition { .scale(scale: 0.6).combined(with: .opacity) }
}

extension PhoneTheme {
    /// The animation, or none when motion is reduced (use for pure movement).
    func anim(_ animation: Animation) -> Animation? { motionReduced ? nil : animation }

    /// The animation, or a short fade when motion is reduced (use for content changes and feedback).
    func fade(_ animation: Animation) -> Animation { motionReduced ? Motion.reducedFade : animation }

    /// A transition, or a plain fade when motion is reduced.
    func transition(_ t: AnyTransition) -> AnyTransition { motionReduced ? .opacity : t }
}

// MARK: Press

/// The one press style: scale on press-down, spring back on release. Under reduced motion it
/// dims instead of scaling, so the feedback stays. An optional highlight paints the row.
struct PressScale: ButtonStyle {
    var scale: CGFloat = Motion.pressScale
    var highlight: Color? = nil

    func makeBody(configuration: Configuration) -> some View {
        PressScaleBody(configuration: configuration, scale: scale, highlight: highlight)
    }
}

private struct PressScaleBody: View {
    @Environment(PhoneTheme.self) private var theme: PhoneTheme?
    @Environment(\.accessibilityReduceMotion) private var systemReduce
    let configuration: ButtonStyleConfiguration
    let scale: CGFloat
    let highlight: Color?

    var body: some View {
        let reduced = systemReduce || (theme?.motionReduced ?? false)
        let pressed = configuration.isPressed
        configuration.label
            .background(highlight.map { $0.opacity(pressed ? 1 : 0) } ?? .clear)
            .scaleEffect(pressed && !reduced ? scale : 1)
            .opacity(pressed && reduced && highlight == nil ? 0.7 : 1)
            .animation(reduced ? Motion.reducedFade : Motion.press, value: pressed)
    }
}

// MARK: Reduce motion plumbing

/// Feeds the system Reduce Motion flag into PhoneTheme (put once at the root).
private struct SystemReduceMotionReader: ViewModifier {
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.accessibilityReduceMotion) private var systemReduce

    func body(content: Content) -> some View {
        content.onChange(of: systemReduce, initial: true) { _, v in theme.systemReduceMotion = v }
    }
}

extension View {
    func readsSystemReduceMotion() -> some View { modifier(SystemReduceMotionReader()) }

    /// First-load stagger for the first few items of a list or rail. The container owns
    /// `revealed` (false until its data first arrives, then true for the screen's life), so items
    /// recreated by a lazy stack later show instantly. Never blocks taps; a plain fade when reduced.
    func lflyReveal(_ index: Int, revealed: Bool) -> some View { modifier(StaggeredReveal(index: index, revealed: revealed)) }
}

private struct StaggeredReveal: ViewModifier {
    @Environment(PhoneTheme.self) private var theme
    let index: Int
    let revealed: Bool

    func body(content: Content) -> some View {
        let reduced = theme.motionReduced
        content
            .opacity(revealed ? 1 : 0)
            .offset(y: revealed || reduced ? 0 : Motion.enterOffset)
            .animation(theme.fade(Motion.enter(Motion.emphasized)).delay(reduced ? 0 : Motion.stagger(index)), value: revealed)
    }
}

// MARK: Symbols

extension View {
    /// Bounce an SF Symbol each time `trigger` changes (skips, likes, toggles). Nothing under reduced motion.
    func lflyBounce<V: Equatable>(_ trigger: V) -> some View { modifier(SymbolBounce(trigger: trigger)) }

    /// Crossfade text or a number when `value` changes: numbers roll, under reduced motion they fade.
    func lflyNumeric<V: Equatable>(_ value: V, countsDown: Bool = false) -> some View {
        modifier(NumericRoll(value: value, countsDown: countsDown))
    }
}

extension View {
    /// Swap one SF Symbol for another (heart ↔ heart.fill, play ↔ pause) with the symbol replace
    /// effect; a plain crossfade under reduced motion (in-app switch or system flag).
    func lflySymbolReplace() -> some View { modifier(SymbolReplace()) }
}

private struct SymbolReplace: ViewModifier {
    @Environment(PhoneTheme.self) private var theme: PhoneTheme?
    @Environment(\.accessibilityReduceMotion) private var systemReduce

    func body(content: Content) -> some View {
        let reduced = systemReduce || (theme?.motionReduced ?? false)
        content.contentTransition(reduced ? .opacity : .symbolEffect(.replace))
    }
}

private struct SymbolBounce<V: Equatable>: ViewModifier {
    @Environment(PhoneTheme.self) private var theme
    let trigger: V

    func body(content: Content) -> some View {
        content.symbolEffect(.bounce.byLayer, options: .nonRepeating, value: theme.motionReduced ? nil : trigger)
    }
}

private struct NumericRoll<V: Equatable>: ViewModifier {
    @Environment(PhoneTheme.self) private var theme
    let value: V
    let countsDown: Bool

    func body(content: Content) -> some View {
        content
            .contentTransition(theme.motionReduced ? .opacity : .numericText(countsDown: countsDown))
            .animation(theme.fade(Motion.smooth), value: value)
    }
}

// MARK: Progress

extension View {
    /// A progress fill fed by a periodic tick: glides forward between ticks (linear, `tick` long)
    /// and snaps on any backward jump (new song, seek back) instead of sliding back. Still when reduced.
    func lflyProgressGlide(_ progress: Double, tick: Double) -> some View {
        modifier(ProgressGlide(progress: progress, tick: tick))
    }
}

/// The last two distinct progress values, kept outside SwiftUI state so reading them never re-renders.
private final class ProgressHistory {
    var previous: Double = 0
    var current: Double = 0
}

private struct ProgressGlide: ViewModifier {
    @Environment(PhoneTheme.self) private var theme
    @State private var history = ProgressHistory()
    let progress: Double
    let tick: Double

    func body(content: Content) -> some View {
        if progress != history.current {
            history.previous = history.current
            history.current = progress
        }
        let snap = theme.motionReduced || history.current < history.previous
        let glide = Motion.progress(tick)
        return content.transaction(value: progress) { t in
            if snap {
                t.animation = nil
                t.disablesAnimations = true
            } else {
                t.animation = glide
            }
        }
    }
}

// MARK: Stable list identity (view-side only)

/// A list entry with an identity that survives inserts, deletes and moves, so List and ForEach
/// animate the right rows. Duplicates (the same song twice in a queue) get "#1", "#2"…
struct StableEntry<T>: Identifiable {
    let index: Int
    let value: T
    let id: String
}

func stableEntries<T>(_ items: [T], key: (T) -> String) -> [StableEntry<T>] {
    var seen: [String: Int] = [:]
    return items.enumerated().map { i, item in
        let k = key(item)
        let n = seen[k, default: 0]
        seen[k] = n + 1
        return StableEntry(index: i, value: item, id: n == 0 ? k : "\(k)#\(n)")
    }
}

// MARK: Chips

extension PhoneTheme {
    /// The pressed-row wash used by PressScale(highlight:).
    var pressHighlight: Color { ink.opacity(0.06) }
}

/// A chip's background where the selected accent pill slides between chips of one group
/// (one matched pill per `id`). Under reduced motion every chip has its own pill, so it fades.
struct SlidingChipBackground: View {
    @Environment(PhoneTheme.self) private var theme
    let on: Bool
    let id: String
    let namespace: Namespace.ID
    var place: String = ""
    var fill: Color? = nil
    var stroke: Color? = nil

    var body: some View {
        ZStack {
            Capsule().fill(theme.glassTint)
                .overlay(Capsule().strokeBorder(theme.glassBorder, lineWidth: 1))
                .opacity(on ? 0 : 1)
            if on {
                Capsule().fill(fill ?? theme.accent)
                    .overlay(Capsule().strokeBorder(stroke ?? .clear, lineWidth: 1))
                    .matchedGeometryEffect(id: theme.motionReduced ? "\(id)-\(place)" : id, in: namespace)
            }
        }
    }
}

// MARK: Toast

/// A short glass confirmation at the top ("Added to queue"), for actions that otherwise give no sign.
@MainActor
@Observable
final class ToastCenter {
    static let shared = ToastCenter()

    struct Toast: Equatable, Identifiable {
        let id = UUID()
        let message: String
        let icon: String
    }

    private(set) var current: Toast?
    private var hideTask: Task<Void, Never>?

    /// How long a toast stays up.
    static let visibleFor: Duration = .milliseconds(1600)

    func show(_ message: String, icon: String) {
        current = Toast(message: message, icon: icon)
        AccessibilityNotification.Announcement(message).post()
        hideTask?.cancel()
        hideTask = Task { [weak self] in
            try? await Task.sleep(for: Self.visibleFor)
            guard !Task.isCancelled else { return }
            self?.current = nil
        }
    }
}

/// Shows ToastCenter's toast: drops in from the top with a small bounce, leaves with a fade.
struct ToastHost: View {
    @Environment(PhoneTheme.self) private var theme
    private let center = ToastCenter.shared

    var body: some View {
        ZStack {
            if let toast = center.current {
                Label(toast.message, systemImage: toast.icon)
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(theme.ink)
                    .lineLimit(1)
                    .lflyBounce(toast.id)
                    .padding(.horizontal, 16)
                    .frame(height: 40)
                    .phoneGlassCapsule()
                    .id(toast.id)
                    .transition(theme.transition(.asymmetric(
                        insertion: .move(edge: .top).combined(with: .scale(scale: Motion.enterScale)).combined(with: .opacity),
                        removal: .opacity.combined(with: .scale(scale: Motion.enterScale))
                    )))
            }
        }
        .animation(theme.fade(Motion.bouncy), value: center.current?.id)
        .sensoryFeedback(.success, trigger: center.current?.id) { _, new in new != nil }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .padding(.top, 6)
        .padding(.horizontal, 24)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

// MARK: Headers

extension View {
    /// A full-bleed hero image: stretches on overscroll and drifts slower than the scroll (parallax).
    /// Read on the GPU (visualEffect), so scrolling never re-renders the page. Off under reduced motion.
    func stretchyHeader(enabled: Bool) -> some View {
        visualEffect { c, proxy in
            let y = enabled ? proxy.frame(in: .scrollView).minY : 0
            let h = max(proxy.size.height, 1)
            return c
                .scaleEffect(y > 0 ? 1 + y / h : 1, anchor: .bottom)
                .offset(y: y < 0 ? -y * 0.35 : 0)
        }
    }

    /// A header cover that shrinks a little and fades as it scrolls away under the top bar.
    func shrinksOnScrollAway(enabled: Bool) -> some View {
        scrollTransition(.interactive, axis: .vertical) { c, phase in
            let away = enabled ? min(phase.value, 0) : 0
            return c
                .scaleEffect(1 + away * 0.15, anchor: .bottom)
                .opacity(1 + away * 0.6)
        }
    }
}

// MARK: Bursts and pulses

private struct HeartPop {
    var scale: CGFloat = 0
    var opacity: Double = 0
}

private struct HeartBurst<T: Equatable>: ViewModifier {
    @Environment(PhoneTheme.self) private var theme
    let trigger: T

    func body(content: Content) -> some View {
        content.overlay {
            if !theme.motionReduced {
                Image(systemName: "heart.fill")
                    .font(.system(size: 40))
                    .foregroundStyle(.white)
                    .shadow(color: .black.opacity(0.3), radius: 8)
                    .keyframeAnimator(initialValue: HeartPop(), trigger: trigger) { v, k in
                        v.scaleEffect(k.scale).opacity(k.opacity)
                    } keyframes: { _ in
                        KeyframeTrack(\.scale) {
                            SpringKeyframe(1.3, duration: Motion.standard, spring: .bouncy)
                            SpringKeyframe(1.0, duration: Motion.micro)
                            SpringKeyframe(1.0, duration: Motion.standard)
                        }
                        KeyframeTrack(\.opacity) {
                            LinearKeyframe(1, duration: Motion.micro / 2)
                            LinearKeyframe(1, duration: Motion.emphasized)
                            LinearKeyframe(0, duration: Motion.crossfadeDuration)
                        }
                    }
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
            }
        }
    }
}

private struct LivePulse: ViewModifier {
    @Environment(PhoneTheme.self) private var theme
    let active: Bool

    func body(content: Content) -> some View {
        if active && !theme.motionReduced {
            content.phaseAnimator([1.0, 0.3]) { c, o in c.opacity(o) } animation: { _ in Motion.livePulse }
        } else {
            content
        }
    }
}

extension View {
    /// A white heart that pops over the view each time `trigger` changes (double-tap like).
    func lflyHeartBurst<T: Equatable>(_ trigger: T) -> some View { modifier(HeartBurst(trigger: trigger)) }

    /// A soft "live" blink (dots next to LIVE/JAM labels); still under reduced motion.
    func lflyLivePulse(_ active: Bool = true) -> some View { modifier(LivePulse(active: active)) }
}
