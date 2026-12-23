package org.sonora.android.playback.automix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class WaveformTest {
    private val rate = 22_050

    private fun tone(hz: Double, seconds: Double, level: Float = 0.5f) =
        FloatArray((rate * seconds).toInt()) { i -> (level * sin(2 * PI * hz * i / rate)).toFloat() }

    @Test
    fun aBassToneLandsInTheLowsAndAHighOneInTheHighs() {
        // One second of 60 Hz, then one second of 6 kHz.
        val wave = Waveform.compute(tone(60.0, 1.0) + tone(6_000.0, 1.0), rate, 0.0)
        assertNotNull(wave)
        wave!!
        assertTrue(wave.hasBands)
        val half = wave.levels.size / 2
        val lowFirst = wave.low!!.slice(2 until half - 2).average()
        val lowSecond = wave.low.slice(half + 2 until wave.levels.size - 2).average()
        val highFirst = wave.high!!.slice(2 until half - 2).average()
        val highSecond = wave.high.slice(half + 2 until wave.levels.size - 2).average()
        assertTrue("lows: $lowFirst then $lowSecond", lowFirst > 4 * lowSecond)
        assertTrue("highs: $highFirst then $highSecond", highSecond > 4 * highFirst)
    }

    @Test
    fun pointsFollowTheSongsClock() {
        val wave = Waveform.compute(tone(440.0, 3.0), rate, 12.0)!!
        assertEquals(Waveform.RATE, wave.rate, 0.5)
        assertEquals(12.0, wave.startSeconds, 0.0)
        assertEquals(15.0, wave.endSeconds, 0.1)
    }
}
