package org.sonora.android.api

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonora.android.data.NetworkMonitor
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** The instances of one source, against small servers on this machine. */
class InstancePausesTest {

    /** Answers every request with [status] and [body], and counts them. */
    private class Instance(private val status: String, private val body: String = "") {
        val requests = AtomicInteger()
        private val socket = ServerSocket(0)
        val url = "http://127.0.0.1:${socket.localPort}"

        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) runCatching {
                    socket.accept().use { client ->
                        val input = client.getInputStream().bufferedReader()
                        var length = 0
                        while (true) {
                            val line = input.readLine()
                            if (line.isNullOrEmpty()) break
                            if (line.startsWith("Content-Length:", ignoreCase = true)) length = line.substringAfter(':').trim().toInt()
                        }
                        repeat(length) { input.read() }
                        requests.incrementAndGet()
                        client.getOutputStream().write(
                            "HTTP/1.1 $status\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body".toByteArray()
                        )
                    }
                }
            }
        }

        fun close() = socket.close()
    }

    private val open = mutableListOf<Instance>()
    private fun instance(status: String, body: String = "") = Instance(status, body).also { open += it }
    private var now = 1_000_000L

    @After
    fun close() {
        open.forEach { it.close() }
        NetworkMonitor.update(null, online = true, wifiOrEthernet = false)
    }

    @Test
    fun `an instance on pause is not asked again, and is once the pause ends`() = runBlocking {
        val refusing = instance("403 Forbidden")
        val good = instance("200 OK", """{"status":"tunnel","url":"https://example.com/audio"}""")
        val cobalt = CobaltAudioResolver(listOf(refusing.url, good.url), clock = { now })

        repeat(2) { assertTrue(cobalt.resolveByVideoId("dQw4w9WgXcQ").isSuccess) }
        assertEquals(1, refusing.requests.get())
        assertEquals(2, good.requests.get())

        now += CobaltAudioResolver.DEGRADATION_COOLDOWN_MS
        cobalt.resolveByVideoId("dQw4w9WgXcQ")
        assertEquals(2, refusing.requests.get())
    }

    @Test
    fun `a server that wants a session is told from one that lacks the song`() = runBlocking {
        val resolver = StreamResolver()
        val answers = listOf("401 Unauthorized", "403 Forbidden", "404 Not Found", "503 Service Unavailable", "200 OK")
            .associateWith { resolver.probeStream(instance(it).url + "/track/7") }

        assertEquals(
            mapOf(
                "401 Unauthorized" to StreamResolver.StreamCheck.LOCKED,
                "403 Forbidden" to StreamResolver.StreamCheck.LOCKED,
                "404 Not Found" to StreamResolver.StreamCheck.BROKEN,
                "503 Service Unavailable" to StreamResolver.StreamCheck.BROKEN,
                "200 OK" to StreamResolver.StreamCheck.BROKEN // not a song: it has no audio type
            ),
            answers
        )
    }

    @Test
    fun `with all instances on pause only the one paused longest is asked`() = runBlocking {
        val first = instance("403 Forbidden")
        val second = instance("403 Forbidden")
        val cobalt = CobaltAudioResolver(listOf(first.url, second.url), clock = { now++ })

        assertTrue(cobalt.resolveByVideoId("dQw4w9WgXcQ").isFailure)
        cobalt.resolveByVideoId("dQw4w9WgXcQ")
        assertEquals(listOf(2, 1), listOf(first, second).map { it.requests.get() })
        cobalt.resolveByVideoId("dQw4w9WgXcQ")
        assertEquals(listOf(2, 2), listOf(first, second).map { it.requests.get() })

        cobalt.clearPauses()
        cobalt.resolveByVideoId("dQw4w9WgXcQ")
        assertEquals(listOf(3, 3), listOf(first, second).map { it.requests.get() })
    }

    @Test
    fun `a JioSaavn mirror without the song stays in use, one that fails does not`() = runBlocking {
        val failing = instance("404 Not Found")
        val empty = instance("200 OK", """{"success":true,"data":{"results":[]}}""")
        val good = instance(
            "200 OK",
            """{"data":{"results":[{"id":"1","name":"Song","duration":"200","artists":{"primary":[{"name":"Singer"}]},
               "downloadUrl":[{"quality":"320kbps","url":"https://aac.saavncdn.com/test_320.mp4"}]}]}}"""
        )
        val reported = mutableListOf<Pair<String, Boolean>>()
        val client = JioSaavnFallbackClient(
            listOf(failing.url, empty.url, good.url),
            healthCallback = { url, success, _, _ -> reported += url to success },
            clock = { now }
        )

        repeat(2) { assertTrue(client.resolveStream("Song", "Singer").isSuccess) }

        assertFalse(client.isMirrorHealthy(failing.url))
        assertTrue(client.isMirrorHealthy(empty.url))
        assertEquals(listOf(1, 2, 2), listOf(failing, empty, good).map { it.requests.get() })
        assertEquals(listOf(failing.url to false, good.url to true, good.url to true), reported)
    }

    /** The official service answers "nothing" where the mirrors have the song, as in the phone's log. */
    @Test
    fun `with every JioSaavn mirror on pause the one paused longest is still asked`() = runBlocking {
        val good = instance(
            "200 OK",
            """{"data":{"results":[{"id":"1","name":"Song","duration":"200","artists":{"primary":[{"name":"Singer"}]},
               "downloadUrl":[{"quality":"320kbps","url":"https://aac.saavncdn.com/test_320.mp4"}]}]}}"""
        )
        val other = instance("404 Not Found")
        val officialEmpty = instance("200 OK", """{"results":[]}""")
        val client = JioSaavnFallbackClient(listOf(good.url, other.url), clock = { now++ }, officialBaseUrl = officialEmpty.url)
        client.markMirrorDegraded(good.url, "slow for a moment")
        client.markMirrorDegraded(other.url, "slow for a moment")

        assertTrue(client.resolveStream("Song", "Singer").isSuccess)
        assertEquals(0, other.requests.get())
        assertTrue(client.isMirrorHealthy(good.url))
    }

    @Test
    fun `an Invidious instance without the song is not paused`() = runBlocking {
        val empty = instance("200 OK", "[]")
        val invidious = InvidiousStreamResolver(listOf(empty.url), clock = { now })

        repeat(2) { assertTrue(invidious.resolveStream("Song", "Singer").exceptionOrNull() is NoMatchException) }

        assertEquals(2, empty.requests.get())
    }

    /** On Wi-Fi the system reports a change every 3 seconds, with the same network each time. */
    @Test
    fun `only another network counts as a change`() {
        val seen = mutableListOf<Long?>()
        fun report(handle: Long?, online: Boolean = true, wifi: Boolean = true) {
            NetworkMonitor.update(handle, online, wifi)
            if (seen.lastOrNull() != NetworkMonitor.network.value || seen.isEmpty()) seen += NetworkMonitor.network.value
        }
        repeat(5) { report(100L) }
        report(200L, wifi = false)
        report(200L, wifi = false)
        report(200L, online = false)
        report(200L)

        assertEquals(listOf(100L, 200L, null, 200L), seen)
    }
}
