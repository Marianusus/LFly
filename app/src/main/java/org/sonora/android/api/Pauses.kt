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

    /** [firm]: a success does not end it before its time. */
    private class Pause(val since: Long, val until: Long, val lengthMs: Long, val firm: Boolean, var trying: Boolean = false)

    private val pauses = HashMap<K, Pause>()

    @Synchronized
    fun isPaused(key: K): Boolean = pauses[key]?.let { it.trying || it.until > clock() } ?: false

    /** True while the one caller let in after a pause has no answer yet. */
    @Synchronized
    fun isBeingTried(key: K): Boolean = pauses[key]?.trying ?: false

    /** True from the first failure until a success: also after the pause, while nobody has tried again. */
    @Synchronized
    fun isKnown(key: K): Boolean = key in pauses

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

    /** The one let in by [enter] was cancelled, but its request had gone out: the same pause again. */
    @Synchronized
    fun again(key: K) {
        val last = pauses[key] ?: return
        if (last.trying) pauses[key] = Pause(clock(), clock() + last.lengthMs, last.lengthMs, last.firm)
    }

    @Synchronized
    fun start(key: K, lengthMs: Long, firm: Boolean = false) {
        val now = clock()
        val last = pauses[key]
        val length = when {
            last == null -> lengthMs
            last.trying || last.until <= now -> maxOf(lengthMs, minOf(last.lengthMs * 2, maxMs))
            // Someone who was already asking when the pause began: it does not grow for that.
            else -> maxOf(lengthMs, last.lengthMs)
        }
        val stillFirm = last != null && last.firm && last.until > now
        pauses[key] = Pause(since = now, until = now + length, lengthMs = length, firm = firm || stillFirm)
    }

    @Synchronized
    fun end(key: K) {
        val pause = pauses[key] ?: return
        if (pause.firm && !pause.trying && pause.until > clock()) return
        pauses.remove(key)
    }

    @Synchronized
    fun clear() = pauses.clear()

    /** What kept them all from answering is over: every pause ends, but the firm ones. */
    @Synchronized
    fun endAll() = pauses.keys.toList().forEach { end(it) }

    /** [keys] with the one paused longest first; those someone is already trying come last. */
    @Synchronized
    fun longestPausedFirst(keys: List<K>): List<K> =
        keys.sortedWith(compareBy({ isBeingTried(it) }, { pauses[it]?.since ?: 0L }))

    /** Those of [keys] that are not paused; when all are, only the one paused longest. */
    @Synchronized
    fun available(keys: List<K>): List<K> =
        keys.filterNot { isPaused(it) }.ifEmpty { longestPausedFirst(keys).take(1) }
}
