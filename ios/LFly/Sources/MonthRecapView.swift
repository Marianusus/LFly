import SwiftUI

private let monthPurple = RGB(0xA6, 0x6B, 0xFF).color
private let monthPink = RGB(0xFF, 0x6B, 0x9A).color
private let monthSoft = Color.white.opacity(0.7)

private func minutesText(_ minutes: Int64) -> String { L10n.count(Int(minutes), one: "%@ minuto", many: "%@ minuti") }

/// "Il tuo mese" in Home: a card like the DJ's, there once the month has something to tell.
struct HomeMonthCard: View {
    @Environment(PhoneTheme.self) private var theme
    let recap: MonthRecap
    @State private var open = false

    var body: some View {
        Button { open = true } label: {
            HStack(spacing: 14) {
                Circle()
                    .fill(LinearGradient(colors: [monthPurple, monthPink], startPoint: .topLeading, endPoint: .bottomTrailing))
                    .frame(width: 48, height: 48)
                    .overlay {
                        Image(systemName: "calendar")
                            .font(.system(size: 20, weight: .semibold))
                            .foregroundStyle(.white)
                    }
                VStack(alignment: .leading, spacing: 2) {
                    Text(L10n.tf("Il tuo %@", recap.month.name(L10n.locale)))
                        .font(.system(size: 22, weight: .bold))
                        .tracking(-0.4)
                        .foregroundStyle(theme.ink)
                        .lineLimit(1)
                    Text(minutesText(recap.minutes) + " · " + (recap.topSongs.first?.track.title ?? ""))
                        .font(.system(size: 14))
                        .foregroundStyle(theme.secondaryInk)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(theme.secondaryInk)
                    .accessibilityHidden(true)
            }
            .padding(14)
            .phoneGlass(radius: 24, interactive: true)
            .padding(.horizontal, Phone.gutter)
            .contentShape(.rect)
        }
        .buttonStyle(PressScale(scale: 0.97))
        .fullScreenCover(isPresented: $open) { MonthRecapView() }
    }
}

/// A month's page: the time listened, the songs and artists at the top, and the days.
struct MonthRecapView: View {
    @Environment(ListeningLog.self) private var log
    @Environment(Player.self) private var player
    @Environment(\.dismiss) private var dismiss

    @State private var months: [YearMonth]?
    @State private var picked: YearMonth?
    @State private var page: (days: [Int: Int64], recap: MonthRecap?)?

    private struct PageKey: Equatable {
        let month: YearMonth?
        let revision: Int
    }

    private var shown: YearMonth? { picked ?? months.flatMap { monthToShow(.now, $0) } }

