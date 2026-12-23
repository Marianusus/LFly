package org.sonora.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import org.sonora.android.api.Track
import java.time.LocalDate
import kotlin.coroutines.coroutineContext
import kotlin.random.Random

/** The mix with a friend, and what the two have in common. */
data class FriendMix(
    val tracks: List<Track>,
    val sharedSongs: Int,
    val sharedArtists: Int,
)

internal const val FRIEND_MIX_MAX = 40
private const val FRIEND_MIX_PER_ARTIST = 4
private const val FRIEND_MIX_SEEDS = 5

private fun Track.artistKeys(): Set<String> =
    artistNames().map { artistIdentity(it) }.filter { it.isNotBlank() }.toSet()

/** Only songs both can find again: not the files on this phone. */
private fun List<Track>.catalogOnly(): List<Track> =
    filter { !it.provider.equals("Local", ignoreCase = true) }.distinctBy { songIdentity(it) }

/**
 * The songs the radios start from: those both listen to, those by artists both listen to, then
 * some of each. Only YouTube songs have a radio.
 */
internal fun friendMixSeeds(mine: List<Track>, theirs: List<Track>, random: Random): List<Track> {
    val my = mine.catalogOnly()
    val their = theirs.catalogOnly()
    val myKeys = my.map { songIdentity(it) }.toSet()
    val common = my.flatMap { it.artistKeys() }.toSet() intersect their.flatMap { it.artistKeys() }.toSet()
    val both = their.filter { songIdentity(it) in myKeys }
    val close = (their + my).filter { t -> t.artistKeys().any { it in common } }
    val each = interleave(listOf(their.shuffled(random), my.take(12).shuffled(random)))
    return (both + close.shuffled(random).take(2) + each)
        .filter { it.id.startsWith("yt_") }
        .distinctBy { songIdentity(it) }
        .take(FRIEND_MIX_SEEDS)
}

/**
 * The mix: first the songs both listen to, then in turn one of theirs, one of mine and new ones
 * from [radios]. No song twice, at most [FRIEND_MIX_PER_ARTIST] by the same artist.
 */
internal fun buildFriendMix(
    mine: List<Track>,
    theirs: List<Track>,
    radios: List<List<Track>>,
    random: Random,
    excluded: (Track) -> Boolean = { false },
): FriendMix {
    val my = mine.catalogOnly()
    val their = theirs.catalogOnly()
    val myKeys = my.map { songIdentity(it) }.toSet()
    val both = their.filter { songIdentity(it) in myKeys }
    val theirArtists = their.flatMap { it.artistKeys() }.toSet()
    val common = my.flatMap { it.artistKeys() }.toSet() intersect theirArtists
    // Of mine, the ones closest to the friend come first.
    val (close, others) = my.shuffled(random).partition { t -> t.artistKeys().any { it in common } }
    val fresh = interleave(radios).filter { it.durationMs > 0L }
    val lanes = listOf(
        their.shuffled(random),
        fresh.filterIndexed { i, _ -> i % 2 == 0 },
        close + others,
        fresh.filterIndexed { i, _ -> i % 2 == 1 },
    )

    val seen = HashSet<String>()
    val perArtist = HashMap<String, Int>()
    val out = ArrayList<Track>()
    for (track in both + interleave(lanes)) {
        if (out.size >= FRIEND_MIX_MAX) break
        if (excluded(track) || songIdentity(track) in seen) continue
        val lead = track.artistKeys().firstOrNull().orEmpty()
        if ((perArtist[lead] ?: 0) >= FRIEND_MIX_PER_ARTIST) continue
        seen += songIdentity(track)
        perArtist[lead] = (perArtist[lead] ?: 0) + 1
        out += track.copy(streamUrl = null)
    }
    return FriendMix(out, both.size, common.size)
}

/** One from each list in turn, until all are empty. */
internal fun <T> interleave(lists: List<List<T>>): List<T> {
    val longest = lists.maxOfOrNull { it.size } ?: 0
    return (0 until longest).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
}

/**
 * Today's mixes with friends. They are made on this phone from the songs the friend already
 * shares on the profile, so nothing new is sent anywhere; the next day they are made again.
 */
object FriendMixes {
    /** Guards [today] and [making]. */
    private val lock = Any()
    private val today = HashMap<String, FriendMix>()
    private val making = HashMap<String, Deferred<FriendMix>>()

    /** Not the page's scope: a mix left half made goes on, and is there when the page is opened again. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Throws CancellationException when [clear] comes first. */
    suspend fun get(
        repository: MusicRepository,
        friendUid: String,
        theirs: List<Track>,
        day: LocalDate = LocalDate.now(),
        radio: suspend (Track) -> List<Track>,
    ): FriendMix {
        val key = "$day|$friendUid"
        return synchronized(lock) {
            today[key]?.let { return it }
            making[key]?.takeIf { it.isActive }
                ?: scope.async { make(repository, key, day, theirs, radio) }.also { making[key] = it }
        }.await()
    }

    private suspend fun make(
        repository: MusicRepository,
        key: String,
        day: LocalDate,
        theirs: List<Track>,
        radio: suspend (Track) -> List<Track>,
    ): FriendMix {
        val mine = repository.topPlayedTracks(30)
        val disliked = repository.dislikedTracks.value.map { songIdentity(it) }.toSet()
        // The same day gives the same order, whenever the mix is opened.
        val seed = key.hashCode()
        val radios = coroutineScope {
            friendMixSeeds(mine, theirs, Random(seed)).map { async { radio(it) } }.awaitAll()
        }
        val mix = buildFriendMix(mine, theirs, radios, Random(seed)) { track ->
            repository.isDisliked(track.id) || songIdentity(track) in disliked
        }
        // Without a connection the radios are empty: the short mix is not kept for the day.
        val job = coroutineContext
        synchronized(lock) {
            job.ensureActive()
            making.remove(key)
            if (radios.any { it.isNotEmpty() }) {
                today.keys.removeAll { !it.startsWith("$day|") }
                today[key] = mix
            }
        }
        return mix
    }

    /** The account changed: the mixes were someone else's. */
    fun clear() = synchronized(lock) {
        making.values.forEach { it.cancel() }
        making.clear()
        today.clear()
    }
}
