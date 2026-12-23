import NaturalLanguage
import SwiftUI
import Translation

/// Full-screen lyrics view (Classic / Immersive styles) with Apple Translation, romanization,
/// sync offset (±50ms), instrumental dots, and 15-source live switcher.
struct LyricsScreen: View {
    @Environment(AppModel.self) private var model
    @Environment(Player.self) private var player
    @Environment(LyricsPrefs.self) private var prefs
    @Environment(PhoneTheme.self) private var theme

    var insets = EdgeInsets()
    let onClose: () -> Void

    @State private var translations: [Int: String] = [:]
    @State private var translationConfig: TranslationSession.Configuration?
    @State private var sourcesOpen = false
    @State private var languagesOpen = false
    @State private var syncBarOpen = false

    var body: some View {
        ZStack {
            Artwork(url: player.current?.coverUrl, radius: 0)
                .blur(radius: 80)
                .ignoresSafeArea()
            LinearGradient(
                stops: [
                    .init(color: .black.opacity(0.58), location: 0),
                    .init(color: .black.opacity(0.72), location: 0.45),
                    .init(color: .black.opacity(0.88), location: 1)
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            .ignoresSafeArea()

            VStack(spacing: 0) {
                header
                if syncBarOpen {
                    LyricsSyncOffsetBar()
                        .padding(.horizontal, 20)
                        .padding(.bottom, 6)
                        .transition(theme.transition(.opacity.combined(with: .move(edge: .top))))
                }
                content.frame(maxHeight: .infinity)
                    .animation(theme.fade(Motion.smooth), value: contentState)
                LyricsFooter(sourcesOpen: $sourcesOpen, languagesOpen: $languagesOpen, syncBarOpen: $syncBarOpen)
            }
            // The bar is toggled from a Menu (no animation there), so animate it here.
            .animation(theme.fade(Motion.snappy), value: syncBarOpen)
            .padding(.top, insets.top)
            .padding(.bottom, insets.bottom)
        }
        .foregroundStyle(.white)
        .contentShape(.rect)
        .sheet(isPresented: $sourcesOpen) { LyricsSourceSheet() }
        .sheet(isPresented: $languagesOpen) { LyricsLanguageSheet() }
        .translationTask(translationConfig) { session in await translate(session) }
        .task(id: translationKey) { prepareTranslation() }
    }

    private var header: some View {
        HStack {
            Button(action: onClose) {
                Image(systemName: "chevron.down")
                    .font(.system(size: 22, weight: .semibold))
                    .frame(width: 42, height: 42)
            }
            .accessibilityLabel(L10n.t("Chiudi testi"))

            VStack(spacing: 2) {
                Text(L10n.t("IN RIPRODUZIONE"))
                    .font(.caption2.bold())
                    .tracking(1.4)
                    .foregroundStyle(.white.opacity(0.6))
                Text(player.current.map { "\($0.artist) — \($0.title)" } ?? "")
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(1)
                    .id(player.current?.id)
                    .transition(.opacity)
                    .animation(theme.fade(Motion.crossfade), value: player.current?.id)
            }
            .frame(maxWidth: .infinity)
            .padding(.horizontal, 12)

            Color.clear.frame(width: 42, height: 42)
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 8)
    }

    /// Which state is on screen, so loading → lines → "not found" crossfade instead of swapping.
    private var contentState: Int {
        if player.lyricsLoading && player.lyrics == nil { return 0 }
        if let l = player.lyrics, !l.lines.isEmpty { return 1 }
        if let plain = player.lyrics?.plain, !plain.isEmpty { return 2 }
        return 3
    }

    @ViewBuilder
    private var content: some View {
        if player.lyricsLoading && player.lyrics == nil {
            VStack(spacing: 16) {
                ProgressView().tint(theme.accent).controlSize(.large)
                Text(L10n.t("Caricamento testi sincronizzati...")).foregroundStyle(.white.opacity(0.7))
            }
            .transition(theme.transition(.lflyAppear))
        } else if let l = player.lyrics, !l.lines.isEmpty {
            SyncedLyricsList(
                lines: l.lines,
                translations: translations,
                highlight: prefs.highlight,
                romanize: prefs.romanize,
                syncOffsetMs: prefs.syncOffsetMs
            )
            .transition(theme.transition(.lflyAppear))
        } else if let plain = player.lyrics?.plain, !plain.isEmpty {
            ScrollView {
                let rom = prefs.romanize ? LyricsTiming.romanizeText(plain) : ""
                let text = rom.isEmpty ? plain : rom
                Text(text)
                    .font(.system(size: 22, weight: .medium))
                    .lineSpacing(12)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 24)
                    .padding(.vertical, 16)
            }
            .transition(theme.transition(.lflyAppear))
        } else {
            VStack(spacing: 8) {
                Image(systemName: "music.note").font(.system(size: 48)).foregroundStyle(.white.opacity(0.4))
                Text(L10n.t("Nessun testo trovato per questo brano"))
                    .font(.headline)
                    .foregroundStyle(.white.opacity(0.7))
                    .multilineTextAlignment(.center)
                Text(L10n.t("I testi vengono cercati automaticamente tra più fonti"))
                    .font(.caption)
                    .foregroundStyle(.white.opacity(0.45))
                    .multilineTextAlignment(.center)
            }
            .padding(.horizontal, 32)
            .transition(theme.transition(.lflyAppear))
        }
    }

    private var translationKey: String {
        "\(prefs.translate)|\(prefs.targetLang)|\(player.current?.id ?? "")|\(player.lyrics?.source ?? "")|\(player.lyrics?.lines.count ?? 0)"
    }

    private func prepareTranslation() {
        translations = [:]
        guard prefs.translate, let lines = player.lyrics?.lines, !lines.isEmpty else {
            translationConfig = nil
            return
        }
        let sample = lines.prefix(40).map(\.text).joined(separator: " ")
        let r = NLLanguageRecognizer()
        r.processString(sample)
        guard let detected = r.dominantLanguage?.rawValue, detected != "und", detected != prefs.targetLang else {
            translationConfig = nil
            return
        }
        translationConfig = .init(source: Locale.Language(identifier: detected), target: Locale.Language(identifier: prefs.targetLang))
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

/// Shared sync offset adjustment pill (`±50ms` + reset).
struct LyricsSyncOffsetBar: View {
    @Environment(LyricsPrefs.self) private var prefs
    @Environment(PhoneTheme.self) private var theme

    var body: some View {
        HStack(spacing: 10) {
            Button {
                prefs.syncOffsetMs -= 50
            } label: {
                Text("-50ms")
                    .font(.system(size: 13, weight: .semibold))
                    .monospacedDigit()
                    .padding(.horizontal, 12)
                    .frame(height: 32)
                    .background(Color.white.opacity(0.14), in: .capsule)
            }

            Spacer()

            Text(String(format: "%+d ms", prefs.syncOffsetMs))
                .font(.system(size: 14, weight: .bold))
                .monospacedDigit()
                .foregroundStyle(prefs.syncOffsetMs == 0 ? .white.opacity(0.75) : theme.accent)
                .lflyNumeric(prefs.syncOffsetMs, countsDown: prefs.syncOffsetMs < 0)

            if prefs.syncOffsetMs != 0 {
                Button {
                    prefs.syncOffsetMs = 0
                } label: {
                    Text(L10n.t("Azzera"))
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(theme.accent)
                }
                .transition(theme.transition(.lflyPop))
            }

            Spacer()

            Button {
                prefs.syncOffsetMs += 50
            } label: {
                Text("+50ms")
                    .font(.system(size: 13, weight: .semibold))
                    .monospacedDigit()
                    .padding(.horizontal, 12)
                    .frame(height: 32)
                    .background(Color.white.opacity(0.14), in: .capsule)
            }
        }
        .foregroundStyle(.white)
        .buttonStyle(PressScale())
        .animation(theme.fade(Motion.snappy), value: prefs.syncOffsetMs != 0)
        .sensoryFeedback(.selection, trigger: prefs.syncOffsetMs)
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(Color.white.opacity(0.10), in: .rect(cornerRadius: 16))
    }
}

/// Shared synced lyrics list (used by both LyricsScreen and LuceSonoraPlayerView).
struct SyncedLyricsList: View {
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme

    let lines: [LyricLine]
    let translations: [Int: String]
    let highlight: LyricsPrefs.Highlight
    var romanize: Bool = false
    var syncOffsetMs: Int = 0
    var fontSize: CGFloat = 30
    var focalY: CGFloat = 0.42

    @State private var followPausedUntil = Date.distantPast

    var body: some View {
        TimelineView(.animation(paused: !player.isPlaying || theme.motionReduced)) { tl in
            let now = max(0, Int64(player.livePosition(at: tl.date) * 1000) + Int64(syncOffsetMs))
            let active = LyricsTiming.activeLine(lines, at: now)
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 26) {
                        ForEach(Array(lines.enumerated()), id: \.offset) { i, line in
                            let trimmed = line.text.trimmingCharacters(in: .whitespacesAndNewlines)
                            if trimmed.isEmpty || trimmed == "♪" || trimmed == "..." {
                                InstrumentalDotsRow(
                                    active: i == active,
                                    past: i < active,
                                    startMs: line.timeMs,
                                    endMs: lines[safe: i + 1]?.timeMs ?? (line.timeMs + 4000),
                                    nowMs: now,
                                    reduceMotion: theme.motionReduced
                                )
                                .id(i)
                            } else {
                                LineView(
                                    line: line,
                                    next: lines[safe: i + 1]?.timeMs,
                                    state: i == active ? .active : i < active ? .past : .future,
                                    distance: abs(i - active),
                                    position: now,
                                    karaoke: highlight == .word || (highlight == .auto && !line.words.isEmpty),
                                    romanize: romanize,
                                    translation: translations[i],
                                    fontSize: fontSize,
                                    reduceMotion: theme.motionReduced
                                )
                                .id(i)
                                .onTapGesture {
                                    let target = Double(max(0, line.timeMs - Int64(syncOffsetMs))) / 1000
                                    let lastSafe = player.duration > 0 ? max(player.duration - 0.5, 0) : target
                                    player.seek(to: min(max(target, 0), lastSafe))
                                }
                            }
                        }
                    }
                    .padding(.horizontal, 24)
                    .padding(.vertical, 180)
                }
                .scrollIndicators(.hidden)
                .onScrollPhaseChange { _, phase in
                    if phase == .interacting { followPausedUntil = .distantFuture }
                    else if phase == .idle, followPausedUntil == .distantFuture { followPausedUntil = .now.addingTimeInterval(3) }
                }
                .onChange(of: active, initial: true) { _, i in
                    guard i >= 0, Date.now >= followPausedUntil else { return }
                    withAnimation(theme.anim(Motion.emphasizedSpring)) {
                        proxy.scrollTo(i, anchor: UnitPoint(x: 0.5, y: focalY))
                    }
                }
            }
        }
    }
}

