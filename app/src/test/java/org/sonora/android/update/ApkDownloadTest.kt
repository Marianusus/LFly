package org.sonora.android.update

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class ApkDownloadTest {

    private lateinit var dir: File
    private val apk = ByteArray(300_000) { (it % 251).toByte() }
    private val target get() = File(dir, "LFly-2.0.apk")
    private val partial get() = File(dir, "LFly-2.0.apk.part")
    private val client = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build()

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("lfly-apk").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    /** One answer: a status line with its headers, then as many of its bytes as are sent before the connection drops. */
    private class Answer(val head: String, val body: ByteArray)

    private fun whole() = Answer("200 OK\r\nContent-Length: ${apk.size}", apk)
    private fun dropsAt(bytes: Int) = Answer("200 OK\r\nContent-Length: ${apk.size}", apk.copyOf(bytes))
    private fun restFrom(start: Int, end: Int = apk.size) =
        Answer("206 Partial Content\r\nContent-Length: ${apk.size - start}\r\nContent-Range: bytes $start-${apk.size - 1}/${apk.size}", apk.copyOfRange(start, end))

    /** Gives the [answers] in turn, one per connection; [ranges] hears the Range header of each request. */
    private fun serve(ranges: MutableList<String?>, vararg answers: Answer): String {
        val server = ServerSocket(0)
        thread(isDaemon = true) {
            server.use { socket ->
                for (answer in answers) {
                    socket.accept().use { client ->
                        val reader = client.getInputStream().bufferedReader()
                        val lines = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                        ranges += lines.firstOrNull { it.startsWith("Range:", ignoreCase = true) }?.substringAfter(':')?.trim()
                        client.getOutputStream().apply {
                            write("HTTP/1.1 ${answer.head}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(answer.body)
                            flush()
                        }
                    }
                }
            }
        }
        return "http://127.0.0.1:${server.localPort}/LFly.apk"
    }

    private fun fetch(url: String, expected: Long = apk.size.toLong(), progress: MutableList<Float> = mutableListOf()) =
        runBlocking { ApkDownload(client, attempts = 3, pause = {}).fetch(url, target, expected) { progress += it } }

    @Test
    fun aWholeDownloadIsSavedUnderItsName() {
        val progress = mutableListOf<Float>()
        fetch(serve(CopyOnWriteArrayList(), whole()), progress = progress)
        assertArrayEquals(apk, target.readBytes())
        assertFalse(partial.exists())
        assertTrue(progress.isNotEmpty() && progress.last() <= 1f)
        assertEquals(progress.sorted(), progress)
    }

    @Test
    fun aDroppedConnectionGoesOnFromWhereItStopped() {
        val ranges = CopyOnWriteArrayList<String?>()
        fetch(serve(ranges, dropsAt(100_000), restFrom(100_000, 250_000), restFrom(250_000)))
        assertArrayEquals(apk, target.readBytes())
        assertEquals(listOf(null, "bytes=100000-", "bytes=250000-"), ranges.toList())
    }

    @Test
    fun aConnectionThatKeepsDroppingStillGetsThere() {
        val drops = (0 until 5).map { restFrom(it * 50_000, (it + 1) * 50_000) }.drop(1)
        // Three failures in a row would end it, but each of these brings something.
        fetch(serve(CopyOnWriteArrayList(), dropsAt(50_000), *drops.toTypedArray(), restFrom(250_000)))
        assertArrayEquals(apk, target.readBytes())
    }

    @Test
    fun aFileShorterThanItShouldBeDoesNotGoOnForever() {
        val short = Answer("200 OK\r\nContent-Length: 1000", apk.copyOf(1_000))
        val refused = Answer("416 Range Not Satisfiable\r\nContent-Length: 0", ByteArray(0))
        val url = serve(CopyOnWriteArrayList(), short, refused, short, refused, short, refused, short, refused)
        assertTrue(runCatching { fetch(url) }.exceptionOrNull() is IOException)
        assertFalse(target.exists())
    }

    @Test
    fun theNextAttemptGoesOnFromTheLastOne() {
        val ranges = CopyOnWriteArrayList<String?>()
        partial.writeBytes(apk.copyOf(120_000))
        fetch(serve(ranges, restFrom(120_000)))
        assertArrayEquals(apk, target.readBytes())
        assertEquals(listOf<String?>("bytes=120000-"), ranges.toList())
    }

    @Test
    fun aServerThatIgnoresTheRangeStartsOver() {
        partial.writeBytes(ByteArray(120_000) { 9 })
        fetch(serve(CopyOnWriteArrayList(), whole()))
        assertArrayEquals(apk, target.readBytes())
    }

    @Test
    fun aFileOfAnotherSizeIsNotAnUpdate() {
        val url = serve(CopyOnWriteArrayList(), whole(), whole(), whole())
        val error = runCatching { fetch(url, expected = 1_000L) }.exceptionOrNull()
        assertTrue("$error", error is IOException)
        assertFalse(target.exists())
        assertFalse(partial.exists())
    }

    @Test
    fun aRefusalIsNotAskedAgain() {
        val ranges = CopyOnWriteArrayList<String?>()
        val url = serve(ranges, Answer("404 Not Found\r\nContent-Length: 0", ByteArray(0)), whole())
        assertEquals("HTTP 404", runCatching { fetch(url) }.exceptionOrNull()?.message)
        assertEquals(1, ranges.size)
    }

    @Test
    fun anApkAlreadyWholeIsNotDownloadedAgain() {
        target.writeBytes(apk)
        // Nobody answers there.
        fetch("http://127.0.0.1:1/LFly.apk")
        assertArrayEquals(apk, target.readBytes())
    }
}
