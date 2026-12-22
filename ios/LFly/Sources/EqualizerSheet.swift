import SwiftUI

/// Interactive 5-band Equalizer & Bass Boost sheet powered by AudioEqualizer.
struct EqualizerSheet: View {
    @Environment(AudioEqualizer.self) private var eq
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss
    @Namespace private var presetNS
    @State private var resets = 0

    private static let bandLabels = ["60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz"]

    var body: some View {
        @Bindable var eq = eq
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 22) {
                    headerCard(eq: $eq)
                    presetSection
                    bandsSection
                    bassBoostSection
                    resetRow
                }
                .animation(theme.fade(Motion.smooth), value: eq.enabled)
                .padding(.horizontal, 20)
                .padding(.vertical, 16)
            }
            .scrollIndicators(.hidden)
            .phonePage()
            .navigationTitle(L10n.t("Equalizzatore"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(L10n.t("Fatto")) { dismiss() }
                }
            }
        }
        .presentationDetents([.large])
    }

    private func headerCard(eq: Bindable<AudioEqualizer>) -> some View {
        HStack(spacing: 14) {
            Image(systemName: "slider.vertical.3")
                .font(.system(size: 22, weight: .semibold))
                .foregroundStyle(eq.wrappedValue.enabled ? theme.onAccent : theme.secondaryInk)
                .frame(width: 44, height: 44)
                .background(eq.wrappedValue.enabled ? theme.accent : theme.glassTint, in: .circle)
                .lflyBounce(eq.wrappedValue.enabled)

            VStack(alignment: .leading, spacing: 2) {
                Text(eq.wrappedValue.enabled ? L10n.t("DSP di LFly attivo") : L10n.t("Disattivato"))
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(theme.ink)
                    .contentTransition(.opacity)
                Text(L10n.t("Pronto (5 bande)"))
                    .font(.system(size: 13))
                    .foregroundStyle(theme.secondaryInk)
            }

            Spacer()

            Toggle("", isOn: eq.enabled)
                .labelsHidden()
                .tint(theme.accent)
        }
        .padding(14)
        .phoneGlass(radius: 20)
    }

    private var presetSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(L10n.t("PROFILO AUDIO"))
                .font(.system(size: 12, weight: .bold))
                .tracking(0.8)
                .foregroundStyle(theme.secondaryInk)

            ScrollView(.horizontal) {
                HStack(spacing: 8) {
                    ForEach(AudioEqualizer.Preset.allCases) { p in
                        let selected = eq.preset == p
                        Button {
                            UISelectionFeedbackGenerator().selectionChanged()
                            // The sliders glide to the preset's gains.
                            withAnimation(theme.fade(Motion.smooth)) { eq.selectPreset(p) }
                        } label: {
                            Text(presetTitle(p))
                                .font(.system(size: 14, weight: selected ? .semibold : .medium))
                                .foregroundStyle(selected ? theme.onAccent : theme.ink)
                                .padding(.horizontal, 14)
                                .frame(height: 36)
                                .background { SlidingChipBackground(on: selected, id: "eqPreset", namespace: presetNS, place: p.rawValue) }
                        }
                        .buttonStyle(PressScale())
                    }
                }
            }
            .scrollIndicators(.hidden)
        }
        .opacity(eq.enabled ? 1 : 0.45)
        .disabled(!eq.enabled)
    }

    private var bandsSection: some View {
        VStack(alignment: .leading, spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(L10n.t("EQUALIZZATORE A 5 BANDE (±15 dB)"))
                    .font(.system(size: 12, weight: .bold))
                    .tracking(0.8)
                    .foregroundStyle(theme.secondaryInk)
                Text(L10n.t("Doppio tap sul cursore per riportare a 0dB"))
                    .font(.system(size: 12))
                    .foregroundStyle(theme.tertiaryInk)
            }

            VStack(spacing: 14) {
                responseCurve
                    .frame(height: 76)

                HStack(spacing: 8) {
                    ForEach(0..<min(eq.bands.count, 5), id: \.self) { i in
                        BandSlider(
                            label: Self.bandLabels[safe: i] ?? "\(Int(AudioEqualizer.frequencies[safe: i] ?? 0))Hz",
                            gainDb: eq.bands[i],
                            accent: theme.accent,
                            ink: theme.ink,
                            secondaryInk: theme.secondaryInk,
                            trackBg: theme.glassTint,
                            onChange: { eq.setBand(i, db: $0) }
                        )
                    }
                }
            }
            .padding(16)
            .phoneGlass(radius: 22)
        }
        .opacity(eq.enabled ? 1 : 0.45)
        .disabled(!eq.enabled)
    }

    private var responseCurve: some View {
        Canvas { ctx, size in
            let w = size.width
            let h = size.height
            let midY = h / 2

            // Zero dB center hairline
            var zeroPath = Path()
            zeroPath.move(to: CGPoint(x: 0, y: midY))
            zeroPath.addLine(to: CGPoint(x: w, y: midY))
            ctx.stroke(zeroPath, with: .color(theme.ink.opacity(0.16)), style: StrokeStyle(lineWidth: 1, dash: [4, 4]))

            let gains = (0..<5).map { CGFloat(eq.bands[safe: $0] ?? 0) }
            let points: [CGPoint] = gains.enumerated().map { idx, db in
                let x = w * (CGFloat(idx) + 0.5) / 5.0
                let norm = max(-1, min(1, db / 15.0))
                let y = midY - norm * (h * 0.42)
                return CGPoint(x: x, y: y)
            }
            guard let first = points.first else { return }

            var curve = Path()
            curve.move(to: CGPoint(x: 0, y: first.y))
            curve.addLine(to: first)
            for i in 0..<(points.count - 1) {
                let p0 = points[i]
                let p1 = points[i + 1]
                let midX = (p0.x + p1.x) / 2
                curve.addCurve(to: p1, control1: CGPoint(x: midX, y: p0.y), control2: CGPoint(x: midX, y: p1.y))
            }
            if let last = points.last {
                curve.addLine(to: CGPoint(x: w, y: last.y))
            }

            var fill = curve
            fill.addLine(to: CGPoint(x: w, y: h))
            fill.addLine(to: CGPoint(x: 0, y: h))
            fill.closeSubpath()

            ctx.fill(
                fill,
                with: .linearGradient(
                    Gradient(colors: [theme.accent.opacity(0.28), theme.accent.opacity(0.02)]),
                    startPoint: CGPoint(x: 0, y: 0),
                    endPoint: CGPoint(x: 0, y: h)
                )
            )
            ctx.stroke(curve, with: .color(theme.accent), style: StrokeStyle(lineWidth: 2.5, lineCap: .round, lineJoin: .round))

            for pt in points {
                let rect = CGRect(x: pt.x - 4, y: pt.y - 4, width: 8, height: 8)
                ctx.fill(Path(ellipseIn: rect), with: .color(theme.accent))
            }
        }
    }

    private var bassBoostSection: some View {
        let pct = Int(eq.bassBoost.rounded())

        return VStack(alignment: .leading, spacing: 8) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(L10n.t("RINFORZO BASSI"))
                        .font(.system(size: 12, weight: .bold))
                        .tracking(0.8)
                        .foregroundStyle(theme.secondaryInk)
                    Text(L10n.t("Sintetizzatore armonico dei sub-bassi"))
                        .font(.system(size: 12))
                        .foregroundStyle(theme.tertiaryInk)
                }
                Spacer()
                Text("\(min(100, max(0, pct)))%")
                    .font(.system(size: 15, weight: .bold))
                    .monospacedDigit()
                    .foregroundStyle(theme.accent)
                    .lflyNumeric(pct)
            }

            VStack(spacing: 4) {
                Slider(
                    value: Binding(
                        get: { Double(eq.bassBoost) },
                        set: { eq.bassBoost = Float($0) }
                    ),
                    in: 0...100,
                    step: 1
                )
                .tint(theme.accent)

                HStack {
                    Text(L10n.t("Spento")).font(.caption2).foregroundStyle(theme.tertiaryInk)
                    Spacer()
                    Text("Max").font(.caption2).foregroundStyle(theme.tertiaryInk)
                }
            }
            .padding(14)
            .phoneGlass(radius: 18)
        }
        .opacity(eq.enabled ? 1 : 0.45)
        .disabled(!eq.enabled)
    }

    private var resetRow: some View {
        VStack(spacing: 10) {
            Button {
                UINotificationFeedbackGenerator().notificationOccurred(.success)
                resets += 1
                withAnimation(theme.fade(Motion.smooth)) { eq.reset() }
            } label: {
                Label(L10n.t("Ripristina flat"), systemImage: "arrow.counterclockwise")
                    .symbolEffect(.rotate.byLayer, options: .nonRepeating, value: theme.motionReduced ? 0 : resets)
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(theme.ink)
                    .frame(maxWidth: .infinity)
                    .frame(height: 46)
                    .phoneGlassCapsule(interactive: true)
            }
            .buttonStyle(.plain)

            Text(L10n.t("Elaborazione audio EQ in tempo reale"))
                .font(.caption)
                .foregroundStyle(theme.tertiaryInk)
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
        }
    }

    private func presetTitle(_ preset: AudioEqualizer.Preset) -> String {
        switch preset {
        case .flat: "Flat"
        case .bassBooster: "Bass Booster"
        case .rock: "Rock"
        case .pop: "Pop"
        case .electronic: "Electronic"
        case .jazz: "Jazz"
        case .vocalBooster: "Vocal Booster"
        case .custom: "Custom"
        }
    }
}