private struct InstrumentalDotsRow: View {
    let active: Bool
    let past: Bool
    let startMs: Int64
    let endMs: Int64
    let nowMs: Int64
    let reduceMotion: Bool

    var body: some View {
        let progress = Double(max(0, nowMs - startMs)) / Double(max(1, endMs - startMs))
        HStack(spacing: 10) {
            ForEach(0..<3, id: \.self) { idx in
                let threshold = Double(idx + 1) / 4.0
                let lit = active ? progress >= threshold - 0.2 : past
                let scale: CGFloat = (active && !reduceMotion && lit) ? 1.18 : 1.0
                Circle()
                    .fill(Color.white.opacity(lit ? 0.92 : 0.30))
                    .frame(width: 11, height: 11)
                    .scaleEffect(scale)
                    .animation(reduceMotion ? nil : .easeInOut(duration: 0.28), value: lit)
            }
        }
        .padding(.vertical, 6)
        .opacity(active ? 1 : (past ? 0.45 : 0.32))
    }
}

private struct LineView: View {
    enum State { case past, active, future }
    let line: LyricLine
    let next: Int64?
    let state: State
    let distance: Int
    let position: Int64
    let karaoke: Bool
    let romanize: Bool
    let translation: String?
    let fontSize: CGFloat
    let reduceMotion: Bool

