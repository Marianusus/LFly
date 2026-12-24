package org.sonora.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonora.android.ui.ScreenDestination.PlaylistDetail
import org.sonora.android.ui.ScreenDestination.TabContent
import org.sonora.android.ui.ScreenDestination.YouTubeAlbumPage
import org.sonora.android.ui.ScreenDestination.YouTubeArtistPage

/** Going back must find a page as it was left. */
class PageStackTest {
    private val pages = PageStack()

    @Test
    fun `each page keeps what it had loaded while others cover it`() {
        pages.push(YouTubeArtistPage("UC1"))
        pages.push(YouTubeAlbumPage("MPRE1"), loaded = "first artist")
        // Another artist, whose page uses the same place in memory as the first one's.
        pages.push(YouTubeArtistPage("UC2"), loaded = "album")
        assertEquals(4, pages.size)
        val album = pages.pop()
        assertEquals(YouTubeAlbumPage("MPRE1") to "album", album?.page to album?.loaded)
        val artist = pages.pop()
        assertEquals(YouTubeArtistPage("UC1") to "first artist", artist?.page to artist?.loaded)
    }

    @Test
    fun `a page open twice has two memories`() {
        pages.push(YouTubeArtistPage("UC1"))
        pages.push(YouTubeAlbumPage("MPRE1"), loaded = "before")
        pages.push(YouTubeArtistPage("UC1"), loaded = "album")
        pages.push(PlaylistDetail("p"), loaded = "after")
        assertEquals("after", pages.pop()?.loaded)
        assertEquals("album", pages.pop()?.loaded)
        assertEquals("before", pages.pop()?.loaded)
    }

    @Test
    fun `a page left before it had come in has nothing to show again`() {
        pages.push(YouTubeArtistPage("UC1"))
        pages.push(YouTubeAlbumPage("MPRE1"), loaded = null)
        assertNull(pages.pop()?.loaded)
    }

    @Test
    fun `a second tap while a page comes in does not open it twice`() {
        assertTrue(pages.push(YouTubeAlbumPage("MPRE1")))
        assertFalse(pages.push(YouTubeAlbumPage("MPRE1")))
        assertEquals(TabContent, pages.pop()?.page)
        assertNull(pages.pop())
    }

    @Test
    fun `a tab of the bar closes every page`() {
        pages.push(PlaylistDetail("a"))
        pages.push(PlaylistDetail("b"))
        pages.clear()
        assertEquals(listOf<ScreenDestination>(TabContent), pages.pages)
        assertNull(pages.pop())
    }
}
