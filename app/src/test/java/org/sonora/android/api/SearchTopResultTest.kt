package org.sonora.android.api

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonora.android.ui.songFirst

class SearchTopResultTest {

    private val client = YouTubeMusicClient()

    private fun card(title: String, subtitle: String, titleNav: String) = JsonParser.parseString(
        """{"contents":[{"musicCardShelfRenderer":{
            "title":{"runs":[{"text":"$title","navigationEndpoint":$titleNav}]},
            "subtitle":{"runs":[{"text":"$subtitle"}]}
        }}]}"""
    )

    @Test
    fun artistCardBecomesTheTopResult() {
        val nav = """{"browseEndpoint":{"browseId":"UCabc","browseEndpointContextSupportedConfigs":
            {"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}"""
        val top = client.parseSearchTopResult(card("Alexandra Stan", "Artist • 2M subscribers", nav))
        assertTrue(top is YouTubeItem.ArtistItem)
        assertEquals("Alexandra Stan", (top as YouTubeItem.ArtistItem).artist.name)
        assertEquals("UCabc", top.artist.browseId)
    }

    @Test
    fun albumCardBecomesTheTopResult() {
        val nav = """{"browseEndpoint":{"browseId":"MPREb_x","browseEndpointContextSupportedConfigs":
            {"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ALBUM"}}}}"""
        val top = client.parseSearchTopResult(card("After Hours", "Album • The Weeknd • 2020", nav)) as YouTubeItem.AlbumItem
        assertEquals("The Weeknd", top.album.artist)
        assertEquals("2020", top.album.year)
    }

    @Test
    fun songCardKeepsItsVideoArtistAndDuration() {
        val nav = """{"watchEndpoint":{"videoId":"4NRXx6U8ABQ"}}"""
        val top = client.parseSearchTopResult(card("Blinding Lights", "Song • The Weeknd • 3:20", nav)) as YouTubeItem.Song
        assertEquals("yt_4NRXx6U8ABQ", top.track.id)
        assertEquals("The Weeknd", top.track.artist)
        assertEquals(200_000L, top.track.durationMs)
    }

    @Test
    fun noCardNoTopResult() {
        assertNull(client.parseSearchTopResult(JsonParser.parseString("""{"contents":[]}""")))
    }

    @Test
    fun songFirstMovesTheListRowToTheFront() {
        fun t(id: String) = Track(id, id, "a", null, 0, null)
        val list = listOf(t("yt_a"), t("yt_b"), t("yt_c"))
        assertEquals(listOf("yt_c", "yt_a", "yt_b"), songFirst(t("yt_c"), list).map { it.id })
        assertEquals(listOf("yt_z", "yt_a", "yt_b", "yt_c"), songFirst(t("yt_z"), list).map { it.id })
    }
}