private struct BandSlider: View {
    @Environment(PhoneTheme.self) private var theme
    @State private var dragging = false
    let label: String
    let gainDb: Float
    let accent: Color
    let ink: Color
    let secondaryInk: Color
    let trackBg: Color
    let onChange: (Float) -> Void

    var body: some View {
        VStack(spacing: 8) {
            Text(String(format: "%+.0f", gainDb) + "dB")
                .font(.system(size: 11, weight: .semibold))
                .monospacedDigit()
                .foregroundStyle(abs(gainDb) > 0.2 ? accent : secondaryInk)
                .lflyNumeric(gainDb, countsDown: gainDb < 0)

            GeometryReader { geo in
                let h = max(geo.size.height, 1)
                let norm = CGFloat((gainDb + 15.0) / 30.0)
                let yThumb = (1.0 - norm) * h
                let midY = h * 0.5

                ZStack {
                    Capsule()
                        .fill(trackBg)
                        .frame(width: 8)

                    // Zero marker
                    Rectangle()
                        .fill(ink.opacity(0.25))
                        .frame(width: 18, height: 1)
                        .position(x: geo.size.width / 2, y: midY)

                    // Active fill from center (0 dB) to current gain
                    let fillTop = min(yThumb, midY)
                    let fillH = abs(yThumb - midY)
                    Capsule()
                        .fill(accent)
                        .frame(width: 8, height: max(2, fillH))
                        .position(x: geo.size.width / 2, y: fillTop + fillH / 2)

                    Circle()
                        .fill(.white)
                        .frame(width: 22, height: 22)
                        .shadow(color: .black.opacity(0.35), radius: 4, y: 2)
                        .overlay(Circle().strokeBorder(accent, lineWidth: 2))
                        // The thumb grows under the finger.
                        .scaleEffect(dragging && !theme.motionReduced ? Motion.thumbGrow : 1)
                        .animation(theme.fade(Motion.press), value: dragging)
                        .position(x: geo.size.width / 2, y: min(max(yThumb, 11), h - 11))
                }
                .contentShape(.rect)
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { v in
                            if !dragging { dragging = true }
                            let frac = 1.0 - min(max(v.location.y / h, 0), 1)
                            let db = Float((frac * 30.0 - 15.0).rounded())
                            onChange(db)
                        }
                        .onEnded { _ in dragging = false }
                )
                // A tick per dB while dragging.
                .sensoryFeedback(.selection, trigger: gainDb) { _, _ in dragging }
                .onTapGesture(count: 2) {
                    UISelectionFeedbackGenerator().selectionChanged()
                    onChange(0)
                }
            }
            .frame(height: 180)

            Text(label)
                .font(.system(size: 11, weight: .medium))
                .foregroundStyle(secondaryInk)
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity)
    }
}
