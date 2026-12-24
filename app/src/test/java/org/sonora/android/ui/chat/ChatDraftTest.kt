package org.sonora.android.ui.chat

import androidx.compose.runtime.saveable.SaverScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is being written to a friend waits for them, whatever page is opened meanwhile. */
class ChatDraftTest {
    private val giulia = ChatDraft.of("giulia")
    private val luca = ChatDraft.of("luca")

    @After fun empty() {
        giulia.clear()
        luca.clear()
    }

    @Test fun `each friend has their own`() {
        giulia.text = "ci vediamo alle 8"
        giulia.photo = "data:image/jpeg;base64,AAAA"
        assertSame(giulia, ChatDraft.of("giulia"))
        assertEquals("ci vediamo alle 8", ChatDraft.of("giulia").text)
        assertNotSame(giulia, luca)
        assertEquals("", ChatDraft.of("luca").text)
        assertNull(ChatDraft.of("luca").photo)
    }

    @Test fun `sent, it is empty again`() {
        giulia.text = "ciao"
        giulia.photo = "data:image/jpeg;base64,AAAA"
        assertTrue(giulia.attached)
        giulia.clear()
        assertEquals("", giulia.text)
        assertFalse(giulia.attached)
    }

    @Test fun `the words come back after Android closed LFly`() {
        giulia.text = "a metà di una frase"
        val saver = ChatDraft.saver("giulia")
        val kept = with(saver) { SaverScope { true }.save(giulia) }!!
        giulia.clear()
        assertEquals("a metà di una frase", saver.restore(kept)!!.text)
    }

    @Test fun `what was saved does not take the place of newer words`() {
        giulia.text = "vecchio"
        val saver = ChatDraft.saver("giulia")
        val kept = with(saver) { SaverScope { true }.save(giulia) }!!
        giulia.text = "nuovo"
        assertEquals("nuovo", saver.restore(kept)!!.text)
    }
}
