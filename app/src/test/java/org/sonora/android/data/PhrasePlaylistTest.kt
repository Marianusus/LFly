package org.sonora.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonora.android.api.Track
import org.sonora.android.api.YouTubeArtist
import org.sonora.android.api.YouTubePlaylist
import java.io.IOException

class PhrasePlaylistTest {
    private fun terms(phrase: String) = phrasePlan(phrase).concepts.map { it.term }.toSet()

    private fun track(id: String, artist: String = "Artist $id", title: String = "Song $id", ms: Long = 200_000L, year: Int? = null) =
        Track(id = "yt_$id", title = title, artist = artist, album = null, durationMs = ms, coverUrl = null, streamUrl = "http://expires", provider = "YouTube", releaseYear = year)

    private fun list(title: String, count: Int? = 50) = YouTubePlaylist(title, null, title, trackCount = count, thumbnailUrl = null)

    private fun artist(name: String) = YouTubeArtist("UC_$name", null, name, null)

    // ---- Reading the phrase

    @Test fun italianPhrases() {
        assertEquals(setOf("sad", "driving", "night"), terms("canzoni tristi per guidare di notte"))
        assertEquals(setOf("rap", "italian", "2000s"), terms("rap italiano anni 2000"))
        assertEquals(setOf("rock", "1980s", "workout"), terms("Rock anni '80 per la palestra!"))
        assertEquals(setOf("happy", "summer", "1960s"), terms("musica allegra dell'estate, anni sessanta"))
        assertEquals(setOf("chill", "study", "piano"), terms("fammi una playlist di pianoforte rilassante per studiare"))
    }

    @Test fun englishPhrases() {
        assertEquals(setOf("happy", "running", "1990s"), terms("Make me a playlist of happy 90's songs for my run"))
        assertEquals(setOf("r&b", "love", "2016"), terms("romantic R&B from 2016"))
        assertEquals(setOf("r&b", "1990s"), terms("R’n’B anni 90"))
        assertEquals(setOf("lofi", "study", "rainy day"), terms("lo-fi to study on a rainy day"))
        assertEquals(setOf("drum and bass"), terms("drum and bass"))
    }

    @Test fun romanianPhrases() {
        assertEquals(setOf("manele", "party"), terms("manele de petrecere"))
        assertEquals(setOf("sad", "love", "romanian"), terms("melodii triste de dragoste românești"))
        assertEquals(setOf("oldies", "romanian", "1980s", "1990s"), terms("muzică veche românească din anii 80 și 90"))
        // Both ways of writing ș and ț.
        assertEquals(setOf("chill", "sleep"), terms("ceva liniștit pentru somn"))
        assertEquals(setOf("chill", "sleep"), terms("ceva liniştit pentru somn"))
    }

    @Test fun whatIsNotWantedIsLeftOut() {
        val plan = phrasePlan("musica per la festa senza trap e reggaeton, anni 90")
        assertEquals(setOf("party", "1990s"), plan.concepts.map { it.term }.toSet())
        assertEquals(setOf("trap", "reggaeton"), plan.without.map { it.term }.toSet())
        assertFalse(plan.text.contains("trap"))
        assertEquals(setOf("rap", "trap", "drill"), phrasePlan("palestra senza rap, trap e drill").without.map { it.term }.toSet())
        assertEquals(setOf("vasco", "rossi"), phrasePlan("rock italiano senza Vasco Rossi").withoutWords)
        assertEquals(setOf("manele"), phrasePlan("muzică de nuntă fără manele").without.map { it.term }.toSet())
    }

    @Test fun negationsAsPeopleWriteThem() {
        for (phrase in listOf("musica non troppo triste", "not too sad songs", "I don't want sad songs", "I don’t want sad songs", "muzică nu prea tristă")) {
            val plan = phrasePlan(phrase)
            assertEquals(phrase, setOf("sad"), plan.without.map { it.term }.toSet())
            assertTrue(phrase, plan.concepts.isEmpty() && plan.withoutWords.isEmpty())
        }
        val plan = phrasePlan("rock senza Vasco Rossi, anni 90")
        assertEquals(setOf("rock", "1990s"), plan.concepts.map { it.term }.toSet())
        assertEquals(setOf("vasco", "rossi"), plan.withoutWords)
        assertEquals(setOf("rap"), phrasePlan("rock senza ballate e rap").without.map { it.term }.toSet())
    }

