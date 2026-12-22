package org.sonora.android.data

import org.sonora.android.api.ArtistCredit
import org.sonora.android.api.Track

/** What one entry of the counts says about a song: the lifetime totals know when, a month how long. */
data class SongPlays(
    val track: Track,
    val plays: Int,
    val listenedMs: Long = 0L,
    val lastPlayedAtEpochMs: Long = 0L,
)

/** A song in the statistics; [key] is the same whichever source it was played from. */
data class StatsSong(val key: String, val track: Track, val plays: Int)

/** An artist in the statistics, with their page's id when one of the songs carries it. */
data class StatsArtist(val credit: ArtistCredit, val plays: Int)

/** The figures of a period. The counts are of everything played; the lists hold only the top. */
data class ListeningStats(
    val plays: Int,
    val songCount: Int,
    val artistCount: Int,
    val songs: List<StatsSong>,
    val artists: List<StatsArtist>,
)

fun List<PlayStat>.lifetimePlays(): List<SongPlays> =
    map { SongPlays(it.track, it.playCount, lastPlayedAtEpochMs = it.lastPlayedAtEpochMs) }

fun MonthListening.monthPlays(): List<SongPlays> =
    songs.map { SongPlays(it.track, it.plays, listenedMs = it.listenedMs) }

/**
 * The statistics of [entries]; null when nothing was played. Songs with the same plays go by time
 * listened, then by the latest played, then by their key, so the order never flickers.
 */
fun listeningStats(entries: List<SongPlays>, topSongs: Int = 100, topArtists: Int = 10): ListeningStats? {
    class Song(val key: String, val track: Track, val plays: Int, val listenedMs: Long, val last: Long)

    val ranked = entries.filter { it.plays > 0 }
        .groupBy { songIdentity(it.track) }
        .map { (key, same) ->
            val shown = same.maxWith(compareBy<SongPlays> { it.listenedMs }.thenBy { it.lastPlayedAtEpochMs })
            Song(key, shown.track, same.sumOf { it.plays }, same.sumOf { it.listenedMs }, same.maxOf { it.lastPlayedAtEpochMs })
        }
        .sortedWith(
            compareByDescending<Song> { it.plays }
                .thenByDescending { it.listenedMs }
                .thenByDescending { it.last }
                .thenBy { it.key }
        )
    if (ranked.isEmpty()) return null

    val artists = LinkedHashMap<String, StatsArtist>()
    for (song in ranked) {
        for (name in song.track.artistNames().distinctBy { artistIdentity(it) }) {
            val key = artistIdentity(name)
            if (key.isBlank()) continue
            val known = artists[key]
            val credit = known?.credit?.takeIf { it.artistId != null }
                ?: song.track.artists?.firstOrNull { it.artistId != null && artistIdentity(it.displayName) == key }
                ?: known?.credit
                ?: ArtistCredit(name)
            artists[key] = StatsArtist(credit, (known?.plays ?: 0) + song.plays)
        }
    }
    return ListeningStats(
        plays = ranked.sumOf { it.plays },
        songCount = ranked.size,
        artistCount = artists.size,
        songs = ranked.take(topSongs).map { StatsSong(it.key, it.track, it.plays) },
        // Stable: with the same plays, the artist of the higher song comes first.
        artists = artists.values.sortedByDescending { it.plays }.take(topArtists),
    )
}
