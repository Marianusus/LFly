package org.sonora.android.playback

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Assert.assertTrue
import org.sonora.android.api.ApiHealthManager
import org.sonora.android.api.AudioQuality
import org.sonora.android.api.MonochromeApiClient
import org.sonora.android.api.NoMatchException
import org.sonora.android.api.StreamResolver
import org.sonora.android.api.StreamSource
import org.sonora.android.api.Track
import org.sonora.android.api.noHealthSweep
import org.sonora.android.data.MusicRepository
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** The real [PlaybackManager] for a test: a stand-in player, files of its own, no network. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class TestPlayback : AutoCloseable {

    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val files = File.createTempFile("lfly", "test").apply { delete(); mkdirs() }

    /** Songs whose stream takes until this is completed. */
    val slow = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    val resolver = StreamResolver(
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

    val context: Context = object : ContextWrapper(null) {
        private val preferences = ConcurrentHashMap<String, SharedPreferences>()
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = files
        override fun getCacheDir(): File = files
        override fun getExternalFilesDir(type: String?): File = files
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = preferences.getOrPut(name) { MapPreferences() }
    }

    val repository: MusicRepository
    val manager: PlaybackManager
    val player = StandInPlayer()

    /** Tells its listener of each change at once, as ExoPlayer does on its own thread. */
    inner class StandInPlayer {
        val heard = CopyOnWriteArrayList<String>()
        var item: MediaItem? = null
        var position = 0L
        var state = Player.STATE_IDLE
        var speed: PlaybackParameters = PlaybackParameters.DEFAULT
        var playWhenReady = false
        val playing get() = playWhenReady && state == Player.STATE_READY

        private fun change(block: () -> Unit) {
            val wasPlaying = playing
            val wasReady = playWhenReady
            val wasState = state
            block()
            val listener = listener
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
                "setPlaybackParameters" -> speed = args[0] as PlaybackParameters
                "getPlaybackParameters" -> return@newProxyInstance speed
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

    val listener: Player.Listener
        get() = PlaybackManager::class.java.getDeclaredField("playerListener").apply { isAccessible = true }.get(manager) as Player.Listener

    init {
        Dispatchers.setMain(main)
        repository = MusicRepository(context, storageDir = files)
        setField(null, MusicRepository::class.java, "instance", repository)
        setField(null, StreamResolver::class.java, "instance", resolver)
        manager = PlaybackManager::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }.newInstance(context)
        manager.setAutoplayEnabled(false)
        setField(manager, PlaybackManager::class.java, "player", player.proxy)
    }

    override fun close() {
        val scope = PlaybackManager::class.java.getDeclaredField("managerScope").apply { isAccessible = true }.get(manager) as CoroutineScope
        // What is still at work on another thread ends on Main: it must find it there.
        runBlocking { withTimeoutOrNull(10_000) { scope.coroutineContext.job.cancelAndJoin() } }
        Dispatchers.resetMain()
        main.close()
        setField(null, StreamResolver::class.java, "instance", null)
        setField(null, MusicRepository::class.java, "instance", null)
        files.deleteRecursively()
    }

    fun onMain(block: () -> Unit) = runBlocking { withContext(main) { block() } }

    fun waitUntil(what: String, seconds: Int = 5, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1_000
        while (!condition()) {
            assertTrue("never happened: $what (heard ${player.heard}, ${manager.playbackState.value})", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    companion object {
        fun setField(target: Any?, owner: Class<*>, name: String, value: Any?) =
            owner.getDeclaredField(name).apply { isAccessible = true }.set(target, value)

        fun song(n: Int) = Track(
            id = "yt_" + "Song%07d".format(n), title = "Song $n", artist = "Singer $n", album = "", durationMs = 200_000L,
            coverUrl = null, streamUrl = null, provider = "YouTube"
        )
    }
}

/** Preferences kept in memory. */
private class MapPreferences : SharedPreferences {
    private val values = ConcurrentHashMap<String, Any>()

    override fun getAll(): Map<String, *> = HashMap(values)
    override fun getString(key: String, default: String?) = values[key] as? String ?: default
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, default: Set<String>?) = values[key] as? Set<String> ?: default
    override fun getInt(key: String, default: Int) = values[key] as? Int ?: default
    override fun getLong(key: String, default: Long) = values[key] as? Long ?: default
    override fun getFloat(key: String, default: Float) = values[key] as? Float ?: default
    override fun getBoolean(key: String, default: Boolean) = values[key] as? Boolean ?: default
    override fun contains(key: String) = values.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private fun put(key: String, value: Any?) = apply { if (value == null) values.remove(key) else values[key] = value }
        override fun putString(key: String, value: String?) = put(key, value)
        override fun putStringSet(key: String, value: Set<String>?) = put(key, value?.toSet())
        override fun putInt(key: String, value: Int) = put(key, value)
        override fun putLong(key: String, value: Long) = put(key, value)
        override fun putFloat(key: String, value: Float) = put(key, value)
        override fun putBoolean(key: String, value: Boolean) = put(key, value)
        override fun remove(key: String) = put(key, null)
        override fun clear() = apply { values.clear() }
        override fun commit() = true
        override fun apply() = Unit
    }
}
