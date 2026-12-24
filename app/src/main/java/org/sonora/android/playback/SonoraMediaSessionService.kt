package org.sonora.android.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ForwardingTimeline
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import androidx.core.app.NotificationManagerCompat
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.sonora.android.AppLanguage
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.api.YouTubeMusicClient
import org.sonora.android.data.MusicRepository
import org.sonora.android.party.PartyManager
import org.sonora.android.playback.auto.AutoBrowseTree
import org.sonora.android.playback.auto.AutoIds
import org.sonora.android.playback.auto.AutoLibrary
import org.sonora.android.playback.auto.AutoStart
import org.sonora.android.playback.automix.DjAudio
import org.sonora.android.playback.automix.DjFilterProcessor

/**
 * Native Android foreground [MediaLibraryService] managing the Media3 [ExoPlayer] instance,
 * lock-screen & status-bar media notification controls, audio focus handling,
 * and audio becoming noisy events (pause on disconnect). It also serves LFly's library to
 * Android Auto, whose selections are handed to [PlaybackManager].
 */
class SonoraMediaSessionService : MediaLibraryService() {

    companion object {
        private const val TAG = "SonoraMediaService"
        const val CHANNEL_ID = "sonora_media_playback_channel_v2"
        const val NOTIFICATION_ID = 1001
        const val ACTION_TOGGLE_FAVORITE = "ACTION_TOGGLE_FAVORITE"
        const val ACTION_DISLIKE = "ACTION_DISLIKE"
        private const val CAR_START_PLAY_GUARD_MS = 2_000L

        /** Android Auto and the Assistant, the only outside apps that browse LFly or pick tracks. */
        private val LIBRARY_CALLERS = setOf(
            "com.google.android.projection.gearhead",
            "com.google.android.googlequicksearchbox"
        )
    }

    private var player: ExoPlayer? = null
    private var mediaSession: MediaLibrarySession? = null
    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private val autoLibrary by lazy {
        val app = application as org.sonora.android.SonoraApp
        AutoLibrary(
            context = app,
            repository = app.musicRepository,
            youTubeMusic = YouTubeMusicClient(),
            deezer = app.deezerClient
        )
    }

    /** A car selection is already starting: the play command Media3 sends after it must not resume the old track. */
    private var ignoreSessionPlayUntilMs = 0L

    private fun buildCustomLayout(track: Track?, isFavorite: Boolean): List<CommandButton> {
        val favoriteButton = CommandButton.Builder(
            if (isFavorite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED
        )
            .setSessionCommand(SessionCommand(ACTION_TOGGLE_FAVORITE, Bundle.EMPTY))
            .setIconResId(if (isFavorite) org.sonora.android.R.drawable.ic_heart_filled else org.sonora.android.R.drawable.ic_heart_outline)
            .setDisplayName(getString(if (isFavorite) org.sonora.android.R.string.action_unlike else org.sonora.android.R.string.action_like))
            .setEnabled(track != null)
            .build()

        val dislikeButton = CommandButton.Builder(CommandButton.ICON_THUMB_DOWN_UNFILLED)
            .setSessionCommand(SessionCommand(ACTION_DISLIKE, Bundle.EMPTY))
            .setIconResId(org.sonora.android.R.drawable.ic_thumb_down)
            .setDisplayName(getString(org.sonora.android.R.string.action_dislike))
            .setEnabled(track != null)
            .build()

        return listOf(favoriteButton, dislikeButton)
    }

    private fun updateCustomLayout(track: Track?, isFavorite: Boolean) {
        val layout = buildCustomLayout(track, isFavorite)
        mediaSession?.setCustomLayout(layout)
        mediaSession?.setMediaButtonPreferences(layout)
    }

    private val words by lazy { AppLanguage.Words(baseContext) }

    /** The names of its buttons in the language chosen in LFly, not the phone's. */
    override fun getResources(): android.content.res.Resources = words.resources

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "Creating SonoraMediaSessionService")

        createNotificationChannel()

        // Configure audio attributes for music playback with automatic audio focus
        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        // Cache-backed DataSource factory
        val cacheDataSourceFactory = AudioCacheManager.getCacheDataSourceFactory(this)
        val mediaSourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(cacheDataSourceFactory)

