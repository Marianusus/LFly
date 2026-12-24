package org.sonora.android.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test
import org.sonora.android.api.Track

class ShareUrlTest {
    private fun song(id: String, title: String = "Volare", artist: String = "Domenico Modugno") =
        Track(id = id, title = title, artist = artist, album = null, durationMs = 0L, coverUrl = null, streamUrl = null, provider = "")

    @Test
    fun `a song LFly knows on YouTube is shared with its own page`() {
        val song = song("yt_Z-DVi0ugelc")
        assertEquals("https://music.youtube.com/watch?v=Z-DVi0ugelc", shareUrl(song, SharePlatform.YOUTUBE_MUSIC))
        assertEquals("https://www.youtube.com/watch?v=Z-DVi0ugelc", shareUrl(song, SharePlatform.YOUTUBE))
        assertEquals("https://www.deezer.com/search/Volare+Domenico+Modugno", shareUrl(song, SharePlatform.DEEZER))
    }

    @Test
    fun `any other song is searched by name`() {
        for (id in listOf("dz_3135556", "local_-12345", "spotify_abc", "yt_senza-pagina")) {
            val song = song(id, title = "Questo & quello?")
            assertEquals("https://music.youtube.com/search?q=Questo+%26+quello%3F+Domenico+Modugno", shareUrl(song, SharePlatform.YOUTUBE_MUSIC))
            assertEquals("https://www.youtube.com/results?search_query=Questo+%26+quello%3F+Domenico+Modugno", shareUrl(song, SharePlatform.YOUTUBE))
        }
        assertEquals("https://www.deezer.com/track/3135556", shareUrl(song("dz_3135556"), SharePlatform.DEEZER))
        assertEquals("https://www.deezer.com/search/Volare+Domenico+Modugno", shareUrl(song("dz_"), SharePlatform.DEEZER))
    }
}
