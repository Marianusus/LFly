package org.sonora.android.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class TranslationManagerTest {

    @Test
    fun shouldTranslate_sameLanguage_returnsFalse() {
        assertFalse(TranslationManager.shouldTranslate("it", "it"))
        assertFalse(TranslationManager.shouldTranslate("EN", "en"))
        assertFalse(TranslationManager.shouldTranslate("it-IT", "it"))
    }

    @Test
    fun shouldTranslate_differentLanguage_returnsTrue() {
        assertTrue(TranslationManager.shouldTranslate("en", "it"))
        assertTrue(TranslationManager.shouldTranslate("fr", "it"))
        assertTrue(TranslationManager.shouldTranslate("ro", "it"))
    }

    @Test
    fun shouldTranslate_undeterminedOrBlank_returnsFalse() {
        assertFalse(TranslationManager.shouldTranslate("und", "it"))
        assertFalse(TranslationManager.shouldTranslate("", "it"))
        assertFalse(TranslationManager.shouldTranslate("en", ""))
    }

    @Test
    fun cache_writeThenRead_roundTripsTranslatedLines() {
        val dir = Files.createTempDirectory("sonora-translations").toFile()
        val cache = TranslationCache(dir)
        val lines = listOf(
            LyricLine(timeMs = 0L, text = "Hello", translation = "Ciao"),
            LyricLine(timeMs = 1500L, text = "World", translation = null)
        )

        cache.write("lyrics-42|it", lines)
        val read = cache.read("lyrics-42|it")

        assertEquals(lines, read)
    }

    @Test
    fun cache_doesNotPersistOrReturnAllNullTranslations() {
        val dir = Files.createTempDirectory("sonora-translations-poison").toFile()
        val cache = TranslationCache(dir)
        val untranslated = listOf(
            LyricLine(timeMs = 0L, text = "Hello", translation = null),
            LyricLine(timeMs = 1500L, text = "World", translation = null)
        )

        cache.write("lyrics-bad|it", untranslated)
        assertNull(cache.read("lyrics-bad|it"))
    }

    @Test
    fun cache_missingKey_returnsNull() {
        val dir = Files.createTempDirectory("sonora-translations-empty").toFile()
        val cache = TranslationCache(dir)
        assertNull(cache.read("does-not-exist|it"))
    }

    @Test
    fun parseGtxResponse_extractsMultiSegmentTranslationAndDetectedLang() {
        val payload = """[[["Ciao mondo\n","Hello world\n",null,null,10],["Come stai","How are you",null,null,10]],null,"en"]"""
        val parsed = TranslationManager.parseGtxResponse(payload)
        assertEquals("Ciao mondo\nCome stai" to "en", parsed)
    }

    @Test
    fun buildBatches_skipsBlankLinesAndSplitsByCharBudget() {
        val lines = listOf(
            LyricLine(0L, "First line"),
            LyricLine(1000L, "   "),
            LyricLine(2000L, "Second line"),
            LyricLine(3000L, "Third line"),
        )
        val batches = TranslationManager.buildBatches(lines, maxChars = 15)
        assertEquals(listOf(listOf(0), listOf(2), listOf(3)), batches)
    }
}
