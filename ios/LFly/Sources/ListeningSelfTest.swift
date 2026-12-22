import Foundation

/// The phone's ListeningLogTest, MonthToShowTest and FriendMixTest, and what friends share in the
/// chat, run with `-testMonth` as the project has no test target. Works in a temporary folder, never
/// on the listener's own months.
enum ListeningSelfTest {
    /// What went wrong; empty when all is well.
    static func run() async -> [String] {
        var failures: [String] = []
        func check(_ ok: Bool, _ what: String) { if !ok { failures.append(what) } }

        // A skipped song is not a play.
        let cases: [(ms: Int64, duration: Int64, plays: Int)] = [
            (29_000, 200_000, 0), (30_000, 200_000, 1), (200_000, 200_000, 1), (230_000, 200_000, 2),
            (10_000, 20_000, 1), (9_000_000, 0, 1), (0, 0, 0), (0, 1, 0),
        ]
        for c in cases { check(playsFor(c.ms, durationMs: c.duration) == c.plays, "plays for \(c.ms)/\(c.duration)") }

        // Counts only while playing; back from a pause it is still the same listening.
        var session = ListeningSession()
        check(session.update(song("a"), at: 0) == nil, "nothing heard at the start")
        let first = session.update(nil, at: 20_000)
        check(first?.fromMs == 0 && first?.toMs == 20_000, "the first 20 seconds")
        check(session.update(song("a"), at: 500_000) == nil, "a pause does not count")
        let second = session.update(song("b"), at: 515_000)
        check(second?.fromMs == 20_000 && second?.toMs == 35_000 && second?.song.id == "yt_a", "the same listening goes on")
        // Eight hours in which LFly did not run, the song still the same.
        let night = session.update(nil, at: 515_000 + 8 * 3_600_000)
        check(night?.fromMs == 0 && night?.toMs == 200_000, "a suspended phone does not count the night")

        await months(check)
        recaps(check)
        toShow(check)
        artistNames(check)
        friendMix(check)
        await friendMixes(check)
        chatShared(check)
        return failures
    }

    private typealias Check = (Bool, String) -> Void

    private static func song(_ id: String, title: String? = nil, artist: String? = nil, raw: String = "{}") -> Song {
        Song(
            id: "yt_\(id)", title: title ?? "Song \(id)", artist: artist ?? "Artist \(id)", album: nil,
            durationMs: 200_000, coverUrl: "http://c/\(id)", isVideo: false, raw: raw
        )
    }

    private static func date(_ year: Int, _ month: Int, _ day: Int) -> Date {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = .gmt
        return c.date(from: DateComponents(year: year, month: month, day: day, hour: 12)) ?? .distantPast
    }

