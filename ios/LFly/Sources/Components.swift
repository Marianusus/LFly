import SwiftUI

/// A cover from the network, backed by ArtworkCache so covers are fetched once and displayed instantly from cache.
struct Artwork: View {
    @Environment(PhoneTheme.self) private var theme
    let url: String?
    var radius: CGFloat = 8
    @State private var loaded: UIImage?

    var body: some View {
        let cached = loaded ?? ArtworkCache.shared.cachedImage(url)
        Rectangle()
            .fill(theme.glassTint)
            .overlay {
                if let cached {
                    Image(uiImage: cached)
                        .resizable()
                        .scaledToFill()
                } else {
                    Image(systemName: "music.note")
                        .foregroundStyle(theme.tertiaryInk)
                }
            }
            .clipShape(.rect(cornerRadius: radius))
            .accessibilityHidden(true)
            .task(id: url) {
                guard let url, let u = URL(string: url) else {
                    loaded = nil
                    return
                }
                if let c = ArtworkCache.shared.cachedImage(url) {
                    loaded = c
                } else {
                    loaded = await ArtworkCache.shared.image(url, u)
                }
            }
    }
}

/// A song in a list: cover, title, artist; the playing one is marked.
struct SongRow: View {
    @Environment(Player.self) private var player
    @Environment(Library.self) private var library
    @Environment(PhoneTheme.self) private var theme
    let song: Song

    var body: some View {
        let isCurrent = player.current?.id == song.id
        HStack(spacing: 12) {
            Artwork(url: song.coverUrl, radius: 6).frame(width: 48, height: 48)
            VStack(alignment: .leading, spacing: 2) {
                Text(song.title)
                    .font(.system(size: 15, weight: .semibold))
                    .lineLimit(1)
                    .foregroundStyle(isCurrent ? theme.accent : theme.ink)
                Text(song.artist)
                    .font(.system(size: 13))
                    .foregroundStyle(theme.secondaryInk)
                    .lineLimit(1)
            }
            Spacer(minLength: 0)
            if let p = library.downloading[song.id] {
                ProgressView(value: p).progressViewStyle(.circular).controlSize(.small).tint(theme.accent)
            } else if library.isDownloaded(song) {
                Image(systemName: "arrow.down.circle.fill")
                    .foregroundStyle(theme.secondaryInk)
                    .accessibilityLabel(L10n.t("Scaricato"))
            }
            if song.isVideo {
                Image(systemName: "play.rectangle")
                    .foregroundStyle(theme.secondaryInk)
                    .accessibilityLabel("Video")
            }
        }
        .contentShape(.rect)
        .songMenu(song)
    }
}

/// A card on a rail (the phone's 160 pt rail card): cover, title, subtitle.
struct ItemCard: View {
    @Environment(PhoneTheme.self) private var theme
    let item: Item

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Artwork(url: item.coverUrl, radius: item.kind == .artist ? 80 : Phone.cardRadius)
                .frame(width: 160, height: 160)
            Text(item.title).font(.system(size: 14, weight: .semibold)).foregroundStyle(theme.ink).lineLimit(1)
            if let sub = item.subtitle {
                Text(sub).font(.system(size: 12)).foregroundStyle(theme.secondaryInk).lineLimit(1)
            }
        }
        .frame(width: 160, alignment: .leading)
        .multilineTextAlignment(.leading)
    }
}

func timeText(_ seconds: Double) -> String {
    guard seconds.isFinite, seconds >= 0 else { return "0:00" }
    let s = Int(seconds)
    return String(format: "%d:%02d", s / 60, s % 60)
}

extension Item: Identifiable {}

/// The phone's Play (accent, filled) and Shuffle (Liquid Glass) pair.
struct PlayShuffleButtons: View {
    @Environment(PhoneTheme.self) private var theme
    let play: () -> Void
    let shuffle: () -> Void

    var body: some View {
        GlassEffectContainer(spacing: 12) {
            HStack(spacing: 12) {
                Button(action: play) {
                    Label(L10n.t("Riproduci"), systemImage: "play.fill")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundStyle(theme.onAccent)
                        .frame(maxWidth: .infinity)
                        .frame(height: 50)
                        .background(theme.accent, in: .capsule)
                }
                Button(action: shuffle) {
                    Label(L10n.t("Casuale"), systemImage: "shuffle")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(theme.ink)
                        .frame(maxWidth: .infinity)
                        .frame(height: 50)
                        .phoneGlassCapsule(interactive: true)
                }
            }
        }
        .buttonStyle(PressScale(scale: 0.96))
    }
}

/// Top-right header actions: Connect devices pill + Settings circular avatar button.
struct TopHeaderActions: View {
    @Environment(Account.self) private var account
    @Environment(ConnectModel.self) private var connect
    @Environment(PhoneTheme.self) private var theme
    let onDevices: () -> Void
    let onSettings: () -> Void

    var body: some View {
        GlassEffectContainer(spacing: 8) {
            HStack(spacing: 8) {
                Button(action: onDevices) {
                    Image(systemName: connect.following != nil ? "hifispeaker.fill" : "hifispeaker")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(connect.following != nil ? theme.accent : theme.ink)
                        .frame(width: 38, height: 38)
                        .phoneGlassCircle(interactive: true)
                }
                .accessibilityLabel(L10n.t("Dispositivi"))

                Button(action: onSettings) {
                    ZStack {
                        if let avatar = account.profile?.avatarUrl {
                            Artwork(url: avatar, radius: 19)
                        } else {
                            Image(systemName: "person.fill")
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundStyle(theme.ink)
                        }
                    }
                    .frame(width: 38, height: 38)
                    .clipShape(.circle)
                    .phoneGlassCircle(interactive: true)
                }
                .accessibilityLabel(L10n.t("Impostazioni"))
            }
        }
        .buttonStyle(.plain)
    }
}

/// Animated playing indicator bars (3 bars bouncing gently, frozen under Reduce Motion).
struct AnimatedPlayingBars: View {
    @Environment(PhoneTheme.self) private var theme
    var color: Color? = nil
    var isPlaying: Bool = true

    var body: some View {
        let barColor = color ?? theme.accent
        TimelineView(.animation(minimumInterval: 1.0 / 20.0, paused: !isPlaying || theme.reduceMotion)) { tl in
            let t = (!isPlaying || theme.reduceMotion) ? 0.5 : tl.date.timeIntervalSinceReferenceDate * 4.5
            HStack(alignment: .bottom, spacing: 2.5) {
                ForEach(0..<3, id: \.self) { i in
                    let h = (!isPlaying || theme.reduceMotion)
                        ? [0.55, 0.85, 0.45][i]
                        : 0.28 + 0.72 * abs(sin(t + Double(i) * 1.15))
                    Capsule()
                        .fill(barColor)
                        .frame(width: 3, height: max(4, 14 * h))
                }
            }
            .frame(width: 16, height: 14, alignment: .bottom)
        }
    }
}
