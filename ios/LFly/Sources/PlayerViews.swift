import AVKit
import SwiftUI

/// The glass bar's accessory, as the phone's GlassNowPlaying: a progress hairline, cover, title
/// and artist, heart, play/pause and next; when the bar shrinks on scroll (inline), the phone's
/// GlassInlineNowPlaying: small cover, title, play/pause.
struct MiniPlayer: View {
    @Environment(Player.self) private var player
    @Environment(Library.self) private var library
    @Environment(ConnectModel.self) private var connect
    @Environment(ChatStore.self) private var chat
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.tabViewBottomAccessoryPlacement) private var placement
    /// The horizontal skip drag: the track block follows the finger at half speed and fades.
    @State private var dragX: CGFloat = 0
    /// Direction of the last track change (the new title pushes in from that side).
    @State private var forward = true
    @State private var playTaps = 0
    @State private var skips = 0

    var body: some View {
        if player.current == nil, let jam = chat.activeJam { idleJam(jam) } else { bar }
    }

    /// A Jam with no song yet: who it is with, and the way in.
    private func idleJam(_ jam: ChatJamState) -> some View {
        let colors = [Color(red: 1, green: 0x6B / 255, blue: 0x9A / 255), Color(red: 0xA6 / 255, green: 0x6B / 255, blue: 1)]
        let gradient = LinearGradient(colors: colors, startPoint: .leading, endPoint: .trailing)
        return HStack(spacing: 10) {
            Image(systemName: "headphones").font(.system(size: 14, weight: .semibold)).foregroundStyle(.white)
                .frame(width: 32, height: 32).background(gradient, in: .circle)
            VStack(alignment: .leading, spacing: 0) {
                Text("Jam · \(jam.hostName)").font(.system(size: 14, weight: .semibold)).foregroundStyle(theme.ink)
                Text(L10n.t("In attesa di un brano…")).font(.system(size: 12)).foregroundStyle(colors[0])
            }
            .lineLimit(1)
            Spacer(minLength: 0)
            Text(L10n.t("Apri")).font(.system(size: 12, weight: .bold)).foregroundStyle(.white)
                .padding(.horizontal, 12).padding(.vertical, 6).background(gradient, in: .capsule)
        }
        .padding(.horizontal, 12)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
    }

    private var bar: some View {
        let inline = placement == .inline
        return HStack(spacing: inline ? 8 : 10) {
            HStack(spacing: inline ? 8 : 10) {
            Artwork(url: player.current?.coverUrl, radius: inline ? 6 : 8)
                .frame(width: inline ? 28 : 40, height: inline ? 28 : 40)
            VStack(alignment: .leading, spacing: 0) {
                Text(player.current?.title ?? L10n.t("Niente in riproduzione"))
                    .font(.system(size: inline ? 13 : 14, weight: .semibold))
                    .foregroundStyle(theme.ink)
                    .lineLimit(1)
                if !inline {
                    if let jam = chat.activeJam {
                        Label("Jam · \(jam.hostName)", systemImage: "person.2.wave.2.fill")
                            .font(.system(size: 12, weight: .medium))
                            .foregroundStyle(theme.accent)
                            .lineLimit(1)
                    } else if let f = connect.following {
                        Label(f.name, systemImage: "hifispeaker.fill")
                            .font(.system(size: 12, weight: .medium))
                            .foregroundStyle(Color(red: 0x1D / 255, green: 0xB9 / 255, blue: 0x54 / 255))
                            .lineLimit(1)
                    } else if let artist = player.current?.artist {
                        Text(artist)
                            .font(.system(size: 12))
                            .foregroundStyle(theme.secondaryInk)
                            .lineLimit(1)
                    }
                }
            }
            Spacer(minLength: 0)
            }
            .id(player.current?.id)
            .transition(theme.transition(.push(from: forward ? .trailing : .leading)))
            .offset(x: dragX * 0.5)
            .opacity(1 - min(abs(dragX) / 300, 0.6))
            if !inline, let song = player.current {
                let fav = library.isFavorite(song)
                Button { library.toggleFavorite(song) } label: {
                    Image(systemName: fav ? "heart.fill" : "heart").font(.system(size: 17))
                        .foregroundStyle(fav ? AnyShapeStyle(theme.accent) : AnyShapeStyle(theme.secondaryInk))
                        .lflySymbolReplace()
                        .lflyBounce(fav)
                        .frame(width: 32, height: 32)
                }
                .accessibilityLabel(fav ? L10n.t("Togli dai preferiti") : L10n.t("Aggiungi ai preferiti"))
                .sensoryFeedback(.impact(weight: .light), trigger: fav)
            }
            if player.isLoading {
                ProgressView().tint(theme.accent).frame(width: 32)
            } else {
                Button { playTaps += 1; player.toggle() } label: {
                    Image(systemName: player.isPlaying ? "pause.fill" : "play.fill")
                        .font(.system(size: inline ? 17 : 22))
                        .foregroundStyle(theme.ink)
                        .contentTransition(.symbolEffect(.replace))
                        .frame(width: 32, height: 32)
                }
                .accessibilityLabel(player.isPlaying ? L10n.t("Pausa") : L10n.t("Riproduci"))
                .disabled(player.current == nil)
                .sensoryFeedback(.impact(weight: .light), trigger: playTaps)
            }
            if !inline {
                Button { skips += 1; player.next() } label: {
                    Image(systemName: "forward.end.fill")
                        .font(.system(size: 18))
                        .foregroundStyle(theme.ink)
                        .lflyBounce(skips)
                        .frame(width: 32, height: 32)
                }
                .accessibilityLabel(L10n.t("Brano successivo"))
                .disabled(player.current == nil)
            }
        }
        .buttonStyle(PressScale(scale: Motion.glyphPressScale))
        .animation(theme.fade(Motion.snappy), value: player.current?.id)
        .padding(.horizontal, inline ? 10 : 14)
        .overlay(alignment: .top) {
            if !inline {
                TimelineView(.periodic(from: .now, by: 0.5)) { _ in
                    let progress = player.duration > 0 ? min(max(player.position / player.duration, 0), 1) : 0
                    GeometryReader { g in
                        Capsule().fill(theme.accent)
                            .frame(width: g.size.width * progress, height: 2)
                            .lflyProgressGlide(progress, tick: 0.5)
                    }
                    .frame(height: 2)
                    .padding(.horizontal, 18)
                }
            }
        }
        .gesture(
            DragGesture(minimumDistance: 20)
                .onChanged { v in
                    if abs(v.translation.width) > abs(v.translation.height) { dragX = v.translation.width }
                }
                .onEnded { v in
                    defer {
                        withAnimation(theme.fade(Motion.release(velocity: v.velocity.width * 0.5, distance: -dragX * 0.5))) { dragX = 0 }
                    }
                    guard abs(v.translation.width) > 72, abs(v.translation.width) > abs(v.translation.height) else { return }
                    UISelectionFeedbackGenerator().selectionChanged()
                    let before = player.index
                    forward = v.translation.width < 0
                    if v.translation.width < 0 { player.next() } else { player.previous() }
                    // "Previous" past 3 s only rewinds: no track change, so keep the default direction.
                    if player.index == before { forward = true }
                }
        )
        // After any change (already transitioned) the default direction is forward again.
        .onChange(of: player.index) { _, _ in forward = true }
    }
}