    var body: some View {
        VStack(spacing: 0) {
            topBar
            if let page, let recap = page.recap {
                ScrollView { content(recap, days: page.days) }
                    .scrollIndicators(.hidden)
                MonthShareRow(recap: recap)
            } else {
                ZStack {
                    // Nothing yet, once the months have been read.
                    if months != nil, shown == nil || page != nil {
                        Text(L10n.t("Ascolta un po' di musica: qui troverai i brani e gli artisti del tuo mese."))
                            .foregroundStyle(monthSoft)
                            .multilineTextAlignment(.center)
                    }
                }
                .padding(40)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .background {
            ZStack {
                RGB(0x0D, 0x0D, 0x0F).color
                LinearGradient(
                    stops: [
                        .init(color: monthPurple.opacity(0.55), location: 0),
                        .init(color: monthPink.opacity(0.22), location: 0.35),
                        .init(color: .clear, location: 0.7),
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
            }
            .ignoresSafeArea()
        }
        .preferredColorScheme(.dark)
        .task { months = await log.store.months() }
        .task(id: PageKey(month: shown, revision: log.revision)) {
            guard let month = shown else { return }
            let read = await log.store.page(month)
            if !Task.isCancelled { page = read }
        }
    }

    private var topBar: some View {
        HStack(spacing: 4) {
            Button { dismiss() } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(width: 48, height: 48)
                    .contentShape(.rect)
            }
            .buttonStyle(PressScale(scale: Motion.glyphPressScale))
            .accessibilityLabel(L10n.t("Chiudi"))
            ScrollView(.horizontal) {
                HStack(spacing: 8) {
                    if let months, months.count > 1 {
                        ForEach(months, id: \.self) { month in
                            let on = month == shown
                            Button { picked = month } label: {
                                Text(month.name(L10n.locale))
                                    .font(.system(size: 14, weight: .semibold))
                                    .foregroundStyle(on ? .black : .white)
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 9)
                                    .background(on ? Color.white : Color.white.opacity(0.14), in: .capsule)
                            }
                            .buttonStyle(PressScale())
                            .accessibilityAddTraits(on ? .isSelected : [])
                        }
                    }
                }
            }
            .scrollIndicators(.hidden)
        }
        .padding(4)
        .frame(height: 56)
    }

    private func content(_ recap: MonthRecap, days: [Int: Int64]) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("\(recap.month.name(L10n.locale)) \(String(recap.month.year))")
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(monthSoft)
                .padding(.top, 12)
            Text(recap.minutes.formatted(.number.locale(L10n.locale)))
                .font(.system(size: 68, weight: .bold))
                .tracking(-2)
                .lineLimit(1)
                .minimumScaleFactor(0.5)
            Text(L10n.t("minuti di musica"))
                .font(.system(size: 17))
            if let day = recap.countedFromDay {
                Text(L10n.tf("Contati dal %@", recap.month.dayName(day, L10n.locale)))
                    .font(.system(size: 13))
                    .foregroundStyle(monthSoft)
                    .padding(.top, 4)
            }
            HStack(spacing: 10) {
                figure(String(recap.songCount), L10n.t("brani"))
                figure(String(recap.artistCount), L10n.t("artisti"))
                figure(recap.busiestDay.map { String($0) } ?? "–", L10n.t("giorno con più musica"))
            }
            .fixedSize(horizontal: false, vertical: true)
            .padding(.top, 20)

            heading(L10n.t("I tuoi brani"))
            ForEach(Array(recap.topSongs.enumerated()), id: \.offset) { i, song in
                songRow(song, place: i, in: recap)
            }

            heading(L10n.t("I tuoi artisti"))
            ScrollView(.horizontal) {
                HStack(alignment: .top, spacing: 16) {
                    ForEach(recap.topArtists, id: \.name) { artist in
                        VStack(spacing: 0) {
                            MonthArtistPicture(name: artist.name).padding(.bottom, 8)
                            Text(artist.name)
                                .font(.system(size: 13, weight: .semibold))
                                .lineLimit(1)
                            Text(minutesText(artist.listenedMs / 60_000))
                                .font(.system(size: 12))
                                .foregroundStyle(monthSoft)
                        }
                        .frame(width: 88)
                    }
                }
            }
            .scrollIndicators(.hidden)

            heading(L10n.t("Giorno per giorno"))
            MonthDayBars(month: recap.month, days: days)
        }
        .foregroundStyle(.white)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 20)
        .padding(.bottom, 24)
    }

    private func heading(_ text: String) -> some View {
        Text(text)
            .font(.system(size: 22, weight: .bold))
            .tracking(-0.3)
            .padding(.top, 28)
            .padding(.bottom, 10)
            .accessibilityAddTraits(.isHeader)
    }

    private func figure(_ value: String, _ label: String) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(value).font(.system(size: 24, weight: .bold))
            Text(label).font(.system(size: 12)).foregroundStyle(monthSoft).lineLimit(2)
        }
        .padding(12)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(Color.white.opacity(0.1), in: .rect(cornerRadius: 16))
        .accessibilityElement(children: .combine)
    }

    private func songRow(_ song: MonthSong, place: Int, in recap: MonthRecap) -> some View {
        Button { player.play(recap.topSongs.map { $0.track }, from: place) } label: {
            HStack(spacing: 0) {
                Text("\(place + 1)")
                    .font(.system(size: 18, weight: .bold))
                    .frame(width: 28)
                    .padding(.trailing, 8)
                Artwork(url: song.track.coverUrl, radius: 8)
                    .frame(width: 52, height: 52)
                    .padding(.trailing, 12)
                VStack(alignment: .leading, spacing: 0) {
                    Text(song.track.title).font(.system(size: 16, weight: .semibold)).lineLimit(1)
                    Text(song.track.artist).font(.system(size: 13)).foregroundStyle(monthSoft).lineLimit(1)
                }
                Spacer(minLength: 8)
                Text(L10n.count(song.plays, one: "%@ ascolto", many: "%@ ascolti"))
                    .font(.system(size: 13))
                    .foregroundStyle(monthSoft)
                    .layoutPriority(1)
            }
            .padding(.vertical, 6)
            .contentShape(.rect)
        }
        .buttonStyle(PressScale(scale: Motion.rowPressScale, highlight: Color.white.opacity(0.08)))
    }
}

/// A bar for each day of the month, as tall as the time listened on it.
private struct MonthDayBars: View {
    let month: YearMonth
    let days: [Int: Int64]

