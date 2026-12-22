package org.sonora.android.api

import java.io.IOException

/** The source answered, it just does not have the song: nothing is wrong with it, so it earns no pause. */
class NoMatchException(message: String) : IOException(message)

/**
 * What is left alone for a while after failing: an instance, a whole source, YouTube's player.
 * When a pause ends one caller tries again while the others still find it paused; if that fails too
 * the next pause is twice as long, up to [maxMs].
 */
internal class Pauses<K : Any>(private val maxMs: Long, private val clock: () -> Long) {

    private class Pause(val since: Long, val until: Long, val lengthMs: Long, var trying: Boolean = false)

    private val pauses = HashMap<K, Pause>()

    @Synchronized
    fun isPaused(key: K): Boolean = pauses[key]?.let { it.trying || it.until > clock() } ?: false

    /**
     * True when [key] may be asked now. After a pause only one caller is let in, until it reports
     * with [start] or [end], or gives its turn back with [giveBack].
     */
    @Synchronized
    fun enter(key: K, evenIfPaused: Boolean = false): Boolean {
        val pause = pauses[key] ?: return true
        if (pause.trying || (!evenIfPaused && pause.until > clock())) return false
        pause.trying = true
        return true
    }

    /** The one let in by [enter] was cancelled before it had an answer: the next caller may try. */
    @Synchronized
    fun giveBack(key: K) {
        pauses[key]?.trying = false
    }

    @Synchronized
    fun start(key: K, lengthMs: Long) {
        val now = clock()
        val last = pauses[key]
        val length = when {
            last == null -> lengthMs
            last.trying || last.until <= now -> maxOf(lengthMs, minOf(last.lengthMs * 2, maxMs))
            // Someone who was already asking when the pause began: it does not grow for that.
            else -> maxOf(lengthMs, last.lengthMs)
        }
        pauses[key] = Pause(since = now, until = now + length, lengthMs = length)
    }

    @Synchronized
    fun end(key: K) {
        pauses.remove(key)
    }

    @Synchronized
    fun clear() = pauses.clear()

    /** [keys] with the one paused longest first. */
    @Synchronized
    fun longestPausedFirst(keys: List<K>): List<K> = keys.sortedBy { pauses[it]?.since ?: 0L }

    /** Those of [keys] that are not paused; when all are, only the one paused longest. */
    @Synchronized
    fun available(keys: List<K>): List<K> =
        keys.filterNot { isPaused(it) }.ifEmpty { longestPausedFirst(keys).take(1) }
}
