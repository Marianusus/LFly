package org.sonora.android.api.lyrics

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import org.sonora.android.api.lyrics.sources.LyricsDocuments
import org.sonora.android.api.lyrics.sources.LyricsFetchers
import org.sonora.android.api.lyrics.sources.LyricsProviderState
import org.sonora.android.api.lyrics.sources.LyricsSource
import org.sonora.android.api.lyrics.sources.SourceAnswer
import org.sonora.android.api.lyrics.sources.SourceBini
import org.sonora.android.api.lyrics.sources.SourceQuery
import org.sonora.android.api.lyrics.sources.SourceRests
import java.io.IOException
import kotlin.coroutines.coroutineContext

/**
 * Fetches lyrics from every enabled source, in the listener's priority order.
 *
 * Ported from BitChord (GPLv3): all sources race, answers are consumed in order,
 * a syllable-synced answer wins when requested, and Genius is only started when
 * every synced source has missed.
 */
object LyricsRepository {

    private const val IDENTIFY_TIMEOUT_MS = 2_500L
    private const val TOTAL_TIMEOUT_MS = 15_000L
    private const val ISRC_CACHE_SIZE = 100

    data class Result(
        val source: LyricsSource,
        val hit: LyricsHit,
    )

    /** No source could be asked: there may well be lyrics. */
    class Unreachable : IOException("No lyrics source answered")

