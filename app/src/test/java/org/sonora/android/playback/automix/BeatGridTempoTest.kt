package org.sonora.android.playback.automix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class BeatGridTempoTest {

    private fun grid(bpm: Double, seconds: Double, start: Double = 0.0): BeatGrid {
        val step = 60.0 / bpm
        val beats = generateSequence(start) { it + step }.takeWhile { it <= start + seconds }.toList().toDoubleArray()
        val downbeats = beats.filterIndexed { index, _ -> index % 4 == 0 }.toDoubleArray()
        return BeatGrid(beats, downbeats, bpm, 0.9)
    }

    @Test
    fun halfTempoWholeSongIsSplitToTheWindowTempo() {
        val whole = grid(84.0, 200.0)
        val tail = grid(168.0, 59.0, start = 140.0)
        val fixed = whole.atTempoOf(tail)!!
        assertEquals(168.0, fixed.bpm, 1e-9)
        assertEquals(whole.beats.size * 2 - 1, fixed.beats.size)
        // A bar of the fixed grid lasts four beats at the window tempo.
        assertEquals(4 * 60.0 / 168.0, fixed.downbeats[1] - fixed.downbeats[0], 1e-6)
        // Every tracked beat stays on the grid.
        assertEquals(whole.beats[3], fixed.beats[6], 1e-9)
    }

    @Test
    fun missedBeatStillSplitsEvenly() {
        val beats = doubleArrayOf(0.0, 1.0, 3.0, 4.0)
        val fixed = BeatGrid(beats, doubleArrayOf(0.0, 4.0), 60.0, 0.9).atTempoOf(grid(120.0, 10.0))!!
        assertEquals(listOf(0.0, 0.5, 1.0, 1.5, 2.0, 2.5, 3.0, 3.5, 4.0), fixed.beats.toList())
    }

    @Test
    fun sameTempoIsKeptAndDoubleIsUnsure() {
        val whole = grid(120.0, 100.0)
        assertSame(whole, whole.atTempoOf(grid(121.0, 30.0)))
        assertSame(whole, whole.atTempoOf(null))
        assertNull(grid(170.0, 100.0).atTempoOf(grid(85.0, 30.0)))
    }
}
