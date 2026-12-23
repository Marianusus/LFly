package org.sonora.android.account

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonora.android.account.LibraryMerge.Agreed
import org.sonora.android.account.LibraryMerge.Base
import org.sonora.android.account.LibraryMerge.Snapshot
import org.sonora.android.data.MusicRepository

/** The same cases as the computer's `library_merge.rs`: both sides must merge alike. */
class LibraryMergeTest {
    private fun t(id: String): JsonElement = JsonObject().apply { addProperty("id", id); addProperty("title", id) }
    private fun words(ids: String) = ids.split(' ').filter { it.isNotEmpty() }
    private fun list(ids: String) = words(ids).map(::t)
    private fun p(id: String, name: String, at: Long): JsonElement = JsonObject().apply {
        addProperty("id", id); addProperty("name", name); addProperty("updatedAt", at)
    }
    private fun said(l: List<JsonElement>) = l.joinToString(" ") { it.asJsonObject["id"].asString }
    private fun name(playlist: JsonElement) = playlist.asJsonObject["name"].asString
    private fun hearts(ids: String) = Snapshot(favorites = list(ids))
    private fun hearts(base: Base, local: String, remote: String) = said(LibraryMerge.merge(base, hearts(local), hearts(remote)).favorites)
    private fun heartsBase(ids: String) = Base(favorites = words(ids).toSet())

    @Test
    fun theFirstSyncJoinsBothLibraries() {
        assertEquals("a b c", hearts(Base(), "a b", "b c"))
        assertEquals("a b c d", hearts(Base(), "a b", "c d"))
    }

    @Test
    fun aDeletionOnEitherSideWinsOverTheBase() {
        // This phone removed c and added d; the computer removed b.
        assertEquals("a d", hearts(heartsBase("a b c"), "a b d", "a c"))
    }

    @Test
    fun aNewSongGoesWhereTheOtherSideHasIt() {
        fun both(local: String, remote: String) = hearts(heartsBase("a b c"), local, remote)
        assertEquals("a heart is on top there, and here", "n a b c", both("a b c", "n a b c"))
        assertEquals("two new ones keep their order", "m n1 n2 a b c", both("m a b c", "n1 n2 a b c"))
        assertEquals("a x y b c z", both("a b c", "a x y b c z"))
        assertEquals("in this side's order", "c b a x", both("c b a", "a x b c"))
        assertEquals("after the last one that is still here", "n x c", both("a c", "n b x c"))
    }

    @Test
    fun anEmptyListWasLostNotEmptied() {
        assertEquals("a b c d e", hearts(heartsBase("a b c d e"), "a b c d e", ""))
        assertEquals("a b c d e", hearts(heartsBase("a b c d e"), "", "a b c d e"))
        // A few songs can be removed one by one.
        assertEquals("", hearts(heartsBase("a b"), "a b", ""))
    }

    @Test
    fun theNewerEditOfAPlaylistWins() {
        val base = Base(playlists = setOf("p"))
        val old = Snapshot(playlists = listOf(p("p", "Old", 10)))
        val renamed = Snapshot(playlists = listOf(p("p", "Renamed", 20)))
        assertEquals("Renamed", name(LibraryMerge.merge(base, old, renamed).playlists.single()))
        assertEquals("Renamed", name(LibraryMerge.merge(base, renamed, old).playlists.single()))
    }

    @Test
    fun theDownloadsOfAPhoneStayOnIt() {
        val here = Snapshot(playlists = listOf(p("p", "P", 1)))
        val there = Snapshot(playlists = listOf(p(MusicRepository.PLAYLIST_DOWNLOADED_ID, "Downloads", 9), p("p", "P", 1)))
        assertEquals("p", said(LibraryMerge.merge(Base(), here, there).playlists))
        assertEquals("p", said(LibraryMerge.merge(Base(), there, here).playlists))
        assertFalse("nor are they a reason to write the file", LibraryMerge.lacks(there, here))
    }

    private fun plays(base: String, local: String, remote: String) =
        said(LibraryMerge.merge(Base(history = words(base).toSet()), Snapshot(history = list(local)), Snapshot(history = list(remote))).history)