    @Test fun withoutWordsIsInstrumental() {
        for (phrase in listOf("musica per studiare senza parole", "study music without lyrics", "muzică fără versuri pentru învățat")) {
            val plan = phrasePlan(phrase)
            assertEquals(phrase, setOf("instrumental", "study"), plan.concepts.map { it.term }.toSet())
            assertTrue(phrase, plan.withoutWords.isEmpty())
        }
        val title = "Musica per studiare senza parole"
        assertEquals(listOf(title), choosePhrasePlaylists(phrasePlan(title), listOf(list(title))).map { it.first.title })
    }

    @Test fun nothingToUnderstand() {
        for (phrase in listOf("", "   ", "?!… 🎧", "❤️", "fammi una playlist", "some music for me please", "o melodie")) {
            assertTrue(phrase, phrasePlan(phrase).isEmpty)
        }
        val nonsense = phrasePlan("asdfgh qwerty")
        assertTrue(nonsense.concepts.isEmpty())
        assertEquals(listOf("asdfgh", "qwerty"), nonsense.rest)
    }

    @Test fun searches() {
        assertEquals(
            listOf("canzoni tristi per guidare di notte", "sad night driving songs", "sad night songs"),
            phrasePlan("Vorrei una playlist di canzoni tristi per guidare di notte").searches()
        )
        assertEquals(listOf("rap italiano anni 2000", "italian rap 2000s"), phrasePlan("rap italiano anni 2000").searches())
        assertEquals(listOf("грустные песни"), phrasePlan("грустные песни").searches())
    }

    // ---- Artists

    @Test fun artistGuesses() {
        assertEquals("vasco rossi", phrasePlan("canzoni di Vasco Rossi").artistGuesses.first())
        assertTrue("daft punk" in phrasePlan("qualcosa come i Daft Punk per correre").artistGuesses)
        assertTrue("eminem" in phrasePlan("rap eminem").artistGuesses)
        assertTrue("florin salam" in phrasePlan("melodii cu Florin Salam").artistGuesses)
        assertTrue("fabrizio de andre" in phrasePlan("Fabrizio De André").artistGuesses)
        assertTrue(phrasePlan("canzoni di Natale").artistGuesses.isEmpty())
        assertTrue(phrasePlan("manele de petrecere").artistGuesses.isEmpty())
        val two = phrasePlan("canzoni di Vasco Rossi e Ligabue").artistGuesses
        assertTrue(two.toString(), two.containsAll(listOf("vasco rossi", "ligabue")))
    }

    @Test fun whoTheMusicIsForIsNotAnArtist() {
        for (phrase in listOf("canzoni per la mia ragazza", "songs for my girlfriend", "party songs with friends", "vreau să ascult ceva vesel")) {
            assertEquals(phrase, emptyList<String>(), phrasePlan(phrase).artistGuesses)
        }
        assertEquals("rage against the machine", phrasePlan("Rage Against the Machine").artistGuesses.first())
        assertEquals("panic at the disco", phrasePlan("Panic! at the Disco").artistGuesses.first())
    }

    @Test fun likeThoseOfAnArtist() {
        assertTrue(phrasePlan("canzoni come quelle di Vasco Rossi", listOf("vasco rossi")).similar)
        assertTrue(phrasePlan("songs similar to those of Adele", listOf("adele")).similar)
        assertTrue(phrasePlan("melodii precum cele de la Holograf", listOf("holograf")).similar)
    }

    @Test fun theMostPlayedSongsOfAnArtistKeepTheirLength() {
        val songs = artistPageSongs(top = listOf(track("1", ms = 0L), track("2", ms = 0L)), all = listOf(track("1"), track("2"), track("3")))
        assertEquals(listOf("yt_1", "yt_2", "yt_3"), songs.filter { isPhraseSong(it, phrasePlan("Vasco Rossi")) }.map { it.id })
    }

