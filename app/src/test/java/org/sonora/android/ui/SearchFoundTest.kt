package org.sonora.android.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonora.android.api.Track
import org.sonora.android.api.YouTubeAlbum
import org.sonora.android.api.YouTubeArtist
import org.sonora.android.api.YouTubeItem
import org.sonora.android.api.YouTubeMusicClient
import org.sonora.android.api.YouTubePlaylist
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class SearchFoundTest {
    private val offline = Result.failure<Nothing>(IOException("Unable to resolve host"))
    private fun song(id: String) = Track(
        id = id, title = id, artist = "A", album = null, durationMs = 1_000, coverUrl = null, streamUrl = null, provider = "YouTube"
    )

    private class Answers(
        val top: YouTubeItem? = null,
        val songs: suspend () -> Result<List<Track>> = { Result.success(emptyList()) },
        val videos: Result<List<Track>> = Result.success(emptyList()),
        val artists: Result<List<YouTubeArtist>> = Result.success(emptyList()),
        val albums: Result<List<YouTubeAlbum>> = Result.success(emptyList()),
        val playlists: Result<List<YouTubePlaylist>> = Result.success(emptyList()),
    ) : YouTubeMusicClient() {
        override suspend fun searchTopResult(query: String) = top
        override suspend fun searchTracks(query: String, limit: Int) = songs()
        override suspend fun searchVideos(query: String, limit: Int) = videos
        override suspend fun searchArtists(query: String, limit: Int) = artists
        override suspend fun searchAlbums(query: String, limit: Int) = albums
        override suspend fun searchPlaylists(query: String, limit: Int) = playlists
    }

    @Test
    fun `without a connection every tab says that the search failed, not that there is nothing`() = runTest {
        val client = Answers(songs = { offline }, videos = offline, artists = offline, albums = offline, playlists = offline)
        for (tab in SearchCategory.entries) assertTrue(tab.name, client.searchPage("mina", tab).failed)
    }

    @Test
    fun `nothing found stays nothing found`() = runTest {
        for (tab in SearchCategory.entries) assertFalse(tab.name, Answers().searchPage("qwzx", tab).failed)
    }

    @Test
    fun `what did answer is shown`() = runTest {
        val found = Answers(songs = { Result.success(listOf(song("a"))) }, albums = offline).searchPage("mina", SearchCategory.ALL)
        assertEquals(listOf("a"), found.tracks.map { it.id })
        assertFalse(found.failed)
    }

    @Test
    fun `the top song comes first and once`() = runTest {
        val found = Answers(
            top = YouTubeItem.Song(song("b")),
            songs = { Result.success(listOf(song("a"), song("b"))) }
        ).searchPage("mina", SearchCategory.ALL)
        assertEquals(listOf("b", "a"), found.tracks.map { it.id })
        assertEquals(null, found.top)
    }

    @Test
    fun `a search given up asks for nothing more`() = runTest {
        var ended = false
        val client = Answers(songs = {
            try { CompletableDeferred<Unit>().await() } finally { ended = true }
            Result.success(emptyList())
        })
        val search = launch { client.searchPage("mina", SearchCategory.ALL) }
        runCurrent()
        search.cancel()
        runCurrent()
        assertTrue(ended && search.isCompleted)
    }
}