/// Dispatcher for full player styles: Classic, Immersive, and Luce sonora.
struct NowPlayingView: View {
    @Environment(InterfaceChoices.self) private var interfaceChoices

    var body: some View {
        ZStack {
            switch interfaceChoices.playerStyle {
            case .luceSonora:
                LuceSonoraPlayerView()
            case .immersive:
                ClassicOrImmersivePlayerView(immersive: true)
            case .classic:
                ClassicOrImmersivePlayerView(immersive: false)
            }
            ToastHost()
        }
    }
}

private struct ClassicOrImmersivePlayerView: View {
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss

    let immersive: Bool

    @State private var gradient = ArtworkGradient.fallback
    @State private var queueOpen = UserDefaults.standard.bool(forKey: "showQueue")
    @State private var lyricsOpen = UserDefaults.standard.bool(forKey: "showLyrics")
    @State private var menuOpen = false
    @State private var devicesOpen = false
    @State private var partyOpen = false
    @State private var dismissDrag: CGFloat = 0
    @State private var deckHeight: CGFloat = 260

    static let trackChange = 0.9

    private let ink = Color.white
    private var inkSecondary: Color { Color(uiColor: UIColor(Color.white).mixed(with: UIColor(gradient.top), 0.32)).opacity(0.84) }
    private var accent: Color { theme.accent }

