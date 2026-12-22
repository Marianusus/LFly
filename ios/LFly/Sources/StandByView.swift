import SwiftUI

/// Fullscreen StandBy / Ambient bedside mode: 92pt tabular clock, cover art, live lyric line,
/// thin 3pt progress bar, periodic OLED burn-in drift, and tap-to-reveal transport controls.
struct StandByView: View {
    @Environment(Player.self) private var player
    @Environment(LyricsPrefs.self) private var lyricsPrefs
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss
    var onClose: (() -> Void)? = nil

    @State private var controlsVisible = false
    @State private var hideTask: Task<Void, Never>?
    @State private var prevTaps = 0
    @State private var nextTaps = 0

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()

            TimelineView(.periodic(from: .now, by: 15)) { tl in
                let offset = burnInOffset(for: tl.date)
                GeometryReader { geo in
                    let landscape = geo.size.width > geo.size.height
                    Group {
                        if landscape {
                            landscapeLayout(date: tl.date, size: geo.size)
                        } else {
                            portraitLayout(date: tl.date, size: geo.size)
                        }
                    }
                    .frame(width: geo.size.width, height: geo.size.height)
                    .offset(x: offset.width, y: offset.height)
                    .animation(theme.motionReduced ? nil : .easeInOut(duration: 1.5), value: offset)
                }
            }