    var body: some View {
        let rom = romanize ? LyricsTiming.romanizeText(line.text) : ""
        let displayText = rom.isEmpty ? line.text : rom
        let color: Color = state == .active ? .white : state == .past ? .white.opacity(0.62) : .white.opacity(0.36)
        let alpha: Double = state == .active ? 1 : state == .past ? 0.6 : 0.46
        let blur: CGFloat = state == .active ? 0 : min(1.0 + CGFloat(distance) * 0.60, 4.5)

        VStack(alignment: .leading, spacing: 4) {
            if state == .active && karaoke {
                let words = romanize
                    ? LyricsTiming.words(for: line, nextStart: next).map { w in
                        let wr = LyricsTiming.romanizeText(w.text)
                        return LyricsTiming.Word(text: wr.isEmpty ? w.text : wr, startMs: w.startMs, endMs: w.endMs)
                    }
                    : LyricsTiming.words(for: line, nextStart: next)
                KaraokeLine(words: words, text: displayText, position: position, fontSize: fontSize)
            } else {
                Text(displayText)
                    .font(.system(size: fontSize, weight: state == .active ? .heavy : .bold))
                    .foregroundStyle(color)
                    .shadow(color: state == .active ? .white.opacity(0.45) : .clear, radius: 10)
            }
            if let bg = line.background, !bg.isEmpty {
                let bgRom = romanize ? LyricsTiming.romanizeText(bg) : ""
                let bgText = bgRom.isEmpty ? bg : bgRom
                Text(bgText)
                    .font(.system(size: 16, weight: .medium))
                    .italic()
                    .foregroundStyle(color.opacity(0.58))
            }
            if let t = translation {
                Text(t)
                    .font(.system(size: 15))
                    .foregroundStyle(color.opacity(0.68))
                    .transition(.opacity)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .opacity(alpha)
        .blur(radius: blur)
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.22), value: state)
        // Neighbouring lines settle one after another (a gentle wave out from the active line).
        .animation(reduceMotion ? nil : Motion.smooth.delay(Motion.stagger(min(distance, 6))), value: distance)
        .contentShape(.rect)
    }
}

