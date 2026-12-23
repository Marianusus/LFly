package org.sonora.android.account

import com.google.gson.Gson
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonora.android.data.LibraryLists
import org.sonora.android.data.MusicRepository
import org.sonora.android.data.Playlist

/** A computer's offers answered by a real library, with its files. */
class LibrarySyncTest {
    private val phones = ArrayList<TestPhone>()
    private fun phone(favorites: String = "") = TestPhone(favorites).also { phones += it }

    @After
    fun tearDown() = phones.forEach { it.dir.deleteRecursively() }

    private fun TestPhone.answer(offer: com.google.gson.JsonObject, agreed: LibraryMerge.Agreed = LibraryMerge.Agreed()) =
        runBlocking { LibrarySync.merge(repository, offer, agreed) }

    private val new: Revs = mapOf("PC" to 0L)

    @Test
    fun theTwoLibrariesAreJoinedAndOnDiskWhenTheAnswerGoes() {
        val phone = phone("p1 both")
        val done = phone.answer(library("c1 both", new))
        assertEquals("p1 c1 both", done.answer.ids())
        assertEquals("p1 c1 both", phone.hearts)
        assertTrue(done.changed)
        val saved = Gson().fromJson(phone.file("favorites.json").readText(), List::class.java)
        assertEquals("already saved", 3, saved.size)
        assertEquals(mapOf("PC" to 0L, phone.library to 1L), LibraryMerge.revs(done.answer))
        // The same again: nothing to do.
        assertFalse(phone.answer(done.answer, done.agreed).changed)
    }

    @Test
    fun deletionsTravelBothWaysAndALostAnswerDeletesNothing() {
        val phone = phone("a b c")
        val first = phone.answer(library("a b c", new))
        phone.repository.removeFavorite("b")
        phone.repository.addFavorite(song("n"))
        val second = phone.answer(library("a b c", LibraryMerge.revs(first.answer)), first.agreed)
        assertEquals("n a c", second.answer.ids())
        // It never arrives: the computer still has the first one, and has deleted c.
        val third = phone.answer(library("a b", LibraryMerge.revs(first.answer)), second.agreed)
        assertEquals("n a", third.answer.ids())
        // This one does; then n is deleted there.
        assertEquals("a", phone.answer(library("a", LibraryMerge.revs(third.answer)), third.agreed).answer.ids())
        assertEquals("a", phone.hearts)
    }

    @Test
    fun aDamagedLibraryIsJoinedNotTakenForDeleted() {
        val phone = phone("a b")
        val first = phone.answer(library("a b", new))
        val before = phone.library
        for (name in listOf("favorites.json", "favorites.json.bak")) phone.file(name).writeText("[{\"id\":")
        phone.start()
        assertEquals("", phone.hearts)
        assertNotEquals("another library", before, phone.library)
        assertEquals("a b", phone.answer(library("a b", LibraryMerge.revs(first.answer)), first.agreed).answer.ids())
        assertEquals("a b", phone.hearts)
    }

    @Test
    fun theDownloadsStayHereInTheirPlace() {
        val phone = phone()
        val downloads = Playlist(id = MusicRepository.PLAYLIST_DOWNLOADED_ID, name = "Downloads", tracks = listOf(song("local_1")))
        val mine = Playlist(id = "mine", name = "Mine", updatedAt = 1)
        phone.repository.savePlaylist(downloads)
        phone.repository.savePlaylist(mine)
        phone.repository.reorderPlaylists(0, 1)
        assertEquals(listOf(downloads.id, "mine"), phone.repository.playlists.value.map { it.id })
        val theirs = Gson().toJsonTree(Playlist(id = "theirs", name = "Theirs", updatedAt = 1))
        val done = phone.answer(library("", new, listOf(theirs)))
        assertEquals("mine theirs", done.answer.ids("playlists"))
        assertEquals(listOf(downloads.id, "mine", "theirs"), phone.repository.playlists.value.map { it.id })
        assertEquals(downloads, phone.repository.playlists.value.first())
    }

    @Test
    fun theComputersLongHistoryIsKeptInTheAnswerAndCutHere() {
        val phone = phone()
        phone.repository.addToHistory(song("h0"))
        val long = (1..300).joinToString(" ") { "h$it" }
        val done = phone.answer(library("", new, history = "h0 $long"))
        assertEquals(301, words(done.answer.ids("history")).size)
        assertEquals(MusicRepository.MAX_HISTORY_SIZE, phone.repository.history.value.size)
        assertEquals("h0", phone.repository.history.value.first().id)
        // What this phone does not show any more was not deleted.
        phone.repository.addToHistory(song("n"))
        val next = phone.answer(library("", LibraryMerge.revs(done.answer), history = "h0 $long"), done.agreed)
        assertEquals("n h0 $long", next.answer.ids("history"))
    }

    @Test
    fun anEntryThatLacksAPartIsRepairedNotDropped() {
        val phone = phone()
        val bare = com.google.gson.JsonObject().apply { addProperty("id", "bare") }
        val offer = library("", new, listOf(bare)).apply { getAsJsonArray("favorites").add(bare) }
        val done = phone.answer(offer)
        val heart = phone.repository.favorites.value.single()
        assertEquals(listOf("bare", "", "", "Unknown"), listOf(heart.id, heart.title, heart.artist, heart.provider))
        assertEquals("" to 0, phone.repository.playlists.value.single().let { it.name to it.tracks.size })
        assertEquals("nothing here counts as deleted", "bare", phone.answer(offer.apply { add("revs", done.answer["revs"]) }, done.agreed).answer.ids())
    }

    @Test
    fun aLibraryEditedMeanwhileIsNotReplaced() = runBlocking {
        val repository = phone("a").repository
        val before = repository.library()
        repository.addFavorite(song("n"))
        assertNull(repository.replaceLibrary(before, LibraryLists(emptyList(), emptyList(), emptyList())))
        assertEquals(listOf("n", "a"), repository.favorites.value.map { it.id })
        val now = repository.library()
        val placed = repository.replaceLibrary(now, LibraryLists(listOf(song("b")), now.playlists, now.history))!!
        assertTrue(placed.isStill(repository.library()))
        assertEquals("b", repository.favorites.value.single().id)
    }
}
