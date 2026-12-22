package org.sonora.android.data

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.sonora.android.api.ArtistCredit
import org.sonora.android.api.Track
import java.time.LocalDate
import java.time.ZoneOffset

class ListeningStatsTest {
    private fun track(id: String, title: String = "Song $id", artist: String = "Artist $id", artists: List<ArtistCredit>? = null) =
        Track(id = id, title = title, artist = artist, album = null, durationMs = 200_000L, coverUrl = null, artists = artists)

    private fun play(track: Track, plays: Int, ms: Long = 0L, last: Long = 0L) = SongPlays(track, plays, ms, last)

    @Test fun nothingPlayedIsNull() {
        assertNull(listeningStats(emptyList()))
        assertNull(listeningStats(listOf(play(track("a"), 0, ms = 9_000L))))
    }

    @Test fun theSameSongFromTwoSourcesIsOne() {
        val stats = listeningStats(
            listOf(
                play(track("yt_1", "Doua Telefoane (feat. Mr. Juve)", "Denisa"), 4, last = 100L),
                play(track("other"), 5, last = 300L),
                play(track("spotify_1", "Doua Telefoane", "Denisa"), 3, last = 200L),
            )
        )!!
        assertEquals(12, stats.plays)
        assertEquals(2, stats.songCount)
        assertEquals(listOf("spotify_1" to 7, "other" to 5), stats.songs.map { it.track.id to it.plays })
    }

    @Test fun songsNeverPlayedAreLeftOut() {
        // The later entry of the same song was opened but never played: it adds and shows nothing.
        val stats = listeningStats(
            listOf(play(track("a", "One", "X"), 2, last = 1L), play(track("b", "One", "X"), 0, last = 9L), play(track("c"), 0))
        )!!
        assertEquals(1, stats.songCount)
        assertEquals(1, stats.artistCount)
        assertEquals("a", stats.songs.single().track.id)
    }

    @Test fun titlesInOtherScriptsStayApart() {
        val stats = listeningStats(listOf(play(track("a", "夜に駆ける", "YOASOBI"), 2), play(track("b", "群青", "YOASOBI"), 1)))!!
        assertEquals(2, stats.songCount)
        assertEquals(2, stats.songs.map { it.key }.distinct().size)
        assertEquals(1, stats.artistCount)
    }

    @Test fun everyCreditedArtistCountsOnceASong() {
        val a = ArtistCredit("Ana")
        val b = ArtistCredit("Boh", browseId = "UCboh")
        val stats = listeningStats(
            listOf(
                play(track("1", artist = "Ana, Boh", artists = listOf(a, b, ArtistCredit("ANA"))), 3),
                play(track("2", artist = "Boh"), 2),
            )
        )!!
        assertEquals(5, stats.plays)
        assertEquals(listOf("Boh" to 5, "Ana" to 3), stats.artists.map { it.credit.displayName to it.plays })
        // The page's id is kept from the one song that carries it.
        assertEquals("UCboh", stats.artists.first().credit.artistId)
    }

    @Test fun tiesKeepOneOrderWhateverTheInput() {
        val entries = listOf(
            play(track("a", "A"), 2, ms = 10L),
            play(track("b", "B"), 2, ms = 20L),
            play(track("c", "C"), 2, last = 5L),
            play(track("e", "E"), 2),
            play(track("d", "D"), 2),
        )
        val expected = listOf("b", "a", "c", "d", "e")
        assertEquals(expected, listeningStats(entries)!!.songs.map { it.track.id })
        assertEquals(expected, listeningStats(entries.reversed())!!.songs.map { it.track.id })
        assertEquals(expected.map { "Artist $it" }, listeningStats(entries.reversed())!!.artists.map { it.credit.displayName })
    }

    @Test fun theListsAreCutButNotTheCounts() {
        val stats = listeningStats((1..130).map { play(track("$it"), it) })!!
        assertEquals(100, stats.songs.size)
        assertEquals(10, stats.artists.size)
        assertEquals(130, stats.songCount)
        assertEquals(130, stats.artistCount)
        assertEquals((1..130).sum(), stats.plays)
        assertEquals("130", stats.songs.first().track.id)
    }

    @Test fun readsBothCounts() {
        val lifetime = listOf(PlayStat(track("a"), playCount = 3, completionCount = 1, lastPlayedAtEpochMs = 7L), PlayStat(track("b"), completionCount = 2))
        assertEquals(3, listeningStats(lifetime.lifetimePlays())!!.plays)

        val month = MonthListening("2026-12", 0L, listOf(MonthSong(track("a"), 40_000L, 1), MonthSong(track("b"), 5_000L, 0)))
        assertEquals(listOf("a"), listeningStats(month.monthPlays())!!.songs.map { it.track.id })
    }

