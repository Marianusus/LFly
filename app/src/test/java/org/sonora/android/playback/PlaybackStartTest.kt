package org.sonora.android.playback

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.sonora.android.api.Track
import org.sonora.android.api.YouTubeMusicClient
import org.sonora.android.playback.TestPlayback.Companion.setField
import org.sonora.android.playback.TestPlayback.Companion.song
import java.util.concurrent.CopyOnWriteArrayList

/** What reaches the player while songs are being found: the real manager, a stand-in player, no network. */
class PlaybackStartTest {

    private val play = TestPlayback()
    private val manager = play.manager
    private val player = play.player
    private val repository = play.repository
    private val slow = play.slow

    @After
    fun tearDown() = play.close()

    private fun onMain(block: () -> Unit) = play.onMain(block)

    private fun waitUntil(what: String, condition: () -> Boolean) = play.waitUntil(what, condition = condition)

    @Test
    fun `music moved here while paused gets ready and waits`() {
        slow[song(1).id] = CompletableDeferred()
        onMain { manager.playHandedOver(listOf(song(1)), 0, positionMs = 60_000L, play = false) }
        // Longer than the listener waits between two devices: the stream comes when it comes.
        Thread.sleep(1_700)
        slow.getValue(song(1).id).complete(Unit)
        waitUntil("the song is ready") { player.state == Player.STATE_READY }
        Thread.sleep(100)

        assertEquals(emptyList<String>(), player.heard)

        onMain { manager.play() }
        assertEquals(listOf("${song(1).id} at 60000"), player.heard)
    }

    @Test
    fun `music moved here before the player is up starts from where it was`() {
        setField(manager, PlaybackManager::class.java, "player", null)
        onMain { manager.playHandedOver(listOf(song(1), song(2)), 1, positionMs = 42_000L, play = true) }
        val pending = PlaybackManager::class.java.getDeclaredField("pendingPlay").apply { isAccessible = true }
        waitUntil("the song waits for the player") { pending.get(manager) != null }

        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        fun <T> blank(type: Class<T>): T = type.cast(unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, type))!!
        onMain { manager.attachPlayer(blank(SonoraMediaSessionService::class.java), player.proxy, blank(MediaSession::class.java)) }
        waitUntil("it plays") { player.heard.isNotEmpty() }

