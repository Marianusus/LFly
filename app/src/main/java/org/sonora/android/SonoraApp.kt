package org.sonora.android

import android.app.Application
import android.content.Intent
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.sonora.android.api.ApiHealthManager
import org.sonora.android.api.DeezerClient
import org.sonora.android.api.StreamResolver
import org.sonora.android.api.TrackSourcePreferences
import org.sonora.android.api.lyrics.LyricsRepository
import org.sonora.android.data.MusicRepository
import org.sonora.android.data.NetworkMonitor
import org.sonora.android.data.SearchHistoryStore
import org.sonora.android.playback.AudioCacheManager
import org.sonora.android.playback.DownloadManager
import org.sonora.android.playback.EqualizerManager
import org.sonora.android.playback.PlaybackManager
import org.sonora.android.playback.RecommendationEngine
import org.sonora.android.playback.SonoraMediaSessionService

/**
 * Main Android [Application] class for Sonora.
 * Initializes and wires the resilient backend architecture:
 * - [AudioCacheManager] disk caching
 * - [MusicRepository] persistent favorites, history, and playlists
 * - [ApiHealthManager] endpoint monitoring and failover
 * - [StreamResolver] multi-tier audio stream coordinator
 * - [PlaybackManager] player state and queue management
 * - [SonoraMediaSessionService] Jetpack Media3 foreground service
 */
class SonoraApp : Application(), coil.ImageLoaderFactory {

    companion object {
        private const val TAG = "SonoraApp"

        lateinit var instance: SonoraApp
            private set

        /** App cache dir for components without a [android.content.Context]. */
        @Volatile
        var appCacheDir: java.io.File? = null
            internal set
    }

    val appScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    val audioCacheManager: AudioCacheManager by lazy { AudioCacheManager }
    val musicRepository: MusicRepository by lazy { MusicRepository.getInstance(this) }
    val apiHealthManager: ApiHealthManager by lazy { ApiHealthManager.getInstance() }
    val streamResolver: StreamResolver by lazy { StreamResolver.getInstance() }
    val deezerClient: DeezerClient by lazy { DeezerClient() }
    val recommendationEngine: RecommendationEngine by lazy {
        RecommendationEngine.getInstance(deezerClient = deezerClient, streamResolver = streamResolver)
    }
    val playbackManager: PlaybackManager by lazy { PlaybackManager.getInstance(this) }
    val equalizerManager: EqualizerManager by lazy { EqualizerManager.getInstance(this) }

    /**
     * The app-wide Coil loader: covers fade in on their first load (Coil skips the fade on a
     * memory-cache hit, so revisited screens show them at once). Covers with their own
     * transition (player, morph, now-bar) opt out with rememberInstantImage.
     */
    override fun newImageLoader(): coil.ImageLoader =
        coil.ImageLoader.Builder(this)
            .crossfade(org.sonora.android.ui.theme.MotionTokens.CONTENT_FADE_MS)
            .build()

    override fun attachBaseContext(base: android.content.Context) {
        // Before anything reads the files it replaces.
        org.sonora.android.data.BackupManager.finishImport(base)
        super.attachBaseContext(base)
    }

    private val words by lazy { AppLanguage.Words(baseContext) }

    /** Notifications, widgets, the car: they speak the language chosen in Settings, from the moment it is. */
    override fun getResources(): android.content.res.Resources = words.resources

