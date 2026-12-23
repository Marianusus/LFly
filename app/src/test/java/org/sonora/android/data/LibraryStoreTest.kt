package org.sonora.android.data

import android.content.ContextWrapper
import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.sonora.android.api.Track
import java.io.File
import java.nio.file.Files

/** How the library is read at the start and kept on disk. */
class LibraryStoreTest {
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("lfly-store").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun song(id: String) = Track(id = id, title = id, artist = "x", album = null, durationMs = 0L, coverUrl = null)
    private fun file(name: String) = File(dir, name)
    private fun repository() = MusicRepository(ContextWrapper(null), storageDir = dir)
    private fun loaded() = repository().also { runBlocking { it.awaitLibraryLoaded() } }
    private fun ids(name: String): List<String> = JsonParser.parseString(file(name).readText()).asJsonArray.map { entry ->
        val o = entry.asJsonObject
        (o["id"] ?: o["track"].asJsonObject["id"]).asString
    }

    private fun eventually(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!runCatching(condition).getOrDefault(false)) {
            if (System.currentTimeMillis() > end) throw AssertionError("Never happened: $what")
            Thread.sleep(5)
        }
    }

    @Test
    fun anEditMadeWhileTheLibraryIsStillBeingReadDoesNotReplaceIt() {
        repeat(10) {
            dir.listFiles()!!.forEach { it.delete() }
            file("favorites.json").writeText(Gson().toJson(listOf(song("a"), song("b"))))
            file("history.json").writeText(Gson().toJson(listOf(song("a"), song("b"))))
            file("playlists.json").writeText(Gson().toJson(listOf(Playlist(id = "p", name = "P"))))
            file("play_stats.json").writeText(Gson().toJson(listOf(PlayStat(song("a"), playCount = 7), PlayStat(song("b"), playCount = 1))))
            file("disliked_tracks.json").writeText(Gson().toJson(listOf(song("d"))))
            file("playlist_stats.json").writeText(Gson().toJson(listOf(PlaylistPlayStat("p", playCount = 3))))
            // LFly starts for a widget or a headset button, and what it was asked comes first.
            val repository = repository()
            repository.addFavorite(song("n"))
            repository.addToHistory(song("a"))
            repository.createPlaylist("New")
            repository.incrementPlayCount(song("a"))
            repository.addDislike(song("e"))
            repository.recordPlaylistPlay("p")
            runBlocking { repository.awaitLibraryLoaded() }
            assertEquals(listOf("n", "a", "b"), repository.favorites.value.map { it.id })
            assertEquals(listOf("a", "b"), repository.history.value.map { it.id })
            assertEquals(listOf("New", "P"), repository.playlists.value.map { it.name })
            assertEquals(mapOf("a" to 8, "b" to 1), repository.playStats.value.associate { it.track.id to it.playCount })
            assertEquals(setOf("d", "e"), repository.dislikedTrackIds.value)
            assertEquals(4, repository.playlistPlayStats.value.single().playCount)
            eventually("the favourites are saved whole") { ids("favorites.json") == listOf("n", "a", "b") }
            eventually("the playlists are saved whole") { ids("playlists.json").size == 2 }
            eventually("the counts are saved whole") { ids("play_stats.json").toSet() == setOf("a", "b") }
        }
    }

    @Test
    fun aLibraryKeepsItsIdUntilItStartsOver() {
        val new = loaded().libraryId
        assertFalse("a first start", new.startsWith(MusicRepository.FOUND))
        assertEquals(new, loaded().libraryId)
        MusicRepository.startOver(dir)
        assertNotEquals(new, loaded().libraryId)
    }

    @Test
    fun aLibraryFromBeforeTheIdsIsFound() {
        file("favorites.json").writeText(Gson().toJson(listOf(song("a"))))
        val id = loaded().libraryId
        assertTrue(id, id.startsWith(MusicRepository.FOUND))
        assertEquals(id, loaded().libraryId)
    }

    @Test
    fun whatADamagedFileLostWasNotDeleted() {
        val repository = loaded()
        repository.addFavorite(song("a"))
        eventually("saved") { ids("favorites.json") == listOf("a") }
        repository.addFavorite(song("b"))
        eventually("saved") { ids("favorites.json") == listOf("b", "a") }
        // The write stopped between its two steps: the version before is whole, and nothing is damaged.
        file("favorites.json").delete()
        val again = loaded()
        assertEquals(listOf("a"), again.favorites.value.map { it.id })
        assertEquals(repository.libraryId, again.libraryId)
        file("favorites.json").writeText("[{\"id\":\"b\"")
        val damaged = loaded()
        assertEquals("the version before", listOf("a"), damaged.favorites.value.map { it.id })
        assertNotEquals(repository.libraryId, damaged.libraryId)
        assertTrue("the damaged one is kept", dir.listFiles()!!.any { it.name.startsWith("favorites.json.corrupt-") })
    }

    @Test
    fun aSongThatLacksAPartDoesNotStopTheStart() {
        file("favorites.json").writeText("""[{"id":"a"}, null, {"title":"no id"}, {"id":"b","title":"B","artist":"x","provider":"YouTube","artists":[{"role":"PRIMARY"},{"name":"x"}]}]""")
        file("playlists.json").writeText("""[{"id":"p"}, {"id":"q","name":"Q","tracks":[null,{"id":"c"}]}]""")
        file("play_stats.json").writeText("""[{"playCount":3}, {"track":{"id":"a"},"playCount":2}]""")
        file("mixes.json").writeText("""[{"id":"m"}, null]""")
        val repository = loaded()
        assertEquals(listOf("a" to "", "b" to "B"), repository.favorites.value.map { it.id to it.title })
        assertEquals(listOf("x"), repository.favorites.value.last().artists!!.map { it.name })
        assertEquals(listOf("" to 0, "Q" to 1), repository.playlists.value.map { it.name to it.tracks.size })
        assertEquals(2, repository.playStats.value.single().playCount)
        assertEquals(listOf("m"), repository.mixes.value.map { it.id })
        eventually("saved as repaired") { ids("favorites.json") == listOf("a", "b") }
    }

    private class Phone(private val root: File) : ContextWrapper(null) {
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getNoBackupFilesDir() = File(root, "no_backup").apply { mkdirs() }
    }

    @Test
    fun anImportedBackupTakesThePlaceOfTheLibraryAtTheNextStart() {
        val phone = Phone(dir)
        val files = phone.filesDir
        val prefs = File(dir, "shared_prefs").apply { mkdirs() }
        File(files, "favorites.json").writeText("[\"here\"]")
        File(files, "favorites.json.bak").writeText("[\"older\"]")
        File(files, "history.json").writeText("[\"not in the backup\"]")
        File(prefs, "sonora_settings.xml.bak").writeText("stale")
        val before = MusicRepository.startOver(files)
        BackupManager.finishImport(phone)
        assertEquals("nothing to import", before, File(files, "library-id").readText())

        val ready = File(phone.noBackupFilesDir, "backup-import")
        File(ready, "files/automix").mkdirs()
        File(ready, "shared_prefs").mkdirs()
        File(ready, "files/favorites.json").writeText("[\"restored\"]")
        File(ready, "files/automix/a.json").writeText("{}")
        File(ready, "shared_prefs/sonora_settings.xml").writeText("restored")
        BackupManager.finishImport(phone)
        assertEquals("[\"restored\"]", File(files, "favorites.json").readText())
        assertFalse(File(files, "favorites.json.bak").exists())
        assertEquals("[\"not in the backup\"]", File(files, "history.json").readText())
        assertEquals("{}", File(files, "automix/a.json").readText())
        assertEquals("restored", File(prefs, "sonora_settings.xml").readText())
        assertFalse("the preferences' own copy would win", File(prefs, "sonora_settings.xml.bak").exists())
        assertNotEquals("the sync joins it with the others", before, File(files, "library-id").readText())
        assertFalse(ready.exists())
    }
}
