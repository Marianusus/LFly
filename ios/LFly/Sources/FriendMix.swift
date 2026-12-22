import Foundation

/// The mix with a friend, and what the two have in common.
///
/// Only the choice of the songs, as on the phone. No page uses it yet: the iPhone does not read the
/// friends' most played songs (users/{uid}/shared/card), has no friend profile, and sends playlists
/// in chat without their songs. See PARITY.md.
struct FriendMix {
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
