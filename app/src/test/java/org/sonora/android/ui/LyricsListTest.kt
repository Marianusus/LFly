package org.sonora.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.sonora.android.api.LyricLine

/** Which row of the lyrics page the sung line is on, and when the page belongs to another song. */
class LyricsListTest {
    private fun lines(vararg at: Long) = at.map { LyricLine(it, "riga $it") }

    @Test
    fun `a song that starts at once has its first line on the first row`() {
        assertEquals(0, lyricsListIndex(lines(400, 5_000), 0))
        assertEquals(1, lyricsListIndex(lines(400, 5_000), 1))
        // Three seconds are not worth a row of dots.
        assertEquals(0, lyricsListIndex(lines(3_000, 5_000), 0))
    }

    @Test
    fun `after an intro the dots have the first row, and the line sung is one below`() {
        assertEquals(1, lyricsListIndex(lines(12_000, 16_000), 0))
        assertEquals(2, lyricsListIndex(lines(12_000, 16_000), 1))
    }

    @Test
    fun `before the first line there is no row to follow`() {
        assertNull(lyricsListIndex(lines(12_000, 16_000), -1))
        assertNull(lyricsListIndex(emptyList(), -1))
    }

    @Test
    fun `a translation that arrives leaves the page where it is, another song or source does not`() {
        val song = lines(12_000, 16_000)
        assertEquals(lyricsIdentity(song), lyricsIdentity(song.map { it.copy(translation = "line") }))
        assertNotEquals(lyricsIdentity(song), lyricsIdentity(lines(12_100, 16_000)))
        assertNotEquals(lyricsIdentity(song), lyricsIdentity(lines(12_000)))
        assertNotEquals(lyricsIdentity(song), lyricsIdentity(song.map { it.copy(text = "altro") }))
    }
}
