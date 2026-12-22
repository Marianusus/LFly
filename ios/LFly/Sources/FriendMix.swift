import Foundation

/// The mix with a friend, and what the two have in common.
///
/// The phone's data/FriendMix.kt: the same rules, not the same shuffle, so the two apps choose
/// different songs from the same lists.
struct FriendMix: Sendable {
    let tracks: [Song]
    let sharedSongs: Int
    let sharedArtists: Int

    static let maxSongs = 40
    private static let perArtist = 4
    private static let maxSeeds = 5

    /// The songs the radios start from: those both listen to, those by artists both listen to, then
    /// some of each. Only YouTube songs have a radio.
    static func seeds(mine: [Song], theirs: [Song], using random: inout some RandomNumberGenerator) -> [Song] {
        let my = catalogOnly(mine), their = catalogOnly(theirs)
        let myKeys = Set(my.map(SongIdentity.of))
        let common = artists(my).intersection(artists(their))
        let both = their.filter { myKeys.contains(SongIdentity.of($0)) }
        let close = (their + my).filter { !common.isDisjoint(with: SongIdentity.artistKeys($0)) }
        let theirTurn = their.shuffled(using: &random)
        let myTurn = my.prefix(12).shuffled(using: &random)
        let each = interleave([theirTurn, myTurn])
        let near = Array(close.shuffled(using: &random).prefix(2))
        let all: [Song] = both + near + each
        return Array(distinct(all.filter { $0.id.hasPrefix("yt_") }).prefix(maxSeeds))
    }

    /// The mix: first the songs both listen to, then in turn one of theirs, one of mine and new ones
    /// from [radios]. No song twice, at most four by the same artist.
    static func build(
        mine: [Song],
        theirs: [Song],
        radios: [[Song]],
        using random: inout some RandomNumberGenerator,
        excluded: (Song) -> Bool = { _ in false }
    ) -> FriendMix {
        let my = catalogOnly(mine), their = catalogOnly(theirs)
        let myKeys = Set(my.map(SongIdentity.of))
        let both = their.filter { myKeys.contains(SongIdentity.of($0)) }
        let common = artists(my).intersection(artists(their))
        // Of mine, the ones closest to the friend come first.
        let shuffled = my.shuffled(using: &random)
        let close = shuffled.filter { !common.isDisjoint(with: SongIdentity.artistKeys($0)) }
        let others = shuffled.filter { common.isDisjoint(with: SongIdentity.artistKeys($0)) }
        let fresh = interleave(radios).filter { $0.durationMs > 0 }
        let lanes: [[Song]] = [
            their.shuffled(using: &random),
            fresh.enumerated().filter { $0.offset % 2 == 0 }.map { $0.element },
            close + others,
            fresh.enumerated().filter { $0.offset % 2 == 1 }.map { $0.element },
        ]

        var seen = Set<String>()
        var byArtist: [String: Int] = [:]
        var out: [Song] = []
        for song in both + interleave(lanes) {
            if out.count >= maxSongs { break }
            let key = SongIdentity.of(song)
            if excluded(song) || seen.contains(key) { continue }
            let lead = SongIdentity.artistKeys(song).first ?? ""
            if byArtist[lead, default: 0] >= perArtist { continue }
            seen.insert(key)
            byArtist[lead, default: 0] += 1
            out.append(song)
        }
        return FriendMix(tracks: out, sharedSongs: both.count, sharedArtists: common.count)
    }

    /// Only songs both can find again: not the files on this phone.
    private static func catalogOnly(_ songs: [Song]) -> [Song] {
        distinct(songs.filter { (Library.json($0)["provider"] as? String)?.lowercased() != "local" })
    }

    private static func distinct(_ songs: [Song]) -> [Song] {
        var seen = Set<String>()
        return songs.filter { seen.insert(SongIdentity.of($0)).inserted }
    }

    private static func artists(_ songs: [Song]) -> Set<String> { Set(songs.flatMap(SongIdentity.artistKeys)) }

    /// One from each list in turn, until all are empty.
    private static func interleave(_ lists: [[Song]]) -> [Song] {
        let longest = lists.map(\.count).max() ?? 0
        return (0..<longest).flatMap { i in lists.compactMap { i < $0.count ? $0[i] : nil } }
    }
}

/// SplitMix64: the same seed gives the same order.
struct SeededRandom: RandomNumberGenerator {
    var state: UInt64

    mutating func next() -> UInt64 {
        state &+= 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return z ^ (z >> 31)
    }
}

/// Today's mixes with friends. They are made on this iPhone from the songs the friend already
/// shares on the profile, so nothing new is sent anywhere; the next day they are made again.
@MainActor
final class FriendMixes {
    static let shared = FriendMixes()

    private var today: [String: FriendMix] = [:]
    /// Not the page's own tasks: a mix left half made goes on, and is there when the page is opened again.
    private var making: [String: Task<FriendMix, Error>] = [:]

    /// Throws CancellationError when [clear] comes first.
    func get(
        friendUid: String,
        mine: [Song],
        theirs: [Song],
        disliked: Set<String>,
        day: Date = .now,
        radio: @escaping @Sendable (Song) async -> [Song]
    ) async throws -> FriendMix {
        let c = Calendar(identifier: .gregorian).dateComponents([.year, .month, .day], from: day)
        let date = String(format: "%04d-%02d-%02d|", c.year ?? 0, c.month ?? 0, c.day ?? 0)
        let key = date + friendUid
        if let ready = today[key] { return ready }
        if let going = making[key] { return try await going.value }
        let task = Task {
            let (mix, whole) = await Self.make(key: key, mine: mine, theirs: theirs, disliked: disliked, radio: radio)
            try Task.checkCancellation()
            making[key] = nil
            // Without a connection the radios are empty: the short mix is not kept for the day.
            if whole {
                today = today.filter { $0.key.hasPrefix(date) }
                today[key] = mix
            }
            return mix
        }
        making[key] = task
        return try await task.value
    }

    /// The account changed: the mixes were someone else's.
    func clear() {
        making.values.forEach { $0.cancel() }
        making = [:]
        today = [:]
    }

    private nonisolated static func make(
        key: String,
        mine: [Song],
        theirs: [Song],
        disliked: Set<String>,
        radio: @escaping @Sendable (Song) async -> [Song]
    ) async -> (mix: FriendMix, whole: Bool) {
        // The same day gives the same order, whenever the mix is opened.
        let seed = SeededRandom(state: key.utf8.reduce(0xCBF2_9CE4_8422_2325) { ($0 ^ UInt64($1)) &* 0x100_0000_01B3 })
        var random = seed
        let seeds = FriendMix.seeds(mine: mine, theirs: theirs, using: &random)
        let radios = await withTaskGroup(of: (Int, [Song]).self) { group in
            for (i, song) in seeds.enumerated() { group.addTask { (i, await radio(song)) } }
            var out = [[Song]](repeating: [], count: seeds.count)
            for await (i, songs) in group { out[i] = songs }
            return out
        }
        random = seed
        let mix = FriendMix.build(mine: mine, theirs: theirs, radios: radios, using: &random) { disliked.contains($0.id) }
        return (mix, radios.contains { !$0.isEmpty })
    }
}
