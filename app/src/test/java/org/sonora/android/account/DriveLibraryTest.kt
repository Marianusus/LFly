package org.sonora.android.account

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonora.android.R
import org.sonora.android.api.PlainError
import java.io.InputStream
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.random.Random

/** The same cases as the computer's `drive.rs`. */
class DriveLibraryTest {
    private val phones = ArrayList<TestPhone>()
    private val client = OkHttpClient()

    @After
    fun tearDown() = phones.forEach { it.dir.deleteRecursively() }

    private class File(val id: String, var content: String, var at: Int)

    /** Google Drive on 127.0.0.1: the files, and what to do while a request waits. */
    private class Cloud(private val down: Boolean = false, private val full: Boolean = false) {
        val files = CopyOnWriteArrayList<File>()
        private val asked = ArrayList<String>()
        @Volatile var whileDownloading: (() -> Unit)? = null
        @Volatile var beforeUpload: (() -> Unit)? = null
        private var clock = 0
        private val server = ServerSocket(0)
        val api = "http://127.0.0.1:${server.localPort}/".toHttpUrl()

        init {
            thread(isDaemon = true) {
                while (true) {
                    val socket = server.accept()
                    thread(isDaemon = true) {
                        socket.use {
                            val input = it.getInputStream().buffered()
                            val head = generateSequence { line(input) }.takeWhile { l -> l.isNotEmpty() }.toList()
                            val size = head.firstOrNull { l -> l.startsWith("Content-Length:", ignoreCase = true) }?.substringAfter(':')?.trim()?.toInt() ?: 0
                            val body = ByteArray(size).also { b -> var n = 0; while (n < size) n += input.read(b, n, size - n) }.decodeToString()
                            val (status, answer) = answer(head.first(), body)
                            val bytes = answer.toByteArray()
                            it.getOutputStream().write("HTTP/1.1 $status\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray() + bytes)
                        }
                    }
                }
            }
        }

        private fun line(input: InputStream): String = buildString {
            while (true) {
                val c = input.read()
                if (c < 0 || c == '\n'.code) break
                if (c != '\r'.code) append(c.toChar())
            }
        }

        private fun said(f: File) = JsonObject().apply { addProperty("id", f.id); addProperty("modifiedTime", "t${f.at}") }

        private fun answer(request: String, body: String): Pair<String, String> {
            if (down) return "503 X" to ""
            val (method, url) = request.split(' ')
            val id = url.substringBefore('?').removePrefix("/upload").removePrefix("/drive/v3/files").removePrefix("/").ifEmpty { null }
            synchronized(asked) { asked += if (method == "GET") (if (id == null) "find" else "download") else if (method == "DELETE") "delete" else "upload" }
            return when {
                method == "GET" && id == null ->
                    "200 OK" to JsonObject().apply { add("files", JsonArray().apply { files.sortedByDescending { it.at }.forEach { add(said(it)) } }) }.toString()
                method == "GET" -> {
                    val content = files.first { it.id == id }.content
                    whileDownloading.also { whileDownloading = null }?.invoke()
                    "200 OK" to content
                }
                method == "DELETE" -> {
                    files.removeIf { it.id == id }
                    "204 X" to ""
                }
                full -> "403 Forbidden" to
                    """{"error":{"code":403,"message":"The user's Drive storage quota has been exceeded.","errors":[{"domain":"usageLimits","reason":"storageQuotaExceeded"}]}}"""
                else -> {
                    beforeUpload.also { beforeUpload = null }?.invoke()
                    synchronized(this) {
                        clock++
                        val file = if (id != null) files.first { it.id == id } else File("f$clock", "", 0).also { files += it }
                        // The library is the second part of a new file.
                        file.content = if (id != null) body else body.split("\r\n\r\n")[2].substringBeforeLast("\r\n--")
                        file.at = clock
                        "200 OK" to said(file).toString()
                    }
                }
            }
        }

        fun put(library: JsonObject) = synchronized(this) {
            files.clear()
            files += File("f", library.toString(), ++clock)
        }

        fun content(): JsonObject = JsonParser.parseString(files.last().content).asJsonObject

        /** What was asked since the last time. */
        fun asked(): List<String> = synchronized(asked) { asked.toList().also { asked.clear() } }
    }

    private inner class Device(cloud: Cloud, favorites: String) {
        val phone = TestPhone(favorites).also { phones += it }
        var agreed = LibraryMerge.Agreed()
        private val drive = DriveLibrary(load = { agreed }, save = { agreed = it }, api = cloud.api, http = { client })

        fun sync() = runBlocking { drive.sync(phone.repository, "t") }
        fun delete() = runBlocking { drive.delete("t") }
        val hearts get() = phone.hearts
        fun heart(id: String) = phone.repository.addFavorite(song(id))
        fun unheart(id: String) = phone.repository.removeFavorite(id)
    }

    @Test
    fun theBackupIsDeletedOrTheErrorSaid() {
        assertTrue(runCatching { Device(Cloud(down = true), "a").delete() }.isFailure)
        val cloud = Cloud()
        cloud.files += listOf(File("a", "{}", 1), File("b", "{}", 2))
        Device(cloud, "a").delete()
        assertTrue(cloud.files.isEmpty())
    }

