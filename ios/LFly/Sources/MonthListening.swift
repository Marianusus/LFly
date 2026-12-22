import Foundation

/// A month of the calendar, written as in the files' names: "2026-12".
struct YearMonth: Hashable {
    let year: Int
    let month: Int

    init(year: Int, month: Int) {
        self.year = year
        self.month = month
    }

    init?(_ text: String) {
        let parts = text.split(separator: "-", omittingEmptySubsequences: false)
        guard text.allSatisfy({ $0 == "-" || ("0"..."9").contains($0) }),
              parts.count == 2, parts[0].count == 4, parts[1].count == 2,
              let year = Int(parts[0]), let month = Int(parts[1]), (1...12).contains(month) else { return nil }
        self.init(year: year, month: month)
    }

    init(_ date: Date, zone: TimeZone = .current) {
        let parts = Self.calendar(zone).dateComponents([.year, .month], from: date)
        self.init(year: parts.year ?? 1970, month: parts.month ?? 1)
    }

    var text: String { String(format: "%04d-%02d", year, month) }
    var previous: YearMonth { month == 1 ? YearMonth(year: year - 1, month: 12) : YearMonth(year: year, month: month - 1) }

    var length: Int {
        switch month {
        case 2: (year % 4 == 0 && year % 100 != 0) || year % 400 == 0 ? 29 : 28
        case 4, 6, 9, 11: 30
        default: 31
        }
    }

    /// "Dicembre", as a title.
    func name(_ locale: Locale) -> String {
        let f = Self.formatter(locale)
        f.dateFormat = "LLLL"
        let name = f.string(from: date(1))
        return name.prefix(1).uppercased(with: locale) + name.dropFirst()
    }

    /// "22 dicembre", in the language's own order.
    func dayName(_ day: Int, _ locale: Locale) -> String {
        let f = Self.formatter(locale)
        f.setLocalizedDateFormatFromTemplate("dMMMM")
        return f.string(from: date(min(max(day, 1), length)))
    }

    /// The day of the month [date] falls on, where the listener is.
    static func day(of date: Date, zone: TimeZone) -> Int { calendar(zone).component(.day, from: date) }

    private func date(_ day: Int) -> Date {
        Self.calendar(.gmt).date(from: DateComponents(year: year, month: month, day: day)) ?? .distantPast
    }

    private static func calendar(_ zone: TimeZone) -> Calendar {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = zone
        return c
    }

    private static func formatter(_ locale: Locale) -> DateFormatter {
        let f = DateFormatter()
        f.locale = locale
        f.calendar = calendar(.gmt)
        f.timeZone = .gmt
        return f
    }
}

/// One song in a month: how long it was really listened, and how many times.
struct MonthSong {
    var track: Song
    var listenedMs: Int64 = 0
    var plays: Int = 0
}

/// What was listened in one month. [since] is when its first listening was recorded; [days] holds
/// the time listened on each day of the month. Its JSON is the phone's.
struct MonthListening {
    let month: String
    let since: Int64
    var songs: [MonthSong] = []
    var days: [Int: Int64] = [:]

    var listenedMs: Int64 { days.values.reduce(0, +) }

    init(month: String, since: Int64) {
        self.month = month
        self.since = since
    }

    /// Nil when anything the phone needs is missing: such a file counts as unreadable.
    init?(data: Data, expecting month: String) {
        guard let o = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              o["month"] as? String == month,
              let since = (o["since"] as? NSNumber)?.int64Value,
              let songs = o["songs"] as? [[String: Any]],
              let days = o["days"] as? [String: NSNumber] else { return nil }
        self.init(month: month, since: since)
        for song in songs {
            guard let json = song["track"] as? [String: Any], json["artist"] is String, json["provider"] is String,
                  let track = Library.song(json) else { return nil }
            self.songs.append(MonthSong(
                track: track,
                listenedMs: (song["listenedMs"] as? NSNumber)?.int64Value ?? 0,
                plays: (song["plays"] as? NSNumber)?.intValue ?? 0
            ))
        }
        for (day, ms) in days {
            guard let day = Int(day) else { return nil }
            self.days[day] = ms.int64Value
        }
    }

    func json() throws -> Data {
        let songs: [[String: Any]] = self.songs.map {
            ["track": Library.json($0.track), "listenedMs": $0.listenedMs, "plays": $0.plays]
        }
        var days: [String: Any] = [:]
        for (day, ms) in self.days { days[String(day)] = ms }
        let whole: [String: Any] = ["month": month, "since": since, "songs": songs, "days": days]
        return try JSONSerialization.data(withJSONObject: whole)
    }
}

/// An artist in a month's recap.
struct MonthArtist {
    let name: String
    var listenedMs: Int64
}

/// A month's figures, as its page and its picture show them.
struct MonthRecap {
    let month: YearMonth
    let minutes: Int64
    let songCount: Int
    let artistCount: Int
    let topSongs: [MonthSong]
    let topArtists: [MonthArtist]
    let busiestDay: Int?
    /// The day the count began, when LFly started counting with the month already under way.
    let countedFromDay: Int?
}