            if controlsVisible {
                controlsOverlay
                    .transition(.opacity)
            }
        }
        .preferredColorScheme(.dark)
        .statusBarHidden(!controlsVisible)
        .persistentSystemOverlays(controlsVisible ? .automatic : .hidden)
        .contentShape(.rect)
        .onTapGesture { toggleControls() }
        .gesture(
            DragGesture(minimumDistance: 40).onEnded { v in
                if v.translation.height > 110 { closeView() }
            }
        )
    }

    private func landscapeLayout(date: Date, size: CGSize) -> some View {
        HStack(spacing: 36) {
            VStack(alignment: .leading, spacing: 18) {
                clockText(date: date, fontSize: min(92, size.height * 0.28))
                if let song = player.current {
                    HStack(spacing: 14) {
                        Artwork(url: song.coverUrl, radius: 12)
                            .frame(width: 72, height: 72)
                        VStack(alignment: .leading, spacing: 3) {
                            Text(song.title)
                                .font(.system(size: 22, weight: .semibold))
                                .foregroundStyle(Color(red: 0.96, green: 0.96, blue: 0.97))
                                .lineLimit(2)
                            Text(song.artist)
                                .font(.system(size: 16))
                                .foregroundStyle(Color(red: 0.78, green: 0.78, blue: 0.80))
                                .lineLimit(1)
                        }
                    }
                    .id(song.id)
                    .transition(.opacity)
                }
                progressLine
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .animation(theme.fade(Motion.enter(Motion.emphasized)), value: player.current?.id)

            liveLyricPanel
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        }
        .padding(.horizontal, 32)
        .padding(.vertical, 24)
    }

    private func portraitLayout(date: Date, size: CGSize) -> some View {
        VStack(spacing: 24) {
            Spacer(minLength: 12)
            clockText(date: date, fontSize: min(92, size.width * 0.23))
            if let song = player.current {
                VStack(spacing: 24) {
                Artwork(url: song.coverUrl, radius: 16)
                    .frame(width: min(220, size.width * 0.56), height: min(220, size.width * 0.56))
                    .shadow(color: .black.opacity(0.6), radius: 20, y: 10)
                VStack(spacing: 4) {
                    Text(song.title)
                        .font(.system(size: 24, weight: .semibold))
                        .foregroundStyle(Color(red: 0.96, green: 0.96, blue: 0.97))
                        .multilineTextAlignment(.center)
                        .lineLimit(2)
                    Text(song.artist)
                        .font(.system(size: 17))
                        .foregroundStyle(Color(red: 0.78, green: 0.78, blue: 0.80))
                        .lineLimit(1)
                }
                .padding(.horizontal, 24)
                }
                .id(song.id)
                .transition(.opacity)
            }
            liveLyricPanel
                .frame(maxWidth: .infinity)
                .padding(.horizontal, 28)
            Spacer(minLength: 8)
            progressLine
                .padding(.horizontal, 28)
                .padding(.bottom, 20)
        }
        .animation(theme.fade(Motion.enter(Motion.emphasized)), value: player.current?.id)
    }

    private func clockText(date: Date, fontSize: CGFloat) -> some View {
        Text(date.formatted(date: .omitted, time: .shortened))
            .font(.system(size: fontSize, weight: .medium))
            .monospacedDigit()
            .foregroundStyle(Color(red: 0.96, green: 0.96, blue: 0.97))
            .lineLimit(1)
            .minimumScaleFactor(0.6)
            .lflyNumeric(date.formatted(date: .omitted, time: .shortened))
    }

    private var liveLyricPanel: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 15.0, paused: !player.isPlaying || theme.motionReduced)) { tl in
            let nowMs = max(0, Int64(player.livePosition(at: tl.date) * 1000) + Int64(lyricsPrefs.syncOffsetMs))
            let lines = player.lyrics?.lines ?? []
            let activeIdx = LyricsTiming.activeLine(lines, at: nowMs)
            let activeText = activeIdx >= 0 ? lines[activeIdx].text : ""
            let nextText = lines[safe: activeIdx + 1]?.text

            VStack(alignment: .leading, spacing: 10) {
                if !activeText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    let rom = lyricsPrefs.romanize ? LyricsTiming.romanizeText(activeText) : ""
                    let display = rom.isEmpty ? activeText : rom
                    Text(display)
                        .font(.system(size: 26, weight: .bold))
                        .foregroundStyle(Color(red: 0.96, green: 0.96, blue: 0.97))
                        .lineLimit(3)
                        .id(activeIdx)
                        .transition(theme.motionReduced ? .identity : .opacity.combined(with: .offset(y: 6)))
                    if let nextText, !nextText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        let nextRom = lyricsPrefs.romanize ? LyricsTiming.romanizeText(nextText) : ""
                        let nextDisplay = nextRom.isEmpty ? nextText : nextRom
                        Text(nextDisplay)
                            .font(.system(size: 19, weight: .semibold))
                            .foregroundStyle(Color.white.opacity(0.38))
                            .lineLimit(2)
                    }
                } else if let plain = player.lyrics?.plain, !plain.isEmpty {
                    Text(plain.split(separator: "\n").first.map(String.init) ?? "")
                        .font(.system(size: 22, weight: .semibold))
                        .foregroundStyle(Color.white.opacity(0.6))
                        .lineLimit(3)
                }
            }
            .animation(theme.motionReduced ? nil : .easeOut(duration: 0.25), value: activeIdx)
        }
    }

    private var progressLine: some View {
        TimelineView(.periodic(from: .now, by: 0.5)) { _ in
            let progress = player.duration > 0 ? min(max(player.position / player.duration, 0), 1) : 0
            GeometryReader { g in
                ZStack(alignment: .leading) {
                    Capsule().fill(Color.white.opacity(0.24))
                    Capsule().fill(theme.accent).frame(width: g.size.width * progress)
                        .lflyProgressGlide(progress, tick: 0.5)
                }
            }
            .frame(height: 3)
        }
    }

    private var controlsOverlay: some View {
        ZStack {
            VStack {
                HStack {
                    Spacer()
                    Button { closeView() } label: {
                        Image(systemName: "xmark")
                            .font(.system(size: 17, weight: .semibold))
                            .foregroundStyle(.white)
                            .frame(width: 44, height: 44)
                            .phoneGlassCircle(interactive: true)
                    }
                    .accessibilityLabel(L10n.t("Esci da Ambient"))
                }
                .padding(.horizontal, 20)
                .padding(.top, 16)
                Spacer()
                HStack(spacing: 42) {
                    Button { touch { prevTaps += 1; player.previous() } } label: {
                        Image(systemName: "backward.fill").font(.system(size: 28))
                            .lflyBounce(prevTaps)
                    }
                    .accessibilityLabel(L10n.t("Brano precedente"))
                    Button { touch { player.toggle() } } label: {
                        Image(systemName: player.isPlaying ? "pause.fill" : "play.fill")
                            .font(.system(size: 38))
                            .contentTransition(.symbolEffect(.replace))
                            .frame(width: 64, height: 64)
                    }
                    .accessibilityLabel(player.isPlaying ? L10n.t("Pausa") : L10n.t("Riproduci"))
                    Button { touch { nextTaps += 1; player.next() } } label: {
                        Image(systemName: "forward.fill").font(.system(size: 28))
                            .lflyBounce(nextTaps)
                    }
                    .accessibilityLabel(L10n.t("Brano successivo"))
                }
                .foregroundStyle(.white)
                .sensoryFeedback(.selection, trigger: prevTaps + nextTaps)
                .padding(.horizontal, 28)
                .padding(.vertical, 12)
                .phoneGlassCapsule(interactive: true)
                .padding(.bottom, 32)
            }
        }
    }

    /// OLED burn-in drift: always moves (also under reduced motion, where it just jumps).
    private func burnInOffset(for date: Date) -> CGSize {
        let minute = Int(date.timeIntervalSince1970 / 60)
        let dx = CGFloat(((minute * 7) % 17) - 8)
        let dy = CGFloat(((minute * 11) % 15) - 7)
        return CGSize(width: dx, height: dy)
    }

    private func toggleControls() {
        withAnimation(theme.motionReduced ? nil : .easeInOut(duration: 0.2)) {
            controlsVisible.toggle()
        }
        scheduleHide()
    }

    private func touch(_ action: () -> Void) {
        action()
        scheduleHide()
    }

    private func scheduleHide() {
        hideTask?.cancel()
        guard controlsVisible else { return }
        hideTask = Task {
            try? await Task.sleep(for: .seconds(5))
            guard !Task.isCancelled else { return }
            withAnimation(theme.motionReduced ? nil : .easeInOut(duration: 0.2)) {
                controlsVisible = false
            }
        }
    }

    private func closeView() {
        if let onClose { onClose() } else { dismiss() }
    }
}