        // Instantiate ExoPlayer with full resilience
        // The main deck of the DJ mixer: Automix shapes the incoming song through it.
        val deck = DjFilterProcessor()
        DjAudio.main = deck
        val exoPlayer = ExoPlayer.Builder(this)
            .setRenderersFactory(DjAudio.renderersFactory(this, deck))
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setMediaSourceFactory(mediaSourceFactory)
            .setSeekBackIncrementMs(10000L)
            .setSeekForwardIncrementMs(10000L)
            .build()

        this.player = exoPlayer

        val playbackManager = PlaybackManager.getInstance(this)

        // ForwardingPlayer to seamlessly support Next/Previous queue controls AND report live
        // playback state, duration and playhead while casting to Chromecast or the watch.
        val forwardingPlayer = ExternalAwareForwardingPlayer(exoPlayer, playbackManager)
        playbackManager.externalStateObserver = { forcePosition ->
            forwardingPlayer.syncExternalState(forcePosition)
        }

        // Explicit PendingIntent to launch MainActivity when notification or lockscreen widget is tapped
        val openAppIntent = Intent(this, org.sonora.android.MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val initialTrack = playbackManager.playbackState.value.currentTrack
        val initialIsFav = initialTrack != null && playbackManager.isFavorite(initialTrack.id)
        val initialLayout = buildCustomLayout(initialTrack, initialIsFav)

        // Build MediaSession using ForwardingPlayer
        val session = MediaLibrarySession.Builder(this, forwardingPlayer, SonoraSessionCallback())
            .setSessionActivity(sessionActivityPendingIntent)
            .setCustomLayout(initialLayout)
            .setMediaButtonPreferences(initialLayout)
            .build()

        this.mediaSession = session

        // CRITICAL: Register session with MediaSessionService so Media3's
        // MediaNotificationManager observes player state and posts foreground notifications
        addSession(session)

        // Configure system media notification provider with our vector small icon
        try {
            val baseProvider = DefaultMediaNotificationProvider.Builder(this)
                .setChannelId(CHANNEL_ID)
                .setNotificationId(NOTIFICATION_ID)
                .build()
            baseProvider.setSmallIcon(org.sonora.android.R.drawable.ic_notification)
            setMediaNotificationProvider(KeepAliveNotificationProvider(baseProvider, applicationContext))
        } catch (e: Exception) {
            Log.e(TAG, "Error configuring DefaultMediaNotificationProvider", e)
        }

        // Attach player to PlaybackManager singleton
        playbackManager.attachPlayer(this, exoPlayer, session)
        if (playbackManager.externalSpeaker != null) {
            forwardingPlayer.syncExternalState(forcePosition = true)
        }

        // Observe track and favorite changes to update notification custom layout & media buttons dynamically
        serviceScope.launch {
            playbackManager.playbackState
                .map { it.currentTrack?.id }
                .distinctUntilChanged()
                .collect {
                    val track = playbackManager.playbackState.value.currentTrack
                    val isFav = track != null && playbackManager.isFavorite(track.id)
                    updateCustomLayout(track, isFav)
                }
        }

        serviceScope.launch {
            val musicRepository = MusicRepository.getInstance(this@SonoraMediaSessionService)
            musicRepository.favorites.collect {
                val track = playbackManager.playbackState.value.currentTrack
                val isFav = track != null && playbackManager.isFavorite(track.id)
                updateCustomLayout(track, isFav)
            }
        }

        observeLibraryForCar(session)
    }