    private val isrcCache = object : LinkedHashMap<String, SourceBini.Hit>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SourceBini.Hit>?): Boolean =
            size > ISRC_CACHE_SIZE
    }

    private val rests = SourceRests()

    /** One source being asked. */
    private class Racer(val source: LyricsSource, val answer: SourceAnswer, val job: Deferred<Result?>) {
        /** Waited for until the time was up. */
        var late = false
    }

    /** The best answer of the listener's [sources]; null when none has any, [Unreachable] when nobody could be asked. */
    suspend fun lookup(
        title: String,
        artist: String,
        album: String?,
        durationMs: Long,
        videoId: String? = null,
        sources: Set<LyricsSource> = LyricsSource.offered.toSet(),
        order: List<LyricsSource> = LyricsSource.entries,
        prioritizeSyllableSync: Boolean = false,
        apiKey: String? = null,
        isrc: String? = null,
        onState: ((LyricsSource, LyricsProviderState) -> Unit)? = null,
        timeLimitMs: Long = TOTAL_TIMEOUT_MS,
        fetcher: suspend (LyricsSource, SourceQuery, SourceBini.Hit?) -> LyricsHit? =
            { source, query, bini -> LyricsFetchers.fetch(source, query, bini) },
    ): Result? {
        val enabled = LyricsSource.ordered(order)
            .filter { it in sources && !it.hidden }
        if (enabled.isEmpty()) return null
        val sequence = enabled.filterNot { rests.resting(it) }.ifEmpty { enabled }
        (enabled - sequence.toSet()).forEach { onState?.invoke(it, LyricsProviderState.SKIPPED) }

        val cleanTitle = LyricsText.cleanTitle(title).ifBlank { title }
        val cleanArtist = LyricsText.cleanArtist(artist).ifBlank { artist }
        val known = isrc?.takeIf { it.isNotBlank() }
        val cached = videoId?.let { synchronized(isrcCache) { isrcCache[it] } }

        var identity: SourceBini.Hit? = cached
        if (identity == null && LyricsSource.BINI_LYRICS in sequence) {
            val seed = SourceQuery(
                title = cleanTitle,
                artist = cleanArtist,
                album = album,
                durationMs = durationMs,
                videoId = videoId,
                isrc = known,
                apiKey = apiKey,
            )
            identity = withTimeoutOrNull(IDENTIFY_TIMEOUT_MS) {
                runCatching { SourceBini.identify(seed) }.getOrNull()
            }
            if (identity != null && videoId != null) {
                identity?.let { matched ->
                    synchronized(isrcCache) { isrcCache[videoId] = matched }
                }
            }
        }

        val recording = identity?.isrc?.takeIf { it.isNotBlank() } ?: known
        // Not the caller's children: the winner is shown at once, a request that does not stop
        // when told to ends on its own.
        val race = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val documents = LyricsDocuments(race)
        val query = SourceQuery(
            title = cleanTitle,
            artist = cleanArtist,
            album = album,
            durationMs = durationMs,
            videoId = videoId,
            isrc = recording,
            apiKey = apiKey,
            documents = documents,
        )
        val rankQuery = LyricsQuery(
            title = cleanTitle,
            artist = cleanArtist,
            album = album,
            durationMs = durationMs,
        )

        suspend fun ask(source: LyricsSource, answer: SourceAnswer): Result? {
            onState?.invoke(source, LyricsProviderState.FETCHING)
            if (source.requiresKey && apiKey.isNullOrBlank()) {
                onState?.invoke(source, LyricsProviderState.REQUIRES_KEY)
                return null
            }
            val hit = try {
                fetcher(source, query, identity)
                    ?.takeIf {
                        source == LyricsSource.YOUTUBE_MUSIC ||
                            source == LyricsSource.YOUTUBE_TRANSCRIPT ||
                            LyricsRank.eligible(rankQuery, it)
                    }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                answer.reached = false
                null
            } catch (_: Throwable) {
                null
            }
            // Beaten while it was asking: its state is not of this lookup any more.
            coroutineContext.ensureActive()
            onState?.invoke(
                source,
                when {
                    hit != null -> LyricsProviderState.FOUND
                    answer.reached == false -> LyricsProviderState.FAILED
                    else -> LyricsProviderState.NOT_FOUND
                },
            )
            return hit?.let { Result(source, it) }
        }

        val racers = mutableListOf<Racer>()
        fun start(source: LyricsSource): Racer {
            val answer = SourceAnswer()
            return Racer(source, answer, race.async(answer) { ask(source, answer) }).also(racers::add)
        }

        /** What [racer] found; null too when it has not answered by [untilMs]: only the answers in by then count. */
        suspend fun read(racer: Racer, untilMs: Long): Result? {
            if (!racer.job.isCompleted) withTimeoutOrNull(untilMs - nowMs()) { racer.job.join() }
            if (racer.job.isCompleted) return runCatching { racer.job.await() }.getOrNull()
            racer.late = true
            racer.answer.reached = false
            return null
        }

        sequence.filter { it != LyricsSource.GENIUS }.forEach(::start)
        try {
            val deadline = nowMs() + timeLimitMs
            var fallback: Result? = null
            var syncedFound = false
            for (racer in racers) {
                val found = read(racer, deadline) ?: continue
                val synced = found.hit.lyrics.synced()
                if (found.hit.lyrics.worded() || synced && !prioritizeSyllableSync) return found
                // The first in the listener's order, but lines with their times before plain text.
                if (fallback == null || synced && !syncedFound) fallback = found
                if (synced) syncedFound = true
            }
            if (LyricsSource.GENIUS in sequence) {
                if (syncedFound || racers.silent()) {
                    onState?.invoke(LyricsSource.GENIUS, LyricsProviderState.SKIPPED)
                } else {
                    read(start(LyricsSource.GENIUS), nowMs() + timeLimitMs)?.let { return it }
                }
            }
            if (fallback == null && racers.silent()) throw Unreachable()
            return fallback
        } finally {
            val unfinished = racers.filterNot { it.job.isCompleted }
            race.cancel()
            documents.cancel()
            // A lookup given up halfway (another song plays) has nothing to say any more.
            if (coroutineContext.isActive) {
                unfinished.forEach {
                    onState?.invoke(it.source, if (it.late) LyricsProviderState.FAILED else LyricsProviderState.SKIPPED)
                }
                if (racers.any { it.answer.reached == true }) {
                    racers.filter { it.late || it !in unfinished }
                        .forEach { racer -> racer.answer.reached?.let { rests.note(racer.source, it) } }
                }
            }
        }
    }

    /** Whoever was asked could not be reached. */
    private fun List<Racer>.silent(): Boolean =
        mapNotNull { it.answer.reached }.let { asked -> asked.isNotEmpty() && asked.none { it } }

    private fun nowMs() = System.nanoTime() / 1_000_000

    fun clearIsrcCache() {
        synchronized(isrcCache) { isrcCache.clear() }
    }

    /** Asks again the services set aside: the phone is on another network. */
    fun forgetFailures() = rests.clear()
}
