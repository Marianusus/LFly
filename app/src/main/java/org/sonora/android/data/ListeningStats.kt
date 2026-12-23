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

@Suppress("SENSELESS_COMPARISON")
private fun Track?.isUsable(): Boolean =
    this != null && id != null && title != null && artist != null

@Suppress("SENSELESS_COMPARISON")
fun List<PlayStat>.lifetimePlays(): List<SongPlays> =
    mapNotNull { stat ->
        if (stat == null || !stat.track.isUsable()) null
        else SongPlays(stat.track, stat.playCount, lastPlayedAtEpochMs = stat.lastPlayedAtEpochMs)
    }

@Suppress("SENSELESS_COMPARISON")
fun MonthListening.monthPlays(): List<SongPlays> =
    songs.orEmpty().mapNotNull { song ->
        if (song == null || !song.track.isUsable()) null
        else SongPlays(song.track, song.plays, listenedMs = song.listenedMs)
    }

/**
 * The statistics of [entries]; null when nothing was played. Songs with the same plays go by time
 * listened, then by the latest played, then by their key, so the order never flickers.
 */
fun listeningStats(entries: List<SongPlays>, topSongs: Int = 100, topArtists: Int = 10): ListeningStats? {
    class Song(
        val key: String,
        val track: Track,
        val creditsTrack: Track,
        val plays: Int,
        val listenedMs: Long,
        val last: Long,
    )

    val ranked = entries.filter { it.plays > 0 && it.track.isUsable() }
        .groupBy { songIdentity(it.track) }
        .map { (key, same) ->
            val shown = same.maxWith(compareBy<SongPlays> { it.listenedMs }.thenBy { it.lastPlayedAtEpochMs })
            val bestCredits = same.map { it.track }.maxWith(
                compareBy<Track> { t -> t.artistCredits().count { it.artistId != null } }
                    .thenBy { it.artistCredits().size }
            )
            Song(
                key = key,
                track = shown.track,
                creditsTrack = bestCredits,
                plays = same.sumOf { it.plays },
                listenedMs = same.sumOf { it.listenedMs },
                last = same.maxOf { it.lastPlayedAtEpochMs },
            )
        }
        .sortedWith(
            compareByDescending<Song> { it.plays }
                .thenByDescending { it.listenedMs }
                .thenByDescending { it.last }
                .thenBy { it.key }
        )
    if (ranked.isEmpty()) return null

    val placeholderKey = artistIdentity(UNKNOWN_LOCAL_ARTIST)
    // Artists known to appear solo elsewhere let us split legacy comma-joined Spotify credits
    // ("Tedua, Lazza") without splitting genuinely comma-containing names ("Tyler, The Creator").
    val soloKeys = ranked.asSequence()
        .flatMap { it.creditsTrack.artistCredits().asSequence() }
        .filter { ',' !in it.displayName }
        .map { artistIdentity(it.displayName) }
        .filter { it.isNotBlank() && it != placeholderKey }
        .toSet()

    fun resolvedCredits(track: Track): List<ArtistCredit> =
        track.artistCredits().flatMap { credit ->
            if (credit.artistId == null && ',' in credit.displayName) {
                val parts = credit.displayName.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                if (parts.size > 1 && parts.any { artistIdentity(it) in soloKeys }) {
                    parts.map { ArtistCredit(it) }
                } else {
                    listOf(credit)
                }
            } else {
                listOf(credit)
            }
        }

    val artists = LinkedHashMap<String, StatsArtist>()
    for (song in ranked) {
        val byKey = LinkedHashMap<String, ArtistCredit>()
        for (credit in resolvedCredits(song.creditsTrack)) {
            val key = artistIdentity(credit.displayName)
            if (key.isBlank() || key == placeholderKey) continue
            val existing = byKey[key]
            if (existing == null || (existing.artistId == null && credit.artistId != null)) {
                byKey[key] = credit
            }
        }
        for ((key, songCredit) in byKey) {
            val known = artists[key]
            val credit = known?.credit?.takeIf { it.artistId != null }
                ?: songCredit.takeIf { it.artistId != null }
                ?: known?.credit
                ?: songCredit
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