    private static func months(_ check: Check) async {
        let dir = FileManager.default.temporaryDirectory.appending(path: "listening-test-\(UUID().uuidString)")
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let december = YearMonth(year: 2026, month: 12), january = YearMonth(year: 2027, month: 1)

        // Each month has its file and is read back.
        let store = ListeningStore(dir: dir, zone: .gmt)
        let withStream = song("a", raw: #"{"id":"yt_a","title":"Song a","artist":"Artist a","provider":"YouTube","streamUrl":"http://expires","bpm":120}"#)
        await store.record(withStream, fromMs: 0, toMs: 60_000, at: date(2026, 12, 22))
        await store.record(song("b"), fromMs: 0, toMs: 90_000, at: date(2027, 1, 3))
        // The clock moved back: added to the month already there.
        await store.record(song("c"), fromMs: 0, toMs: 60_000, at: date(2026, 12, 30))
        let again = ListeningStore(dir: dir, zone: .gmt)
        check(await again.months() == [january, december], "months, newest first")
        let read = await again.load(december)
        check(read?.days == [22: 60_000, 30: 60_000], "the days of December")
        check(read?.songs.map { $0.track.title } == ["Song a", "Song c"], "the songs of December")
        // Heard twice in two months: first. Skipped: not there.
        await store.record(song("c"), fromMs: 0, toMs: 60_000, at: date(2027, 1, 4))
        await store.record(song("skipped"), fromMs: 0, toMs: 5_000, at: date(2027, 1, 4))
        let played = await ListeningStore(dir: dir, zone: .gmt).mostPlayed()
        check(played.songs.map(\.id) == ["yt_c", "yt_b", "yt_a"] && played.hours == 0, "the most played of all months")

        // The phone's own field names.
        let text = (try? Data(contentsOf: dir.appending(path: "listening_2026-12.json"))) ?? Data()
        let json = (try? JSONSerialization.jsonObject(with: text)) as? [String: Any]
        let kept = json?["songs"] as? [[String: Any]]
        let track = kept?.first?["track"] as? [String: Any]
        check(json?["month"] as? String == "2026-12" && json?["since"] is NSNumber, "month and since")
        check((json?["days"] as? [String: NSNumber])?["22"]?.int64Value == 60_000, "days as text")
        check(kept?.first?["listenedMs"] as? Int == 60_000 && kept?.first?["plays"] as? Int == 1, "listenedMs and plays")
        check(track?["streamUrl"] == nil && track?["bpm"] as? Int == 120, "no stream address, unknown fields kept")
        let bare = kept?.last?["track"] as? [String: Any]
        check(bare?["provider"] as? String == "YouTube" && bare?["artist"] as? String == "Artist c", "what the phone needs is there")

        // A damaged month starts again instead of crashing.
        for bad in ["{", "{}", "null", #"{"month":"2026-12","since":1,"songs":[{"plays":1}],"days":{}}"#] {
            try? Data(bad.utf8).write(to: dir.appending(path: "listening_2026-12.json"))
            let damaged = ListeningStore(dir: dir, zone: .gmt)
            check(await damaged.load(december) == nil, "unreadable: \(bad)")
            await damaged.record(song("a"), fromMs: 0, toMs: 40_000, at: date(2026, 12, 22))
            check(await ListeningStore(dir: dir, zone: .gmt).load(december)?.songs.count == 1, "starts again after \(bad)")
        }
    }

    private static func recaps(_ check: Check) {
        var month = MonthListening(month: "2026-12", since: Int64(date(2026, 12, 22).timeIntervalSince1970 * 1000))
        month.days = [22: 365_000]
        month.songs = [
            MonthSong(track: song("a", artist: "Uno"), listenedMs: 120_000, plays: 3),
            // The same song from another source.
            MonthSong(track: song("a2", title: "Song a", artist: "Uno"), listenedMs: 40_000, plays: 1),
            MonthSong(track: song("b", artist: "Due"), listenedMs: 200_000, plays: 1),
            MonthSong(track: song("c", artist: "Tre"), listenedMs: 5_000, plays: 0),
        ]
        let recap = month.recap(zone: .gmt)
        check(recap?.topSongs.map { $0.track.title } == ["Song a", "Song b"], "top songs")
        check(recap?.topSongs.first?.plays == 4, "plays of the two sources together")
        check(recap?.topArtists.map { $0.name } == ["Due", "Uno"], "top artists")
        check(recap?.songCount == 2 && recap?.minutes == 6, "song count and minutes")
        check(recap?.busiestDay == 22 && recap?.countedFromDay == 22, "busiest and first day")

        // Titles in other scripts stay apart.
        month.songs = [
            MonthSong(track: song("a", title: "Группа крови", artist: "Кино"), listenedMs: 40_000, plays: 1),
            MonthSong(track: song("b", title: "Звезда", artist: "Кино"), listenedMs: 40_000, plays: 1),
        ]
        check(month.recap(zone: .gmt)?.songCount == 2 && month.recap(zone: .gmt)?.artistCount == 1, "other scripts")

        month.songs = [MonthSong(track: song("a"), listenedMs: 5_000, plays: 0)]
        check(month.recap(zone: .gmt) == nil, "nothing heard enough")
    }

    private static func toShow(_ check: Check) {
        let january = YearMonth(year: 2027, month: 1), december = YearMonth(year: 2026, month: 12)
        let months = [january, december]
        check(monthToShow(date(2027, 1, 3), months, zone: .gmt) == december, "the month just ended stays for a week")
        check(monthToShow(date(2027, 1, 8), months, zone: .gmt) == january, "then the new one")
        check(monthToShow(date(2027, 3, 20), months, zone: .gmt) == january, "without this month the latest one")
        check(monthToShow(date(2027, 3, 20), [], zone: .gmt) == nil, "no months")
        check(YearMonth("2026-13") == nil && YearMonth("2026-12") == december, "months as text")
    }

    private static func artistNames(_ check: Check) {
        let cases: [(String, [String])] = [
            ("Uno feat. Due", ["Uno", "Due"]), ("Tyler, The Creator", ["Tyler, The Creator"]),
            ("Earth, Wind & Fire", ["Earth, Wind & Fire"]), ("Simon & Garfunkel", ["Simon & Garfunkel"]),
            ("Mark Ronson & Bruno Mars", ["Mark Ronson", "Bruno Mars"]), ("AC/DC", ["AC/DC"]), ("Coldplay - Topic", ["Coldplay"]),
        ]
        for (text, names) in cases { check(SongIdentity.artistNames(song("x", artist: text)) == names, "artists of \(text)") }
        let credited = song("x", artist: "A, B", raw: #"{"artists":[{"name":"A"},{"name":"B"}]}"#)
        check(SongIdentity.artistNames(credited) == ["A", "B"], "credits of the song")
    }

    private static func friendMix(_ check: Check) {
        let mine = (1...20).map { song("m\($0)") } + [song("both")]
        let theirs = [song("both")] + (1...8).map { song("t\($0)") }
        let radio = [(1...50).map { song("r\($0)") }]
        func mix(_ mine: [Song], _ radios: [[Song]], seed: UInt64, excluded: (Song) -> Bool = { _ in false }) -> FriendMix {
            var random = SeededRandom(state: seed)
            return FriendMix.build(mine: mine, theirs: theirs, radios: radios, using: &random, excluded: excluded)
        }
        let made = mix(mine, radio, seed: 1)
        check(made.tracks.first?.id == "yt_both" && made.sharedSongs == 1, "starts with the shared songs")
        check(made.tracks.count == FriendMix.maxSongs && Set(made.tracks.map(\.id)).count == made.tracks.count, "full, no song twice")
        for from in ["yt_m", "yt_t", "yt_r"] {
            check(made.tracks.filter { $0.id.hasPrefix(from) }.count >= 5, "enough of \(from)")
        }
        check(mix(mine, [], seed: 7).tracks.map(\.id) == mix(mine, [], seed: 7).tracks.map(\.id), "same seed, same mix")
        let one = mix((1...20).map { song("x\($0)", artist: "Uno") }, [], seed: 1)
        check(one.tracks.filter { $0.artist == "Uno" }.count == 4, "one artist does not fill it")
        let file = song("file", raw: #"{"provider":"Local"}"#)
        let left = mix([file, song("no")], [], seed: 1) { $0.id == "yt_no" }
        check(!left.tracks.contains { $0.id == "yt_file" || $0.id == "yt_no" }, "leaves out local files and dislikes")

        var random = SeededRandom(state: 3)
        let seeds = FriendMix.seeds(mine: mine, theirs: theirs, using: &random)
        check(seeds.first?.id == "yt_both" && seeds.count == 5, "the first radio is of a shared song")
        // No song in common: the radios start from the artist both listen to.
        let near = FriendMix.seeds(
            mine: [song("m1"), song("m2"), song("m99", artist: "Insieme")],
            theirs: [song("t1"), song("t2"), song("t99", artist: "Insieme")],
            using: &random
        )
        check(near.prefix(2).allSatisfy { $0.artist == "Insieme" }, "then of a shared artist")
        check(FriendMix.seeds(mine: [], theirs: [], using: &random).isEmpty, "nothing to start from")
    }

    /// Today's mix is kept, unless the radios were empty; another account finds nothing.
    @MainActor
    private static func friendMixes(_ check: Check) async {
        let mixes = FriendMixes()
        let mine = (1...5).map { song("m\($0)") }, theirs = (1...5).map { song("t\($0)") }
        let day = date(2026, 12, 22)
        func get(_ day: Date, _ radio: @escaping @Sendable (Song) async -> [Song]) async -> [String]? {
            try? await mixes.get(friendUid: "u", mine: mine, theirs: theirs, disliked: ["yt_m1"], day: day, radio: radio).tracks.map(\.id)
        }
        let offline = await get(day) { _ in [] }
        check(offline?.count == 9 && offline?.contains("yt_m1") == false, "without radios only the two lists")
        let first = await get(day) { seed in [song("new of \(seed.id)")] }
        check((first?.count ?? 0) > 9, "the short mix is not kept")
        let second = await get(day) { _ in [song("other")] }
        check(second == first, "the same mix all day")
        let tomorrow = await get(date(2026, 12, 24)) { _ in [song("other")] }
        check(tomorrow != first && tomorrow?.contains("yt_other") == true, "another one the next day")
        let going = Task { await get(date(2026, 12, 26)) { _ in try? await Task.sleep(for: .seconds(5)); return [] } }
        try? await Task.sleep(for: .milliseconds(100))
        mixes.clear()
        check(await going.value == nil, "a mix for the account before is dropped")
    }

    /// What the phone writes is read, and what is written here the phone reads.
    private static func chatShared(_ check: Check) {
        // As Gson writes a playlist of FirestoreChatBackend.playlistToMap: no nulls.
        let fromPhone = #"""
        {"name":"Mix di Marian e Elena","cover":"https://evil.example/c.jpg","tracks":[
         {"id":"yt_a","title":"Uno","artist":"A","album":"Disco","durationMs":200000,"coverUrl":"https://i.ytimg.com/vi/a/mqdefault.jpg","provider":"YouTube","artistId":"UC1","isVideo":true},
         {"id":"yt_b","title":"Due","artist":"B","durationMs":1.0,"coverUrl":"http://192.168.1.1/x","provider":"YouTube","isVideo":false,"streamUrl":"http://x"},
         {"title":"no id"}]}
        """#
        let map = (try? JSONSerialization.jsonObject(with: Data(fromPhone.utf8))) as? [String: Any] ?? [:]
        let read = SharedPlaylist(from: map)
        check(read?.name == "Mix di Marian e Elena" && read?.tracks.map(\.id) == ["yt_a", "yt_b"], "a playlist from the phone")
        check(read?.tracks.first?.album == "Disco" && read?.tracks.first?.durationMs == 200_000 && read?.tracks.first?.isVideo == true, "its songs whole")
        check(read?.cover == nil && read?.tracks.last?.coverUrl == nil && read?.tracks.first?.coverUrl != nil, "covers only from known hosts")
        check(read.map { Library.json($0.tracks[1])["streamUrl"] == nil } == true, "no stream address from a friend")
        check(SharedPlaylist(from: ["tracks": []]) == nil, "no name, no playlist")
        for bad in ["http://i.ytimg.com/a", "https://i.ytimg.com.evil.com/a", "https://a@i.ytimg.com/a", #"https://evil.com\@i.ytimg.com/a"#, "file:///a"] {
            check(!ChatWire.isAllowedImage(bad), "refused: \(bad)")
        }
        check(ChatWire.isAllowedImage("https://lh3.googleusercontent.com/x=w60-h60"), "a Google picture")

        // Written: the phone's own names, no file path, at most 200 songs.
        let file = song("file", raw: #"{"provider":"Local","artistId":"UC2","streamUrl":"/private/a.m4a"}"#)
        let out = SharedPlaylist(name: "  Mia  ", cover: "file:///x", tracks: [file] + (1...300).map { song("\($0)") })
        let plain = out.plain
        let tracks = plain["tracks"] as? [[String: Any]]
        check(plain["name"] as? String == "Mia" && plain["cover"] == nil && tracks?.count == 200, "name, cover and size")
        check(Set(tracks?.first?.keys.map { $0 } ?? []) == ["id", "title", "artist", "durationMs", "coverUrl", "provider", "artistId", "isVideo"], "the fields of a song")
        check(tracks?.first?["provider"] as? String == "Local", "where the song comes from")

        // Sealed, through Firestore's typed values, and opened by the friend.
        do {
            let me = E2eCodec.DeviceKeys(), friend = E2eCodec.DeviceKeys()
            let ctx = E2eCodec.messageContext(chatId: "a_b", from: "a", messageId: "m")
            let whole = SharedPlaylist(name: "Mix", cover: nil, tracks: DemoFriends.songs)
            let secret = try JSONSerialization.data(withJSONObject: ["text": "", "playlist": whole.plain])
            let env = try E2eCodec.seal(ctx: ctx, senderDev: "d1", senderKeys: me, recipients: [("d1", me.publicKeys), ("d2", friend.publicKeys)], plaintext: secret)
            let doc = ChatStore.plainToFs(try JSONSerialization.jsonObject(with: JSONEncoder().encode(env)))
            let fields = (doc["mapValue"] as? [String: Any])?["fields"] as? [String: [String: Any]]
            check(fields?["v"]?["integerValue"] as? String == "1", "the envelope's version is a number, or the server refuses it")
            let back = try JSONDecoder().decode(E2eCodec.Envelope.self, from: JSONSerialization.data(withJSONObject: ChatStore.fsToPlain(doc)))
            let opened = try E2eCodec.open(ctx: ctx, myDev: "d2", myKeys: friend, senderEd25519Pub: me.publicKeys.ed25519, envelope: back)
            let map = try JSONSerialization.jsonObject(with: opened) as? [String: Any]
            let got = (map?["playlist"] as? [String: Any]).flatMap(SharedPlaylist.init(from:))
            check(got?.name == "Mix" && got?.tracks.map(\.id) == whole.tracks.map(\.id), "an encrypted playlist arrives whole")
        } catch {
            check(false, "encrypted playlist: \(error)")
        }
        // In clear, for a friend without keys: true and 1 stay apart.
        let fs = ChatStore.plainToFs(ChatWire.track(DemoFriends.songs[0]))
        let clear = (fs["mapValue"] as? [String: Any])?["fields"] as? [String: [String: Any]]
        check(clear?["isVideo"]?["booleanValue"] as? Bool == false && clear?["durationMs"]?["integerValue"] as? String == "337000", "typed fields")

        // users/{uid}/shared/card and /friends, and the profile.
        let card = ProfileCard(from: ["top": map["tracks"] ?? [], "friends": Int64(4), "shared": 48, "hours": 37.0])
        check(card.top.count == 2 && card.friends == 4 && card.shared == 48 && card.hours == 37, "a friend's card")
        check(ProfileCard(from: [:]) == ProfileCard(top: [], friends: 0, shared: 0, hours: 0), "an empty card")
        let friends = FriendEntry.list(from: ["list": [["uid": "u", "name": "N"], ["name": "no uid"]]])
        check(friends == [FriendEntry(uid: "u", name: "N", username: "")] && FriendEntry.list(from: [:]) == nil, "a friends list")
        let profile = FriendProfile(uid: "u", from: [
            "name": "N", "photo": "https://evil.example/p", "photoCustom": "data:image/png;base64,x",
            "artists": [["id": "UCIaFw5VBEK8qaW6nRpx_qnw", "name": "Uno", "image": "http://x"], ["name": "no id"]],
        ])
        check(profile.photoUrl == nil && profile.artists.count == 1 && profile.artists[0].image == nil && profile.artists[0].hasPage, "a friend's profile")
        check(!TaggedArtist(id: "demo", name: "", image: nil).hasPage, "an artist without a page")

        let heard = NowListening(track: song("a"), playing: true, atMs: 0)
        check(heard.isLive(14 * 60_000) && !heard.isLive(16 * 60_000) && heard.isFresh(16 * 60_000) && !heard.isFresh(13 * 3_600_000), "listening now, or before")
    }
}
