package org.sonora.android.api.lyrics

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.sonora.android.api.lyrics.sources.LyricsProviderState
import org.sonora.android.api.lyrics.sources.LyricsSource
import org.sonora.android.api.lyrics.sources.SourceBini
import org.sonora.android.api.lyrics.sources.SourceHttp
import org.sonora.android.api.lyrics.sources.SourceQuery
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

class LyricsRepositoryTest {

    /** A lyrics service: "/slow" never answers, "/none" has nothing, "/busy" refuses. */
    private val server = ServerSocket(0)
    private val open = ConcurrentHashMap.newKeySet<Socket>()
    private val base = "http://127.0.0.1:${server.localPort}"
    private val states = ConcurrentHashMap<LyricsSource, LyricsProviderState>()

    @Before
    fun serve() {
        LyricsRepository.forgetFailures()
        thread(isDaemon = true) {
            while (true) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                open += socket
                thread(isDaemon = true) {
                    val input = socket.getInputStream().bufferedReader()
                    val path = input.readLine().orEmpty().split(' ').getOrElse(1) { "" }
                    while (!input.readLine().isNullOrEmpty()) Unit
                    val reply = when (path) {
                        "/slow" -> return@thread
                        "/none" -> "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        "/busy" -> "HTTP/1.1 503 Busy\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        else -> "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}"
                    }
                    socket.getOutputStream().write(reply.toByteArray())
                    socket.close()
                }
            }
        }
    }

    @After
    fun stop() {
        server.close()
        open.forEach { it.close() }
        LyricsRepository.forgetFailures()
    }

    private fun lookup(
        vararg order: LyricsSource,
        wordsFirst: Boolean = false,
        limitMs: Long = 15_000,
        fetcher: suspend (LyricsSource, SourceQuery, SourceBini.Hit?) -> LyricsHit?,
    ) = runBlocking {
        LyricsRepository.lookup(
            title = "Song", artist = "Artist", album = null, durationMs = 200_000,
            sources = order.toSet(), order = order.toList(), prioritizeSyllableSync = wordsFirst,
            onState = { source, state -> states[source] = state }, timeLimitMs = limitMs, fetcher = fetcher,
        )
    }

    private fun lines(source: LyricsSource) =
        hit(source, Sheet.Synced(mutableListOf(SheetLine(1_000L, 2_000L, "hello"))))

    private fun hit(source: LyricsSource, sheet: Sheet) =
        LyricsHit(source.label, 0, sheet, false, "Song", "Artist", null, 200_000)

    @Test
    fun whatWasFoundIsNotLostWhenAnEarlierSourceNeverAnswers() {
        val result = lookup(LyricsSource.KUGOU, LyricsSource.LRCLIB, limitMs = 700) { source, _, _ ->
            if (source == LyricsSource.KUGOU) awaitCancellation() else lines(source)
        }
        assertEquals(LyricsSource.LRCLIB, result?.source)
        assertEquals(LyricsProviderState.FAILED, states[LyricsSource.KUGOU])
    }

    @Test
    fun theLyricsAreShownWithoutWaitingForTheOthersRequests() {
        val started = System.nanoTime()
        val result = lookup(LyricsSource.LRC_RED, LyricsSource.UNISON) { source, _, _ ->
            if (source == LyricsSource.LRC_RED) lines(source) else SourceHttp.get("$base/slow").let { null }
        }
        val tookMs = (System.nanoTime() - started) / 1_000_000
        assertEquals(LyricsSource.LRC_RED, result?.source)
        assertTrue("took $tookMs ms", tookMs < 3_000)
        assertEquals(LyricsProviderState.SKIPPED, states[LyricsSource.UNISON])
    }

    @Test
    fun nobodyAnsweringIsNotAnAbsenceOfLyrics() {
        server.close()
        try {
            lookup(LyricsSource.LRC_RED, LyricsSource.LRCLIB, LyricsSource.GENIUS) { source, _, _ ->
                assertTrue("asked again without a network", source != LyricsSource.GENIUS)
                SourceHttp.get("$base/none").let { null }
            }
            fail("taken for a song without lyrics")
        } catch (_: LyricsRepository.Unreachable) {
        }
        assertEquals(LyricsProviderState.FAILED, states[LyricsSource.LRC_RED])
        assertEquals(LyricsProviderState.FAILED, states[LyricsSource.LRCLIB])
    }

    @Test
    fun aRefusalIsNoAnswerEither() {
        val nothing = lookup(LyricsSource.LRC_RED, LyricsSource.LRCLIB) { source, _, _ ->
            SourceHttp.get(if (source == LyricsSource.LRC_RED) "$base/busy" else "$base/none").let { null }
        }
        // One of the two said it has nothing.
        assertNull(nothing)
        assertEquals(LyricsProviderState.FAILED, states[LyricsSource.LRC_RED])
        assertEquals(LyricsProviderState.NOT_FOUND, states[LyricsSource.LRCLIB])
    }

    @Test
    fun linesWithTheirTimesComeBeforePlainText() {
        val result = lookup(LyricsSource.YOUTUBE_MUSIC, LyricsSource.LRCLIB, wordsFirst = true) { source, _, _ ->
            if (source == LyricsSource.LRCLIB) lines(source) else hit(source, Sheet.Plain("hello"))
        }
        assertEquals(LyricsSource.LRCLIB, result?.source)
    }

    @Test
    fun aServiceThatKeepsFailingRestsWhileOthersAnswer() {
        val asked = mutableListOf<LyricsSource>()
        fun song() = lookup(LyricsSource.UNISON, LyricsSource.LRCLIB) { source, _, _ ->
            synchronized(asked) { asked += source }
            if (source == LyricsSource.LRCLIB) SourceHttp.get("$base/ok") else SourceHttp.get("$base/busy")
            if (source == LyricsSource.LRCLIB) lines(source) else null
        }
        repeat(2) { song() }
        assertEquals(2, asked.count { it == LyricsSource.UNISON })
        assertEquals(LyricsSource.LRCLIB, song()?.source)
        assertEquals(2, asked.count { it == LyricsSource.UNISON })
        assertEquals(LyricsProviderState.SKIPPED, states[LyricsSource.UNISON])
        // Asked again when it is the only one, and on another network.
        lookup(LyricsSource.UNISON) { source, _, _ -> synchronized(asked) { asked += source }; null }
        assertEquals(3, asked.count { it == LyricsSource.UNISON })
        LyricsRepository.forgetFailures()
        song()
        assertEquals(4, asked.count { it == LyricsSource.UNISON })
    }

    @Test
    fun withoutANetworkNobodyIsPutToRest() {
        fun offline() = runCatching {
            lookup(LyricsSource.UNISON, LyricsSource.LRCLIB) { _, _, _ -> SourceHttp.get("http://127.0.0.1:1/").let { null } }
        }
        repeat(3) { assertTrue(offline().exceptionOrNull() is LyricsRepository.Unreachable) }
        val back = lookup(LyricsSource.UNISON, LyricsSource.LRCLIB) { source, _, _ -> lines(source) }
        assertEquals(LyricsSource.UNISON, back?.source)
    }
}