    @Test
    fun historyJoinsWithoutRepeats() {
        assertEquals("x y z", plays("", "x y", "y z"))
        assertEquals("a play elsewhere is recent here too", "n x y z", plays("x y z", "x y z", "n x y z"))
        // An older entry only one side still has is no deletion: its list is longer.
        assertEquals("x y z", plays("x y z", "x y", "x y z"))
        assertEquals("nothing in common: the newest of both first", "a x b y c", plays("", "a b c", "x y"))
    }

    @Test
    fun aClearedHistoryStaysCleared() {
        assertEquals("", plays("x y z", "", "x y z"))
        assertEquals("with what was played since", "n", plays("x y z", "n", "x y z"))
        assertEquals("and on the other side", "n", plays("x y z", "x y z", "n"))
        assertEquals("a new device is not a cleared one", "x y z", plays("", "", "x y z"))
    }

    @Test
    fun aFullHistoryTakesTheRecentPlaysOfTheOtherSide() {
        fun long(c: Char, n: Int) = (0 until n).joinToString(" ") { "$c$it" }
        val merged = plays("", long('l', 500), long('r', 5))
        assertEquals(500, words(merged).size)
        assertTrue(merged, merged.startsWith("l0 r0 l1 r1 l2 r2 l3 r3 l4 r4 l5 "))
        // This phone's 100 newest say nothing about the older ones there.
        val there = long('l', 500)
        assertEquals(there, plays(there, long('l', 100), there))
        // And a hundred new plays here pushed the old ones out of its list: not a clearing.
        assertEquals(500, words(plays(there, long('n', 100), there)).size)
        assertTrue("l100" in words(plays(there, long('n', 100), there)))
    }

    @Test
    fun mergingAgainChangesNothing() {
        val local = Snapshot(list("a"), listOf(p("p", "P", 1)), list("h"))
        val m = LibraryMerge.merge(Base(), local, hearts("b"))
        assertEquals(m, LibraryMerge.merge(LibraryMerge.baseOf(m, emptyMap()), m, m))
        assertFalse(LibraryMerge.lacks(m, m))
    }

    @Test
    fun theFileIsWrittenOnlyWhenItLacksSomething() {
        val file = Snapshot(list("a b"), listOf(p("p", "P", 5)), list("x y"))
        assertFalse("each device has its own order", LibraryMerge.lacks(file, file.copy(favorites = list("b a"))))
        assertFalse(LibraryMerge.lacks(file, file.copy(history = list("y x"))))
        assertTrue(LibraryMerge.lacks(file, file.copy(favorites = list("a b c"))))
        assertTrue(LibraryMerge.lacks(file, file.copy(favorites = list("a"))))
        assertTrue(LibraryMerge.lacks(file, file.copy(playlists = listOf(p("p", "P", 6)))))
        assertTrue(LibraryMerge.lacks(file, file.copy(playlists = emptyList())))
        assertTrue(LibraryMerge.lacks(file, file.copy(history = list("n x y"))))
        assertTrue("cleared", LibraryMerge.lacks(file, file.copy(history = emptyList())))
    }

    /** What A remembers after answering B (which held [known]) with the merge of [mine] and [theirs]. */
    private fun answered(before: Agreed, known: Revs?, mine: String, theirs: String): Pair<Agreed, String> {
        val merged = LibraryMerge.merge(before.ancestor("A", known, hearts(theirs)), hearts(mine), hearts(theirs))
        return before.sending("A", known, hearts(theirs), merged) to said(merged.favorites)
    }

    private val new: Revs = mapOf("B" to 0L)