    /** Keeps the screens open on the car in step with the library. */
    private fun observeLibraryForCar(session: MediaLibrarySession) {
        val repository = MusicRepository.getInstance(this)
        fun <T> watch(source: Flow<List<T>>, folderId: String) {
            serviceScope.launch {
                source.collect { items -> session.notifyChildrenChanged(folderId, items.size, null) }
            }
        }
        watch(repository.favorites, AutoIds.FAVORITES)
        watch(repository.playlists, AutoIds.PLAYLISTS)
        watch(repository.history, AutoIds.HISTORY)
        watch(repository.mixes, AutoIds.HOME)
        watch(
            combine(DownloadManager.downloadedTracks, repository.localTracks) { downloads, locals ->
                AutoBrowseTree.mergeOffline(downloads, locals)
            },
            AutoIds.DOWNLOADS
        )

        // A folder that disappears is notified once more, so its open screen does not go stale.
        fun <T> watchFolders(source: Flow<List<T>>, folderSizes: (List<T>) -> Map<String, Int>) {
            serviceScope.launch {
                var shown = emptySet<String>()
                source.collect { items ->
                    val sizes = folderSizes(items)
                    (shown - sizes.keys).forEach { session.notifyChildrenChanged(it, 0, null) }
                    sizes.forEach { (folderId, size) -> session.notifyChildrenChanged(folderId, size, null) }
                    shown = sizes.keys
                }
            }
        }
        watchFolders(repository.playlists) { list -> list.associate { AutoIds.playlist(it.id) to it.tracks.size } }
        watchFolders(repository.mixes) { list -> list.associate { AutoIds.mix(it.id) to it.tracks.size } }
    }

    /**
     * The service is exported, and Bluetooth, Wear and system controls still need play and pause.
     * The library holds private data, so only LFly, Android Auto, the Assistant and callers the
     * system trusts for media control may read it.
     */
    @OptIn(UnstableApi::class)
    private fun canUseLibrary(controller: MediaSession.ControllerInfo): Boolean {
        if (controller.uid == Process.myUid() || controller.isTrusted) return true
        val callerPackages = packageManager.getPackagesForUid(controller.uid).orEmpty()
        return controller.packageName in LIBRARY_CALLERS && controller.packageName in callerPackages
    }

