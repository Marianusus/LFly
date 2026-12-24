package org.sonora.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsClockTest {
    private val frame = 16_666_667L

    @Test
    fun reportsSlightlyOffNeverMakeItRunBackwards() {
        val clock = LyricsClock(10_000L)
        var t = 1_000_000_000L
        clock.frame(t)
        var last = clock.positionMs
        repeat(600) { k ->
            t += frame
            // Every 15 frames a report 40 ms behind or ahead of the frames.
            if (k % 15 == 0) clock.sample(clock.positionMs + if (k % 30 == 0) -40L else 40L)
            val now = clock.frame(t)
            assertTrue("went back at frame $k: $now < $last", now >= last)
            assertTrue("a step of ${now - last} ms at frame $k", now - last <= 40L)
            last = now
        }
    }

    @Test
    fun aSmallDifferenceIsFoldedIn() {
        val clock = LyricsClock(0L)
        var t = 1L
        clock.frame(t)
        clock.sample(100L)
        repeat(120) { t += frame; clock.frame(t) } // 2 s
        assertEquals(2_100.0, clock.positionMs.toDouble(), 10.0)
    }

    @Test
    fun aSeekJumps() {
        val clock = LyricsClock(5_000L)
        clock.frame(1L)
        clock.sample(60_000L)
        assertEquals(60_000L, clock.positionMs)
    }

    @Test
    fun aPauseIsNotCounted() {
        val clock = LyricsClock(1_000L)
        clock.frame(1_000_000L)
        clock.hold()
        clock.frame(5_000_000_000L)
        assertEquals(1_000L, clock.positionMs)
    }

    /** The player reports 4 times a second where the song is; the frames count in between. */
    private fun furthestOff(speed: Float): Long {
        val clock = LyricsClock(0L)
        var t = 1L
        clock.frame(t, speed)
        var worst = 0L
        for (k in 1..600) {
            t += frame
            val real = (k * frame / 1e6 * speed).toLong()
            if (k % 15 == 0) clock.sample(real)
            val shown = clock.frame(t, speed)
            if (k > 120) worst = maxOf(worst, kotlin.math.abs(real - shown))
        }
        return worst
    }

    @Test
    fun aSongPlayedFasterOrSlowerIsFollowedAtItsOwnSpeed() {
        for (speed in listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)) {
            val off = furthestOff(speed)
            assertTrue("at ${speed}x the lyrics are $off ms off", off <= 40L)
        }
    }
}
