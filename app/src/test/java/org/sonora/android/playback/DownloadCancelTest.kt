package org.sonora.android.playback

import android.content.Context
import android.content.ContextWrapper
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.sonora.android.api.ApiHealthManager
import org.sonora.android.api.AudioQuality
import org.sonora.android.api.StreamResolver
import org.sonora.android.api.StreamSource
import org.sonora.android.api.Track
import org.sonora.android.api.noHealthSweep
import org.sonora.android.data.MusicRepository
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Stopping a download: from a real (local) server, into a folder of the test's own. */
class DownloadCancelTest {

    private val files = File.createTempFile("lfly", "test").apply { delete(); mkdirs() }
    private val song = ByteArray(300_000) { (it % 251).toByte() }
    private val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
    private val requests = AtomicInteger()

    /** The first answer stops halfway until this is let go; the ones after it come whole. */
    private val stalled = CountDownLatch(1)

    /** The shared storage the music goes to; null while it is not there yet. */
    private var storage: File? = File(files, "storage")

    private val track = Track(
        id = "yt_Song0000001", title = "Song", artist = "Singer", album = "", durationMs = 200_000L,
        coverUrl = null, streamUrl = null, provider = "YouTube"
    )

    private fun setField(target: Any?, owner: Class<*>, name: String, value: Any?) =
        owner.getDeclaredField(name).apply { isAccessible = true }.set(target, value)

    @Before
    fun setUp() {
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    val client = server.accept()
                    thread(isDaemon = true) {
                        runCatching {
                            client.use {
                                val input = it.getInputStream().bufferedReader()
                                while (!input.readLine().isNullOrEmpty()) Unit
                                val first = requests.incrementAndGet() == 1
                                val out = it.getOutputStream()
                                out.write("HTTP/1.1 200 OK\r\nContent-Length: ${song.size}\r\nConnection: close\r\n\r\n".toByteArray())
                                out.write(song, 0, song.size / 2)
                                out.flush()
                                if (first) stalled.await(20, TimeUnit.SECONDS)
                                out.write(song, song.size / 2, song.size - song.size / 2)
                                out.flush()
                            }
                        }
                    }
                }
            }
        }
        val context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = files
            override fun getCacheDir(): File = files
            override fun getExternalFilesDir(type: String?): File? = storage?.let { File(it, type ?: "").apply { mkdirs() } }
        }
        setField(null, MusicRepository::class.java, "instance", MusicRepository(context, storageDir = files))
        setField(null, StreamResolver::class.java, "instance", object : StreamResolver(apiHealthManager = ApiHealthManager(scope = noHealthSweep())) {
            override suspend fun resolveStreamForDownload(track: Track, quality: AudioQuality) =
                StreamSource("http://127.0.0.1:${server.localPort}/${track.id}", "m4a", quality, "test")
        })
        setField(DownloadManager, DownloadManager::class.java, "appContext", null)
        DownloadManager.init(context)
    }

    @After
    fun tearDown() {
        stalled.countDown()
        DownloadManager.removeAll()
        server.close()
        setField(DownloadManager, DownloadManager::class.java, "appContext", null)
        setField(null, StreamResolver::class.java, "instance", null)
        setField(null, MusicRepository::class.java, "instance", null)
        files.deleteRecursively()
    }

    private fun waitUntil(what: String, seconds: Int = 5, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1_000
        while (!condition()) {
            assertTrue("never happened: $what (${DownloadManager.progressFor(track.id)}, ${files.walk().filter { it.isFile }.toList()})", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    private fun status() = DownloadManager.progressFor(track.id).status

    @Test
    fun `a song asked for again right after stopping it comes whole`() {
        DownloadManager.download(track, AudioQuality.HIGH, wifiOnly = false)
        waitUntil("half of it is here") { DownloadManager.progressFor(track.id).progress > 0.4f }

        DownloadManager.cancel(track.id)
        DownloadManager.download(track, AudioQuality.HIGH, wifiOnly = false)
        waitUntil("it is downloaded") { status() == DownloadStatus.DOWNLOADED }
        // What was stopped must not touch it any more, whenever its server answers.
        stalled.countDown()
        Thread.sleep(200)

        assertEquals(DownloadStatus.DOWNLOADED, status())
        assertArrayEquals(song, File(DownloadManager.localPathFor(track.id)!!).readBytes())
    }

    @Test
    fun `stopping a stalled download ends it, and it is not a failed one`() {
        DownloadManager.download(track, AudioQuality.HIGH, wifiOnly = false)
        waitUntil("half of it is here") { DownloadManager.progressFor(track.id).progress > 0.4f }

        DownloadManager.cancel(track.id)
        waitUntil("the half file is gone", seconds = 3) { files.walk().none { it.name.endsWith(".part") } }
        Thread.sleep(100)

        assertEquals(DownloadStatus.NONE, status())
        assertNull(DownloadManager.localPathFor(track.id))
    }

    @Test
    fun `downloads are not forgotten while the storage is not there`() {
        stalled.countDown()
        DownloadManager.download(track, AudioQuality.HIGH, wifiOnly = false)
        waitUntil("it is downloaded") { status() == DownloadStatus.DOWNLOADED }

        val real = storage
        storage = null
        DownloadManager.refresh()
        Thread.sleep(200)
        storage = real

        assertEquals(listOf(track.id), DownloadManager.downloadedTracks.value.map { it.id })
        assertTrue(DownloadManager.isDownloaded(track.id))
    }

    @Test
    fun `removing every download removes the ones known only by their file too`() {
        stalled.countDown()
        DownloadManager.download(track, AudioQuality.HIGH, wifiOnly = false)
        waitUntil("it is downloaded") { status() == DownloadStatus.DOWNLOADED }
        // As after a lost list: the file is there, no entry says so.
        @Suppress("UNCHECKED_CAST")
        (DownloadManager::class.java.getDeclaredField("entries").apply { isAccessible = true }.get(DownloadManager) as MutableMap<String, *>).clear()
        assertTrue(DownloadManager.isDownloaded(track.id))

        DownloadManager.removeAll()

        assertNull(DownloadManager.localPathFor(track.id))
    }
}