        assertEquals(listOf("${song(2).id} at 42000"), player.heard)
        assertEquals("one play, though it started in two steps", 0, repository.playCountOf(song(2).id))
    }

    @Test
    fun `a pause while the next song is being found holds it until play`() {
        slow[song(2).id] = CompletableDeferred()
        onMain { manager.playQueue(listOf(song(1), song(2))) }
        waitUntil("the first plays") { player.heard.size == 1 }
        onMain { player.end() }
        waitUntil("the second is being looked for") { manager.playbackState.value.currentTrack?.id == song(2).id }

        onMain { manager.pause() }
        slow.getValue(song(2).id).complete(Unit)
        waitUntil("the second is ready") { player.item?.mediaId == song(2).id && player.state == Player.STATE_READY }
        Thread.sleep(100)
        assertEquals(1, player.heard.size)

        onMain { manager.play() }
        assertEquals("${song(2).id} at 0", player.heard.last())
    }

    @Test
    fun `play while the next song is being found does not start the one before again`() {
        slow[song(2).id] = CompletableDeferred()
        onMain { manager.playQueue(listOf(song(1), song(2))) }
        waitUntil("the first plays") { player.heard.size == 1 }
        onMain { player.end() }
        waitUntil("the second is being looked for") { manager.playbackState.value.currentTrack?.id == song(2).id }

        onMain { manager.pause(); manager.play() }
        assertEquals(1, player.heard.size)

        slow.getValue(song(2).id).complete(Unit)
        waitUntil("the second plays") { player.heard.size == 2 }
        assertEquals("${song(2).id} at 0", player.heard.last())
    }

    @Test
    fun `a song that goes on after an error is one play`() {
        onMain { manager.playQueue(listOf(song(1))) }
        waitUntil("it plays") { player.heard.size == 1 }
        assertEquals(1, repository.playCountOf(song(1).id))

        onMain {
            player.position = 90_000L
            manager.seekTo(90_000L)
            play.listener.onPlayerError(PlaybackException("expired", null, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
        }
        waitUntil("it goes on") { player.heard.size == 2 }

        assertEquals("${song(1).id} at 90000", player.heard.last())
        assertEquals(1, repository.playCountOf(song(1).id))
    }

    @Test
    fun `next while autoplay is still looking goes on with its first song`() {
        val found = CompletableDeferred<List<Track>>()
        manager.autoplayProvider = { found.await() }
        onMain { manager.playQueue(listOf(song(1))) }
        waitUntil("the first plays") { player.heard.size == 1 }

        onMain { manager.playNext() }
        found.complete(listOf(song(7), song(8), song(9)))

        waitUntil("autoplay's first song plays") { player.heard.size == 2 }
        assertEquals("${song(7).id} at 0", player.heard.last())
    }

    @Test
    fun `what autoplay finds for a queue that is gone neither joins the new one nor skips its song`() {
        val found = CompletableDeferred<List<Track>>()
        manager.autoplayProvider = { seed -> if (seed.id == song(1).id) found.await() else emptyList() }
        // Autoplay's own search for the second queue finds nothing here, without a network.
        manager.recommendationEngine = RecommendationEngine(object : YouTubeMusicClient() {
            override suspend fun searchTracks(query: String, limit: Int) = Result.success(emptyList<Track>())
            override suspend fun getYouTubeRadio(videoId: String, limit: Int) = Result.success(emptyList<Track>())
        }, play.resolver)
        onMain { manager.playQueue(listOf(song(1))) }
        waitUntil("the first plays") { player.heard.size == 1 }
        onMain { player.end() }

        onMain { manager.playQueue(listOf(song(2))) }
        waitUntil("the second plays") { player.heard.size == 2 }
        found.complete(listOf(song(7), song(8)))
        Thread.sleep(300)

        val state = manager.playbackState.value
        assertEquals(listOf(song(2).id), state.queue.map { it.id })
        assertEquals(song(2).id, state.currentTrack?.id)
        assertEquals(2, player.heard.size)
    }

    @Test
    fun `clearing the queue of the device it controls clears it there`() {
        val sent = CopyOnWriteArrayList<RemoteEdit>()
        manager.connectEditHandler = { edit -> sent += edit; true }
        onMain { manager.showRemoteState(listOf(song(1), song(2)), 0, playing = true, positionMs = 0L, durationMs = 200_000L) }

        onMain { manager.clearUpcoming() }

        assertEquals(listOf<RemoteEdit>(RemoteEdit.ClearUpcoming), sent)
        assertFalse(manager.playbackState.value.queue.isEmpty())
    }

    @Test
    fun `stop at the end of this song pauses the device it controls`() {
        val sent = CopyOnWriteArrayList<PartyTransportAction>()
        val queue = listOf(song(1), song(2), song(3))
        fun shows(index: Int, position: Long, songs: List<Track> = queue) =
            onMain { manager.showRemoteState(songs, index, playing = true, positionMs = position, durationMs = 200_000L) }
        manager.connectTransportHandler = { action, _ -> sent += action; true }
        shows(0, 1_000L)
        manager.setSleepTimerAtTrackEnd()

        shows(0, 150_000L)
        // Another queue started there, then a skip asked for from here: neither is the end of a song.
        shows(1, 0L, listOf(song(8), song(9)))
        onMain { manager.playNext() }
        shows(0, 0L, listOf(song(8), song(9)))
        assertEquals(listOf(PartyTransportAction.NEXT), sent)
        assertEquals(SleepTimer.EndOfTrack, manager.sleepTimer.value)

        shows(1, 0L, listOf(song(8), song(9)))
        assertEquals(listOf(PartyTransportAction.NEXT, PartyTransportAction.PAUSE), sent)
        assertEquals(SleepTimer.Off, manager.sleepTimer.value)
    }
}