    @Test fun aKnownArtistIsNotAGenre() {
        val like = phrasePlan("qualcosa come i Daft Punk per correre", listOf("daft punk"))
        assertEquals(setOf("running"), like.concepts.map { it.term }.toSet())
        assertTrue(like.similar)
        assertFalse(phrasePlan("I'd like some Queen", listOf("queen")).similar)
        assertTrue(phrasePlan("ceva ca Coldplay", listOf("coldplay")).similar)
        assertFalse(phrasePlan("melodii cu Florin Salam", listOf("florin salam")).similar)
    }

    @Test fun artistsMatchByWholeName() {
        val matched = matchPhraseArtists(
            listOf(
                "ricchi e poveri" to listOf(artist("Ricchi E Poveri")),
                "poveri" to listOf(artist("Poveri")),
                "weeknd" to listOf(artist("The Weeknd")),
                "vasco" to listOf(artist("Vasco Rossi")),
                "amici" to listOf(artist("A"), artist("B"), artist("C"), artist("Amici")),
            )
        )
        assertEquals(listOf("Ricchi E Poveri", "The Weeknd"), matched.map { it.second.name })
    }

    // ---- Choosing playlists

    @Test fun playlistsThatFitComeFirst() {
        val plan = phrasePlan("rap italiano anni 2000")
        val chosen = choosePhrasePlaylists(
            plan,
            listOf(
                list("Top Hits"), list("Rap USA 2000s"), list("Rap italiano anni 90"), list("French Rap 2000s"),
                list("Rap Italiano 2000"), list("Rap ITA 2005"), list("Rap italiano anni 2000 karaoke"), list("Rap italiano 2000s corta", count = 2),
            )
        )
        assertEquals(listOf("Rap Italiano 2000", "Rap ITA 2005", "Rap USA 2000s"), chosen.map { it.first.title })
        assertEquals(listOf(true, true, false), chosen.map { it.second })
    }

    @Test fun ruledOutPlaylistsAreNotOpened() {
        val plan = phrasePlan("festa senza reggaeton")
        assertEquals(listOf("Party Hits"), choosePhrasePlaylists(plan, listOf(list("Reggaeton Party"), list("Party Hits"))).map { it.first.title })
    }

    @Test fun nonsenseChoosesNothing() {
        assertTrue(choosePhrasePlaylists(phrasePlan("asdfgh qwerty"), listOf(list("Top Hits"), list("Chill Mix"))).isEmpty())
        assertTrue(phraseSongResults(phrasePlan("asdfgh qwerty"), listOf(track("a"), track("b"))).isEmpty())
    }

    // ---- Combining

    private val sad = phrasePlan("canzoni tristi")

    @Test fun sharedSongsFirstNoDoublesAtMostForty() {
        val both = track("both")
        val songs = combinePhraseSongs(
            sad,
            listOf(
                PhraseLane((1..40).map { track("a$it") } + both, close = true),
                PhraseLane((1..40).map { track("b$it") } + both.copy(id = "yt_other"), close = true),
            )
        )
        assertEquals("Song both", songs.first().title)
        assertEquals(PHRASE_MAX_SONGS, songs.size)
        assertEquals(songs.size, songs.map { songIdentity(it) }.toSet().size)
        assertTrue(songs.all { it.streamUrl == null })
    }

    @Test fun capPerArtistUnlessTooFew() {
        val one = (1..30).map { track("u$it", artist = "Uno") }
        val many = combinePhraseSongs(sad, listOf(PhraseLane(one + (1..30).map { track("x$it") }, close = true)))
        assertEquals(3, many.count { it.artist == "Uno" })
        assertEquals(20, combinePhraseSongs(sad, listOf(PhraseLane(one, close = true))).size)
    }

    @Test fun lessFittingOnlyFillUp() {
        val loose = PhraseLane((1..50).map { track("l$it") }, close = false)
        assertEquals(30, combinePhraseSongs(sad, listOf(PhraseLane((1..30).map { track("c$it") }, close = true), loose)).size)
        val few = combinePhraseSongs(sad, listOf(PhraseLane((1..8).map { track("c$it") }, close = true), loose))
        assertEquals(20, few.size)
        assertTrue(few.take(8).all { it.id.startsWith("yt_c") })
    }

