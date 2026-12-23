import Foundation

/// What friends send and show each other in the chat, in the phone's own Firestore fields
/// (FirestoreChatBackend.trackToMap / playlistToMap, ProfileStore.toCard): read and written as
/// plain dictionaries, so `-testMonth` can check them without an account.
enum ChatWire {
    /// Image hosts of the music and account services LFly uses (the phone's MediaGuard).
    private static let imageHosts = [
        "googleusercontent.com", "ggpht.com", "ytimg.com", "dzcdn.net", "resources.tidal.com",
        "scdn.co", "spotifycdn.com", "saavncdn.com", "mzstatic.com", "sndcdn.com",
        "coverartarchive.org", "archive.org", "lastfm.freetls.fastly.net",
    ]
    private static let jpegPrefix = "data:image/jpeg;base64,"

    /// An address from someone else that may be loaded: HTTPS on a known image host only, so a
    /// friend cannot learn your IP or reach your home network through a cover or a photo.
    static func isAllowedImage(_ url: String) -> Bool {
        guard url.hasPrefix("https://") else { return false }
        let rest = url.dropFirst("https://".count)
        // A backslash or a space is read as a separator by some parsers and not by others.
        guard !rest.unicodeScalars.contains(where: { $0 == "\\" || $0.value <= 32 }) else { return false }
        let authority = rest.prefix { !"/?#".contains($0) }
        guard !authority.contains("@"), !authority.contains("%") else { return false }
        let host = authority.prefix { $0 != ":" }.lowercased()
        return imageHosts.contains { host == $0 || host.hasSuffix(".\($0)") }
    }

    /// A small JPEG kept in the document itself.
    static func isJpeg(_ uri: String) -> Bool { uri.hasPrefix(jpegPrefix) && uri.utf8.count <= 800_064 }

    /// The photo a profile shows: the one its owner chose, or their Google one.
    static func photo(custom: String?, google: String?) -> String? {
        if let custom, isJpeg(custom) { return custom }
        return google.flatMap { isAllowedImage($0) ? $0 : nil }
    }

    /// Only what a friend needs to find the song: never a local file path.
    static func track(_ t: Song) -> [String: Any] {
        let own = Library.json(t)
        var o: [String: Any] = [
            "id": t.id,
            "title": t.title,
            "artist": t.artist,
            "durationMs": max(0, t.durationMs),
            "provider": own["provider"] as? String ?? "YouTube",
            "isVideo": t.isVideo,
        ]
        if let album = t.album { o["album"] = album }
        if let cover = t.coverUrl, cover.hasPrefix("http") { o["coverUrl"] = cover }
        if let artist = own["artistId"] as? String { o["artistId"] = artist }
        return o
    }

    /// A song a friend sent: only the fields above, so nothing else ends up in this library.
    static func track(from m: [String: Any]) -> Song? {
        guard let id = m["id"] as? String, let title = m["title"] as? String else { return nil }
        var o: [String: Any] = [
            "id": id,
            "title": title,
            "artist": m["artist"] as? String ?? "",
            "durationMs": (m["durationMs"] as? NSNumber)?.int64Value ?? 0,
            "provider": m["provider"] as? String ?? "YouTube",
            "isVideo": m["isVideo"] as? Bool ?? false,
        ]
        if let album = m["album"] as? String { o["album"] = album }
        if let cover = m["coverUrl"] as? String, isAllowedImage(cover) { o["coverUrl"] = cover }
        if let artist = m["artistId"] as? String { o["artistId"] = artist }
        return Library.song(o)
    }

    static func tracks(from list: Any?) -> [Song] {
        (list as? [Any] ?? []).compactMap { ($0 as? [String: Any]).flatMap(track(from:)) }
    }
}

/// A playlist as it travels in a message: its name, cover and songs (at most [maxTracks]).
struct SharedPlaylist: Codable, Equatable {
    static let maxTracks = 200

