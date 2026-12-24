package org.sonora.android.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Texts of the chat are cut at a limit without leaving half an emoji behind. */
class WholeCharactersTest {
    @Test fun `a text within the limit stays as it is`() {
        assertEquals("ciao", "ciao".upTo(4))
        assertEquals("", "".upTo(4))
        assertEquals("🎧", "🎧".upTo(2))
    }

    @Test fun `a longer text is cut at the limit`() {
        assertEquals("ciao", "ciao a tutti".upTo(4))
        assertEquals("", "ciao".upTo(0))
    }

    @Test fun `an emoji that does not fit is left out whole`() {
        // Each of these takes two chars: a cut in between leaves a character nobody can show.
        assertEquals("ab", "ab🎧cd".upTo(3))
        assertEquals("ab🎧", "ab🎧cd".upTo(4))
        val note = "🎶".repeat(40).upTo(61)
        assertEquals(60, note.length)
        assertFalse(note.last().isHighSurrogate())
    }

    @Test fun `a letter keeps its accent`() {
        // "e" followed by a combining accent is one letter for who reads.
        assertEquals("caff", "caffe\u0300 nero".upTo(5))
        assertEquals("caffe\u0300", "caffe\u0300 nero".upTo(6))
    }

    @Test fun `the letter shown for a name without a picture`() {
        assertEquals("G", "giulia".initial())
        assertEquals("A", "  anna".initial())
        assertEquals("🎧", "🎧 dj".initial())
        assertEquals("", "   ".initial())
    }
}