private struct KaraokeLine: View {
    let words: [LyricsTiming.Word]
    let text: String
    let position: Int64
    let fontSize: CGFloat
    @Environment(PhoneTheme.self) private var theme

    var body: some View {
        let active = LyricsTiming.activeWord(words, at: position)
        if words.isEmpty {
            Text(text).font(.system(size: fontSize, weight: .heavy))
        } else {
            WordFlow(spacing: 4, lineSpacing: 2) {
                ForEach(Array(words.enumerated()), id: \.offset) { i, w in
                    KaraokeWord(
                        text: w.text,
                        state: i < active ? .sung : i == active ? .active : .future,
                        fontSize: fontSize,
                        reduceMotion: theme.motionReduced
                    )
                }
            }
        }
    }
}

private struct KaraokeWord: View {
    enum State { case sung, active, future }
    let text: String
    let state: State
    let fontSize: CGFloat
    let reduceMotion: Bool
    @SwiftUI.State private var shine = false

    var body: some View {
        let pop: CGFloat = state == .active ? 1 : 0
        Text(text)
            .font(.system(size: fontSize, weight: .heavy))
            .foregroundStyle(state == .future ? Color.white.opacity(0.32) : .white)
            .overlay {
                if state == .active {
                    LinearGradient(colors: [.clear, .white.opacity(0.9), .clear], startPoint: .leading, endPoint: .trailing)
                        .frame(width: 60)
                        .offset(x: shine ? 120 : -120)
                        .mask(Text(text).font(.system(size: fontSize, weight: .heavy)))
                        .onAppear {
                            guard !reduceMotion else { return }
                            withAnimation(.linear(duration: 1.1).repeatForever(autoreverses: false)) { shine = true }
                        }
                }
            }
            .shadow(color: .white.opacity(0.7 * pop), radius: 13 * pop)
            .scaleEffect(1 + pop * 0.12)
            .offset(y: -2 * pop)
            .animation(reduceMotion ? nil : .spring(response: 0.42, dampingFraction: 0.46), value: state)
            .animation(reduceMotion ? nil : .easeInOut(duration: 0.24), value: state == .sung)
    }
}

private struct WordFlow: Layout {
    var spacing: CGFloat
    var lineSpacing: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? .infinity
        var x: CGFloat = 0, y: CGFloat = 0, row: CGFloat = 0, widest: CGFloat = 0
        for s in subviews {
            let size = s.sizeThatFits(.unspecified)
            if x > 0 && x + size.width > width { y += row + lineSpacing; x = 0; row = 0 }
            x += size.width + spacing
            row = max(row, size.height)
            widest = max(widest, x - spacing)
        }
        return CGSize(width: min(widest, width), height: y + row)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = bounds.minX, y = bounds.minY, row: CGFloat = 0
        for s in subviews {
            let size = s.sizeThatFits(.unspecified)
            if x > bounds.minX && x + size.width > bounds.maxX { y += row + lineSpacing; x = bounds.minX; row = 0 }
            s.place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
            x += size.width + spacing
            row = max(row, size.height)
        }
    }
}

private struct LyricsFooter: View {
    @Environment(Player.self) private var player
    @Environment(LyricsPrefs.self) private var prefs
    @Binding var sourcesOpen: Bool
    @Binding var languagesOpen: Bool
    @Binding var syncBarOpen: Bool
    @State private var dragFraction: Double?
    @State private var prevTaps = 0
    @State private var nextTaps = 0
    @State private var playTaps = 0
    @Environment(PhoneTheme.self) private var theme

