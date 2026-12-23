package org.sonora.android.playback

import android.content.Context
import android.content.ContextWrapper
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.sonora.android.api.ApiHealthManager
import org.sonora.android.api.AudioQuality
import org.sonora.android.api.MonochromeApiClient
import org.sonora.android.api.NoMatchException
import org.sonora.android.api.StreamResolver
import org.sonora.android.api.StreamSource
import org.sonora.android.api.Track
import org.sonora.android.api.YouTubeMusicClient
import org.sonora.android.api.noHealthSweep
import org.sonora.android.data.MusicRepository
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** What reaches the player while songs are being found: the real manager, a stand-in player, no network. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackStartTest {

    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val files = File.createTempFile("lfly", "test").apply { delete(); mkdirs() }
    private lateinit var manager: PlaybackManager
    private lateinit var repository: MusicRepository

    /** Songs whose stream takes until this is completed. */
    private val slow = HashMap<String, CompletableDeferred<Unit>>()

    private val resolver by lazy {
        StreamResolver(
            apiHealthManager = ApiHealthManager(scope = noHealthSweep()),
            monochromeApiClient = object : MonochromeApiClient() {
                override suspend fun resolveStream(title: String, artist: String, preferredQuality: AudioQuality, durationMs: Long?, isrc: String?) =
                    Result.failure<StreamSource>(NoMatchException("no match"))
            }
        ).apply {
            youTubeMusicResolverOverride = { track ->
                slow[track.id]?.await()
                StreamSource("https://example.invalid/${track.id}.m4a", "m4a", AudioQuality.HIGH, "YouTube Music")
            }
        }
    }

    /** Tells its listener of each change at once, as ExoPlayer does on its own thread. */
    private inner class StandInPlayer {
        val heard = CopyOnWriteArrayList<String>()
        var item: MediaItem? = null
        var position = 0L
        var state = Player.STATE_IDLE
        var playWhenReady = false
        val playing get() = playWhenReady && state == Player.STATE_READY

        private fun change(block: () -> Unit) {
            val wasPlaying = playing
            val wasReady = playWhenReady
            val wasState = state
            block()
            val listener = listener()
            if (state != wasState) listener.onPlaybackStateChanged(state)
            if (playWhenReady != wasReady) listener.onPlayWhenReadyChanged(playWhenReady, 1)
            if (playing != wasPlaying) {
                if (playing) heard += "${item?.mediaId} at $position"
                listener.onIsPlayingChanged(playing)
            }
        }

        fun end() = change { state = Player.STATE_ENDED }

        val proxy = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, args ->
            when (method.name) {
                "setMediaItem" -> change { item = args[0] as MediaItem; position = args.getOrNull(1) as? Long ?: 0L; state = Player.STATE_IDLE }
                "prepare" -> change { state = Player.STATE_READY }
                "play" -> change { playWhenReady = true }
                "pause" -> change { playWhenReady = false }
                "stop" -> change { state = Player.STATE_IDLE }
                "clearMediaItems" -> item = null
                "seekTo" -> position = args[0] as Long
                "getCurrentMediaItem" -> return@newProxyInstance item
                "getMediaItemCount" -> return@newProxyInstance if (item == null) 0 else 1
                "getPlaybackState" -> return@newProxyInstance state
                "getPlayWhenReady" -> return@newProxyInstance playWhenReady
                "isPlaying" -> return@newProxyInstance playing
                "getCurrentPosition" -> return@newProxyInstance position
            }
            when (method.returnType) {
                Boolean::class.java -> false
                Int::class.java -> 0
                Long::class.java -> 0L
                Float::class.java -> 0f
                else -> null
            }
        } as ExoPlayer
    }

    private val player by lazy { StandInPlayer() }

    private fun setField(target: Any?, owner: Class<*>, name: String, value: Any?) =
        owner.getDeclaredField(name).apply { isAccessible = true }.set(target, value)

    private fun listener() = PlaybackManager::class.java.getDeclaredField("playerListener")
        .apply { isAccessible = true }.get(manager) as Player.Listener

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
        val context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = files
            override fun getCacheDir(): File = files
            override fun getExternalFilesDir(type: String?): File = files
        }
        repository = MusicRepository(context, storageDir = files)
        setField(null, MusicRepository::class.java, "instance", repository)
        setField(null, StreamResolver::class.java, "instance", resolver)
        manager = PlaybackManager::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }.newInstance(context)
        manager.setAutoplayEnabled(false)
        setField(manager, PlaybackManager::class.java, "player", player.proxy)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        main.close()
        setField(null, StreamResolver::class.java, "instance", null)
        setField(null, MusicRepository::class.java, "instance", null)
        files.deleteRecursively()
    }

    private fun song(n: Int) = Track(
        id = "yt_" + "Song%07d".format(n), title = "Song $n", artist = "Singer $n", album = "", durationMs = 200_000L,
        coverUrl = null, streamUrl = null, provider = "YouTube"
    )

    private fun onMain(block: () -> Unit) = runBlocking { withContext(main) { block() } }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition()) {
            assertTrue("never happened: $what (heard ${player.heard}, ${manager.playbackState.value})", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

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
            listener().onPlayerError(PlaybackException("expired", null, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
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
        }, resolver)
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
}
