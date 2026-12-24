package org.sonora.android.api.lyrics

import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsTextTest {

    @Test
    fun splitArtistTitle_stripsVideoNoiseAndTopicSuffix() {
        val (title, artist) = LyricsText.splitArtistTitle(
            "Blinding Lights (Official Music Video)",
            "The Weeknd - Topic",
        )
        assertEquals("Blinding Lights", title)
        assertEquals("The Weeknd", artist)
    }

    @Test
    fun splitArtistTitle_swapsArtistTitleVideoTitles() {
        val (title, artist) = LyricsText.splitArtistTitle(
            "Edward Maya, Vika Jigulina - Stereo love (Radio Edit) (Lyrics)",
            "LyricsZone",
        )
        assertEquals("Stereo love", title)
        assertEquals("Edward Maya, Vika Jigulina", artist)
    }

    @Test
    fun splitArtistTitle_leavesCleanMetadataAlone() {
        val (title, artist) = LyricsText.splitArtistTitle("Jaded", "Spiritbox")
        assertEquals("Jaded", title)
        assertEquals("Spiritbox", artist)
    }

    @Test
    fun splitArtistTitle_removesRemasterSuffixWithoutSwapping() {
        val (title, artist) = LyricsText.splitArtistTitle("Love - Remastered 2011", "X")
        assertEquals("Love", title)
        assertEquals("X", artist)
    }

    @Test
    fun anXInsideAnArtistsNameIsNotACollaboration() {
        assertEquals("Max Pezzali", LyricsText.cleanArtist("Max Pezzali"))
        assertEquals("Alex Warren", LyricsText.cleanArtist("Alex Warren"))
        assertEquals("Felix Jaehn", LyricsText.cleanArtist("Felix Jaehn, Jasmine Thompson"))
        assertEquals("Anuel AA", LyricsText.cleanArtist("Anuel AA x Karol G"))
        assertEquals("Anuel AA", LyricsText.cleanArtist("Anuel AA X Karol G"))
        assertEquals("Daft Punk", LyricsText.cleanArtist("Daft Punk - Topic"))
    }

    @Test
    fun aTitleLosesItsTagsAndItsGuests() {
        assertEquals("Get Lucky", LyricsText.cleanTitle("Get Lucky (Official Audio) ft. Pharrell Williams, Nile Rodgers"))
        assertEquals("Get Lucky", LyricsText.cleanTitle("Get Lucky [feat. Pharrell Williams]"))
        assertEquals("Get Lucky", LyricsText.cleanTitle("Get Lucky (ft. Pharrell Williams)"))
        assertEquals("Get Lucky (Radio Edit)", LyricsText.cleanTitle("Get Lucky (Radio Edit - feat. Pharrell Williams and Nile Rodgers)"))
        assertEquals("One More Time", LyricsText.cleanTitle("One More Time | Official Video"))
        // A tag at the end does not take the title in brackets at its start with it.
        assertEquals("(I Can't Get No) Satisfaction", LyricsText.cleanTitle("(I Can't Get No) Satisfaction (Official Lyric Video)"))
        assertEquals("Stayin' (Alive)", LyricsText.cleanTitle("Stayin' (Alive)"))
    }

    @Test
    fun whatSaysTheVersionAfterADashIsNotTheTitle() {
        for (note in listOf("2011 Remaster", "Radio Edit", "Live", "Live at Wembley", "Single Version", "Original Mix", "Acoustic", "Mono Version", "2003 Digital Remaster")) {
            assertEquals(note, "Bohemian Rhapsody" to "Queen", LyricsText.splitArtistTitle("Bohemian Rhapsody - $note", "Queen"))
        }
        // The words of a version are a title too.
        assertEquals("Radio Ga Ga" to "Queen", LyricsText.splitArtistTitle("Queen - Radio Ga Ga", "LyricsZone"))
        assertEquals("Live Forever" to "Oasis", LyricsText.splitArtistTitle("Oasis - Live Forever", "LyricsZone"))
    }

    @Test
    fun aVideoOnTheArtistsOwnChannelGivesItsTitleAlone() {
        assertEquals("Get Lucky" to "Daft Punk", LyricsText.splitArtistTitle("Daft Punk - Get Lucky (Official Video)", "Daft Punk"))
        assertEquals("Get Lucky" to "Daft Punk", LyricsText.splitArtistTitle("Daft Punk - Get Lucky", "DaftPunkVEVO"))
        assertEquals("Love The Way You Lie" to "Eminem", LyricsText.splitArtistTitle("Eminem, Rihanna - Love The Way You Lie", "Eminem"))
        assertEquals("Get Lucky" to "Daft Punk", LyricsText.splitArtistTitle("Get Lucky - Daft Punk", "Daft Punk"))
    }
}