/// How many plays [listenedMs] of a song are: the first after 30 seconds (or half of a shorter
/// song), then one more for every further whole length, as when a song is on repeat.
func playsFor(_ listenedMs: Int64, durationMs: Int64) -> Int {
    let threshold: Int64 = durationMs > 0 ? min(30_000, durationMs / 2) : 30_000
    if listenedMs <= 0 || listenedMs < threshold { return 0 }
    return durationMs <= 0 ? 1 : 1 + Int((listenedMs - threshold) / durationMs)
}

extension MonthListening {
    /// The recap of this month; nil when too little was listened to say anything.
    func recap(top: Int = 5, zone: TimeZone = .current) -> MonthRecap? {
        guard let yearMonth = YearMonth(month) else { return nil }
        // The same song from two sources counts once.
        var merged: [(song: MonthSong, best: Int64)] = []
        var place: [String: Int] = [:]
        for song in songs {
            let key = SongIdentity.of(song.track)
            guard let i = place[key] else {
                place[key] = merged.count
                merged.append((song, song.listenedMs))
                continue
            }
            if song.listenedMs > merged[i].best {
                merged[i].song.track = song.track
                merged[i].best = song.listenedMs
            }
            merged[i].song.listenedMs += song.listenedMs
            merged[i].song.plays += song.plays
        }
        let ranked = merged.map { $0.song }.filter { $0.plays > 0 }
            .sorted { ($0.plays, $0.listenedMs) > ($1.plays, $1.listenedMs) }
        guard !ranked.isEmpty else { return nil }

        var artists: [MonthArtist] = []
        var artistPlace: [String: Int] = [:]
        for song in ranked {
            var credited = Set<String>()
            for name in SongIdentity.artistNames(song.track) {
                let key = SongIdentity.artist(name)
                guard !key.isEmpty, credited.insert(key).inserted else { continue }
                if let i = artistPlace[key] {
                    artists[i].listenedMs += song.listenedMs
                } else {
                    artistPlace[key] = artists.count
                    artists.append(MonthArtist(name: name, listenedMs: song.listenedMs))
                }
            }
        }
        let start = Date(timeIntervalSince1970: Double(since) / 1000)
        let firstDay = YearMonth.day(of: start, zone: zone)
        return MonthRecap(
            month: yearMonth,
            minutes: listenedMs / 60_000,
            songCount: ranked.count,
            artistCount: artists.count,
            topSongs: Array(ranked.prefix(top)),
            topArtists: Array(artists.sorted { $0.listenedMs > $1.listenedMs }.prefix(top)),
            busiestDay: days.filter { $0.value > 0 }.max { ($0.value, $1.key) < ($1.value, $0.key) }?.key,
            countedFromDay: YearMonth(start, zone: zone) == yearMonth && firstDay > 1 ? firstDay : nil
        )
    }
}

/// In the first days of a month the one just ended is still the one to look at.
private let lastMonthUntilDay = 7

/// Fewer songs than this do not make a month worth showing in Home.
private let homeMinSongs = 5

/// The month to open on: the one just ended in the first days of the next, else the one under way.
/// [months] are newest first.
func monthToShow(_ today: Date, _ months: [YearMonth], zone: TimeZone = .current) -> YearMonth? {
    let current = YearMonth(today, zone: zone)
    if YearMonth.day(of: today, zone: zone) <= lastMonthUntilDay, months.contains(current.previous) { return current.previous }
    return months.contains(current) ? current : months.first
}

/// The song being heard and for how long. Time counts only between a start and a stop, so a
/// skipped song weighs only what was heard of it.
struct ListeningSession {
    /// A long song is written down this often, so little is lost if iOS ends the app.
    static let flushEveryMs: Int64 = 60_000

    /// The part of a session on [song] between [fromMs] and [toMs] of listening.
    struct Heard {
        let song: Song
        let fromMs: Int64
        let toMs: Int64
    }

    private var playing: Song?
    private var sessionId: String?
    private var sessionMs: Int64 = 0
    private var mark: Int64 = 0

    /// [song] is what plays from [ticks] on, nil when nothing does; returns what was heard before.
    mutating func update(_ song: Song?, at ticks: Int64) -> Heard? {
        guard song?.id != playing?.id else { return nil }
        let heard = flush(at: ticks)
        playing = song
        mark = ticks
        // Back from a pause it is still the same listening.
        if let song, song.id != sessionId {
            sessionId = song.id
            sessionMs = 0
        }
        return heard
    }

    /// What was heard since the last time; nil when nothing.
    mutating func flush(at ticks: Int64) -> Heard? {
        guard let playing else { return nil }
        // Had the app been suspended with the song still the same, no more than all of it was heard.
        let ms = min(ticks - mark, max(playing.durationMs, 2 * Self.flushEveryMs))
        mark = ticks
        guard ms > 0 else { return nil }
        let heard = Heard(song: playing, fromMs: sessionMs, toMs: sessionMs + ms)
        sessionMs += ms
        return heard
    }
}

