package org.sonora.android.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A real public TikTok page (the sample video of TikTok's embed docs), trimmed to its data. */
class TikTokAudioImporterTest {

    private val page = javaClass.classLoader!!.getResource("tiktok_page.html")!!.readText()

    @Test
    fun readsTheVideoFromItsPage() {
        val video = TikTokAudioImporter.parsePage(page)
        assertNotNull(video)
        video!!
        assertEquals("6718335390845095173", video.id)
        // An "original sound": the caption without hashtags names it, the creator is the artist.
        assertEquals("Scramble up ur name & I’ll try to guess it😍❤️", video.title)
        assertTrue(video.artist.isNotBlank())
        assertTrue(video.videoUrl!!.startsWith("https://"))
        assertTrue(video.musicUrl!!.startsWith("https://"))
    }

    @Test
    fun aPageWithoutDataIsNoVideo() {
        assertNull(TikTokAudioImporter.parsePage("<html><body>Not found</body></html>"))
    }

    @Test
    fun findsTheLinkInsideAShareMessage() {
        assertEquals(
            "https://vm.tiktok.com/ZMabc123/",
            TikTokAudioImporter.extractTikTokUrl("Guarda questo video! https://vm.tiktok.com/ZMabc123/ #fyp")
        )
        assertEquals(
            "https://www.tiktok.com/@scout2015/video/6718335390845095173",
            TikTokAudioImporter.extractTikTokUrl("https://www.tiktok.com/@scout2015/video/6718335390845095173")
        )
        assertNull(TikTokAudioImporter.extractTikTokUrl("https://youtube.com/watch?v=x"))
    }

    @Test
    fun theFileNameIsSafeAndMarked() {
        val name = TikTokAudioImporter.fileBaseName(
            TikTokVideo("123", "A/B: \"song\" - live", "Some - One", null, null, null)
        )
        assertEquals("Some – One - A B song – live [tt123]", name)
        assertEquals(2, name.split(" - ").size)
    }

    @Test
    fun aLongNameInAnyScriptFitsTheFileSystem() {
        for (letter in listOf("a", "ж", "愛", "😍")) {
            val name = TikTokAudioImporter.fileBaseName(
                TikTokVideo("7301234567890123456", letter.repeat(100), letter.repeat(100), null, null, null)
            )
            assertTrue(letter, "$name.m4a.part".toByteArray().size <= 255)
            assertTrue(letter, name.endsWith(" [tt7301234567890123456]"))
            // No half of an emoji is left, which could not be written as a name.
            assertEquals(name, String(name.toByteArray(), Charsets.UTF_8))
        }
        val odd = TikTokAudioImporter.fileBaseName(TikTokVideo("1", "a" + "😍".repeat(100), "B", null, null, null))
        assertEquals(odd, String(odd.toByteArray(), Charsets.UTF_8))
    }
}
