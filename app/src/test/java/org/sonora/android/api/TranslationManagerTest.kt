package org.sonora.android.api

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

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

    /** Google Translate that never leaves this computer: every line comes back between brackets. */
    private fun translator(before: () -> Unit = {}): Pair<OkHttpClient, AtomicInteger> {
        val asked = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            asked.incrementAndGet()
            before()
            val text = chain.request().url.queryParameter("q").orEmpty()
            val answer = JsonArray().apply {
                add(JsonArray().apply { add(JsonArray().apply { add(text.lines().joinToString("\n") { "[$it]" }); add(text) }) })
                add(JsonNull.INSTANCE)
                add("en")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(answer.toString().toResponseBody()).build()
        }.build()
        return client to asked
    }

    @Test
    fun savedTranslation_keepsTheTimesOfTheWords() = runBlocking {
        val dir = Files.createTempDirectory("lfly-translations-words").toFile()
        val (client, asked) = translator()
        val manager = TranslationManager(dir, online = { true }, http = client)
        val plain = listOf(LyricLine(0L, "Hello there"), LyricLine(1500L, "World"))
        assertEquals(listOf("[Hello there]", "[World]"), manager.translateLines("a", plain, "it").map { it.translation })
        assertEquals(1, asked.get())

        // The same lyrics again, this time from a source that times every word.
        val timed = plain.map { it.copy(wordTimings = listOf(WordTiming(it.text, it.timeMs, it.timeMs + 400))) }
        val again = manager.translateLines("a", timed, "it")
        assertEquals(timed.map { it.wordTimings }, again.map { it.wordTimings })
        assertEquals(listOf("[Hello there]", "[World]"), again.map { it.translation })
        assertEquals(1, asked.get())
        dir.deleteRecursively()
        Unit
    }

    @Test
    fun withoutAConnection_itSaysSoAtOnce() = runBlocking {
        val (client, asked) = translator()
        val lines = listOf(LyricLine(0L, "Hello there"))
        val outcome = TranslationManager(online = { false }, http = client).translateLinesWithStatus("a", lines, "it")
        assertEquals(TranslationOutcome(lines, TranslationStatus.FAILED), outcome)
        assertEquals(0, asked.get())
    }

    @Test
    fun whenTheSongChanges_theRestIsNotAsked() = runBlocking {
        val lines = List(60) { LyricLine(it * 1000L, "A line of a very long song, number $it, that goes on and on for a while") }
        val batches = TranslationManager.buildBatches(lines).size
        assertTrue(batches > 2)
        var song: Job? = null
        val (client, asked) = translator(before = { song?.cancel() })
        song = launch(start = CoroutineStart.LAZY) {
            TranslationManager(online = { true }, http = client).translateLines("a", lines, "it")
        }
        song.join()
        assertEquals(1, asked.get())
    }
}