    var body: some View {
        let duration = max(player.duration, 1)
        let fraction = dragFraction ?? min(max(player.position / duration, 0), 1)
        let shown = dragFraction.map { $0 * duration } ?? player.position

        VStack(spacing: 4) {
            GeometryReader { g in
                ZStack(alignment: .leading) {
                    Capsule().fill(.white.opacity(0.2))
                    Capsule().fill(.white).frame(width: g.size.width * fraction)
                }
                .frame(height: dragFraction == nil ? 6 : 9)
                .scaleEffect(x: dragFraction == nil ? 1 : Motion.seekGrow, y: 1, anchor: .center)
                .frame(maxHeight: .infinity)
                .contentShape(.rect)
                .animation(theme.motionReduced ? nil : .spring(duration: 0.25), value: dragFraction == nil)
                .sensoryFeedback(.selection, trigger: dragFraction == nil)
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { dragFraction = min(max($0.location.x / g.size.width, 0), 1) }
                        .onEnded { _ in
                            if let f = dragFraction { player.seek(to: f * duration) }
                            dragFraction = nil
                        }
                )
            }
            .frame(height: 24)

            HStack {
                Text(timeText(shown))
                Spacer()
                Text("-" + timeText(max(duration - shown, 0)))
            }
            .font(.caption2.monospacedDigit())
            .foregroundStyle(.white.opacity(0.65))

            Spacer().frame(height: 12)

            HStack {
                Button { player.toggleShuffle() } label: {
                    Image(systemName: "shuffle")
                        .font(.system(size: 22))
                        .foregroundStyle(.white.opacity(player.shuffle ? 1 : 0.55))
                        .lflyBounce(player.shuffle)
                        .animation(theme.fade(Motion.snappy), value: player.shuffle)
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel(L10n.t("Casuale"))
                .sensoryFeedback(.selection, trigger: player.shuffle)
                Spacer()
                Button { prevTaps += 1; player.previous() } label: {
                    Image(systemName: "backward.fill").font(.system(size: 30)).lflyBounce(prevTaps).frame(width: 48, height: 48)
                }
                .accessibilityLabel(L10n.t("Brano precedente"))
                Spacer()
                Button { playTaps += 1; player.toggle() } label: {
                    Image(systemName: player.isPlaying ? "pause.fill" : "play.fill")
                        .font(.system(size: 40))
                        .contentTransition(.symbolEffect(.replace))
                        .frame(width: 58, height: 58)
                }
                .accessibilityLabel(player.isPlaying ? L10n.t("Pausa") : L10n.t("Riproduci"))
                Spacer()
                Button { nextTaps += 1; player.next() } label: {
                    Image(systemName: "forward.fill").font(.system(size: 30)).lflyBounce(nextTaps).frame(width: 48, height: 48)
                }
                .accessibilityLabel(L10n.t("Brano successivo"))
                Spacer()
                LyricsOptionsMenu(sourcesOpen: $sourcesOpen, languagesOpen: $languagesOpen, syncBarOpen: $syncBarOpen)
            }
            .buttonStyle(PressScale(scale: Motion.glyphPressScale))
            .sensoryFeedback(.impact(weight: .medium), trigger: playTaps)
            .sensoryFeedback(.selection, trigger: prevTaps + nextTaps)

            Spacer().frame(height: 18)
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 6)
    }
}

/// Shared lyrics options menu used in LyricsScreen and LuceSonoraPlayerView.
struct LyricsOptionsMenu: View {
    @Environment(Player.self) private var player
    @Environment(LyricsPrefs.self) private var prefs
    @Binding var sourcesOpen: Bool
    @Binding var languagesOpen: Bool
    @Binding var syncBarOpen: Bool

