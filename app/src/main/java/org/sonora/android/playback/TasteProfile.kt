package org.sonora.android.playback

import org.sonora.android.api.ArtistCredits
import org.sonora.android.data.PlayStat

import org.sonora.android.api.Track
import org.sonora.android.data.FollowedArtist

/**
 * A weighted artist seed derived from the user's taste signals.
 *
 * @param name display artist name as it should be searched/matched.
 * @param browseId YouTube Music artist browseId when known (enables artist top-tracks harvesting).
 * @param weight aggregated taste weight; higher = stronger signal.
 */
data class TasteArtistSeed(
    val name: String,
    val browseId: String?,
    val weight: Double
)

/**
 * Deterministic, testable taste profile aggregating the user's explicit and implicit signals:
 * - followed artists (explicit, high weight),
 * - top-played artists / tracks (implicit, play-count weighted),
 * - recent play history (implicit, recency weighted).
 *
 * Disliked tracks and artists are always excluded.
 */
data class TasteProfile(
    val seedTracks: List<Track>,
    val seedArtists: List<TasteArtistSeed>,
    /** Every liked artist (by [artistKey]) with its weight from 0 to 1, the strongest at 1. */
    val artistAffinity: Map<String, Double> = emptyMap(),
    /** Artists (by [artistKey]) the listener keeps skipping: started often, rarely finished. */
    val skippedArtists: Set<String> = emptySet(),
    /** Tracks started at least twice and finished less than a third of the time. */
    val skippedTrackIds: Set<String> = emptySet()
) {
    val isEmpty: Boolean get() = seedTracks.isEmpty() && seedArtists.isEmpty()

    /** How much the listener likes [artist], 0 when unknown. */
    fun affinityOf(artist: String): Double = artistAffinity[artistKey(artist)] ?: 0.0

    companion object {
        const val FOLLOW_WEIGHT = 3.0
        const val PLAY_COUNT_WEIGHT = 0.5
        const val HISTORY_WEIGHT = 1.0
        const val HISTORY_DECAY = 0.04
        const val MIN_HISTORY_WEIGHT = 0.2
        const val MAX_SEED_TRACKS = 8
        const val MAX_SEED_ARTISTS = 10
        /** A track is skipped when finished in less than this share of its starts (2+ starts). */
        const val SKIPPED_TRACK_RATIO = 0.34
        /** An artist is skipped when its tracks are finished in less than this share (4+ starts). */
        const val SKIPPED_ARTIST_RATIO = 0.3
        const val COMPLETION_WEIGHT = 0.5

        /**
         * Builds the profile from raw signals. Pure function: no I/O, fully deterministic.
         *
         * @param followedArtists explicitly followed YouTube artists (highest weight).
         * @param history recent play history, most recent first.
         * @param topPlayedTracks (track, playCount) pairs ordered by relevance.
         * @param topPlayedArtists (artistName, playCount) pairs.
         */
        fun build(
            followedArtists: List<FollowedArtist> = emptyList(),
            history: List<Track> = emptyList(),
            topPlayedTracks: List<Pair<Track, Int>> = emptyList(),
            topPlayedArtists: List<Pair<String, Int>> = emptyList(),
            dislikedTrackIds: Set<String> = emptySet(),
            dislikedArtists: Set<String> = emptySet(),
            /** Starts and completions per track: what is finished is liked, what is cut short is not. */
            playStats: List<PlayStat> = emptyList()
        ): TasteProfile {
            val dislikedArtistKeys = dislikedArtists.map { normalizeArtist(it) }.filter { it.isNotBlank() }.toSet()

            val skippedTrackIds = playStats
                .filter { it.playCount >= 2 && it.completionCount < it.playCount * SKIPPED_TRACK_RATIO }
                .map { it.track.id }
                .toSet()
            val followedKeys = followedArtists.map { normalizeArtist(it.name) }.toSet()
            val skippedArtists = playStats
                .groupBy { normalizeArtist(it.track.artist) }
                .filter { (key, stats) ->
                    val starts = stats.sumOf { it.playCount }
                    key.isNotBlank() && key !in followedKeys && starts >= 4 &&
                        stats.sumOf { it.completionCount } < starts * SKIPPED_ARTIST_RATIO
                }
                .keys

            fun isDislikedTrack(track: Track): Boolean =
                track.id in dislikedTrackIds || normalizeArtist(track.artist) in dislikedArtistKeys ||
                    track.id in skippedTrackIds || normalizeArtist(track.artist) in skippedArtists

            // --- Seed tracks: top played first, then recent history (deduped, not disliked) ---
            val seedTracks = LinkedHashMap<String, Track>()
            topPlayedTracks
                .sortedWith(compareByDescending<Pair<Track, Int>> { it.second }.thenBy { it.first.title })
                .forEach { (track, count) ->
                    if (count > 0 && !isDislikedTrack(track)) seedTracks.putIfAbsent(track.id, track)
                }
            history.forEach { track ->
                if (!isDislikedTrack(track)) seedTracks.putIfAbsent(track.id, track)
            }

            // --- Artist weights ---
            data class Acc(var name: String, var browseId: String?, var weight: Double)
            val artists = LinkedHashMap<String, Acc>()

            fun addArtistWeight(name: String, browseId: String?, weight: Double) {
                if (name.isBlank()) return
                val key = normalizeArtist(name)
                if (key.isBlank() || key in dislikedArtistKeys) return
                val acc = artists[key]
                if (acc == null) {
                    artists[key] = Acc(name.trim(), browseId?.takeIf { it.isNotBlank() }, weight)
                } else {
                    acc.weight += weight
                    if (acc.browseId == null && !browseId.isNullOrBlank()) acc.browseId = browseId
                }
            }

            followedArtists.forEach { artist ->
                addArtistWeight(artist.name, artist.browseId ?: artist.channelId, FOLLOW_WEIGHT)
            }
            topPlayedArtists.forEach { (name, count) ->
                if (count > 0) addArtistWeight(name, null, count * PLAY_COUNT_WEIGHT)
            }
            history.forEachIndexed { index, track ->
                if (isDislikedTrack(track)) return@forEachIndexed
                val recency = (HISTORY_WEIGHT - index * HISTORY_DECAY).coerceAtLeast(MIN_HISTORY_WEIGHT)
                addArtistWeight(track.artist, null, recency)
            }
            // Listening to the end is the clearest "I like this".
            playStats.forEach { stat ->
                if (stat.completionCount > 0 && !isDislikedTrack(stat.track)) {
                    addArtistWeight(stat.track.artist, stat.track.artistId?.takeIf { it.startsWith("UC") }, stat.completionCount * COMPLETION_WEIGHT)
                }
            }
            val strongest = artists.values.maxOfOrNull { it.weight }?.takeIf { it > 0.0 } ?: 1.0
            val affinity = artists.mapValues { (_, acc) -> acc.weight / strongest }

            val seedArtists = artists.values
                .sortedWith(compareByDescending<Acc> { it.weight }.thenBy { it.name.lowercase() })
                .take(MAX_SEED_ARTISTS)
                .map { TasteArtistSeed(name = it.name, browseId = it.browseId, weight = it.weight) }

            return TasteProfile(
                seedTracks = seedTracks.values.take(MAX_SEED_TRACKS),
                seedArtists = seedArtists,
                artistAffinity = affinity,
                skippedArtists = skippedArtists,
                skippedTrackIds = skippedTrackIds
            )
        }

        /** The artist key used by [artistAffinity] and [skippedArtists]. */
        fun artistKey(artist: String): String = normalizeArtist(artist)

        private fun normalizeArtist(artist: String): String =
            artist.lowercase()
                .split(",", "&", "feat.", "ft.", "featuring")[0]
                .let(ArtistCredits::normalize)
    }
}
