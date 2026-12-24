package org.sonora.android.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.sonora.android.api.Track
import org.sonora.android.data.Playlist
import java.io.File

class YouTubeLibrarySyncTest {

    private fun track(id: String) = Track(id = "yt_$id", title = "Song $id", artist = "A", album = null, durationMs = 200_000L, coverUrl = null)

    @Test
    fun `a first import makes a playlist with a stable id`() {
        val playlist = YouTubeLibrarySync.merged(null, "PL123", "Gym", "Marian", "cover", listOf(track("a"), track("b"), track("a")), now = 10L)
        assertEquals("ytm_PL123", playlist.id)
        assertEquals("Gym", playlist.name)
        assertEquals("cover", playlist.coverUrl)
        assertEquals(listOf("yt_a", "yt_b"), playlist.tracks.map { it.id })
        assertEquals(10L, playlist.createdAt)
    }

    @Test
    fun `importing again takes YouTube's songs and keeps what the listener set`() {
        val existing = Playlist(id = "ytm_PL123", name = "Palestra", description = "mia", coverUrl = "mine", tracks = listOf(track("old")), createdAt = 1L, updatedAt = 1L)
        val playlist = YouTubeLibrarySync.merged(existing, "PL123", "Gym", "Marian", "cover", listOf(track("c")), now = 20L)
        assertEquals("ytm_PL123", playlist.id)
        assertEquals("Palestra", playlist.name)
        assertEquals("mine", playlist.coverUrl)
        assertEquals("mia", playlist.description)
        assertEquals(listOf("yt_c"), playlist.tracks.map { it.id })
        assertEquals(1L, playlist.createdAt)
        assertEquals(20L, playlist.updatedAt)
    }

    private fun imported(vararg ids: String) = Playlist(id = "ytm_PL123", name = "Gym", tracks = ids.map { Track(id = it, title = it, artist = "A", album = null, durationMs = 1L, coverUrl = null) }, createdAt = 1L, updatedAt = 1L)

    private fun again(existing: Playlist, vararg ids: String, whole: Boolean = true, before: Set<String>? = null) =
        YouTubeLibrarySync.merged(existing, "PL123", "Gym", "Marian", null, ids.map(::track), now = 20L, whole = whole, before = before).tracks.map { it.id }

    @Test
    fun `songs added in LFly that YouTube Music cannot have stay in the playlist`() {
        assertEquals(
            listOf("yt_b", "yt_c", "spotify_1", "local_2"),
            again(imported("yt_a", "spotify_1", "yt_b", "local_2"), "b", "c")
        )
    }

    @Test
    fun `a song added in LFly stays, one taken out on YouTube Music goes`() {
        // At the last import YouTube Music had b and c: a was added here since, b was removed there.
        assertEquals(listOf("yt_c", "yt_a"), again(imported("yt_a", "yt_b", "yt_c"), "c", before = setOf("yt_b", "yt_c")))
    }

    @Test
    fun `what the last import found is still known after a restart`() {
        val file = File.createTempFile("imported", ".json").apply { delete() }
        try {
            LastImport(file).apply { this["ytm_PL123"] = setOf("yt_a", "yt_b") }.save()
            assertEquals(setOf("yt_a", "yt_b"), LastImport(file)["ytm_PL123"])
            assertNull(LastImport(file)["ytm_other"])
        } finally {
            file.delete()
        }
    }

    @Test
    fun `a list that did not arrive whole never makes the playlist shorter`() {
        assertEquals(listOf("yt_b", "yt_n", "yt_a", "yt_c"), again(imported("yt_a", "yt_b", "yt_c"), "b", "n", whole = false))
    }

    @Test
    fun `an import that brings nothing new does not pass for a change`() {
        val existing = imported("yt_a", "spotify_1")
        assertEquals(1L, YouTubeLibrarySync.merged(existing, "PL123", "Gym", "Marian", null, listOf(track("a")), now = 20L).updatedAt)
        assertEquals(20L, YouTubeLibrarySync.merged(existing, "PL123", "Gym", "Marian", null, listOf(track("b")), now = 20L).updatedAt)
    }

    @Test
    fun `only imported playlists have a YouTube Music id`() {
        assertEquals("PL123", YouTubeLibrarySync.youTubePlaylistId("ytm_PL123"))
        assertNull(YouTubeLibrarySync.youTubePlaylistId("6f1c-uuid"))
    }
}
