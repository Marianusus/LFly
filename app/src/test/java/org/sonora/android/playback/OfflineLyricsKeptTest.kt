package org.sonora.android.playback

import android.content.Context
import android.content.ContextWrapper
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.sonora.android.api.Lyrics
import org.sonora.android.api.Track
import org.sonora.android.api.lyrics.sources.LyricsSource
import org.sonora.android.data.MusicRepository
import java.io.File

/** "Download the lyrics again", for a song that already has them, from a source that has none. */
class OfflineLyricsKeptTest {

    private val files = File.createTempFile("lfly", "lyrics").apply { delete(); mkdirs() }
    private val context = object : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = files
        override fun getCacheDir(): File = files
        override fun getExternalFilesDir(type: String?): File = File(files, type ?: "").apply { mkdirs() }
    }
    private val track = Track(
        id = "yt_Song0000001", title = "Song", artist = "Singer", album = "", durationMs = 200_000L,
        coverUrl = null, streamUrl = null, provider = "YouTube"
    )

    /** Answers "nothing" without a network: its key is not set. */
    private val without = LyricsSource.offered.first { it.requiresKey }

    private fun setField(target: Any?, owner: Class<*>, name: String, value: Any?) =
        owner.getDeclaredField(name).apply { isAccessible = true }.set(target, value)

    @Before
    fun setUp() {
        setField(null, MusicRepository::class.java, "instance", MusicRepository(context, storageDir = files))
        setField(DownloadManager, DownloadManager::class.java, "appContext", null)
        DownloadManager.init(context)
    }

    @After
    fun tearDown() {
        DownloadManager.removeAll()
        setField(DownloadManager, DownloadManager::class.java, "appContext", null)
        setField(null, MusicRepository::class.java, "instance", null)
        files.deleteRecursively()
    }

    private fun askAgain() = runBlocking { DownloadManager.fetchLyricsNow(track, sourceOverride = without, force = true) }

    @Test
    fun theLyricsAlreadySavedStay() {
        val store = DownloadLyricsStore.default(context)
        store.write(track.id, OfflineLyrics(Lyrics(track.id, "words", null), LyricsSource.LRCLIB.name, notFound = false))

        val answer = askAgain()

        assertEquals("words", answer?.lyrics?.plainLyrics)
        assertEquals("words", store.read(track.id)?.lyrics?.plainLyrics)
        assertEquals(OfflineLyricsStatus.FOUND, DownloadManager.lyricsStates.value[track.id]?.status)
    }

    @Test
    fun aSongWithoutLyricsIsMarkedSo() {
        assertNotNull(askAgain())
        assertTrue(DownloadLyricsStore.default(context).read(track.id)!!.notFound)
        assertEquals(OfflineLyricsStatus.NOT_FOUND, DownloadManager.lyricsStates.value[track.id]?.status)
    }
}