    var body: some View {
        GeometryReader { geo in
            let w = geo.size.width
            let h = geo.size.height + geo.safeAreaInsets.top + geo.safeAreaInsets.bottom
            let top = geo.safeAreaInsets.top
            let coverH = immersive ? min(max(h * 0.48, 220), h - 380) : min(max(h * 0.56, 240), h - 360)
            let p: CGFloat = queueOpen ? 1 : 0

            ZStack(alignment: .top) {
                backdrop(coverFraction: coverH / h)

                if immersive {
                    ImmersiveFloatingCover(width: w, height: coverH, top: top, queueOpen: queueOpen, dismissDrag: $dismissDrag) { dismiss() }
                        .opacity(queueOpen ? 0 : 1)
                    if queueOpen {
                        Artwork(url: player.current?.coverUrl, radius: 8)
                            .frame(width: 48, height: 48)
                            .position(x: 56 + 24, y: top + 8 + 24)
                    }
                } else {
                    HeroCover(width: w, height: coverH, gradient: gradient, dismissDrag: $dismissDrag) { dismiss() }
                        .scaleEffect(1 + (48 / w - 1) * p, anchor: .topLeading)
                        .offset(x: 56 * p, y: (top + 8) * p)
                }

                scrims(coverFraction: coverH / h)
                    .allowsHitTesting(false)

                chrome(width: w, coverH: coverH, top: top, p: p, bottomInset: geo.safeAreaInsets.bottom)
                    .opacity(lyricsOpen ? 0 : 1)
                    .animation(theme.motionReduced ? nil : .easeInOut(duration: 0.22), value: lyricsOpen)

                queueHeader(top: top)
                    .opacity(max(0, (p - 0.48) / 0.52))
                    .allowsHitTesting(queueOpen)

                if queueOpen {
                    VStack(spacing: 10) {
                        if player.index + 1 < player.queue.count {
                            HStack {
                                Spacer()
                                Button(L10n.t("Svuota successivi")) {
                                    withAnimation(theme.fade(Motion.snappy)) { player.clearUpcoming() }
                                }
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(.white.opacity(0.8))
                                .padding(.horizontal, 12)
                                .padding(.vertical, 5)
                                .background(Color.white.opacity(0.12), in: .capsule)
                            }
                            .padding(.horizontal, 20)
                        }
                        QueueList(ink: ink, inkSecondary: inkSecondary, accent: accent)
                    }
                    .padding(.top, top + 64)
                    .padding(.bottom, deckHeight)
                    .transition(.opacity.combined(with: .offset(y: 14)))
                }

                if !queueOpen && !lyricsOpen {
                    Button { dismiss() } label: {
                        Image(systemName: "chevron.down")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundStyle(.white)
                            .frame(width: 40, height: 40)
                            .phoneGlassCircle(interactive: true)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(L10n.t("Chiudi il player"))
                    .padding(.leading, 16)
                    .padding(.top, top + 6)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                    .transition(.opacity)
                }

                if lyricsOpen {
                    LyricsScreen(insets: EdgeInsets(top: top, leading: 0, bottom: geo.safeAreaInsets.bottom, trailing: 0)) { lyricsOpen = false }
                        .transition(.opacity.combined(with: .move(edge: .bottom)))
                        .zIndex(6)
                }
            }
            .frame(width: w, height: h)
            .ignoresSafeArea()
        }
        // Pull-to-dismiss: the whole player follows the finger and shrinks a little, as Music does.
        .scaleEffect(1 - min(dismissDrag, Motion.dismissFlick) / Motion.dismissShrink, anchor: .top)
        .offset(y: dismissDrag)
        .sensoryFeedback(.impact(weight: .light), trigger: dismissDrag > Motion.dismissDistance)
        .animation(theme.motionReduced ? nil : .timingCurve(0.4, 0, 0.2, 1, duration: 0.42), value: queueOpen)
        .animation(theme.motionReduced ? nil : .spring(duration: 0.32), value: lyricsOpen)
        .preferredColorScheme(.dark)
        .task(id: player.current?.coverUrl) {
            let g = await ArtworkCache.shared.gradient(player.current?.coverUrl)
            withAnimation(theme.motionReduced ? nil : .easeInOut(duration: Self.trackChange)) { gradient = g }
        }
        .sheet(isPresented: $menuOpen) {
            if let song = player.current { TrackActionsSheet(song: song) }
        }
        .sheet(isPresented: $devicesOpen) { DevicesView() }
        .sheet(isPresented: $partyOpen) { NavigationStack { PartyView() } }
    }

    private func backdrop(coverFraction: CGFloat) -> some View {
        ZStack {
            LinearGradient(
                stops: [
                    .init(color: gradient.top, location: 0),
                    .init(color: gradient.bottom, location: coverFraction),
                    .init(color: gradient.bottom, location: 1)
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            Artwork(url: player.current?.coverUrl, radius: 0)
                .blur(radius: immersive ? 74 : 64)
                .scaleEffect(immersive ? 1.2 : 1.0)
                .id(player.current?.coverUrl)
                .transition(.opacity)
                .animation(theme.motionReduced ? nil : .easeInOut(duration: Self.trackChange), value: player.current?.coverUrl)
        }
        .ignoresSafeArea()
    }

    private func scrims(coverFraction f: CGFloat) -> some View {
        ZStack(alignment: .top) {
            LinearGradient(
                stops: [
                    .init(color: .clear, location: 0),
                    .init(color: .clear, location: max(f - 0.18, 0)),
                    .init(color: .black.opacity(0.36), location: f),
                    .init(color: .black.opacity(0.64), location: 0.66),
                    .init(color: .black.opacity(0.84), location: 0.86),
                    .init(color: .black.opacity(0.94), location: 1),
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            LinearGradient(
                stops: [
                    .init(color: .black.opacity(0.38), location: 0),
                    .init(color: .black.opacity(0.12), location: 0.55),
                    .init(color: .clear, location: 1),
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            .frame(height: 120)
        }
    }

    private func chrome(width w: CGFloat, coverH: CGFloat, top: CGFloat, p: CGFloat, bottomInset: CGFloat) -> some View {
        let compactStart: CGFloat = 56 + 48 + 12
        let scale = min(max((w - compactStart - 12) / (w - 44), 0.70), 0.85)
        let tx = compactStart - 22 * scale
        let ty = (top + 8) - coverH - 18 * scale
        return VStack(spacing: 0) {
            Color.clear.frame(height: coverH).allowsHitTesting(false)
            TrackMetaRow(ink: ink, inkSecondary: inkSecondary, accent: accent, controlsAlpha: max(0, 1 - p * 1.35)) { menuOpen = true }
                .padding(.init(top: 18, leading: 22, bottom: 8, trailing: 22))
                .scaleEffect(1 + (scale - 1) * p, anchor: .topLeading)
                .offset(x: tx * p, y: ty * p)
            Spacer(minLength: 0)
            VStack(spacing: 0) {
                CurrentLyricStrip(ink: ink, inkSecondary: inkSecondary, accent: accent) { lyricsOpen = true }
                Spacer().frame(height: 12)
                SeekSection(ink: ink, inkSecondary: inkSecondary, accent: accent)
                Spacer().frame(height: 14)
                TransportRow(ink: ink, accent: accent)
                Spacer().frame(height: 20)
                ActionRow(queueOpen: $queueOpen, lyricsOpen: $lyricsOpen, devicesOpen: $devicesOpen, partyOpen: $partyOpen, ink: ink, inkSecondary: inkSecondary, accent: accent)
                Spacer().frame(height: 24 + bottomInset)
            }
            .padding(.horizontal, 22)
            .padding(.vertical, 8)
            .background(LinearGradient(colors: [.clear, gradient.bottom.opacity(0.2)], startPoint: .top, endPoint: .bottom))
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { deckHeight = $0 }
        }
    }

    private func queueHeader(top: CGFloat) -> some View {
        HStack {
            Button { queueOpen = false } label: {
                Image(systemName: "chevron.down").font(.title3.weight(.semibold)).foregroundStyle(.white.opacity(0.9)).frame(width: 44, height: 44)
            }
            .accessibilityLabel(L10n.t("Chiudi la coda"))
            Spacer()
            Button { menuOpen = true } label: {
                Image(systemName: "ellipsis").font(.title3).foregroundStyle(.white.opacity(0.75)).frame(width: 44, height: 44)
            }
            .accessibilityLabel(L10n.t("Opzioni del brano"))
        }
        .padding(.leading, 8).padding(.trailing, 12)
        .frame(height: 64)
        .padding(.top, top)
        .frame(maxHeight: .infinity, alignment: .top)
    }
}

/// Immersive mode: floating square cover suspended over blurred backdrop, shrinks to 0.85x when paused.
private struct ImmersiveFloatingCover: View {
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme
    let width: CGFloat
    let height: CGFloat
    let top: CGFloat
    let queueOpen: Bool
    @Binding var dismissDrag: CGFloat
    let onClose: () -> Void
    @State private var dragX: CGFloat = 0
    @State private var vertical = false
    @State private var skips = 0

    var body: some View {
        let side = min(width - 64, height - top - 24)
        let scale: CGFloat = player.isPlaying ? 1.0 : 0.85
        ZStack {
            Artwork(url: player.current?.coverUrl, radius: 18)
                .id(player.current?.coverUrl)
                .transition(theme.transition(.opacity.combined(with: .scale(scale: Motion.enterScale))))
        }
            .animation(theme.fade(Motion.smooth), value: player.current?.coverUrl)
            .frame(width: max(180, side), height: max(180, side))
            .shadow(color: .black.opacity(player.isPlaying ? 0.55 : 0.30), radius: player.isPlaying ? 26 : 12, y: player.isPlaying ? 14 : 6)
            .scaleEffect(scale)
            .offset(x: dragX)
            .animation(theme.motionReduced ? nil : .spring(response: 0.38, dampingFraction: 0.72), value: scale)
            .frame(width: width, height: height, alignment: .bottom)
            .padding(.bottom, 8)
            .sensoryFeedback(.impact(weight: .medium), trigger: skips)
            .gesture(
                DragGesture(minimumDistance: 12)
                    .onChanged { v in
                        if dragX == 0 && !vertical {
                            vertical = abs(v.translation.height) > abs(v.translation.width) && v.translation.height > 0
                        }
                        if vertical {
                            dismissDrag = max(0, v.translation.height)
                        } else if abs(v.translation.width) > abs(v.translation.height) {
                            dragX = max(-width * 0.4, min(width * 0.4, v.translation.width * 0.65))
                        }
                    }
                    .onEnded { v in
                        defer { vertical = false }
                        if vertical {
                            if v.translation.height > Motion.dismissDistance || v.predictedEndTranslation.height > Motion.dismissFlick {
                                onClose()
                            } else {
                                withAnimation(theme.fade(Motion.release(velocity: v.velocity.height, distance: -dismissDrag))) { dismissDrag = 0 }
                            }
                            return
                        }
                        if abs(dragX) > width * 0.2 {
                            skips += 1
                            if dragX < 0 { player.next() } else { player.previous() }
                        }
                        withAnimation(theme.motionReduced ? nil : .spring(response: 0.3, dampingFraction: 0.85)) { dragX = 0 }
                    }
            )
    }
}

private struct HeroCover: View {
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme
    let width: CGFloat
    let height: CGFloat
    let gradient: ArtworkGradient
    @Binding var dismissDrag: CGFloat
    let onClose: () -> Void
    @State private var offset: CGFloat = 0
    @State private var axis: Axis?
    /// True while a committed swipe slides out, so a second swipe can't skip twice.
    @State private var committing = false
    /// The render right after a committed swipe: the peek already shows the new cover, so no crossfade.
    @State private var instantSwap = false
    @State private var skips = 0

    var body: some View {
        let progress = min(abs(offset) / max(width, 1), 1)
        let peek: Song? = offset > 0 ? player.queue[safe: player.index - 1] : offset < 0 ? player.queue[safe: player.index + 1] : nil
        ZStack {
            if let peek, progress > 0 {
                Artwork(url: peek.coverUrl, radius: 0).opacity(progress)
            }
            ZStack {
                gradient.top
                Artwork(url: player.current?.coverUrl, radius: 0)
                    .id(player.current?.coverUrl)
                    .transition(.opacity)
                    .animation(theme.motionReduced || instantSwap ? nil : .easeInOut(duration: ClassicOrImmersivePlayerView.trackChange), value: player.current?.coverUrl)
            }
            .offset(x: offset)
            .scaleEffect(1 + 0.02 * progress)
        }
        .frame(width: width, height: height)
        .clipped()
        .mask(LinearGradient(stops: [.init(color: .black, location: 0), .init(color: .black, location: 0.76), .init(color: .clear, location: 1)], startPoint: .top, endPoint: .bottom))
        .contentShape(.rect)
        .sensoryFeedback(.impact(weight: .medium), trigger: skips)
        .onChange(of: player.current?.coverUrl) { _, _ in instantSwap = false }
        .gesture(
            DragGesture(minimumDistance: 10)
                .onChanged { g in
                    guard !committing else { return }
                    if axis == nil { axis = abs(g.translation.width) > abs(g.translation.height) ? .horizontal : .vertical }
                    if axis == .horizontal {
                        let goingNext = g.translation.width < 0
                        let can = goingNext ? player.index + 1 < player.queue.count || player.autoplay : player.index > 0
                        if can { offset = max(-width, min(width, g.translation.width)) }
                    } else {
                        // Pull-to-dismiss moves the whole player (ClassicOrImmersivePlayerView).
                        dismissDrag = max(0, g.translation.height)
                    }
                }
                .onEnded { g in
                    defer { axis = nil }
                    guard !committing else { return }
                    if axis == .vertical {
                        if g.translation.height > Motion.dismissDistance || g.predictedEndTranslation.height > Motion.dismissFlick {
                            onClose()
                        } else {
                            withAnimation(theme.fade(Motion.release(velocity: g.velocity.height, distance: -dismissDrag))) { dismissDrag = 0 }
                        }
                        return
                    }
                    if abs(offset) > width * 0.24 {
                        skips += 1
                        let forward = offset < 0
                        committing = true
                        // The flick's velocity carries into the slide-out; the peek is then the new cover.
                        withAnimation(theme.fade(Motion.release(velocity: g.velocity.width, distance: (forward ? -width : width) - offset))) {
                            offset = forward ? -width : width
                        } completion: {
                            // The peek already shows the new cover in place: swap without the crossfade.
                            // instantSwap goes back to false once the new cover has been rendered (onChange below).
                            let before = player.current?.coverUrl
                            var swap = Transaction(animation: nil)
                            swap.disablesAnimations = true
                            withTransaction(swap) {
                                instantSwap = true
                                if forward { player.next() } else { player.previous() }
                                offset = 0
                            }
                            committing = false
                            // No cover change (a rewind, or a queue still loading): keep the crossfade for later.
                            if player.current?.coverUrl == before { instantSwap = false }
                        }
                    } else {
                        withAnimation(theme.fade(Motion.release(velocity: g.velocity.width, distance: -offset))) { offset = 0 }
                    }
                }
        )
    }
}

private struct TrackMetaRow: View {
    @Environment(Player.self) private var player
    @Environment(Library.self) private var library
    @Environment(PhoneTheme.self) private var theme
    let ink: Color
    let inkSecondary: Color
    let accent: Color
    let controlsAlpha: CGFloat
    let onMore: () -> Void

    var body: some View {
        HStack(alignment: .center, spacing: 4) {
            VStack(alignment: .leading, spacing: 2) {
                Text(player.current?.title ?? "")
                    .font(.system(size: 20, weight: .semibold)).tracking(-0.45)
                    .foregroundStyle(ink).lineLimit(1)
                Text(player.current?.artist ?? "")
                    .font(.system(size: 19)).tracking(-0.38)
                    .foregroundStyle(inkSecondary).lineLimit(1)
            }
            .id(player.current?.id)
            .transition(.opacity)
            .animation(theme.fade(.easeInOut(duration: ClassicOrImmersivePlayerView.trackChange / 2)), value: player.current?.id)
            .frame(maxWidth: .infinity, alignment: .leading)

            if let song = player.current {
                let liked = library.isFavorite(song)
                Button { library.toggleFavorite(song) } label: {
                    Image(systemName: liked ? "heart.fill" : "heart")
                        .font(.system(size: 24))
                        .foregroundStyle(liked ? accent : inkSecondary)
                        .lflySymbolReplace()
                        .lflyBounce(liked)
                        .frame(width: 40, height: 40)
                }
                .accessibilityLabel(liked ? L10n.t("Togli da Mi piace") : L10n.t("Mi piace"))
                .sensoryFeedback(.impact(weight: .light), trigger: liked)
                .opacity(controlsAlpha)
                .disabled(controlsAlpha < 0.2)
            }
            Button(action: onMore) {
                Image(systemName: "ellipsis").font(.system(size: 22, weight: .semibold)).foregroundStyle(inkSecondary).frame(width: 40, height: 40)
            }
            .accessibilityLabel(L10n.t("Altre azioni"))
            .opacity(controlsAlpha)
            .disabled(controlsAlpha < 0.2)
        }
        .buttonStyle(.plain)
    }
}

/// The line being sung at 60fps via TimelineView, checking `player.lyricsLoading`.
private struct CurrentLyricStrip: View {
    @Environment(Player.self) private var player
    @Environment(LyricsPrefs.self) private var lyricsPrefs
    @Environment(PhoneTheme.self) private var theme
    let ink: Color
    let inkSecondary: Color
    let accent: Color
    let onTap: () -> Void

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: !player.isPlaying || theme.motionReduced)) { tl in
            let lines = player.lyrics?.lines ?? []
            let now = max(0, Int64(player.livePosition(at: tl.date) * 1000) + Int64(lyricsPrefs.syncOffsetMs))
            let i = lines.lastIndex { $0.timeMs <= now }
            let line = i.map { lines[$0] }
            let timed = line.map { !$0.text.trimmingCharacters(in: .whitespaces).isEmpty } ?? false
            let rawText: String = timed ? line!.text : (
                player.lyrics?.plain?.split(separator: "\n").first.map(String.init)
                ?? (player.lyrics == nil && player.lyricsLoading ? L10n.t("Carico il testo…") : L10n.t("Testo non trovato"))
            )
            let rom = lyricsPrefs.romanize ? LyricsTiming.romanizeText(rawText) : ""
            let text = rom.isEmpty ? rawText : rom
            let sweep: CGFloat = {
                guard timed, let i, let line else { return 0 }
                let end = lines[safe: i + 1]?.timeMs ?? (line.timeMs + 4000)
                return CGFloat(min(max(Double(now - line.timeMs) / Double(max(end - line.timeMs, 1)), 0), 1))
            }()
            let style = Font.system(size: 16, weight: .semibold)
            ZStack(alignment: .leading) {
                ZStack(alignment: .leading) {
                    Text(text).font(style).foregroundStyle(timed ? ink.opacity(0.64) : inkSecondary).lineLimit(1)
                    if timed {
                        Text(text).font(style).foregroundStyle(accent).lineLimit(1)
                            .shadow(color: accent.opacity(0.55), radius: 7)
                            .mask(alignment: .leading) {
                                GeometryReader { g in Rectangle().frame(width: g.size.width * sweep) }
                            }
                    }
                }
                .id(i ?? -1)
                .transition(theme.motionReduced ? .identity : .asymmetric(
                    insertion: .offset(y: 15).combined(with: .opacity).combined(with: .scale(scale: 0.97, anchor: .leading)),
                    removal: .offset(y: -10).combined(with: .opacity).combined(with: .scale(scale: 1.01, anchor: .leading))
                ))
            }
            .animation(theme.motionReduced ? nil : .timingCurve(0.4, 0, 0.2, 1, duration: 0.3), value: i)
            .frame(maxWidth: .infinity, minHeight: 30, maxHeight: 30, alignment: .leading)
            .contentShape(.rect)
            .onTapGesture(perform: onTap)
            .accessibilityLabel("\(L10n.t("Testo")): \(text)")
            .accessibilityAddTraits(.isButton)
        }
    }
}

private struct SeekSection: View {
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme
    let ink: Color
    let inkSecondary: Color
    let accent: Color
    @State private var seeking: Double?

    var body: some View {
        let duration = max(player.duration, 1)
        let fraction = min(max((seeking ?? player.position) / duration, 0), 1)
        VStack(spacing: 2) {
            GeometryReader { g in
                ZStack(alignment: .leading) {
                    Capsule().fill(ink.opacity(0.18))
                    Capsule().fill(ink).frame(width: g.size.width * fraction)
                }
                .frame(height: seeking == nil ? 6 : 9)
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
                .animation(theme.motionReduced ? nil : .spring(duration: 0.25), value: seeking == nil)
                .sensoryFeedback(.selection, trigger: seeking == nil)
            }
            .frame(height: 30)
            HStack {
                Text(timeText(seeking ?? player.position))
                Spacer()
                if let provider = player.currentStreamInfo ?? player.provider {
                    Text(provider).font(.system(size: 10)).foregroundStyle(accent.opacity(0.9)).lineLimit(1).padding(.horizontal, 8)
                }
                Spacer()
                Text(timeText(player.duration))
                    .lflyNumeric(player.duration)
            }
            .font(.system(size: 11).monospacedDigit())
            .foregroundStyle(inkSecondary)
            .padding(.horizontal, 2)
        }
    }
}

private struct TransportRow: View {
    @Environment(Player.self) private var player
    let ink: Color
    let accent: Color
    @State private var prevTaps = 0
    @State private var nextTaps = 0
    @State private var playTaps = 0

    var body: some View {
        HStack {
            Spacer()
            Button { prevTaps += 1; player.previous() } label: {
                Image(systemName: "backward.fill").font(.system(size: 34)).lflyBounce(prevTaps).frame(width: 62, height: 62)
            }
                .accessibilityLabel(L10n.t("Brano precedente"))
            Spacer()
            ZStack {
                if player.isLoading {
                    ProgressView().tint(accent).controlSize(.large)
                } else {
                    Button { playTaps += 1; player.toggle() } label: {
                        Image(systemName: player.isPlaying ? "pause.fill" : "play.fill").font(.system(size: 44))
                            .contentTransition(.symbolEffect(.replace))
                            .frame(width: 72, height: 72)
                    }
                    .accessibilityLabel(player.isPlaying ? L10n.t("Pausa") : L10n.t("Riproduci"))
                }
            }
            .frame(width: 76, height: 76)
            Spacer()
            Button { nextTaps += 1; player.next() } label: {
                Image(systemName: "forward.fill").font(.system(size: 34)).lflyBounce(nextTaps).frame(width: 62, height: 62)
            }
                .accessibilityLabel(L10n.t("Brano successivo"))
            Spacer()
        }
        .foregroundStyle(ink)
        .buttonStyle(PressScale(scale: Motion.glyphPressScale))
        .sensoryFeedback(.impact(weight: .medium), trigger: playTaps)
        .sensoryFeedback(.selection, trigger: prevTaps + nextTaps)
    }
}

private struct ActionRow: View {
    @Environment(Player.self) private var player
    @Environment(PartyManager.self) private var party
    @Environment(PhoneTheme.self) private var theme
    @Binding var queueOpen: Bool
    @Binding var lyricsOpen: Bool
    @Binding var devicesOpen: Bool
    @Binding var partyOpen: Bool
    let ink: Color
    let inkSecondary: Color
    let accent: Color
    @Namespace private var glassNS

    var body: some View {
        GlassEffectContainer(spacing: 10) {
            HStack(spacing: 12) {
                if queueOpen {
                    pill {
                        segment("shuffle", L10n.t("Casuale"), on: player.shuffle) { player.toggleShuffle() }
                        divider
                        segment(player.repeatMode == .one ? "repeat.1" : "repeat", L10n.t("Ripeti"), on: player.repeatMode != .off) { player.cycleRepeat() }
                        divider
                        segment("infinity", L10n.t("Riproduzione automatica"), on: player.autoplay) { player.toggleAutoplay() }
                        divider
                        segment("person.3.fill", L10n.t("LFly Party"), on: party.isActive) { partyOpen = true }
                    }
                    Spacer(minLength: 8)
                    glyph("list.bullet", L10n.t("Coda"), on: true) { queueOpen = false }
                        .glassEffectID("queue", in: glassNS)
                } else {
                    glyph("quote.bubble", L10n.t("Testo"), on: lyricsOpen) { lyricsOpen.toggle() }
                        .glassEffectID("lyrics", in: glassNS)
                    Spacer(minLength: 8)
                    pill {
                        RoutePicker(tint: UIColor(inkSecondary), active: UIColor(accent))
                            .frame(width: 56, height: 44)
                            .accessibilityLabel(L10n.t("Dove si ascolta"))
                        divider
                        segment("hifispeaker.2", L10n.t("Dispositivi"), on: false) { devicesOpen = true }
                    }
                    Spacer(minLength: 8)
                    glyph("list.bullet", L10n.t("Coda"), on: false) { queueOpen = true }
                        .glassEffectID("queue", in: glassNS)
                }
            }
            // The Liquid Glass pill morphs between route/devices and shuffle/repeat (same glass ID).
            .animation(theme.fade(Motion.emphasizedSpring), value: queueOpen)
        }
        .buttonStyle(.plain)
    }

    private func glyph(_ icon: String, _ label: String, on: Bool, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon).font(.system(size: 20)).foregroundStyle(on ? accent : inkSecondary)
                .frame(width: 44, height: 44)
                .phoneGlassCircle(interactive: true)
        }
        .accessibilityLabel(label)
    }

    private func pill<C: View>(@ViewBuilder _ content: () -> C) -> some View {
        HStack(spacing: 0) { content() }
            .frame(height: 44)
            .phoneGlassCapsule(interactive: true)
            .glassEffectID("pill", in: glassNS)
    }

    private var divider: some View { Rectangle().fill(ink.opacity(0.18)).frame(width: 1, height: 44) }

    private func segment(_ icon: String, _ label: String, on: Bool, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon).font(.system(size: 19)).foregroundStyle(on ? accent : inkSecondary)
                .contentTransition(.symbolEffect(.replace))
                .lflyBounce(on)
                .frame(width: 52, height: 44)
                .background(on ? Color.white.opacity(0.08) : .clear)
                .animation(theme.fade(Motion.snappy), value: on)
        }
        .accessibilityLabel(label)
        .accessibilityAddTraits(on ? .isSelected : [])
        .sensoryFeedback(.selection, trigger: on)
    }
}

