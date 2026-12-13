package org.sonora.android.api

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A real anonymous `FEmusic_home` answer (it/IT), trimmed of tracking fields. */
class HomeFeedParseTest {

    private val client = YouTubeMusicClient()
    private val page = JsonParser.parseString(
        javaClass.classLoader!!.getResource("yt_home_it.json")!!.readText()
    )

    @Test
    fun shelvesKeepYouTubesOrderAndKinds() {
        val feed = client.parseHomeFeed(listOf(page))
        assertEquals(listOf("Mix brani", "Classici natalizi", "Nuove uscite"), feed.shelves.map { it.title })
        val songs = feed.shelves[0]
        assertTrue(songs.isSongList)
        assertEquals(20, songs.items.size)
        val first = (songs.items[0] as YouTubeItem.Song).track
        assertTrue(first.id.startsWith("yt_"))
        assertTrue(first.title.isNotBlank() && first.artist.isNotBlank())
        val playlist = feed.shelves[1].items[0] as YouTubeItem.PlaylistItem
        assertEquals("I migliori successi natalizi", playlist.playlist.title)
        assertFalse(playlist.playlist.playlistId!!.startsWith("VL"))
        assertFalse(feed.shelves[1].isSongList)
    }

    @Test
    fun moodChipsCarryTheirParamsWithoutPodcasts() {
        val moods = client.parseHomeFeed(listOf(page)).moods
        assertTrue(moods.any { it.title == "Relax" })
        assertTrue(moods.none { it.title.contains("Podcast", ignoreCase = true) })
        assertTrue(moods.all { it.params.isNotBlank() })
    }

    @Test
    fun aRepeatedPageDoesNotRepeatShelves() {
        assertEquals(3, client.parseHomeFeed(listOf(page, page)).shelves.size)
    }
}