    /** Before Android 9 the platform hides who sent a command, so Android Auto cannot be told apart. */
    @OptIn(UnstableApi::class)
    private fun canStartTracks(controller: MediaSession.ControllerInfo): Boolean =
        canUseLibrary(controller) ||
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.P &&
                controller.packageName == MediaSession.ControllerInfo.LEGACY_CONTROLLER_PACKAGE_NAME)

    private fun <T> asyncFuture(block: suspend () -> T): ListenableFuture<T> {
        val future = SettableFuture.create<T>()
        serviceScope.launch {
            try {
                future.set(block())
            } catch (e: CancellationException) {
                future.cancel(false)
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Android Auto request failed", e)
                future.setException(e)
            }
        }
        return future
    }

    private fun startFromCar(start: AutoStart) {
        val playbackManager = PlaybackManager.getInstance(this)
        ignoreSessionPlayUntilMs = SystemClock.elapsedRealtime() + CAR_START_PLAY_GUARD_MS
        val selected = start.tracks[start.index]
        // A Party guest follows the host: the pick is requested there, not played locally.
        if (playbackManager.partyGuestMode) {
            PartyManager.getInstance(this).guestAddToQueue(selected, asNext = true)
            return
        }
        playbackManager.playQueue(start.tracks, start.index, start.label)
        start.playlistId?.let { MusicRepository.getInstance(this).recordPlaylistPlay(it) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        // Safety net: a service started via startForegroundService() must call
        // startForeground() within ~5s or the platform raises an ANR
        // ("Context.startForegroundService() did not then call Service.startForeground()").
        // With nothing loaded Media3 posts no notification, so stop promptly to satisfy the
        // started-service contract instead of lingering (the service stays alive while bound).
        if (PlaybackManager.getInstance(this).playbackState.value.currentTrack == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaSession
    }

    /**
     * Keeps the media session in the foreground for the whole active queue instead of letting Media3
     * demote the service as soon as a track ends.
     *
     * Media3's [MediaNotificationManager] demotes the service (`stopForeground(DETACH)`) whenever
     * playback is not "ongoing" — which happens on [androidx.media3.common.Player.STATE_ENDED]
     * between two tracks. Once demoted, Android 12+ forbids re-promoting a foreground service from
     * the background: the next track then throws `ForegroundServiceStartNotAllowedException`, the
     * notification disappears and the system eventually stops the service ("app idle"), killing
     * background playback. While a track is loaded we therefore force the foreground requirement so
     * the service is never demoted. When nothing is loaded (queue cleared) Media3 demotes normally.
     */
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        val keepForeground = PlaybackManager.getInstance(this).playbackState.value.currentTrack != null
        super.onUpdateNotification(session, startInForegroundRequired || keepForeground)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Log.d(TAG, "onTaskRemoved called")
        // Keep the service (and lock-screen / notification controls) alive as long as there
        // is an active playback session. Only stop when nothing is loaded — stopping while
        // a queue exists would silently kill background playback when the task is swiped.
        val hasActiveSession = PlaybackManager.getInstance(this)
            .playbackState.value.currentTrack != null
        if (!hasActiveSession) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        Log.i(TAG, "Destroying SonoraMediaSessionService")
        serviceScope.cancel()
        PlaybackManager.getInstance(this).apply {
            externalStateObserver = null
            detachPlayer()
        }

        mediaSession?.let { session ->
            removeSession(session)
            session.player.release()
            session.release()
            mediaSession = null
        }
        player = null
        DjAudio.main = null
        super.onDestroy()
    }

    /**
     * Wraps ExoPlayer for the MediaSession so Next/Previous controls always work and, when an
     * external speaker (Chromecast or Wear OS watch) is playing while ExoPlayer stays paused, the
     * system live notification / Now Bar / lock screen still shows live PLAYING state, real
     * duration and an advancing playhead instead of staying frozen at PAUSED 00:00.
     */
    @OptIn(UnstableApi::class)
    private inner class ExternalAwareForwardingPlayer(
        wrapped: ExoPlayer,
        private val manager: PlaybackManager,
    ) : ForwardingPlayer(wrapped) {

        private val sessionListeners = CopyOnWriteArrayList<Player.Listener>()

        private var lastExternal = false
        private var lastPlaybackState = Player.STATE_IDLE
        private var lastPlayWhenReady = false
        private var lastIsPlaying = false
        private var lastTrackId: String? = null
        private var lastDurationMs = C.TIME_UNSET
        private var lastAnchorPosMs = 0L
        private var lastAnchorRealtimeMs = 0L

        private fun isExternal(): Boolean = manager.externalSpeaker != null

        private fun externalDurationMs(): Long {
            val s = manager.playbackState.value
            return s.durationMs.takeIf { it > 0L }
                ?: s.currentTrack?.durationMs?.takeIf { it > 0L }
                ?: super.getDuration()
        }

        private fun externalPositionMs(): Long {
            val pos = manager.livePositionMs().coerceAtLeast(0L)
            val dur = externalDurationMs()
            return if (dur != C.TIME_UNSET && dur > 0L) pos.coerceAtMost(dur) else pos
        }

        override fun addListener(listener: Player.Listener) {
            super.addListener(listener)
            sessionListeners.addIfAbsent(listener)
        }

        override fun removeListener(listener: Player.Listener) {
            super.removeListener(listener)
            sessionListeners.remove(listener)
        }

        override fun getPlaybackState(): Int {
            if (!isExternal()) return super.getPlaybackState()
            val s = manager.playbackState.value
            return when {
                s.currentTrack == null -> Player.STATE_IDLE
                s.isBuffering || s.isLoading -> Player.STATE_BUFFERING
                else -> Player.STATE_READY
            }
        }

        override fun getPlayWhenReady(): Boolean {
            if (!isExternal()) return super.getPlayWhenReady()
            return manager.playbackState.value.isPlaying
        }

        override fun isPlaying(): Boolean {
            if (!isExternal()) return super.isPlaying()
            val s = manager.playbackState.value
            return s.isPlaying && !s.isBuffering && !s.isLoading && s.currentTrack != null
        }

        override fun isLoading(): Boolean {
            if (!isExternal()) return super.isLoading()
            val s = manager.playbackState.value
            return s.isLoading || s.isBuffering
        }

        override fun getPlaybackParameters(): PlaybackParameters {
            if (!isExternal()) return super.getPlaybackParameters()
            return PlaybackParameters.DEFAULT
        }

        override fun getCurrentPosition(): Long =
            if (isExternal()) externalPositionMs() else super.getCurrentPosition()

        override fun getContentPosition(): Long =
            if (isExternal()) externalPositionMs() else super.getContentPosition()

        override fun getDuration(): Long =
            if (isExternal()) externalDurationMs() else super.getDuration()

        override fun getContentDuration(): Long =
            if (isExternal()) externalDurationMs() else super.getContentDuration()

        override fun getBufferedPosition(): Long {
            if (!isExternal()) return super.getBufferedPosition()
            val d = externalDurationMs()
            return if (d != C.TIME_UNSET && d > 0L) d else externalPositionMs()
        }

        override fun getContentBufferedPosition(): Long =
            if (isExternal()) getBufferedPosition() else super.getContentBufferedPosition()

        override fun isCurrentMediaItemSeekable(): Boolean {
            if (!isExternal()) return super.isCurrentMediaItemSeekable()
            val d = externalDurationMs()
            return d != C.TIME_UNSET && d > 0L
        }

        override fun isCurrentMediaItemDynamic(): Boolean =
            if (isExternal()) false else super.isCurrentMediaItemDynamic()

        override fun isCurrentMediaItemLive(): Boolean =
            if (isExternal()) false else super.isCurrentMediaItemLive()

        override fun getCurrentTimeline(): Timeline {
            val base = super.getCurrentTimeline()
            if (!isExternal() || base.isEmpty) return base
            val durMs = externalDurationMs()
            if (durMs == C.TIME_UNSET || durMs <= 0L) return base
            val durUs = Util.msToUs(durMs)
            return object : ForwardingTimeline(base) {
                override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long): Window {
                    super.getWindow(windowIndex, window, defaultPositionProjectionUs)
                    window.durationUs = durUs
                    window.isSeekable = true
                    window.isDynamic = false
                    return window
                }

                override fun getPeriod(periodIndex: Int, period: Period, setIds: Boolean): Period {
                    super.getPeriod(periodIndex, period, setIds)
                    period.durationUs = durUs
                    return period
                }
            }
        }

        override fun isCommandAvailable(command: Int): Boolean {
            return when (command) {
                Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_PREVIOUS,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> true
                Player.COMMAND_PLAY_PAUSE,
                Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM ->
                    if (isExternal()) true else super.isCommandAvailable(command)
                else -> super.isCommandAvailable(command)
            }
        }

        override fun getAvailableCommands(): Player.Commands {
            val builder = super.getAvailableCommands()
                .buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT)
                .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            if (isExternal()) {
                builder.add(Player.COMMAND_PLAY_PAUSE)
                builder.add(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
            }
            return builder.build()
        }

        // Route every play/pause request (notification, lock screen, media button,
        // Bluetooth, Quick Settings) through PlaybackManager so recovery works and a
        // Party guest / Cast / watch forwards the command instead of acting locally.
        override fun play() {
            if (SystemClock.elapsedRealtime() < ignoreSessionPlayUntilMs) {
                ignoreSessionPlayUntilMs = 0L
                return
            }
            manager.play()
        }

        override fun pause() {
            manager.pause()
        }

        override fun seekTo(positionMs: Long) {
            manager.seekTo(positionMs)
        }

        override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
            if (isExternal()) manager.seekTo(positionMs) else super.seekTo(mediaItemIndex, positionMs)
        }

        override fun seekBack() {
            if (isExternal()) {
                manager.seekTo((externalPositionMs() - seekBackIncrement).coerceAtLeast(0L))
            } else {
                super.seekBack()
            }
        }

        override fun seekForward() {
            if (isExternal()) {
                manager.seekTo(externalPositionMs() + seekForwardIncrement)
            } else {
                super.seekForward()
            }
        }

        // stop() would drop the notification and demote the foreground service.
        override fun stop() {
            manager.pause()
        }

        // PlaybackManager owns the queue and loads one resolved stream at a time on the raw
        // ExoPlayer. Items sent by a controller carry only an id, so they must never get there.
        override fun setMediaItem(mediaItem: MediaItem) = Unit
        override fun setMediaItem(mediaItem: MediaItem, startPositionMs: Long) = Unit
        override fun setMediaItem(mediaItem: MediaItem, resetPosition: Boolean) = Unit
        override fun setMediaItems(mediaItems: MutableList<MediaItem>) = Unit
        override fun setMediaItems(mediaItems: MutableList<MediaItem>, resetPosition: Boolean) = Unit
        override fun setMediaItems(
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ) = Unit
        override fun clearMediaItems() = Unit

        // Preparing an empty player reports STATE_ENDED, which would skip the track that
        // PlaybackManager is still resolving for a car selection on a cold start.
        override fun prepare() {
            if (mediaItemCount > 0) super.prepare()
        }

        override fun seekToNext() {
            manager.playNext()
        }

        override fun seekToNextMediaItem() {
            manager.playNext()
        }

        override fun seekToPrevious() {
            manager.playPrevious()
        }

        override fun seekToPreviousMediaItem() {
            manager.playPrevious()
        }

        override fun hasNextMediaItem(): Boolean {
            val state = manager.playbackState.value
            return state.queue.size > 1 || state.isAutoplayEnabled
        }

        override fun hasPreviousMediaItem(): Boolean {
            val state = manager.playbackState.value
            return state.currentIndex > 0 || state.positionMs > 3000L
        }

        /**
         * Pushes live external-speaker state changes into Media3's listeners so the system
         * notification / Samsung Now Bar ticks in real time without spamming on every 500 ms poll.
         */
        fun syncExternalState(forcePosition: Boolean) {
            val external = isExternal()
            val pbState = getPlaybackState()
            val pwr = getPlayWhenReady()
            val playing = isPlaying()
            val trackId = manager.playbackState.value.currentTrack?.id
            val durMs = getDuration()
            val posMs = getCurrentPosition()
            val now = SystemClock.elapsedRealtime()

            val elapsed = (now - lastAnchorRealtimeMs).coerceAtLeast(0L)
            val predictedPos = if (lastIsPlaying) lastAnchorPosMs + elapsed else lastAnchorPosMs
            val driftMs = abs(posMs - predictedPos)

            val modeChanged = external != lastExternal
            val stateChanged = pbState != lastPlaybackState
            val pwrChanged = pwr != lastPlayWhenReady
            val playingChanged = playing != lastIsPlaying
            val trackChanged = trackId != lastTrackId
            val durationChanged = durMs != lastDurationMs
            val timelineChanged = modeChanged || trackChanged || durationChanged
            val posJumped = forcePosition || modeChanged || trackChanged || playingChanged ||
                (external && driftMs > 2_000L)

            if (!modeChanged && !stateChanged && !pwrChanged && !playingChanged && !timelineChanged && !posJumped) {
                return
            }

            val oldPosInfo = positionInfo(lastAnchorPosMs)
            lastExternal = external
            lastPlaybackState = pbState
            lastPlayWhenReady = pwr
            lastIsPlaying = playing
            lastTrackId = trackId
            lastDurationMs = durMs
            lastAnchorPosMs = posMs
            lastAnchorRealtimeMs = now
            val newPosInfo = positionInfo(posMs)

            val flags = androidx.media3.common.FlagSet.Builder()
            if (timelineChanged) flags.add(Player.EVENT_TIMELINE_CHANGED)
            if (stateChanged) flags.add(Player.EVENT_PLAYBACK_STATE_CHANGED)
            if (pwrChanged) flags.add(Player.EVENT_PLAY_WHEN_READY_CHANGED)
            if (playingChanged) flags.add(Player.EVENT_IS_PLAYING_CHANGED)
            if (posJumped) flags.add(Player.EVENT_POSITION_DISCONTINUITY)
            if (modeChanged) flags.add(Player.EVENT_AVAILABLE_COMMANDS_CHANGED)
            val events = Player.Events(flags.build())
            val timeline = currentTimeline
            val commands = availableCommands

            for (listener in sessionListeners) {
                if (timelineChanged) {
                    listener.onTimelineChanged(timeline, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
                }
                if (stateChanged) {
                    listener.onPlaybackStateChanged(pbState)
                }
                if (pwrChanged) {
                    listener.onPlayWhenReadyChanged(pwr, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
                }
                if (playingChanged) {
                    listener.onIsPlayingChanged(playing)
                }
                if (posJumped) {
                    listener.onPositionDiscontinuity(oldPosInfo, newPosInfo, Player.DISCONTINUITY_REASON_SEEK)
                }
                if (modeChanged) {
                    listener.onAvailableCommandsChanged(commands)
                }
                listener.onEvents(this, events)
            }
        }

        private fun positionInfo(posMs: Long): Player.PositionInfo =
            Player.PositionInfo(
                /* windowUid = */ null,
                /* mediaItemIndex = */ currentMediaItemIndex,
                /* mediaItem = */ currentMediaItem,
                /* periodUid = */ null,
                /* periodIndex = */ currentPeriodIndex,
                /* positionMs = */ posMs,
                /* contentPositionMs = */ posMs,
                /* adGroupIndex = */ C.INDEX_UNSET,
                /* adIndexInAdGroup = */ C.INDEX_UNSET,
            )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = getSystemService(NotificationManager::class.java)

            // Clean up old channel if it existed
            try {
                notificationManager?.deleteNotificationChannel("sonora_media_playback_channel")
            } catch (e: Exception) {
                // Ignore
            }

            val name = getString(R.string.playback_notification_channel_name)
            val descriptionText = getString(R.string.playback_notification_channel_description)
            val importance = NotificationManager.IMPORTANCE_LOW
            val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                description = descriptionText
                setShowBadge(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                setSound(null, null)
            }
            notificationManager?.createNotificationChannel(channel)
        }
    }

    /**
     * Session callback accepting player commands and enabling seamless playback resumption.
     */
    private inner class SonoraSessionCallback : MediaLibrarySession.Callback {

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val baseCommands = if (canUseLibrary(controller)) {
                MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
            } else {
                MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
            }
            val sessionCommands = baseCommands.buildUpon()
                .add(SessionCommand(ACTION_TOGGLE_FAVORITE, Bundle.EMPTY))
                .add(SessionCommand(ACTION_DISLIKE, Bundle.EMPTY))
                .build()
            // Repeat and shuffle live in PlaybackManager: a controller changing them on ExoPlayer
            // would silently disagree with the app.
            val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT)
                .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .remove(Player.COMMAND_SET_REPEAT_MODE)
                .remove(Player.COMMAND_SET_SHUFFLE_MODE)
                .build()

            val playbackManager = PlaybackManager.getInstance(this@SonoraMediaSessionService)
            val currentTrack = playbackManager.playbackState.value.currentTrack
            val isFav = currentTrack != null && playbackManager.isFavorite(currentTrack.id)
            val customLayout = buildCustomLayout(currentTrack, isFav)

            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .setAvailablePlayerCommands(playerCommands)
                .setCustomLayout(customLayout)
                .setMediaButtonPreferences(customLayout)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            val playbackManager = PlaybackManager.getInstance(this@SonoraMediaSessionService)
            when (customCommand.customAction) {
                ACTION_TOGGLE_FAVORITE -> {
                    val currentTrack = playbackManager.playbackState.value.currentTrack
                    if (currentTrack != null) {
                        val isFav = playbackManager.toggleFavorite(currentTrack)
                        updateCustomLayout(currentTrack, isFav)
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                ACTION_DISLIKE -> {
                    val currentTrack = playbackManager.playbackState.value.currentTrack
                    if (currentTrack != null) {
                        playbackManager.dislikeTrack(currentTrack)
                        val newTrack = playbackManager.playbackState.value.currentTrack
                        val isFav = newTrack != null && playbackManager.isFavorite(newTrack.id)
                        updateCustomLayout(newTrack, isFav)
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }

        // NOTE: Do NOT handle next/previous here. Media3 forwards an allowed player command
        // to the ForwardingPlayer (whose seekToNext/seekToPrevious already call playNext /
        // playPrevious). Handling it here as well would advance twice — the notification
        // "next" would then skip two tracks and play something different from the in-app
        // queue. Single source of truth = the ForwardingPlayer overrides.

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: MediaLibraryService.LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(
            LibraryResult.ofItem(autoLibrary.rootItem, autoLibrary.rootParams)
        )

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> = asyncFuture {
            autoLibrary.item(mediaId)?.let { LibraryResult.ofItem(it, null) }
                ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: MediaLibraryService.LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = asyncFuture {
            autoLibrary.children(parentId)?.let { LibraryResult.ofItemList(it.page(page, pageSize), params) }
                ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: MediaLibraryService.LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> {
            serviceScope.launch {
                val count = runCatching { autoLibrary.search(query).size }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrDefault(0)
                session.notifySearchResultChanged(browser, query, count, params)
            }
            return Futures.immediateFuture(LibraryResult.ofVoid(params))
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: MediaLibraryService.LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = asyncFuture {
            LibraryResult.ofItemList(autoLibrary.search(query).page(page, pageSize), params)
        }

        /** Car selections carry only an id: PlaybackManager rebuilds the queue and resolves the stream. */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = asyncFuture {
            val request = mediaItems.getOrNull(startIndex.coerceAtLeast(0))
            val playback = PlaybackManager.getInstance(this@SonoraMediaSessionService).playbackState.value
            if (canStartTracks(controller)) {
                autoLibrary.resolveStart(request, playback)?.let(::startFromCar)
                    ?: Log.d(TAG, "No new track to start for car request '${request?.mediaId}'")
            } else {
                Log.w(TAG, "Ignored a track selection from ${controller.packageName}")
            }
            MediaSession.MediaItemsWithStartPosition(mediaItems, C.INDEX_UNSET, C.TIME_UNSET)
        }

        private fun List<MediaItem>.page(page: Int, pageSize: Int): List<MediaItem> {
            if (page < 0 || pageSize <= 0) return emptyList()
            val start = page.toLong() * pageSize
            if (start >= size) return emptyList()
            return subList(start.toInt(), minOf(start + pageSize, size.toLong()).toInt())
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val state = PlaybackManager.getInstance(this@SonoraMediaSessionService).playbackState.value
            val currentTrack = state.currentTrack
            if (currentTrack != null) {
                val mediaMetadata = MediaMetadata.Builder()
                    .setTitle(currentTrack.title)
                    .setArtist(currentTrack.artist)
                    .setAlbumTitle(currentTrack.album)
                    .setArtworkUri(currentTrack.coverUrl?.let { android.net.Uri.parse(it) })
                    .build()

                val item = MediaItem.Builder()
                    .setMediaId(currentTrack.id)
                    .setUri(currentTrack.streamUrl ?: "")
                    .setMediaMetadata(mediaMetadata)
                    .build()

                val result = MediaSession.MediaItemsWithStartPosition(
                    listOf(item),
                    0,
                    state.positionMs
                )
                return Futures.immediateFuture(result)
            }
            return super.onPlaybackResumption(mediaSession, controller)
        }
    }
}

/**
 * Wraps the default {@link DefaultMediaNotificationProvider} so that asynchronous notification
 * refreshes (the album artwork decoded on a background executor) update the already-posted
 * notification directly instead of being forwarded to Media3's change callback.
 *
 * Media3's callback re-evaluates `shouldRunInForeground` and calls `stopForeground()` when the
 * player is momentarily not ongoing (e.g. `STATE_ENDED` between tracks). If that lands while the
 * app is in the background the service is demoted and can never be re-promoted, killing background
 * playback. Posting the refreshed notification ourselves keeps the artwork while never touching the
 * foreground state.
 */
@OptIn(UnstableApi::class)
private class KeepAliveNotificationProvider(
    private val delegate: MediaNotification.Provider,
    private val context: android.content.Context
) : MediaNotification.Provider {

    override fun createNotification(
        mediaSession: MediaSession,
        mediaButtonPreferences: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        callback: MediaNotification.Provider.Callback
    ): MediaNotification {
        return delegate.createNotification(
            mediaSession,
            mediaButtonPreferences,
            actionFactory,
            MediaNotification.Provider.Callback { notification ->
                try {
                    NotificationManagerCompat.from(context)
                        .notify(notification.notificationId, notification.notification)
                } catch (e: Exception) {
                    Log.w("SonoraMediaService", "Failed to refresh media notification", e)
                }
            }
        )
    }

    override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle): Boolean {
        return delegate.handleCustomCommand(session, action, extras)
    }
}