/// The system's picker of where the music plays (AirPlay, Bluetooth, the speaker).
struct RoutePicker: UIViewRepresentable {
    let tint: UIColor
    let active: UIColor

    func makeUIView(context: Context) -> AVRoutePickerView {
        let v = AVRoutePickerView()
        v.tintColor = tint
        v.activeTintColor = active
        v.prioritizesVideoDevices = false
        return v
    }

    func updateUIView(_ v: AVRoutePickerView, context: Context) {
        v.tintColor = tint
        v.activeTintColor = active
    }
}

/// The queue under the compact header: tap to play, swipe to remove, drag to reorder.
struct QueueList: View {
    @Environment(Player.self) private var player
    @Environment(PhoneTheme.self) private var theme
    var ink: Color = .primary
    var inkSecondary: Color = .secondary
    var accent: Color = RGB(0x1D, 0xB9, 0x54).color

    var body: some View {
        // Stable per-entry ids (the same song can be queued twice) so delete/move/insert animate the right rows.
        let entries = stableEntries(player.queue) { $0.id }
        ScrollViewReader { proxy in
        List {
            ForEach(entries) { entry in
                let i = entry.index, song = entry.value
                Button { player.jump(to: i) } label: {
                    HStack(spacing: 12) {
                        Artwork(url: song.coverUrl, radius: 6).frame(width: 46, height: 46)
                            .opacity(i < player.index ? 0.5 : 1)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(song.title).font(.system(size: 16, weight: .medium)).lineLimit(1)
                                .foregroundStyle(i == player.index ? accent : ink)
                            Text(song.artist).font(.system(size: 14)).foregroundStyle(inkSecondary).lineLimit(1)
                        }
                        Spacer()
                        if i == player.index {
                            AnimatedPlayingBars(color: accent, isPlaying: player.isPlaying)
                                .transition(theme.transition(.lflyPop))
                        }
                    }
                    .animation(theme.fade(Motion.crossfade), value: i == player.index)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .listRowBackground(Color.clear)
                .listRowSeparator(.hidden)
            }
            .onDelete { offsets in withAnimation(theme.fade(Motion.snappy)) { player.removeFromQueue(at: offsets) } }
            .onMove { player.moveInQueue(from: $0, to: $1) }
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .environment(\.editMode, .constant(.active))
        .onAppear {
            if let id = entries[safe: player.index]?.id { proxy.scrollTo(id, anchor: .top) }
        }
        .onChange(of: player.current?.id) { _, _ in
            let now = stableEntries(player.queue) { $0.id }
            guard let id = now[safe: player.index]?.id else { return }
            withAnimation(theme.fade(Motion.emphasizedSpring)) { proxy.scrollTo(id, anchor: .top) }
        }
        }
    }
}

/// Full Android-parity TrackActionsSheet: quick tiles, dislike, go to artist/album, send to chat,
/// add to party, track info, equalizer, StandBy, sleep timer (15-90m + end), speed (0.5x-2x),
/// per-track source override, and share.
struct TrackActionsSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(Player.self) private var player
    @Environment(Library.self) private var library
    @Environment(PartyManager.self) private var party
    @Environment(PhoneTheme.self) private var theme
    @Environment(\.dismiss) private var dismiss

