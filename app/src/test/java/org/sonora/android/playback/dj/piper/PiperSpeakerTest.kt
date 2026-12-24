package org.sonora.android.playback.dj.piper

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiperSpeakerTest {

    /** Tried with the library's own desktop builds: 1.12.40 speaks a text, 2.0.1 gives no audio for it. */
    @Test
    fun `only the library's first series reads a text`() {
        assertTrue(PiperSpeaker.readsText("1.12.40"))
        assertTrue(PiperSpeaker.readsText("1.13.8"))
        assertFalse(PiperSpeaker.readsText("2.0.1"))
        assertFalse(PiperSpeaker.readsText("2.0.4"))
        assertFalse(PiperSpeaker.readsText("10.0.0"))
        assertFalse(PiperSpeaker.readsText(""))
    }

    /** Without the library (here there is none) nothing is offered nor downloaded, and nothing breaks. */
    @Test
    fun `without the library no voice can speak`() {
        assertFalse(PiperSpeaker.readsText)
    }
}
