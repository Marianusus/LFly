package org.sonora.android.playback

import android.content.Context
import android.content.ContextWrapper
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.sonora.android.api.ApiHealthManager
import org.sonora.android.api.AudioQuality
import org.sonora.android.api.CobaltAudioResolver
import org.sonora.android.api.InvidiousStreamResolver
import org.sonora.android.api.JioSaavnFallbackClient
import org.sonora.android.api.MonochromeApiClient
import org.sonora.android.api.NoMatchException
import org.sonora.android.api.PipedInvidiousClient
import org.sonora.android.api.StreamResolver
import org.sonora.android.api.StreamSource
import org.sonora.android.api.Track
import org.sonora.android.api.noHealthSweep
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** What the player does when no source has a song and says so at once: the real manager, no network. */
@OptIn(ExperimentalCoroutinesApi::class)
class FailedSearchTest {

    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val files = File.createTempFile("lfly", "test").apply { delete(); mkdirs() }

    /** Every song looked for, in order. */
    private val searched = CopyOnWriteArrayList<String>()
    private val now = AtomicLong(1_000_000L)
    private lateinit var manager: PlaybackManager

    /** What the stand-in player says it is doing; not idle, it still holds the song played before. */
    @Volatile
    private var playerState = Player.STATE_IDLE

    private fun nothing(): Result<StreamSource> = Result.failure(NoMatchException("no match"))

    private val resolver by lazy {
        StreamResolver(
            apiHealthManager = ApiHealthManager(scope = noHealthSweep()),
            monochromeApiClient = object : MonochromeApiClient() {
                override suspend fun resolveStream(title: String, artist: String, preferredQuality: AudioQuality, durationMs: Long?, isrc: String?) = nothing()
            },
            jioSaavnFallbackClient = object : JioSaavnFallbackClient() {
                override suspend fun resolveStream(title: String, artist: String, preferredQuality: AudioQuality, durationMs: Long?): Result<StreamSource> {
                    searched += title
                    return nothing()
                }
            },
            cobaltAudioResolver = object : CobaltAudioResolver() {
                override suspend fun resolveByVideoId(videoId: String, preferredQuality: AudioQuality) = nothing()
            },
            invidiousStreamResolver = object : InvidiousStreamResolver() {
                override suspend fun resolveByVideoId(videoId: String, preferredQuality: AudioQuality) = nothing()
            },
            pipedInvidiousClient = object : PipedInvidiousClient() {
                override suspend fun searchAndResolve(title: String, artist: String, durationMs: Long?) = nothing()
            },
            clock = { now.get() }
        ).apply { youTubeMusicResolverOverride = { null } }
    }

    private fun setField(target: Any?, owner: Class<*>, name: String, value: Any?) =
        owner.getDeclaredField(name).apply { isAccessible = true }.set(target, value)

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
        val context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = files
            override fun getCacheDir(): File = files
            override fun getExternalFilesDir(type: String?): File = files
        }
        // The manager's own default resolver would ping the real services.
        setField(null, StreamResolver::class.java, "instance", resolver)
        manager = PlaybackManager::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }.newInstance(context)
        val player = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, _ ->
            when {
                method.name == "getPlaybackState" -> playerState
                method.name == "getMediaItemCount" -> if (playerState == Player.STATE_IDLE) 0 else 1
                else -> when (method.returnType) {
                    Boolean::class.java -> false
                    Int::class.java -> 0
                    Long::class.java -> 0L
                    Float::class.java -> 0f
                    else -> null
                }
            }
        }
        setField(manager, PlaybackManager::class.java, "player", player)
        manager.setAutoplayEnabled(false)
    }

    @After
    fun tearDown() {
        // What is still at work on another thread ends on Main: it must find it there.
        val scope = PlaybackManager::class.java.getDeclaredField("managerScope").apply { isAccessible = true }.get(manager) as CoroutineScope
        runBlocking { withTimeoutOrNull(10_000) { scope.coroutineContext.job.cancelAndJoin() } }
        Dispatchers.resetMain()
        main.close()
        setField(null, StreamResolver::class.java, "instance", null)
        files.deleteRecursively()
    }

    private fun songs(count: Int, cover: String? = null) = (1..count).map {
        Track(
            id = "yt_" + "Song%07d".format(it), title = "Song $it", artist = "Singer", album = "", durationMs = 200_000L,
            coverUrl = cover, streamUrl = null, provider = "YouTube"
        )
    }

    private fun onMain(block: () -> Unit) = runBlocking { withContext(main) { block() } }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition()) {
            assertTrue("never happened: $what (searched $searched, ${manager.playbackState.value})", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    @Test
    fun `a queue without streams stops after four songs, on the last one tried`() {
        onMain { manager.playQueue(songs(10)) }

        waitUntil("four songs tried") { searched.size == 4 && !manager.playbackState.value.isLoading }
        Thread.sleep(300)

        assertEquals(listOf("Song 1", "Song 2", "Song 3", "Song 4"), searched)
        val state = manager.playbackState.value
        assertEquals("Song 4", state.currentTrack?.title)
        assertFalse(state.isPlaying)
        assertTrue(state.error != null)
    }

    @Test
    fun `play after giving up looks for the song shown, not the one the player still holds`() {
        playerState = Player.STATE_ENDED
        onMain { manager.playQueue(songs(4)) }
        waitUntil("four songs tried") { searched.size == 4 && !manager.playbackState.value.isLoading }

        now.addAndGet(StreamResolver.TAP_RETRY_MS)
        onMain { manager.play() }

        waitUntil("the song shown is searched again") { searched.size == 5 }
        assertEquals("Song 4", searched.last())
    }

    @Test
    fun `a Party guest without a stream does not skip the host's song`() {
        val sent = CopyOnWriteArrayList<PartyTransportAction>()
        manager.partyGuestMode = true
        manager.partyTransportHandler = { action, _ -> sent += action; true }

        onMain { manager.mirrorRemoteQueue(songs(3), 0) }
        onMain { manager.applyRemoteState(songs(3)[0], 0L, isPlaying = true) }
        waitUntil("the search has failed") { manager.playbackState.value.error != null }
        Thread.sleep(200)

        assertEquals(emptyList<PartyTransportAction>(), sent)
    }

    /** Near the end of a song the ticker asks for the next one four times a second. */
    @Test
    fun `a next song that has just failed is not prefetched over and over`() {
        val covers = AtomicInteger()
        ServerSocket(0).use { server ->
            thread(isDaemon = true) {
                while (!server.isClosed) runCatching {
                    server.accept().use { client ->
                        val input = client.getInputStream().bufferedReader()
                        while (!input.readLine().isNullOrEmpty()) Unit
                        covers.incrementAndGet()
                        client.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 3\r\nConnection: close\r\n\r\nabc".toByteArray())
                    }
                }
            }
            val queue = songs(2, cover = "http://127.0.0.1:${server.localPort}/cover.jpg")
            onMain { manager.mirrorRemoteQueue(queue, 0) }
            val prefetch = PlaybackManager::class.java.getDeclaredMethod("prefetchNextTrack").apply { isAccessible = true }

            repeat(10) {
                onMain { prefetch.invoke(manager) }
                Thread.sleep(60)
            }

            assertEquals(listOf("Song 2"), searched)
            assertEquals(1, covers.get())
        }
    }
}