    var body: some View {
        @Bindable var prefs = prefs
        let srcLabel = player.lyricsSource.flatMap { id in lyricsSources().first { $0.id == id }?.label } ?? L10n.t("Automatica")
        Menu {
            Toggle(isOn: $prefs.translate) {
                Label(prefs.translate ? L10n.t("Traduci: ON") : L10n.t("Traduci: OFF"), systemImage: "translate")
            }
            Toggle(isOn: $prefs.romanize) {
                Label(prefs.romanize ? L10n.t("Romanizza: ON") : L10n.t("Romanizza: OFF"), systemImage: "character.phonetic")
            }
            Button { languagesOpen = true } label: {
                Label(L10n.tf("Lingua: %@", LyricsLanguageSheet.label(prefs.targetLang)), systemImage: "globe")
            }
            Divider()
            Button { sourcesOpen = true } label: {
                Label(L10n.tf("Fonte: %@", srcLabel), systemImage: "star")
            }
            Button { syncBarOpen.toggle() } label: {
                Label(L10n.tf("Sincronia: %@", String(format: "%+d ms", prefs.syncOffsetMs)), systemImage: "slider.horizontal.3")
            }
            Divider()
            Picker(selection: $prefs.highlight) {
                Text(L10n.t("Evidenzia: Auto")).tag(LyricsPrefs.Highlight.auto)
                Text(L10n.t("Evidenzia: Parole")).tag(LyricsPrefs.Highlight.word)
                Text(L10n.t("Evidenzia: Righe")).tag(LyricsPrefs.Highlight.line)
            } label: { Label(L10n.t("Evidenziazione dei testi"), systemImage: "highlighter") }
            .pickerStyle(.inline)
        } label: {
            Image(systemName: "ellipsis")
                .font(.system(size: 22, weight: .semibold))
                .frame(width: 44, height: 44)
        }
        .accessibilityLabel(L10n.t("Opzioni testi"))
    }
}

/// 15-source live switcher sheet.
struct LyricsSourceSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(Player.self) private var player
    @Environment(LyricsPrefs.self) private var prefs
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let allSources = lyricsSources()
        NavigationStack {
            List {
                row(nil, L10n.t("Automatica"), L10n.t("Tutte le fonti, vince la migliore"), words: true, needsKey: false)
                Section(L10n.t("Fonti dei testi")) {
                    ForEach(allSources, id: \.id) { s in
                        row(s.id, s.label, s.detail, words: s.words, needsKey: s.needsKey)
                    }
                }
                if let used = player.lyrics?.source {
                    Section {
                        Text(L10n.tf("Questo testo viene da %@", used))
                            .foregroundStyle(.secondary)
                    }
                }
            }
            .navigationTitle(L10n.t("Fonte dei testi"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L10n.t("Fine")) { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
    }

    private func row(_ id: String?, _ label: String, _ detail: String, words: Bool, needsKey: Bool) -> some View {
        let disabledByKey = needsKey && prefs.paxsenixKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        return Button {
            prefs.source = id
            player.setLyricsSource(id)
            player.loadLyrics(forceSource: id)
            dismiss()
        } label: {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text(label)
                        if words {
                            Text("PAROLE")
                                .font(.caption2.bold())
                                .padding(.horizontal, 5)
                                .padding(.vertical, 1)
                                .background(Capsule().fill(theme.accent.opacity(0.2)))
                                .foregroundStyle(theme.accent)
                        }
                        if needsKey {
                            Text("KEY")
                                .font(.caption2.bold())
                                .padding(.horizontal, 5)
                                .padding(.vertical, 1)
                                .background(Capsule().fill(Color.orange.opacity(0.2)))
                                .foregroundStyle(.orange)
                        }
                    }
                    Text(detail).font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                if player.lyricsSource == id {
                    Image(systemName: "checkmark").foregroundStyle(theme.accent)
                }
            }
        }
        .buttonStyle(.plain)
        .opacity(disabledByKey ? 0.55 : 1)
    }
}

/// Supported Apple Translation target languages sheet.
struct LyricsLanguageSheet: View {
    nonisolated static func supported() async -> Set<String> {
        let all = await LanguageAvailability().supportedLanguages
        return Set(all.compactMap { $0.languageCode?.identifier })
    }

    nonisolated static func label(_ code: String) -> String {
        Locale(identifier: L10n.activeCode).localizedString(forLanguageCode: code)?.capitalized ?? code.uppercased()
    }

    @Environment(LyricsPrefs.self) private var prefs
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss
    @State private var languages: [String] = []

    var body: some View {
        NavigationStack {
            List(languages, id: \.self) { code in
                Button {
                    prefs.targetLang = code
                    dismiss()
                } label: {
                    HStack {
                        Text(Self.label(code))
                        Spacer()
                        if code == prefs.targetLang {
                            Image(systemName: "checkmark").foregroundStyle(theme.accent)
                        }
                    }
                }
                .buttonStyle(.plain)
            }
            .navigationTitle(L10n.t("Lingua"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L10n.t("Fine")) { dismiss() } } }
            .task {
                let codes = await Self.supported()
                languages = codes.sorted { Self.label($0) < Self.label($1) }
            }
        }
    }
}
