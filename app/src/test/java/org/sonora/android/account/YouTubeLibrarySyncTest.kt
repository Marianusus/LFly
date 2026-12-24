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

    private fun again(existing: Playlist, vararg ids: String, whole: Boolean = true, seen: Set<String>? = null) =
        YouTubeLibrarySync.merged(existing, "PL123", "Gym", "Marian", null, ids.map(::track), now = 20L, whole = whole, seen = seen).tracks.map { it.id }

    @Test
    fun `songs added in LFly that YouTube Music cannot have stay in the playlist`() {
        assertEquals(
            listOf("yt_b", "yt_c", "spotify_1", "local_2"),
            again(imported("yt_a", "spotify_1", "yt_b", "local_2"), "b", "c")
        )
    }

    @Test
    fun `a song added in LFly stays, one taken out on YouTube Music goes`() {
        // YouTube Music has had b and c: a was added here since, b was removed there.
        assertEquals(listOf("yt_c", "yt_a"), again(imported("yt_a", "yt_b", "yt_c"), "c", seen = setOf("yt_b", "yt_c")))
    }

    @Test
    fun `a song taken out on YouTube Music is known for good, until the listener adds it again`() {
        val file = File.createTempFile("imported", ".json").apply { delete() }
        try {
            SongsSeen(file).apply {
                add("ytm_PL123", setOf("yt_a", "yt_b"))
                // The next import no longer finds a.
                add("ytm_PL123", setOf("yt_b"))
            }.save()
            val restarted = SongsSeen(file)
            assertNull(restarted["ytm_other"])
            // An older copy of the playlist, back from a backup or the computer, still has it.
            assertEquals(listOf("yt_b"), again(imported("yt_a", "yt_b"), "b", seen = restarted["ytm_PL123"]))
            restarted.forget("ytm_PL123", "yt_a")
            assertEquals(listOf("yt_b", "yt_a"), again(imported("yt_a", "yt_b"), "b", seen = SongsSeen(file)["ytm_PL123"]))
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