    var name: String
    let cover: String?
    let tracks: [Song]

    init(name: String, cover: String?, tracks: [Song]) {
        self.name = String(name.trimmingCharacters(in: .whitespacesAndNewlines).prefix(100))
        self.cover = cover.flatMap { $0.hasPrefix("http") ? $0 : nil }
        self.tracks = Array(tracks.prefix(Self.maxTracks))
    }

    init?(from m: [String: Any]) {
        guard let name = m["name"] as? String else { return nil }
        self.init(
            name: name,
            cover: (m["cover"] as? String).flatMap { ChatWire.isAllowedImage($0) ? $0 : nil },
            tracks: ChatWire.tracks(from: m["tracks"])
        )
    }

    var plain: [String: Any] {
        var o: [String: Any] = ["name": name, "tracks": tracks.map { ChatWire.track($0) }]
        if let cover { o["cover"] = cover }
        return o
    }

    /// The cover, or the first song's.
    var shownCover: String? { cover ?? tracks.lazy.compactMap(\.coverUrl).first { $0.hasPrefix("http") } }
}

/// An artist tagged on a profile: a YouTube Music artist page, its name and picture.
struct TaggedArtist: Identifiable, Equatable {
    let id: String
    let name: String
    let image: String?

    /// The page's id (UC + 22 characters); anything else is found by name.
    var hasPage: Bool { id.wholeMatch(of: /UC[A-Za-z0-9_-]{22}/) != nil }
}

/// A listener's LFly profile: what anyone with an LFly account sees, given their id.
struct FriendProfile: Equatable {
    let uid: String
    var name = ""
    var username = ""
    var bio = ""
    var photoUrl: String?
    var artists: [TaggedArtist] = []
}

extension FriendProfile {
    /// users/{uid}
    init(uid: String, from m: [String: Any]) {
        self.init(
            uid: uid,
            name: m["name"] as? String ?? "",
            username: m["username"] as? String ?? "",
            bio: m["bio"] as? String ?? "",
            photoUrl: ChatWire.photo(custom: m["photoCustom"] as? String, google: m["photo"] as? String),
            artists: (m["artists"] as? [Any] ?? []).compactMap { a in
                guard let a = a as? [String: Any], let id = a["id"] as? String, let name = a["name"] as? String else { return nil }
                return TaggedArtist(id: id, name: name, image: (a["image"] as? String).flatMap { ChatWire.isAllowedImage($0) ? $0 : nil })
            }
        )
    }
}

/// What a listener shows their friends on the profile, when they share their listening:
/// users/{uid}/shared/card.
struct ProfileCard: Equatable {
    let top: [Song]
    let friends: Int
    let shared: Int
    let hours: Int
}

extension ProfileCard {
    init(from m: [String: Any]) {
        func int(_ key: String) -> Int { (m[key] as? NSNumber)?.intValue ?? 0 }
        self.init(top: ChatWire.tracks(from: m["top"]), friends: int("friends"), shared: int("shared"), hours: int("hours"))
    }
}

/// One of a listener's friends, as their friends list shows them (users/{uid}/shared/friends).
struct FriendEntry: Identifiable, Equatable {
    let uid: String
    let name: String
    let username: String
    var id: String { uid }

    static func list(from m: [String: Any]) -> [FriendEntry]? {
        (m["list"] as? [Any])?.compactMap { e in
            guard let e = e as? [String: Any], let uid = e["uid"] as? String else { return nil }
            return FriendEntry(uid: uid, name: e["name"] as? String ?? "", username: e["username"] as? String ?? "")
        }
    }
}

/// What a friend shares they are listening to, and when they last played it (users/{uid}/shared/now).
struct NowListening: Equatable {
    let track: Song
    let playing: Bool
    let atMs: Int64

    /// Recent enough to show.
    func isFresh(_ nowMs: Int64) -> Bool { nowMs - atMs < 12 * 60 * 60_000 }