    let song: Song
    @State private var artist: Item?
    @State private var album: Item?
    @State private var eqOpen = false
    @State private var standbyOpen = false
    @State private var chatSendOpen = false
    @State private var infoOpen = false

    var body: some View {
        let fav = library.isFavorite(song)
        let disliked = player.dislikedIds.contains(song.id)
        NavigationStack {
            List {
                HStack(spacing: 14) {
                    Artwork(url: song.coverUrl, radius: 8).frame(width: 60, height: 60)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(song.title).font(.headline).lineLimit(2)
                        Text(song.artist).foregroundStyle(.secondary).lineLimit(1)
                        if let album = song.album {
                            Text(album).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                        }
                    }
                }

                // Android quick-action tiles
                Section {
                    HStack(spacing: 8) {
                        quickTile(
                            icon: fav ? "heart.fill" : "heart",
                            label: L10n.t("Mi piace"),
                            active: fav
                        ) { library.toggleFavorite(song) }

                        quickTile(
                            icon: "text.line.first.and.arrowtriangle.forward",
                            label: L10n.t("Riproduci dopo"),
                            active: false
                        ) {
                            player.playNext(song)
                            ToastCenter.shared.show(L10n.t("Subito dopo questo brano"), icon: "text.line.first.and.arrowtriangle.forward")
                            dismiss()
                        }

                        quickTile(
                            icon: "text.line.last.and.arrowtriangle.forward",
                            label: L10n.t("Coda"),
                            active: false
                        ) {
                            player.addToQueue(song)
                            ToastCenter.shared.show(L10n.t("Aggiunto alla coda"), icon: "text.line.last.and.arrowtriangle.forward")
                            dismiss()
                        }

                        quickTile(
                            icon: library.isDownloaded(song) ? "checkmark.circle.fill" : "arrow.down.circle",
                            label: library.isDownloaded(song) ? L10n.t("Scaricato") : L10n.t("Scarica"),
                            active: library.isDownloaded(song)
                        ) {
                            if library.isDownloaded(song) {
                                library.removeDownload(song)
                            } else {
                                library.download(song, core: model.core)
                            }
                        }
                    }
                    .listRowInsets(EdgeInsets(top: 6, leading: 12, bottom: 6, trailing: 12))
                }

                Section {
                    Button { player.toggleDislike(song) } label: {
                        Label(
                            disliked ? L10n.t("Rimuovi Non mi piace") : L10n.t("Non mi piace"),
                            systemImage: disliked ? "hand.thumbsdown.fill" : "hand.thumbsdown"
                        )
                    }
                    Menu {
                        Button {
                            library.createPlaylist(song.title, songs: [song])
                            ToastCenter.shared.show(L10n.tf("Aggiunto a %@", song.title), icon: "text.badge.plus")
                        } label: {
                            Label(L10n.t("Nuova playlist"), systemImage: "plus")
                        }
                        ForEach(library.playlists) { p in
                            Button(p.name) {
                                library.add(song, to: p)
                                ToastCenter.shared.show(L10n.tf("Aggiunto a %@", p.name), icon: "text.badge.plus")
                            }
                        }
                    } label: { Label(L10n.t("Aggiungi a una playlist"), systemImage: "text.badge.plus") }

                    Button { chatSendOpen = true } label: {
                        Label(L10n.t("Invia in Chat LFly"), systemImage: "paperplane")
                    }

                    if party.inParty && party.allowQueueAdd {
                        Button {
                            party.guestAdd(song, next: false)
                            dismiss()
                        } label: {
                            Label(L10n.t("Aggiungi al Party"), systemImage: "person.3.fill")
                        }
                    }

                    Button { Task { await openArtist() } } label: {
                        Label(L10n.t("Vai all'artista"), systemImage: "person.crop.circle")
                    }

                    if song.album != nil {
                        Button { Task { await openAlbum() } } label: {
                            Label(L10n.t("Vai all'album"), systemImage: "square.stack")
                        }
                    }

                    Button { infoOpen = true } label: {
                        Label(L10n.t("Info brano"), systemImage: "info.circle")
                    }

                    if song.id.hasPrefix("yt_"), let url = URL(string: "https://music.youtube.com/watch?v=\(song.id.dropFirst(3))") {
                        ShareLink(item: url, subject: Text(song.title), message: Text("\(song.title) – \(song.artist)")) {
                            Label(L10n.t("Condividi"), systemImage: "square.and.arrow.up")
                        }
                    }
                }

                Section(L10n.t("Audio ed equalizzatore")) {
                    Button { eqOpen = true } label: {
                        Label(L10n.t("Equalizzatore"), systemImage: "slider.vertical.3")
                    }
                    Button { standbyOpen = true } label: {
                        Label(L10n.t("Modalità Ambiente"), systemImage: "clock.fill")
                    }
                    Menu {
                        Button(L10n.t("Automatico")) { player.setTrackSourceOverride(song.id, source: nil) }
                        Button("YouTube Music") { player.setTrackSourceOverride(song.id, source: "YOUTUBE_MUSIC") }
                        Button("Auto (YTM + Monochrome)") { player.setTrackSourceOverride(song.id, source: "AUTO") }
                        Button("Monochrome") { player.setTrackSourceOverride(song.id, source: "MONOCHROME") }
                    } label: {
                        HStack {
                            Label(L10n.t("Sorgente brano"), systemImage: "dot.radiowaves.left.and.right")
                            Spacer()
                            Text(player.trackSourceOverride(song.id) ?? L10n.t("Automatico"))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                }

                Section(L10n.t("Riproduzione")) {
                    Picker(selection: Binding(get: { player.rate }, set: { player.setRate($0) })) {
                        ForEach([Float(0.5), 0.75, 1, 1.25, 1.5, 2.0], id: \.self) {
                            Text(String(format: "%.2g×", $0)).tag($0)
                        }
                    } label: { Label(L10n.t("Velocità"), systemImage: "gauge.with.dots.needle.67percent") }

                    Menu {
                        Button(L10n.t("Spento")) { player.sleep(minutes: 0) }
                        ForEach([15, 30, 45, 60, 90], id: \.self) { m in
                            Button(L10n.tf("%d minuti", m)) { player.sleep(minutes: m) }
                        }
                        Button(L10n.t("Alla fine del brano")) { player.sleep(minutes: nil) }
                    } label: {
                        Label(
                            player.sleepAt.map { L10n.tf("Timer fino alle %@", $0.formatted(date: .omitted, time: .shortened)) }
                                ?? (player.sleepAtEndOfSong ? L10n.t("Timer: fine del brano") : L10n.t("Timer")),
                            systemImage: "moon.zzz"
                        )
                    }
                }
            }
            .navigationDestination(item: $artist) {
                ArtistView(item: $0).navigationDestination(for: Item.self) { ItemDestination(item: $0) }
            }
            .navigationDestination(item: $album) {
                SongListView(item: $0).navigationDestination(for: Item.self) { ItemDestination(item: $0) }
            }
            .sheet(isPresented: $eqOpen) { EqualizerSheet() }
            .fullScreenCover(isPresented: $standbyOpen) { StandByView() }
            .sheet(isPresented: $chatSendOpen) { SendToChatSheet(track: song, playlist: nil) }
            .sheet(isPresented: $infoOpen) { TrackInfoSheet(song: song) }
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L10n.t("Fine")) { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
    }

    private func quickTile(icon: String, label: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 6) {
                Image(systemName: icon)
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(active ? theme.accent : .primary)
                    .lflySymbolReplace()
                    .lflyBounce(active)
                Text(label)
                    .font(.system(size: 11, weight: .medium))
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 10)
            .background(Color.secondary.opacity(0.14), in: .rect(cornerRadius: 12))
        }
        .buttonStyle(PressScale())
        .sensoryFeedback(.impact(weight: .light), trigger: active)
    }

