package org.sonora.android.api

import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SongPagesTest {

    private fun songs(range: IntRange) = range.map { Track(id = "yt_$it", title = "$it", artist = "A", album = null, durationMs = 1L, coverUrl = null) }
    private fun page(range: IntRange, next: String?) = YouTubeSongsPage(songs(range), next)

    @Test
    fun `the pages are followed to the last one, no song twice`() = runTest {
        val seen = mutableListOf<Int>()
        val list = followSongPages(page(1..100, "2"), onPage = { seen += it.size }) { token ->
            Result.success(if (token == "2") page(100..200, "3") else page(201..250, null))
        }
        assertEquals(songs(1..250).map { it.id }, list.tracks.map { it.id })
        assertFalse(list.incomplete)
        assertEquals(listOf(200, 250), seen)
    }

    @Test
    fun `a page that fails is asked for again`() = runTest {
        var asked = 0
        val list = followSongPages(page(1..100, "2")) {
            if (++asked < 3) Result.failure(IOException("timeout")) else Result.success(page(101..200, null))
        }
        assertEquals(200, list.tracks.size)
        assertFalse(list.incomplete)
        assertTrue("It must not wait for long", currentTime < 5_000)
    }

    @Test
    fun `when a page never comes the list says that it is not whole`() = runTest {
        var asked = 0
        val list = followSongPages(page(1..100, "2")) {
            asked++
            Result.failure(IOException("offline"))
        }
        assertEquals(100, list.tracks.size)
        assertTrue(list.incomplete)
        assertEquals(3, asked)
    }

    @Test
    fun `a page of songs that cannot be played does not end the list`() = runTest {
        val list = followSongPages(page(1..100, "2")) { token ->
            Result.success(if (token == "2") YouTubeSongsPage(emptyList(), "3") else page(101..120, null))
        }
        assertEquals(120, list.tracks.size)
    }

    @Test
    fun `a list that never ends is not followed for ever`() = runTest {
        var asked = 0
        val list = followSongPages(page(1..50, "0"), maxSongs = 200) {
            asked++
            Result.success(page(asked * 50 + 1..asked * 50 + 50, "$asked"))
        }
        assertEquals(200, list.tracks.size)
        // The same token again and again.
        asked = 0
        followSongPages(page(1..50, "same")) {
            asked++
            Result.success(page(1..50, "same"))
        }
        assertEquals(1, asked)
    }
}