    var body: some View {
        if let most = days.max(by: { ($0.value, $1.key) < ($1.value, $0.key) }) {
            let best = month.dayName(most.key, L10n.locale) + ", " + minutesText(most.value / 60_000)
            VStack(alignment: .leading, spacing: 8) {
                HStack(alignment: .bottom, spacing: 3) {
                    ForEach(1...month.length, id: \.self) { day in
                        let share = Double(days[day] ?? 0) / Double(max(most.value, 1))
                        RoundedRectangle(cornerRadius: 3)
                            .fill(day == most.key ? monthPink : Color.white.opacity(share > 0 ? 0.55 : 0.16))
                            .frame(maxWidth: .infinity)
                            .frame(height: 90 * min(max(share, 0.03), 1))
                    }
                }
                .frame(height: 90, alignment: .bottom)
                Text(best).font(.system(size: 13)).foregroundStyle(monthSoft)
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(L10n.t("giorno con più musica") + ": " + best)
        }
    }
}

/// An artist's round picture, looked up on YouTube Music by name; their initial shows meanwhile,
/// and if nothing is found.
private struct MonthArtistPicture: View {
    @Environment(AppModel.self) private var model
    let name: String
    @State private var url: String?

    /// Pictures found by name, kept while the app runs.
    @MainActor private static var found: [String: String] = [:]

    var body: some View {
        ZStack {
            Circle().fill(Self.color(name))
            Text(String(name.prefix(1)).uppercased())
                .font(.system(size: 35, weight: .bold))
                .foregroundStyle(.white)
            if let url { Artwork(url: url, radius: 44) }
        }
        .frame(width: 88, height: 88)
        .clipShape(.circle)
        .accessibilityHidden(true)
        .task(id: name) { url = await find() }
    }

    private func find() async -> String? {
        let key = name.lowercased()
        if let known = Self.found[key] { return known }
        guard let artists = (try? await model.core.search(query: name))?.artists else { return nil }
        let match = artists.first { $0.title.caseInsensitiveCompare(name) == .orderedSame } ?? artists.first
        guard let cover = match?.coverUrl, cover.hasPrefix("http") else { return nil }
        // A size that stays sharp in a big circle.
        let sharp = cover.replacingOccurrences(of: "=w\\d+-h\\d+", with: "=w400-h400", options: .regularExpression)
        Self.found[key] = sharp
        return sharp
    }

    /// The phone's colour for a name: its Java hash as the hue, at 45% saturation and 42% lightness.
    private static func color(_ name: String) -> Color {
        let hash = name.utf16.reduce(Int32(0)) { $0 &* 31 &+ Int32($1) }
        return Color(hue: Double((hash & 0x7FFF_FFFF) % 360) / 360, saturation: 0.62, brightness: 0.61)
    }
}

/// Share the month as a picture: to any app, or on the profile for friends (signed in).
private struct MonthShareRow: View {
    @Environment(ChatStore.self) private var chat
    @Environment(\.dismiss) private var dismiss
    let recap: MonthRecap

    private struct Shared: Identifiable {
        let id = UUID()
        let url: URL
    }

    @State private var busy = false
    @State private var failed = false
    @State private var shared: Shared?

    private var hasMoments: Bool { chat.isSignedIn || chat.isDemoMode }

    var body: some View {
        VStack(spacing: 8) {
            if failed {
                Text(L10n.t("Non riuscito. Riprova.")).font(.system(size: 13)).foregroundStyle(monthSoft)
            }
            HStack(spacing: 10) {
                pill(L10n.t("Condividi"), strong: !hasMoments) { await share() }
                if hasMoments { pill(L10n.t("Metti nei Momenti"), strong: true) { await post() } }
            }
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 12)
        .sheet(item: $shared) { ShareSheet(url: $0.url) }
    }

    private func pill(_ text: String, strong: Bool, action: @escaping () async -> Bool) -> some View {
        Button {
            busy = true
            failed = false
            Task {
                failed = !(await action())
                busy = false
            }
        } label: {
            ZStack {
                if busy && strong {
                    ProgressView().tint(.black)
                } else {
                    Text(text)
                        .font(.system(size: 16, weight: .bold))
                        .foregroundStyle(strong ? .black : .white)
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                }
            }
            .padding(.horizontal, 14)
            .frame(maxWidth: .infinity)
            .frame(height: 48)
            .background(strong ? Color.white : Color.white.opacity(0.16), in: .capsule)
        }
        .buttonStyle(PressScale())
        .disabled(busy)
    }

    private func share() async -> Bool {
        let image = await MonthPicture.draw(recap)
        let file = FileManager.default.temporaryDirectory.appending(path: "month.jpg")
        guard let data = image.jpegData(compressionQuality: 0.92),
              (try? data.write(to: file, options: .atomic)) != nil else { return false }
        shared = Shared(url: file)
        return true
    }

    private func post() async -> Bool {
        let image = await MonthPicture.draw(recap)
        let caption = L10n.tf("Il tuo %@", recap.month.name(L10n.locale))
        guard let jpeg = MonthPicture.momentJpeg(image),
              await chat.publishMoment(jpeg: jpeg, caption: caption, track: recap.topSongs.first?.track) else { return false }
        ToastCenter.shared.show(L10n.t("Aggiunto ai tuoi Momenti"), icon: "checkmark.circle")
        dismiss()
        return true
    }
}
