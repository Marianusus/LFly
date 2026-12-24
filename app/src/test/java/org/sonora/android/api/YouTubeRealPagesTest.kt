package org.sonora.android.api

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** YouTube Music's real answers, the same ones the desktop's parsers are tested on. */
class YouTubeRealPagesTest {

    private val client = YouTubeMusicClient()

    private fun load(name: String): JsonElement =
        JsonParser.parseString(javaClass.classLoader!!.getResource(name)!!.readText())

    private fun JsonElement.find(key: String): JsonObject? = when {
        isJsonObject -> asJsonObject.get(key)?.takeIf { it.isJsonObject }?.asJsonObject
            ?: asJsonObject.entrySet().firstNotNullOfOrNull { it.value.find(key) }
        isJsonArray -> asJsonArray.firstNotNullOfOrNull { it.find(key) }
        else -> null
    }

    @Test
    fun `a playlist of two hundred songs is read to its end`() {
        val first = client.parseYouTubePlaylistDetail(load("playlist_big.json"), "VLPLMC9KNkIncKtPzgY-5rmhvj7fax8fdxoj")!!
        assertEquals(200, first.playlist.trackCount)
        assertEquals(100, first.tracks.size)
        assertNotNull(first.continuation)
        val second = client.parseYouTubeSongsPage(load("playlist_big_continuation.json"))
        assertEquals(100, second.tracks.size)
        assertEquals(200, (first.tracks + second.tracks).distinctBy { it.id }.size)
        assertNull(second.continuation)
    }

    @Test
    fun `the songs YouTube suggests for a short playlist are not taken for its own`() {
        val page = load("playlist_big.json")
        // A playlist whose songs all fit in the first page: its shelf names no other.
        val shelf = page.find("musicPlaylistShelfRenderer")!!
        val rows = shelf.getAsJsonArray("contents")
        rows.removeAll { it.asJsonObject.has("continuationItemRenderer") }
        shelf.remove("continuations")
        assertNotNull("The page around it still names one", client.findContinuationToken(page))
        assertNull(client.parseYouTubePlaylistDetail(page)!!.continuation)
        assertNull(client.parseYouTubeSongsPage(page).continuation)
    }

    @Test
    fun `an album keeps its own id, kind and songs`() {
        val detail = client.parseYouTubeAlbumDetail(load("album_ram.json"), requestedId = "MPREb_K8qWMWVqXGi")!!
        assertEquals("Random Access Memories", detail.album.title)
        assertEquals("Daft Punk", detail.album.artist)
        assertEquals("Album", detail.album.type)
        assertEquals(2013, detail.album.releaseYear)
        assertEquals(13, detail.album.trackCount)
        assertEquals("MPREb_K8qWMWVqXGi", detail.album.browseId)
        assertEquals(13, detail.tracks.size)
        assertTrue(detail.tracks.all { it.albumId == "MPREb_K8qWMWVqXGi" && it.durationMs > 0 })
    }

    @Test
    fun `the episodes of podcasts are not among the songs found`() {
        val page = load("search_daft_punk.json")
        assertTrue("MUSIC_VIDEO_TYPE_PODCAST_EPISODE" in page.toString())
        val songs = client.parseSearchTracks(page)
        assertTrue(songs.size >= 5)
        assertTrue(songs.none { it.artist == "Episode" || it.title.contains("Lose Yourself To Dance / Get Lucky") })
        assertTrue(songs.any { it.artist == "Daft Punk" && (it.streams ?: 0) > 1_000_000 })
    }

    @Test
    fun `the song search gives album, artists and length`() {
        val songs = client.parseSearchTracks(load("search_songs_daft_punk.json"))
        assertEquals(20, songs.size)
        assertTrue(songs.all { it.durationMs > 0 })
        val crush = songs.first { it.title.startsWith("Instant Crush") }
        assertEquals("Daft Punk, Julian Casablancas", crush.artist)
        assertEquals("MPREb_K8qWMWVqXGi", crush.albumId)
    }

    @Test
    fun `counts are the numbers shown`() {
        assertEquals(4_100_000_000L, YouTubeMusicClient.parseStreamCount("4.1B views"))
        assertEquals(1_200_000L, YouTubeMusicClient.parseStreamCount("1.2M plays"))
    }

    private fun card(vararg subtitle: String, artistId: String? = null): Track {
        val runs = subtitle.joinToString(""",{"text":" • "},""") { text ->
            val link = if (artistId == null || text != subtitle.first()) "" else
                ""","navigationEndpoint":{"browseEndpoint":{"browseId":"$artistId","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}"""
            """{"text":"$text"$link}"""
        }
        val page = """{"sectionListRenderer":{"contents":[{"musicCarouselShelfRenderer":{
            "header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Shelf"}]}}},
            "contents":[{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Song"}]},"subtitle":{"runs":[$runs]},
            "navigationEndpoint":{"watchEndpoint":{"videoId":"aaaaaaaaaaa"}}}}]}}]}}"""
        val shelf = client.parseHomeFeed(listOf(JsonParser.parseString(page))).shelves.single()
        return (shelf.items.single() as YouTubeItem.Song).track
    }

    @Test
    fun `artists with a number in their name keep it on the home cards`() {
        assertEquals("Maroon 5", card("Maroon 5", "1.2B views", artistId = "UCBVjMGOIkavEAhyqpxJ73Dw").artist)
        assertEquals("883", card("883", "12 Mln visualizzazioni", artistId = "UCxxxxxxxxxxxxxxxxxxxxxx").artist)
        assertEquals("INNA", card("INNA", "182M views").artist)
    }
}
