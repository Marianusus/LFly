package org.sonora.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonora.android.api.Track
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

class FriendMixTest {
    private fun track(id: String, artist: String = "Artist $id", provider: String = "YouTube") =
        Track(id = "yt_$id", title = "Song $id", artist = artist, album = null, durationMs = 200_000L, coverUrl = null, streamUrl = "http://expires", provider = provider)

    private val mine = (1..20).map { track("m$it") } + track("both")
    private val theirs = listOf(track("both")) + (1..8).map { track("t$it") }

    @Test fun startsWithTheSharedSongsAndHasBoth() {
        val radio = listOf((1..50).map { track("r$it") })
        val mix = buildFriendMix(mine, theirs, radio, Random(1))
        assertEquals("yt_both", mix.tracks.first().id)
        assertEquals(1, mix.sharedSongs)
        assertEquals(FRIEND_MIX_MAX, mix.tracks.size)
        assertEquals(mix.tracks.size, mix.tracks.map { songKey(it) }.toSet().size)
        for (from in listOf("yt_m", "yt_t", "yt_r")) assertTrue(from, mix.tracks.count { it.id.startsWith(from) } >= 5)
        assertTrue(mix.tracks.all { it.streamUrl == null })
    }

    @Test fun sameDaySameMix() {
        assertEquals(buildFriendMix(mine, theirs, emptyList(), Random(7)), buildFriendMix(mine, theirs, emptyList(), Random(7)))
    }

    @Test fun oneArtistDoesNotFillIt() {
        val mix = buildFriendMix((1..20).map { track("x$it", artist = "Uno") }, theirs, emptyList(), Random(1))
        assertEquals(4, mix.tracks.count { it.artist == "Uno" })
    }

    @Test fun leavesOutLocalFilesAndDislikes() {
        val mix = buildFriendMix(listOf(track("file", provider = "Local"), track("no")), theirs, emptyList(), Random(1)) { it.id == "yt_no" }
        assertFalse(mix.tracks.any { it.id == "yt_file" || it.id == "yt_no" })
    }

    @Test fun seedsPreferWhatIsShared() {
        val seeds = friendMixSeeds(mine + track("m99", artist = "Insieme"), theirs + track("t99", artist = "Insieme"), Random(3))
        assertEquals("yt_both", seeds.first().id)
        assertTrue(seeds.any { it.artist == "Insieme" })
        assertEquals(5, seeds.size)
        assertTrue(friendMixSeeds(emptyList(), emptyList(), Random(1)).isEmpty())
    }

    @Test fun leavingThePageKeepsTheMixAndMakesItOnce() = runBlocking {
        val dir = java.io.File.createTempFile("mix", "").apply { delete(); mkdir() }
        try {
            val repository = MusicRepository(android.content.ContextWrapper(null), storageDir = dir)
            val calls = AtomicInteger()
            val gate = CompletableDeferred<Unit>()
            val radio: suspend (Track) -> List<Track> = { calls.incrementAndGet(); gate.await(); listOf(track("r${it.id}")) }
            FriendMixes.clear()
            val left = launch(Dispatchers.Default) { FriendMixes.get(repository, "friend", theirs, radio = radio) }
            withTimeout(5_000) { while (calls.get() < 5) delay(5) }
            left.cancelAndJoin()
            val back = async(Dispatchers.Default) { FriendMixes.get(repository, "friend", theirs, radio = radio) }
            delay(50)
            gate.complete(Unit)
            val mix = withTimeout(5_000) { back.await() }
            assertTrue(mix.tracks.any { it.id.startsWith("yt_ryt_") })
            assertEquals(mix, FriendMixes.get(repository, "friend", theirs, radio = radio))
            assertEquals(5, calls.get())
        } finally {
            FriendMixes.clear()
            dir.deleteRecursively()
        }
    }
}
