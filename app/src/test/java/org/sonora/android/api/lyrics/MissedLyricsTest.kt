package org.sonora.android.api.lyrics

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MissedLyricsTest {

    private val network = MutableStateFlow<Long?>(1L)
    private val playing = MutableStateFlow(true)

    /** The song's lyrics being waited for; [asked] once it is time to look for them again. */
    private inner class Wait(scope: TestScope, silent: Boolean, attempt: Int = 0) {
        var asked = false
        init {
            scope.backgroundScope.launch {
                MissedLyrics("song", silent, attempt).untilWorthAsking(network, playing)
                asked = true
            }
            scope.runCurrent()
        }
    }

    @Test
    fun askedAgainAsSoonAsThereIsANetwork() = runTest {
        network.value = null
        val wait = Wait(this, silent = false)
        advanceTimeBy(3_600_000)
        assertFalse("asked without a network", wait.asked)
        network.value = 2L
        runCurrent()
        assertTrue(wait.asked)
    }

    @Test
    fun whenNobodyAnsweredTimeIsEnoughAndNeverWithoutANetwork() = runTest {
        val wait = Wait(this, silent = true)
        advanceTimeBy(14_000)
        assertFalse(wait.asked)
        network.value = null
        advanceTimeBy(60_000)
        assertFalse("asked without a network", wait.asked)
        network.value = 1L
        runCurrent()
        assertTrue(wait.asked)
    }

    @Test
    fun aSongWithoutLyricsIsNotAskedForOverAndOver() = runTest {
        // Some source did answer: only another network may change that.
        val answered = Wait(this, silent = false)
        val lastTry = Wait(this, silent = true, attempt = MissedLyrics.PAUSES_MS.size)
        advanceTimeBy(24 * 3_600_000L)
        assertFalse(answered.asked)
        assertFalse(lastTry.asked)
        network.value = 2L
        runCurrent()
        assertTrue(answered.asked)
        assertTrue(lastTry.asked)
    }

    @Test
    fun aPausedSongWaitsUntilItPlays() = runTest {
        playing.value = false
        val wait = Wait(this, silent = true)
        advanceTimeBy(600_000)
        assertFalse(wait.asked)
        playing.value = true
        runCurrent()
        assertTrue(wait.asked)
    }
}
