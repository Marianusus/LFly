package org.sonora.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonora.android.api.WordTiming

class LyricFillTest {
    @Test
    fun `the fill runs from before the word to past its end, quickly first`() {
        assertEquals(0f, LyricFill.progress(1_000, 2_000, 900), 0f)
        assertEquals(1f, LyricFill.progress(1_000, 2_000, 2_000), 0f)
        val half = LyricFill.progress(1_000, 2_000, 1_500)
        assertTrue("eased out: past the middle at half time", half > 0.8f && half < 1f)
        // The edge hides the fade left of the word at the start and right of it at the end.
        val fade = LyricFill.fade(100f, 40f)
        assertEquals(-fade, LyricFill.edge(0f, 100f, fade), 0.001f)
        assertEquals(100f, LyricFill.edge(1f, 100f, fade), 0.001f)
    }

    @Test
    fun `a short word keeps a soft edge`() {
        assertEquals(40f * LyricFill.FADE_MIN_EM, LyricFill.fade(20f, 40f), 0.001f)
        assertEquals(300f * LyricFill.FADE_SHARE, LyricFill.fade(300f, 40f), 0.001f)
    }

    @Test
    fun `a word lifts as it starts and settles after it ends`() {
        assertEquals(0f, LyricFill.lift(1_000, 1_400, 1_000), 0f)
        assertEquals(1f, LyricFill.lift(1_000, 1_400, 1_300), 0.001f)
        assertEquals(1f, LyricFill.lift(1_000, 1_400, 1_600), 0.001f) // held just past the end
        assertEquals(0f, LyricFill.lift(1_000, 1_400, 2_200), 0.001f)
        assertEquals(0f, LyricFill.lift(1_000, 1_400, Long.MAX_VALUE), 0f) // a line not followed
        val falling = LyricFill.lift(1_000, 1_400, 1_910)
        assertTrue(falling > 0f && falling < 1f)
    }

    private fun words(vararg texts: String) = texts.mapIndexed { i, t -> WordTiming(t, i * 100L, i * 100L + 100L) }

    @Test
    fun `the first letter says which way a text is read`() {
        assertEquals(true, readFromRight("حبيبي يا نور العين"))
        assertEquals(true, readFromRight("… שלום"))
        assertEquals(true, readFromRight("\u06F1\u06F2 دلم"))
        assertEquals(false, readFromRight("Nel blu dipinto di blu"))
        assertEquals(false, readFromRight("さくら"))
        assertEquals(null, readFromRight("99 …"))
        assertEquals(null, readFromRight(""))
    }

    @Test
    fun `English words inside an Arabic line keep their own order`() {
        val line = words("يلا", "let's", "go", "2", "night", "يا", "حبيبي", "!")
        val runs = lyricRuns(line, lineFromRight = true)
        assertEquals(listOf(true, false, true), runs.map { it.fromRight })
        assertEquals(listOf("let's", "go", "2", "night"), runs[1].words.map { it.text })
        assertEquals(line, runs.flatMap { it.words })
    }

    @Test
    fun `a line of one language is one run`() {
        assertEquals(1, lyricRuns(words("Volare,", "oh", "–", "oh"), lineFromRight = false).size)
        assertEquals(1, lyricRuns(words("♪", "حبيبي", "3"), lineFromRight = true).size)
        assertTrue(lyricRuns(emptyList(), lineFromRight = false).isEmpty())
    }
}