    override fun onCreate() {
        super.onCreate()
        instance = this
        appCacheDir = cacheDir
        Log.i(TAG, "Initializing Sonora Application Container")

        // 0. App Check: Firestore and Auth attach a Play Integrity token, so the project can tell
        // the real LFly from scripts that copied its Firebase config. Not on debuggable builds,
        // whose signature Play Integrity would not recognise anyway.
        installAppCheck()
        // An LFly account whose deletion stopped halfway stays closed until it is finished.
        org.sonora.android.account.AccountDeletions.onAppStart(this)

        // 1. Initialize native audio disk cache (SimpleCache with 200MB LRU)
        AudioCacheManager.init(this)

        // 1a. Offline downloads + connectivity monitoring
        DownloadManager.init(this)
        NetworkMonitor.init(this)
        org.sonora.android.data.InstallPing.pingIfDue(this)

        // 1a-bis. PO token generator (hidden WebView running YouTube's BotGuard): without it
        // YouTube caps streams to the first megabyte on mobile networks.
        org.sonora.android.api.potoken.PoTokenProvider.init(this)

        // 1b. Initialize persisted audio-source preferences (global + per-track overrides)
        TrackSourcePreferences.init(this)
        SearchHistoryStore.init(this)

        // 1c. The YouTube Music account, if the listener signed in: API clients read it from YouTubeAuth.
        org.sonora.android.auth.GoogleAccountStore.getInstance(this)

        // 1d. The LFly watch app, if one is paired: idle without Wear OS.
        org.sonora.android.wear.WearBridge.start(this)
        // 1e. LFly Connect: this phone as a player others on the network can see and control.
        org.sonora.android.connect.ConnectManager.start(this)

        // 2. Eagerly load persistent data from internal storage & audio DSP settings
        musicRepository
        equalizerManager

        // 3. Connect StreamResolver and RecommendationEngine with PlaybackManager
        playbackManager.streamResolver = streamResolver
        playbackManager.recommendationEngine = recommendationEngine
        // On another network, what refused or failed on the last one is asked again.
        appScope.launch {
            NetworkMonitor.network.filterNotNull().collect {
                streamResolver.onNetworkChanged()
                org.sonora.android.api.potoken.PoTokenProvider.onNetworkChanged()
                LyricsRepository.forgetFailures()
            }
        }

        // 3-bis. What is listened each month, for "Il tuo mese".
        org.sonora.android.data.ListeningLog.start(
            this,
            playbackManager.playbackState
                .map { org.sonora.android.data.Listening(it.currentTrack, it.isPlaying && !it.isBuffering && !it.isLoading) }
                // The position ticks many times a second: only real changes go on.
                .distinctUntilChanged { a, b -> a.playing == b.playing && a.track?.id == b.track?.id }
                // A downloaded song counts as the catalog one it is a copy of.
                .map { now -> now.copy(track = now.track?.let { DownloadManager.canonicalTrackFor(it) ?: it }) }
        )
        // 3-ter. The home-screen widgets follow the player.
        org.sonora.android.widget.Widgets.start(this)
        // 3-quater. The alarms the listener set, given to the system again.
        org.sonora.android.alarm.AlarmCenter.start(this)

        // 3a. Spotify (for its playlists) and the Discord presence, if the listener connected them.
        org.sonora.android.auth.SpotifyAuth.init(this)
        org.sonora.android.discord.DiscordPresence.start(this)
        // 3b. Library sync with the computer through Google Drive, if the listener turned it on.
        org.sonora.android.account.DriveSync.start(this, musicRepository)
        // ...and over LFly Connect, with LFly for computer on the same network (on by default).
        org.sonora.android.account.LibrarySync.init(this)
        org.sonora.android.playback.UsbDacOutput.init(this)
        // An Instagram sign-in saved by a build that had the Instagram Note: forgotten for good, in the
        // app and in the in-app browser. Once: the settings file it left is the marker.
        if (java.io.File(dataDir, "shared_prefs/instagram_note.xml").exists()) {
            org.sonora.android.auth.SecurePrefs(this, "lfly_credentials").putString("instagram_cookies", null)
            runCatching {
                val cookies = android.webkit.CookieManager.getInstance()
                listOf("https://www.instagram.com", "https://instagram.com").forEach { origin ->
                    cookies.getCookie(origin)?.split(';')?.map { it.substringBefore('=').trim() }?.filter { it.isNotEmpty() }?.forEach { name ->
                        cookies.setCookie(origin, "$name=; Max-Age=0; Path=/")
                        cookies.setCookie(origin, "$name=; Max-Age=0; Path=/; Domain=.instagram.com")
                    }
                }
                android.webkit.WebStorage.getInstance().deleteOrigin("https://www.instagram.com")
                cookies.flush()
            }
            deleteSharedPreferences("instagram_note")
        }

        // 4. Start MediaSessionService to bind lockscreen / notification controls
        startMediaSessionService()

        // 5. Trigger initial health checks across all API providers asynchronously
        appScope.launch {
            try {
                apiHealthManager.checkAllHealth()
            } catch (e: Exception) {
                Log.w(TAG, "Initial API health check error", e)
            }
        }
    }

    private val serviceConnection = object : android.content.ServiceConnection {
        override fun onServiceConnected(name: android.content.ComponentName?, service: android.os.IBinder?) {
            Log.i(TAG, "SonoraMediaSessionService bound successfully")
        }
        override fun onServiceDisconnected(name: android.content.ComponentName?) {
            Log.w(TAG, "SonoraMediaSessionService disconnected")
        }
    }

    private fun startMediaSessionService() {
        try {
            val intent = Intent(this, SonoraMediaSessionService::class.java)
            bindService(intent, serviceConnection, BIND_AUTO_CREATE)
        } catch (e: Exception) {
            Log.e(TAG, "Failed binding SonoraMediaSessionService during initialization", e)
        }
    }

    private fun installAppCheck() {
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) return
        try {
            com.google.firebase.FirebaseApp.initializeApp(this)
            com.google.firebase.appcheck.FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory.getInstance()
            )
        } catch (e: Exception) {
            Log.w(TAG, "App Check not installed: ${e.message}")
        }
    }
}