    @Test fun leavesOutWhatIsNotASong() {
        val plan = phrasePlan("rock anni 80 senza ballate")
        val good = track("ok", year = 1985)
        val bad = listOf(
            track("long", ms = 3_600_000L), track("short", ms = 20_000L), track("unknown", ms = 0L),
            track("karaoke", title = "Africa (Karaoke Version)"), track("podcast", title = "Il podcast del rock"),
            track("late", year = 2015), track("ruled", title = "Le ballate"), track("generic", artist = "YouTube"),
        )
        assertEquals(listOf(good), (bad + good).filter { isPhraseSong(it, plan) })
        assertTrue(isPhraseSong(track("k", title = "Africa (Karaoke Version)"), phrasePlan("karaoke anni 80")))
        val songs = combinePhraseSongs(sad, listOf(PhraseLane((1..30).map { track("$it") }, close = true))) { it.id == "yt_7" }
        assertEquals(29, songs.size)
    }

    // ---- All together, with an invented catalogue

    private open inner class Catalogue : PhraseSource {
        val asked = mutableListOf<String>()
        override suspend fun playlists(query: String): List<YouTubePlaylist> = listOf(list("Sad Songs"), list("Canzoni tristi"), list("Workout")).also { synchronized(asked) { asked += query } }
        override suspend fun playlistSongs(id: String) = (1..60).map { track("$id-$it") }
        override suspend fun songs(query: String) = (1..30).map { track("$query-$it", title = "Titolo $it", artist = if (it % 2 == 0) "Vasco Rossi" else "Altro") }
        override suspend fun artists(name: String) = listOf(artist("Vasco Rossi"))
        override suspend fun artistSongs(browseId: String) = (1..5).map { track("top$it", artist = "Vasco Rossi") }
        override suspend fun radio(track: Track) = (1..25).map { track("radio-${track.id}-$it") }
    }

    @Test fun fromPhraseToSongs() = runBlocking {
        val songs = makePhrasePlaylist("canzoni tristi", Catalogue())
        assertEquals(PHRASE_MAX_SONGS, songs.size)
        assertFalse(songs.any { "Workout" in it.id })
        val vasco = makePhrasePlaylist("canzoni di Vasco Rossi", Catalogue())
        assertEquals(20, vasco.size)
        assertTrue(vasco.all { it.artist == "Vasco Rossi" })
        val like = makePhrasePlaylist("qualcosa come Vasco Rossi", Catalogue())
        assertTrue(like.count { it.artist == "Vasco Rossi" } <= 3 && like.size == PHRASE_MAX_SONGS)
    }

    @Test fun emptyAndNonsenseGiveNothing() = runBlocking {
        val catalogue = Catalogue()
        assertTrue(makePhrasePlaylist("  ", catalogue).isEmpty())
        assertTrue(makePhrasePlaylist("fammi una playlist", catalogue).isEmpty())
        assertTrue(catalogue.asked.isEmpty())
        assertTrue(makePhrasePlaylist("asdfgh qwerty", catalogue).isEmpty())
    }

    @Test fun aSilentCatalogueIsAnError() {
        val silent = object : Catalogue() {
            override suspend fun playlists(query: String) = throw IOException("offline")
        }
        assertThrows(IOException::class.java) { runBlocking { makePhrasePlaylist("canzoni tristi", silent) } }
    }

    @Test fun playlistsThatDoNotOpenAreAnError() {
        val shut = object : Catalogue() {
            override suspend fun playlistSongs(id: String) = throw IOException("403")
            override suspend fun songs(query: String) = emptyList<Track>()
        }
        assertThrows(IOException::class.java) { runBlocking { makePhrasePlaylist("canzoni tristi", shut) } }
        // One that opens is enough.
        val one = object : Catalogue() {
            override suspend fun playlistSongs(id: String) =
                if (id == "Sad Songs") super.playlistSongs(id) else throw IOException("403")
        }
        assertEquals(PHRASE_MAX_SONGS, runBlocking { makePhrasePlaylist("canzoni tristi", one) }.size)
    }

    @Test fun cancellingStopsTheSearches() = runBlocking {
        val started = CompletableDeferred<Unit>()
        var opened = false
        val slow = object : Catalogue() {
            override suspend fun playlists(query: String): List<YouTubePlaylist> {
                started.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
            override suspend fun playlistSongs(id: String) = super.playlistSongs(id).also { opened = true }
        }
        val job = launch { makePhrasePlaylist("canzoni tristi", slow) }
        started.await()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertFalse(opened)
    }
}