    /// Playing right now: a phone that went quiet without saying it stopped does not stay "now" for ever.
    func isLive(_ nowMs: Int64) -> Bool { playing && nowMs - atMs < 15 * 60_000 }
}

/// The made-up friends of `-chatDemo YES`: what their profiles show. The songs are real ones, so
/// they play and have a radio.
enum DemoFriends {
    static let songs: [Song] = [
        ("a5uQMwRMHcs", "Instant Crush", "Daft Punk, Julian Casablancas", 337),
        ("dX3k_QDnzHE", "Midnight City", "M83", 243),
        ("pFptt7Cargc", "Let It Happen", "Tame Impala", 467),
        ("5NV6Rdv1a3I", "Get Lucky", "Daft Punk, Pharrell Williams, Nile Rodgers", 248),
        ("sy1dYFGkPUE", "D.A.N.C.E.", "Justice", 242),
        ("FGBhQbmPwH8", "One More Time", "Daft Punk", 320),
        ("yKNxeF4KMsY", "Yellow", "Coldplay", 269),
        ("4NRXx6U8ABQ", "Blinding Lights", "The Weeknd", 200),
        ("HL548cHH3OY", "1901", "Phoenix", 193),
        ("wycjnCCgUes", "Feels Like We Only Go Backwards", "Tame Impala", 193),
        ("TUVcZfQe-Kw", "Levitating", "Dua Lipa, DaBaby", 203),
        ("VKzWLUQizz8", "Genesis", "Justice", 234),
        ("dvgZkm1xWPE", "Viva La Vida", "Coldplay", 242),
        ("lAwYodrBr2Q", "Wait", "M83", 343),
    ].compactMap { id, title, artist, seconds in
        ChatWire.track(from: [
            "id": "yt_\(id)", "title": title, "artist": artist, "durationMs": seconds * 1000,
            "coverUrl": "https://i.ytimg.com/vi/\(id)/mqdefault.jpg",
        ])
    }

    static let night = SharedPlaylist(name: "Notturna Liquid Glass", cover: nil, tracks: Array(songs.prefix(8)))
    static let weekend = SharedPlaylist(name: "Weekend Synth", cover: nil, tracks: [songs[4], songs[11], songs[8]])

    /// Elena shows everything, Luca a few songs and no friends list, Sofia nothing.
    static let cards: [String: ProfileCard] = [
        "demo-elena": ProfileCard(top: Array(songs.prefix(9)), friends: 4, shared: 48, hours: 37),
        "demo-luca": ProfileCard(top: [songs[2], songs[8], songs[9], songs[4], songs[11], songs[1]], friends: 3, shared: 9, hours: 11),
    ]

    static let friendLists: [String: [FriendEntry]] = [
        "demo-elena": [
            FriendEntry(uid: "demo-me", name: "Marian", username: "marian"),
            FriendEntry(uid: "demo-anna", name: "Anna", username: "anna.b"),
            FriendEntry(uid: "demo-paolo", name: "Paolo", username: "paolo_92"),
            FriendEntry(uid: "demo-sofia", name: "Sofia", username: "sofia.r"),
        ],
    ]

    /// People reached only from a friends list.
    static let strangers: [String: FriendProfile] = [
        "demo-anna": FriendProfile(uid: "demo-anna", name: "Anna", username: "anna.b"),
        "demo-paolo": FriendProfile(uid: "demo-paolo", name: "Paolo", username: "paolo_92", bio: "chitarra e caffè"),
    ]

    static func listening(_ uid: String, nowMs: Int64) -> NowListening? {
        switch uid {
        case "demo-elena": NowListening(track: songs[0], playing: true, atMs: nowMs - 60_000)
        case "demo-luca": NowListening(track: songs[2], playing: false, atMs: nowMs - 2 * 3_600_000)
        default: nil
        }
    }
}
