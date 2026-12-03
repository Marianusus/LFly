package org.sonora.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpicyLineTest {

    @Test
    fun aLineWithoutWordTimesIsCutIntoWordsThatCoverItsTime() {
        val words = spreadLine("Te iubesc, și toată lumea știe", 1_000L, 5_000L)
        assertEquals(listOf("Te", "iubesc,", "și", "toată", "lumea", "știe"), words.map { it.text })
        assertEquals(1_000L, words.first().startMs)
        assertEquals(5_000L, words.last().endMs)
        assertTrue(words.zipWithNext().all { (a, b) -> a.endMs == b.startMs && a.startMs < a.endMs })
    }

    @Test
    fun aOneWordLineStaysWhole() {
        val words = spreadLine("Yeah", 0L, 800L)
        assertEquals(1, words.size)
        assertEquals(800L, words[0].endMs)
    }
}
