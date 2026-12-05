package org.sonora.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BloomSweepTest {
    // Three words of 100 px on one row, sung 0-1 s, 1-2 s, 2-3 s; a fade of 20 px.
    private val starts = longArrayOf(0, 1_000, 2_000)
    private val ends = longArrayOf(1_000, 2_000, 3_000)
    private val x = floatArrayOf(0f, 100f, 200f)
    private val w = floatArrayOf(100f, 100f, 100f)
    private val rowStart = booleanArrayOf(true, false, false)
    private val rowEnd = booleanArrayOf(false, false, true)
    private val reach = floatArrayOf(0.25f, 0.25f, 1f)

    private fun edgesAt(ms: Long) = FloatArray(3).also {
        BloomSweep.edges(starts, ends, x, w, rowStart, rowEnd, reach, 20f, ms, it)
    }

    @Test
    fun theEdgeRunsOnFromWordToWordWithoutJumping() {
        var last = Float.NEGATIVE_INFINITY
        for (ms in 10L..2_990L step 10L) {
            val e = edgesAt(ms)
            val current = e.max()
            assertTrue("the light never goes back ($ms ms)", current >= last)
            if (last != Float.NEGATIVE_INFINITY) assertTrue("no jump at $ms ms: ${current - last}", current - last < 2f)
            last = current
        }
    }

    @Test
    fun aWordToComeIsLitOnlyByTheOnesBefore() {
        val e = edgesAt(500)
        assertEquals(e[0], e[1], 0f)
        assertEquals(e[0], e[2], 0f)
        assertTrue(e[0] < 100f)
    }

    @Test
    fun theRowEndLightsUpTheRestOfTheRow() {
        val e = edgesAt(3_600)
        assertTrue(e[2] >= 300f + 10f - 0.01f)
    }
}
