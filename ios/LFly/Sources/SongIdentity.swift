import Foundation

/// Who a song is by and which song it is, whatever source it came from: the phone's ArtistCredits,
/// normalizedMatchKey and songIdentity, so the iPhone counts the same songs and artists.
enum SongIdentity {
    /// The same song from two sources has the same identity. Titles in another script keep no
    /// Latin letters: those are told apart by their id.
    static func of(_ song: Song) -> String {
        let key = clean(song.title) + "|" + clean(primaryArtist(song.artist))
        return key.hasPrefix("|") ? song.id : key
    }

    /// The artist's name for comparisons, whatever script it is in.
    static func artist(_ name: String) -> String {
        let key = normalize(name)
        return key.isEmpty ? name.trimmed.lowercased() : key
    }

    /// Every artist credited on the song: the credits of its own JSON, else its artist text split.
    static func artistNames(_ song: Song) -> [String] {
        let track = (try? JSONSerialization.jsonObject(with: Data(song.raw.utf8))) as? [String: Any]
        let credits = (track?["artists"] as? [[String: Any]] ?? []).compactMap { ($0["name"] as? String)?.trimmed }
        let names = credits.isEmpty ? split(song.artist) : credits
        return names.isEmpty ? [song.artist.trimmed] : names
    }

    /// The identities of the song's artists, each once, the main one first.
    static func artistKeys(_ song: Song) -> [String] {
        var seen = Set<String>()
        return artistNames(song).map(artist).filter { !$0.isEmpty && seen.insert($0).inserted }
    }

    // MARK: Matching keys

    private struct Rule {
        let regex: NSRegularExpression
        let with: String

        init(_ pattern: String, _ with: String = " ", ignoringCase: Bool = false) {
            regex = try! NSRegularExpression(pattern: pattern, options: ignoringCase ? [.caseInsensitive] : [])
            self.with = with
        }

        func apply(_ text: String) -> String {
            regex.stringByReplacingMatches(in: text, options: [], range: Self.whole(text), withTemplate: with)
        }

        func found(in text: String) -> Bool {
            regex.firstMatch(in: text, options: [], range: Self.whole(text)) != nil
        }

        private static func whole(_ text: String) -> NSRange { NSRange(location: 0, length: (text as NSString).length) }
    }

    private static let cleaning = [
        Rule("\\p{M}+", ""),
        Rule("\\(.*?\\)"),
        Rule("\\[.*?\\]"),
        Rule("\\b(feat\\.?|featuring|ft\\.?)"),
        Rule("\\b(remix|remaster(ed)?|deluxe|version|edit|live)\\b"),
        Rule("[^a-z0-9 ]"),
        Rule("\\s+"),
    ]

    private static func clean(_ value: String) -> String {
        cleaning.reduce(value.lowercased().decomposedStringWithCanonicalMapping) { $1.apply($0) }.trimmed
    }

    private static func primaryArtist(_ artist: String) -> String {
        guard let cut = artist.range(of: ",|&| feat| ft", options: .regularExpression) else { return artist }
        return String(artist[..<cut.lowerBound])
    }

    private static let marks = Rule("\\p{Mn}+", "")
    private static let notLatin = Rule("[^a-z0-9]+")

    private static func normalize(_ name: String) -> String {
        let plain = marks.apply(name.trimmed.decomposedStringWithCanonicalMapping)
            .lowercased()
            .replacingOccurrences(of: "&", with: " and ")
        return notLatin.apply(plain).trimmed
    }

    // MARK: Splitting "A feat. B & C"

    /// A comma is not a marker ("Tyler, The Creator"); `&`, `x` and `/` split only between spaces.
    private static let marker = Rule(
        "(\\s+feat\\.?(?=\\s|$)"
            + "|\\s+ft\\.?(?=\\s|$)"
            + "|\\s+featuring(?=\\s|$)"
            + "|\\s+prod\\.?(?=\\s|$)"
            + "|\\s+&(?:\\s+|$)"
            + "|\\s*[×;]\\s*"
            + "|\\s+/\\s+"
            + "|\\s+x(?=\\s))",
        ignoringCase: true
    )
    private static let spaces = Rule("\\s+")
    private static let topic = Rule("^(.+?)\\s+-\\s+topic$", "$1", ignoringCase: true)
    private static let time = Rule("^(\\d{1,2}:)?\\d{1,2}:\\d{2}$")
    private static let counts = Rule("([\\d][\\d.,]*)\\s*([KMB])?\\s*(plays|views)", ignoringCase: true)
    private static let featureWords: Set<String> = ["feat", "featuring", "ft", "with", "prod", "produced", "producer"]
    private static let kindWords: Set<String> = [
        "song", "songs", "video", "videos", "album", "albums", "single", "singles",
        "ep", "eps", "playlist", "playlists", "artist", "artists",
    ]

    private static func isNoise(_ name: String) -> Bool {
        name.isEmpty || ["•", "·", ",", "&"].contains(name) || time.found(in: name) || counts.found(in: name)
            || kindWords.contains(name.lowercased())
    }

    private static func split(_ raw: String) -> [String] {
        let plain = String(raw.map { (c: Character) -> Character in "()[]".contains(c) ? " " : c })
        let text = spaces.apply(plain).trimmed
        guard !text.isEmpty else { return [] }
        let ns = text as NSString

        var out: [String] = []
        var seen = Set<String>()
        var current = ""
        var last = 0
        var primary = true

        func emit() {
            let bare = current.trimmed.trimmingCharacters(in: CharacterSet(charactersIn: ",;/&× "))
            current = ""
            let name = topic.apply(bare).trimmed
            guard !isNoise(name), !featureWords.contains(name.lowercased()) else { return }
            if seen.insert(artist(name)).inserted { out.append(name) }
        }

        for match in marker.regex.matches(in: text, options: [], range: NSRange(location: 0, length: ns.length)) {
            let before = ns.substring(with: NSRange(location: last, length: match.range.location - last))
            let mark = ns.substring(with: match.range)
            let kind = mark.trimmed.lowercased()
            let end = match.range.location + match.range.length
            current += before
            last = end
            // Bands and duos stay together ("Earth, Wind & Fire", "Simon & Garfunkel") unless both
            // sides are full names, or a featured credit came before ("A feat. B & C").
            if kind == "&" {
                let next = marker.regex.firstMatch(in: text, options: [], range: NSRange(location: end, length: ns.length - end))
                let left = before.trimmed
                let right = ns.substring(with: NSRange(location: end, length: (next?.range.location ?? ns.length) - end)).trimmed
                let oneWordRight = !right.isEmpty && !right.contains(" ")
                let duo = primary && !left.isEmpty && !left.contains(" ") && oneWordRight
                let band = primary && before.contains(",") && oneWordRight
                if right.isEmpty || duo || band {
                    current += mark
                    continue
                }
            }
            emit()
            if kind.hasPrefix("feat") || kind.hasPrefix("ft") || kind.hasPrefix("prod") { primary = false }
        }
        current += ns.substring(from: last)
        emit()
        return out
    }
}

private extension String {
    var trimmed: String { trimmingCharacters(in: .whitespacesAndNewlines) }
}