/// The listening of each month, one small file per month (`listening_2026-12.json`) next to the
/// library. An actor: one read or write at a time, off the main thread.
actor ListeningStore {
    private let dir: URL
    private let fixedZone: TimeZone?
    private var current: MonthListening?

    private var zone: TimeZone { fixedZone ?? .current }

    /// [zone] only for tests: by default the one the listener is in.
    init(dir: URL, zone: TimeZone? = nil) {
        self.dir = dir
        fixedZone = zone
    }

    /// The months with something in them, newest first.
    func months() -> [YearMonth] {
        let names = (try? FileManager.default.contentsOfDirectory(atPath: dir.path)) ?? []
        return names.compactMap { name in
            guard name.hasPrefix("listening_"), name.hasSuffix(".json") else { return nil }
            return YearMonth(String(name.dropFirst("listening_".count).dropLast(".json".count)))
        }
        .sorted { ($0.year, $0.month) > ($1.year, $1.month) }
    }

    func load(_ month: YearMonth) -> MonthListening? {
        if let current, current.month == month.text { return current }
        guard let data = try? Data(contentsOf: file(month)) else { return nil }
        return MonthListening(data: data, expecting: month.text)
    }

    /// A month's page: its days and, when there is enough to tell, its figures.
    func page(_ month: YearMonth) -> (days: [Int: Int64], recap: MonthRecap?) {
        let listening = load(month)
        return (listening?.days ?? [:], listening?.recap(zone: zone))
    }

    /// The recap Home's card stands for; nil while there is too little to tell.
    func homeRecap(today: Date = .now) -> MonthRecap? {
        guard let month = monthToShow(today, months(), zone: zone),
              let recap = load(month)?.recap(zone: zone), recap.songCount >= homeMinSongs else { return nil }
        return recap
    }

    /// Every song played so far, the most listened first, and the hours of all of them.
    func mostPlayed() -> (songs: [Song], hours: Int) {
        var heard: [String: MonthSong] = [:]
        var total: Int64 = 0
        for month in months().compactMap({ load($0) }) {
            total += month.listenedMs
            for s in month.songs {
                heard[s.track.id, default: MonthSong(track: s.track, listenedMs: 0, plays: 0)].listenedMs += s.listenedMs
                heard[s.track.id]?.plays += s.plays
            }
        }
        let songs = heard.values.filter { $0.plays > 0 }.sorted { ($0.listenedMs, $1.track.id) > ($1.listenedMs, $0.track.id) }
        return (songs.map(\.track), Int(total / 3_600_000))
    }

    /// Adds the part of a session on [song] between [fromMs] and [toMs] of listening.
    func record(_ song: Song, fromMs: Int64, toMs: Int64, at date: Date = .now) {
        let month = YearMonth(date, zone: zone)
        let plays = playsFor(toMs, durationMs: song.durationMs) - playsFor(fromMs, durationMs: song.durationMs)
        var after: MonthListening
        if let before = load(month) {
            after = before
        } else {
            setAsideUnreadable(month)
            after = MonthListening(month: month.text, since: Int64(date.timeIntervalSince1970 * 1000))
        }
        let kept = Self.kept(song)
        if let i = after.songs.firstIndex(where: { $0.track.id == song.id }) {
            after.songs[i].track = kept
            after.songs[i].listenedMs += toMs - fromMs
            after.songs[i].plays += plays
        } else {
            after.songs.append(MonthSong(track: kept, listenedMs: toMs - fromMs, plays: plays))
        }
        after.days[YearMonth.day(of: date, zone: zone), default: 0] += toMs - fromMs
        current = after
        try? after.json().write(to: file(month), options: .atomic)
    }

    /// The song with every field the phone needs to read it back, and without its stream address:
    /// a catalog one expires, a local song's is where its file is.
    private static func kept(_ song: Song) -> Song {
        var o = Library.json(song)
        o["id"] = song.id
        o["title"] = song.title
        o["artist"] = song.artist
        o["durationMs"] = song.durationMs
        if let album = song.album { o["album"] = album }
        if let cover = song.coverUrl { o["coverUrl"] = cover }
        let provider = o["provider"] as? String ?? "YouTube"
        o["provider"] = provider
        if provider.caseInsensitiveCompare("Local") != .orderedSame { o["streamUrl"] = nil }
        return Library.song(o) ?? song
    }

    /// A damaged month starts again; what was there stays beside it.
    private func setAsideUnreadable(_ month: YearMonth) {
        let from = file(month), to = dir.appending(path: "\(from.lastPathComponent).corrupt")
        guard FileManager.default.fileExists(atPath: from.path) else { return }
        try? FileManager.default.removeItem(at: to)
        try? FileManager.default.moveItem(at: from, to: to)
    }

    private func file(_ month: YearMonth) -> URL { dir.appending(path: "listening_\(month.text).json") }
}