    private func openArtist() async {
        let name = song.artist.split(separator: ",").first.map(String.init) ?? song.artist
        if let r = try? await model.core.search(query: name), let a = r.artists.first { artist = a }
    }

    private func openAlbum() async {
        guard let alb = song.album, !alb.isEmpty else { return }
        if let r = try? await model.core.search(query: "\(alb) \(song.artist)"), let found = r.albums.first {
            album = found
        }
    }
}

private struct TrackInfoSheet: View {
    @Environment(Player.self) private var player
    @Environment(Library.self) private var library
    @Environment(\.dismiss) private var dismiss
    let song: Song

    var body: some View {
        NavigationStack {
            List {
                LabeledContent("Titolo", value: song.title)
                LabeledContent("Artista", value: song.artist)
                if let album = song.album { LabeledContent("Album", value: album) }
                LabeledContent("Durata", value: timeText(Double(song.durationMs) / 1000))
                LabeledContent("ID", value: song.id)
                if let info = player.currentStreamInfo ?? player.provider {
                    LabeledContent("Sorgente", value: info)
                }
                LabeledContent(L10n.t("Qualità audio"), value: player.audioQuality)
                LabeledContent("Offline", value: library.isDownloaded(song) ? "Sì" : "No")
            }
            .navigationTitle(L10n.t("Info brano"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L10n.t("Fine")) { dismiss() } } }
        }
        .presentationDetents([.medium])
    }
}

extension Array {
    subscript(safe i: Int) -> Element? { indices.contains(i) ? self[i] : nil }
}

extension UIColor {
    /// This colour mixed toward [other] by [t] (Compose's lerp).
    func mixed(with other: UIColor, _ t: CGFloat) -> UIColor {
        var (r1, g1, b1, a1): (CGFloat, CGFloat, CGFloat, CGFloat) = (0, 0, 0, 0)
        var (r2, g2, b2, a2): (CGFloat, CGFloat, CGFloat, CGFloat) = (0, 0, 0, 0)
        getRed(&r1, green: &g1, blue: &b1, alpha: &a1)
        other.getRed(&r2, green: &g2, blue: &b2, alpha: &a2)
        return UIColor(red: r1 + (r2 - r1) * t, green: g1 + (g2 - g1) * t, blue: b1 + (b2 - b1) * t, alpha: a1 + (a2 - a1) * t)
    }
}
