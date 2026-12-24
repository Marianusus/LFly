package org.sonora.android.api.lyrics

import org.sonora.android.api.Track

/**
 * Normalizes messy track metadata before a provider lookup, so a video-style title
 * ("Blinding Lights (Official Music Video)", "The Weeknd - Topic") does not make the
 * provider match the wrong version (and therefore the wrong word timings).
 */
internal object LyricsText {

    private fun ignoringCase(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

    private const val TAG =
        "\\b(?:(?:Official|Video|Audio|Lyric|Visuali[sz]er|Clip|Remaster|Music)\\w*|(?:HD|HQ|4K|Live)\\b)"

    /** "| Official Video", "| Napalm Records". */
    private val PIPE = Regex("\\|.*$")

    /**
     * Brackets that hold a video/audio tag, with those right before it ("(Radio Edit) (Lyrics)"),
     * not a bracket the title begins with ("(I Can't Get No) Satisfaction (Official Video)").
     */
    private val TAGGED = ignoringCase(
        "(?:\\([^()]*\\)\\s*)*(?:\\[[^\\[\\]]*?$TAG[^\\[\\]]*\\]|\\([^()]*?$TAG[^()]*\\))"
    )

    private val GUESTS_IN_BRACKETS = ignoringCase("\\s*[(\\[]\\s*(?:feat|ft|featuring|with)\\b[^()\\[\\]]*[)\\]]")
    private val GUESTS = ignoringCase("\\s*\\b(?:(?:feat|ft)\\.|(?:feat|featuring)\\s).*$")

    /** " - Official Video", " - Remastered 2011". */
    private val DASH_TAG = ignoringCase("\\s*-\\s*(?:Official|Lyric|Visuali[sz]er|Audio|Clip|Remaster).*")
    private val QUOTES = Regex("^[\"']+|[\"']+$")

    private val CHANNEL_NOISE = ignoringCase("\\s*-\\s*Topic|\\s*VEVO|\\s*Official")

    /** What parts the names: "A x B" too, but as a word of its own ("Max Pezzali" is one name). */
    private val NAMES = ignoringCase(",|&|feat\\.|ft\\.|\\sx\\s")

    fun cleanTitle(title: String): String {
        var text = title.replace(PIPE, "")
        // One bracket at a time: what is left of "(Official Video (HD))" is a tag again.
        while (true) {
            val next = text.replace(TAGGED, "").replace(GUESTS_IN_BRACKETS, "")
            if (next == text) break
            text = next
        }
        text = text.replace(GUESTS, "").replace(DASH_TAG, "").trim().replace(QUOTES, "")
        // "Get Lucky (Radio Edit - feat. X)" lost its tail: the bracket it leaves open is closed.
        text = text.trimEnd { it.isWhitespace() || it in "-–([" }
        if (text.count { it == '(' } > text.count { it == ')' }) text += ")"
        if (text.count { it == '[' } > text.count { it == ']' }) text += "]"
        return text.trim()
    }

    fun cleanArtist(artist: String): String = artist
        .replace(CHANNEL_NOISE, "")
        .split(NAMES)[0]
        .trim()

    /** Title and artist to look [track]'s lyrics up with. */
    fun of(track: Track): Pair<String, String> {
        // A song of a catalogue has its artist's name as its artist, never a channel's.
        val catalogue = !track.isVideo && !track.provider.equals("Local", ignoreCase = true) &&
            (!track.album.isNullOrBlank() || !track.id.startsWith("yt_"))
        return splitArtistTitle(track.title, track.artist, catalogue)
    }

    /**
     * Splits a video-style "Artist - Title" title into (title, artist), and takes away what only
     * says the version ("Bohemian Rhapsody - 2011 Remaster"). When neither side of the dash is the
     * artist, the name given is a channel's and the artist is on the left, unless the song comes
     * from a [catalogue]. Leaves proper metadata untouched.
     */
    fun splitArtistTitle(rawTitle: String, rawArtist: String, catalogue: Boolean = false): Pair<String, String> {
        val title = cleanTitle(rawTitle)
        val artist = cleanArtist(rawArtist)
        val dash = title.indexOf(" - ")
        if (dash < 0) return title to artist
        val before = title.substring(0, dash).trim()
        val after = title.substring(dash + 3).trim()
        if (before.isEmpty() || after.isEmpty()) return title to artist
        return when {
            onlyVersion(after) -> before to artist
            artist.isNotEmpty() && LyricsRank.artistsAlike(before, artist) ->
                withoutVersion(after, catalogue) to cleanArtist(before).ifBlank { artist }
            version(after, catalogue) -> before to artist
            artist.isNotEmpty() && LyricsRank.artistsAlike(after, artist) -> before to artist
            catalogue || (artist.isNotEmpty() && title.contains(artist, ignoreCase = true)) -> title to artist
            else -> withoutVersion(after, catalogue) to before
        }
    }

    private fun withoutVersion(title: String, catalogue: Boolean): String {
        val before = title.substringBefore(" - ").trim()
        return if (before.isNotEmpty() && before != title && version(title.substringAfter(" - ").trim(), catalogue)) before else title
    }

    private val VERSION = setOf(
        "edit", "version", "versione", "mix", "remix", "remaster", "remastered", "live", "acoustic", "acustico",
        "mono", "stereo", "demo", "instrumental", "karaoke", "unplugged", "track", "reprise", "session", "sessions",
        "edition", "slowed", "sped", "reverb", "nightcore",
    )
    private val OF_A_VERSION = VERSION + setOf(
        "radio", "single", "album", "original", "extended", "club", "short", "long", "full", "digital", "digitally",
        "bonus", "deluxe", "explicit", "clean", "studio", "orchestral", "piano", "up", "cappella", "the", "a", "and", "e",
    )
    private val LIVE_AT = ignoringCase("live\\s+(?:at|from|dal|dalla|al|alla)\\s.+")
    private val LIVE_IN = ignoringCase("(?:live|recorded)\\s+(?:in|on|a)\\s.+|(?:from|dal|dalla)\\s.+")

    private fun words(text: String) = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    /** Every word of [text] is one of a version's: "2011 Remaster", "Radio Edit"; not "Radio Ga Ga". */
    private fun onlyVersion(text: String): Boolean {
        val words = words(text)
        return words.any { it in VERSION } && words.all { it in OF_A_VERSION || it.all(Char::isDigit) }
    }

    /** [text] names a version: a catalogue also writes "David Guetta Remix", "From \"Frozen\"" there. */
    private fun version(text: String, catalogue: Boolean): Boolean =
        onlyVersion(text) || LIVE_AT.matches(text) ||
            catalogue && (LIVE_IN.matches(text) || words(text).lastOrNull() in VERSION)
}