    @Test fun saysTheDayOnlyWhenTheMonthWasUnderWay() {
        fun since(day: Int) = MonthListening("2026-12", LocalDate.of(2026, 12, day).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        assertEquals(14, since(14).countedFromDay(ZoneOffset.UTC))
        assertNull(since(1).countedFromDay(ZoneOffset.UTC))
        assertNull(since(14).copy(month = "2027-01").countedFromDay(ZoneOffset.UTC))
    }

    @Test fun legacyCommaSpotifyArtistsSplitWhenKnownSoloWhileKeepingRealCommaNames() {
        val stats = listeningStats(
            listOf(
                play(track("s1", "A", "Tedua, Lazza", listOf(ArtistCredit("Tedua, Lazza"))), 10),
                play(track("s2", "B", "Lazza", listOf(ArtistCredit("Lazza"))), 6),
                play(track("s3", "C", "Lazza, Sfera Ebbasta", listOf(ArtistCredit("Lazza, Sfera Ebbasta"))), 5),
                play(track("s4", "D", "Tyler, The Creator", listOf(ArtistCredit("Tyler, The Creator"))), 4),
            )
        )!!
        assertEquals(
            listOf("Lazza" to 21, "Tedua" to 10, "Sfera Ebbasta" to 5, "Tyler, The Creator" to 4),
            stats.artists.map { it.credit.displayName to it.plays }
        )
        assertEquals(4, stats.artistCount)
    }

    @Test fun mergedSongKeepsBestCreditedVariantArtists() {
        val yt = track("yt_1", "Song", "Tedua, Lazza", listOf(ArtistCredit("Tedua", browseId = "UCt"), ArtistCredit("Lazza", browseId = "UCl")))
        val sp = track("sp_1", "Song", "Tedua, Lazza", listOf(ArtistCredit("Tedua, Lazza")))
        val stats = listeningStats(listOf(play(yt, 40, last = 100L), play(sp, 1, last = 200L)))!!
        assertEquals(1, stats.songCount)
        assertEquals(41, stats.plays)
        assertEquals(listOf("Tedua" to "UCt", "Lazza" to "UCl"), stats.artists.map { it.credit.displayName to it.credit.artistId })
    }

    @Test fun mixedScriptTitlesAndArtistsStayApart() {
        val stats = listeningStats(
            listOf(
                play(track("k1", "Butterfly", "방탄소년단"), 9),
                play(track("k2", "Butterfly", "木村カエラ"), 4),
                play(track("r1", "Часть 1", "Miyagi"), 9),
                play(track("r2", "Глава 1", "Miyagi"), 4),
            )
        )!!
        assertEquals(4, stats.songCount)
        assertEquals(3, stats.artistCount)
    }

    @Test fun unknownLocalPlaceholderExcludedFromArtists() {
        val stats = listeningStats(
            listOf(
                play(track("l1", "Clip 1", UNKNOWN_LOCAL_ARTIST), 10),
                play(track("l2", "Clip 2", UNKNOWN_LOCAL_ARTIST), 10),
                play(track("y1", "Hello", "Adele"), 9),
            )
        )!!
        assertEquals(3, stats.songCount)
        assertEquals(1, stats.artistCount)
        assertEquals(listOf("Adele" to 9), stats.artists.map { it.credit.displayName to it.plays })
    }

    @Test fun survivesGsonNullFieldsAndNamelessCredits() {
        val json = """[
            {"track":{"id":"t1","title":"Song","artist":"Adele","durationMs":1000,"artists":[{"browseId":"UC1"},{"name":"Adele","browseId":"UCa"}]},"playCount":3,"lastPlayedAtEpochMs":10},
            {"track":{"id":"t2","title":null,"artist":"Bad","durationMs":1000},"playCount":5,"lastPlayedAtEpochMs":20}
        ]"""
        val type = object : TypeToken<List<PlayStat>>() {}.type
        val parsed: List<PlayStat> = Gson().fromJson(json, type)
        val stats = listeningStats(parsed.lifetimePlays())!!
        assertEquals(1, stats.songCount)
        assertEquals(listOf("Adele" to "UCa"), stats.artists.map { it.credit.displayName to it.credit.artistId })
    }
}