    @Test
    fun aFullDriveIsToldToTheListener() {
        val error = runCatching { Device(Cloud(full = true), "abc").sync() }.exceptionOrNull()
        assertEquals(R.string.drive_full, (error as PlainError).text)
    }

    @Test
    fun twoDevicesMeetInTheFile() {
        val cloud = Cloud()
        val a = Device(cloud, "a1 both")
        val b = Device(cloud, "b1 both")
        assertFalse(a.sync().here)
        assertTrue(b.sync().here)
        assertTrue(a.sync().here)
        assertEquals("b1 a1 both", a.hearts)
        assertEquals("b1 a1 both", b.hearts)
        assertEquals("phone", cloud.content()["device"].asString)
        // A deletion travels, also to a phone that started again meanwhile.
        a.unheart("a1")
        a.sync()
        b.phone.start()
        b.sync()
        assertEquals("b1 both", b.hearts)
    }

    @Test
    fun nothingNewIsNeitherFetchedNorSent() {
        val cloud = Cloud()
        val a = Device(cloud, "a1 both")
        val b = Device(cloud, "b1 both")
        repeat(2) { a.sync(); b.sync() }
        cloud.asked()
        repeat(2) { a.sync(); b.sync() }
        assertEquals(List(4) { "find" }, cloud.asked())
        // Another order is each device's own: read here, not sent.
        a.phone.repository.reorderFavorites(0, 2)
        a.sync()
        assertEquals(listOf("find", "download"), cloud.asked())
        b.heart("n")
        b.sync()
        assertEquals(listOf("find", "download", "upload"), cloud.asked())
        a.sync()
        assertEquals(listOf("find", "download"), cloud.asked())
        assertTrue(a.hearts, "n" in words(a.hearts))
    }

    @Test
    fun aSongHeartedDuringTheDownloadStays() {
        val cloud = Cloud()
        cloud.put(library("computer"))
        val phone = Device(cloud, "a")
        cloud.whileDownloading = { phone.heart("new") }
        phone.sync()
        assertEquals("new a computer", phone.hearts)
        assertEquals("new a computer", cloud.content().ids())
    }

    @Test
    fun devicesThatWriteOverEachOtherLoseNothing() {
        val cloud = Cloud()
        val a = Device(cloud, "x y")
        val b = Device(cloud, "x y")
        a.sync()
        b.sync()
        // Both add a song, and A deletes y. A reads the file and, before it writes its own, B does.
        a.heart("a1")
        a.unheart("y")
        b.heart("b1")
        cloud.beforeUpload = { b.sync() }
        a.sync()
        assertEquals("B's song is not in the file", "a1 x", cloud.content().ids())
        b.sync()
        assertEquals("but it is still on B, and y is not", "b1 a1 x", b.hearts)
        a.sync()
        assertEquals("b1 a1 x", a.hearts)
    }

    @Test
    fun anOlderVersionThatWroteOverTheFileDeletesNothing() {
        val cloud = Cloud()
        cloud.put(library("x y"))
        val phone = Device(cloud, "x y")
        phone.sync()
        phone.heart("a1")
        phone.sync()
        assertEquals("a1 x y", cloud.content().ids())
        // An older LFly had read the file before a1 was in it.
        cloud.put(library("old x"))
        phone.sync()
        assertEquals("a1 stays; y was deleted there", "a1 old x", phone.hearts)
        // One that had read it: what it lacks now, it deleted.
        cloud.put(library("old x"))
        phone.heart("a2")
        phone.sync()
        cloud.put(library("a2 x"))
        phone.sync()
        assertEquals("a2 x", phone.hearts)
    }

    @Test
    fun aFileThatIsNoLibraryChangesNothing() {
        val cloud = Cloud()
        val phone = Device(cloud, "a b")
        phone.sync()
        cloud.put(JsonObject().apply { add("favorites", JsonObject()) })
        assertTrue(runCatching { phone.sync() }.isFailure)
        assertEquals("a b", phone.hearts)
    }

    /**
     * Three phones that edit at random and often write over each other: no song disappears that
     * nobody deleted, none comes back that somebody did, and in the end they are all the same.
     */
    @Test
    fun whateverOverlapsNoSongDisappears() {
        for (seed in 0 until 4) {
            val random = Random(seed)
            val cloud = Cloud()
            val all = (0 until 3).map { Device(cloud, "k$it l$it") }
            val alive = (0 until 3).flatMapTo(sortedSetOf()) { listOf("k$it", "l$it") }
            for (n in 0 until 30) {
                val device = all.random(random)
                if (random.nextInt(10) < 3) {
                    words(device.hearts).filter { it.startsWith("s") }.randomOrNull(random)?.let { device.unheart(it); alive -= it }
                } else {
                    device.heart("s$n")
                    alive += "s$n"
                }
                val one = random.nextInt(3)
                if (random.nextBoolean()) {
                    val other = all[(one + 1 + random.nextInt(2)) % 3]
                    cloud.beforeUpload = { other.sync() }
                }
                all[one].sync()
                cloud.beforeUpload = null
            }
            repeat(3) { all.forEach { it.sync() } }
            assertEquals("seed $seed", alive, words(cloud.content().ids()).toSortedSet())
            for (device in all) assertEquals("seed $seed", alive, words(device.hearts).toSortedSet())
        }
    }
}
