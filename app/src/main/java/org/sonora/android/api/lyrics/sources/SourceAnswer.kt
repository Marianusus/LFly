package org.sonora.android.api.lyrics.sources

import org.sonora.android.api.HttpStatusException
import java.util.EnumMap
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * Whether the service one source asks is answering. A song it does not have is an answer; no
 * network, a time-out or a refusal says nothing about the song. The last request decides: a
 * search that worked does not count when the document it led to never came.
 */
internal class SourceAnswer : AbstractCoroutineContextElement(SourceAnswer) {
    companion object Key : CoroutineContext.Key<SourceAnswer>

    /** Null while nothing was asked. */
    @Volatile
    var reached: Boolean? = null
}

/** Notes, for the source that is asking, whether its service answered. */
internal suspend fun noteAnswer(reached: Boolean) {
    coroutineContext[SourceAnswer]?.reached = reached
}

/** True when [failure] still is an answer about the song: there is nothing there. */
internal fun saysNothingThere(failure: Throwable?): Boolean =
    failure is HttpStatusException && (failure.code == 404 || failure.code == 410)

/**
 * Lets a service that failed twice in a row, while others answered, rest for a while: each song
 * would wait for it, as the answers are read in the listener's order.
 */
internal class SourceRests(private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private class Failures(val count: Int, val atMs: Long)

    private val failures = EnumMap<LyricsSource, Failures>(LyricsSource::class.java)

    @Synchronized
    fun resting(source: LyricsSource): Boolean {
        val last = failures[source] ?: return false
        return last.count >= LIMIT && nowMs() - last.atMs < REST_MS
    }

    @Synchronized
    fun note(source: LyricsSource, reached: Boolean) {
        if (reached) failures.remove(source) else failures[source] = Failures((failures[source]?.count ?: 0) + 1, nowMs())
    }

    @Synchronized
    fun clear() = failures.clear()

    private companion object {
        const val LIMIT = 2
        const val REST_MS = 10 * 60_000L
    }
}