    @Test
    fun aLostAnswerDeletesNothing() {
        // The first sync: this phone (A) has songs of its own, and its answer never arrives.
        run {
            val (first, all) = answered(Agreed(), new, "p1 p2", "c1")
            assertEquals("p1 p2 c1", all)
            assertEquals("p1 p2 c1", answered(first, new, all, "c1").second)
            // c1, which came with the lost one, is deleted on this phone; c2 on the computer.
            val (second, more) = answered(first, new, all, "c1 c2")
            assertEquals("p1 p2 c1 c2", more)
            assertEquals("p1 p2", answered(second, new, "p1 p2 c2", "c1").second)
        }
        // Later: agreed on a b c, then b is deleted here, n is added, and that answer is lost.
        val (one, _) = answered(Agreed(), new, "a b c", "a b c")
        val (two, afterTwo) = answered(one, one.last.revs, "n a c", "a b c")
        assertEquals("n a c", afterTwo)
        val (three, afterThree) = answered(two, one.last.revs, afterTwo, "a b c x")
        assertEquals("n stays, b stays deleted", "n a c x", afterThree)
        // Lost again, and then one arrives.
        val (four, afterFour) = answered(three, one.last.revs, afterThree, "a b c x")
        assertEquals("n a c x", afterFour)
        assertEquals("now n was there, and was deleted there", "a c x", answered(four, four.last.revs, afterFour, "a c x").second)
    }

    @Test
    fun aComputerThatStartsOverDeletesNothing() {
        val (agreed, merged) = answered(Agreed(), new, "a b", "b c")
        // The answer arrives; then a new library takes the place of the one on the computer.
        assertEquals("c was deleted there", "a b", answered(agreed, agreed.last.revs, merged, "a b").second)
        assertEquals("a b c", answered(agreed, mapOf("B2" to 0L), merged, "b").second)
        // The same before any answer arrived.
        assertEquals("a b c", answered(agreed, mapOf("B2" to 0L), merged, "").second)
    }

    @Test
    fun aVersionThatDoesNotCountItsMergesIsToldByItsSongs() {
        val (agreed, merged) = answered(Agreed(), null, "p1 p2", "c1")
        assertEquals("it has none of ours: the answer was lost", "p1 p2 c1", answered(agreed, null, merged, "c1").second)
        assertEquals("it got them, and deleted p2", "p1 c1", answered(agreed, null, merged, "p1 c1").second)
        // Then it is updated: it still does not know which merge it holds.
        val (next, all) = answered(agreed, null, "p1 p2 c1", "p1 c1")
        assertEquals("p1 c1", all)
        assertEquals("c1", answered(next, null, all, "c1").second)
    }

    @Test
    fun whatAnOlderVersionHadAgreedStillCounts() {
        val old = Agreed(last = heartsBase("a b"))
        fun gone(library: String, known: Revs?) = hearts(old.ancestor(library, known, hearts("a")), "a b", "a")
        assertEquals("a", gone("found-x", null))
        assertEquals("about the library that was here", "a b", gone("restored", null))
        assertEquals("and with the one that was there", "a b", gone("found-x", new))
    }

    @Test
    fun nothingAgreedAboutAnotherLibraryCounts() {
        val (agreed, _) = answered(Agreed(), new, "a b", "a b")
        val known = agreed.last.revs
        assertEquals(mapOf("A" to 1L, "B" to 0L), known)
        assertEquals(setOf("a", "b"), agreed.ancestor("A", known, hearts("a b")).favorites)
        assertEquals(Base(), agreed.ancestor("restored", known, hearts("a b")))
    }

    @Test
    fun whatWasAgreedIsReadBack() {
        val (agreed, _) = answered(answered(Agreed(), new, "a b", "b c").first, new, "a b c", "b c d")
        assertEquals(agreed, Agreed.fromJson(agreed.toJson()))
        assertNull(Agreed.fromJson("{broken"))
        assertEquals("a part that is missing is empty", Agreed(library = "x"), Agreed.fromJson("""{"library":"x"}"""))
    }

    @Test
    fun aLibraryTravelsWithItsMerges() {
        val sent = Snapshot(list("a b"), listOf(p("p", "P", 5)), list("x")).toJson(mapOf("A" to 3L))
        assertEquals(mapOf("A" to 3L), LibraryMerge.revs(sent))
        assertEquals("a b", said(LibraryMerge.snapshot(sent).favorites))
        sent.remove("revs")
        assertNull("an older version", LibraryMerge.revs(sent))
        sent.add("favorites", JsonObject())
        assertTrue("not taken for an empty list", runCatching { LibraryMerge.snapshot(sent) }.isFailure)
    }
}
