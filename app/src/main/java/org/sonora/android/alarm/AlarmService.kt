package org.sonora.android.alarm

import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.sonora.android.AppLanguage
import org.sonora.android.MainActivity
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.data.MusicRepository
import org.sonora.android.data.NetworkMonitor
import org.sonora.android.playback.AudioRouting
import org.sonora.android.playback.DownloadManager
import org.sonora.android.playback.PlaybackManager

/** The alarm ringing now. [tone] is true once the phone's own alarm sound replaced the music. */
data class Ringing(val alarmId: String, val tone: Boolean = false)

/**
 * An alarm while it rings: from its time until Stop, Snooze or [MAX_RING_MS].
 *
 * It starts LFly's music through [PlaybackManager] and then keeps listening to it. If the music is
 * not really heard for [SILENCE_LIMIT_MS] (no network, no song, a stream that dies), the phone's
 * own alarm sound rings until it is stopped.
 *
 * The service type is mediaPlayback: it plays the alarm itself, and has no condition that could
 * fail at the moment it matters. The system lets it start from the background because
 * [android.app.AlarmManager.setAlarmClock] fired.
 */
class AlarmService : Service() {

    companion object {
        private const val TAG = "LFlyAlarm"
        const val ACTION_RING = "org.sonora.android.alarm.RING"
        const val ACTION_STOP = "org.sonora.android.alarm.STOP"
        const val ACTION_SNOOZE = "org.sonora.android.alarm.SNOOZE"
        const val ACTION_SHOW = "org.sonora.android.alarm.SHOW"

        /** Nobody answered: it stops by itself, or it would go on until the battery is empty. */
        private const val MAX_RING_MS = 30 * 60_000L
        private const val TICK_MS = 500L
        private const val MUSIC_RISE_MS = 60_000L
        private const val TONE_RISE_MS = 20_000L

        /** Finding the songs, after which the phone's sound rings without waiting further. */
        private const val PREPARE_LIMIT_MS = 12_000L

        /** The phone was asleep: the network needs a moment to come back. */
        private const val NETWORK_WAIT_MS = 5_000L

        private val _ringing = MutableStateFlow<Ringing?>(null)
        val ringing: StateFlow<Ringing?> = _ringing.asStateFlow()

        private var wakeLock: PowerManager.WakeLock? = null

        /** Rings the alarm [id]. The processor stays awake from here until the service ends. */
        fun ring(context: Context, id: String) {
            val app = context.applicationContext
            holdAwake(app)
            try {
                ContextCompat.startForegroundService(
                    app, Intent(app, AlarmService::class.java).setAction(ACTION_RING).putExtra(AlarmReceiver.EXTRA_ALARM, id)
                )
            } catch (e: Exception) {
                Log.e(TAG, "The system refused the alarm service", e)
                AlarmNotifications.showWithoutService(app, id)
                wakeLock?.acquire(60_000L)
            }
        }

        fun stop(context: Context) = send(context, ACTION_STOP)

        fun snooze(context: Context) = send(context, ACTION_SNOOZE)

        private fun send(context: Context, action: String) {
            runCatching { context.startService(Intent(context, AlarmService::class.java).setAction(action)) }
                .onFailure { Log.w(TAG, "$action not delivered: ${it.message}") }
        }

        @Synchronized
        private fun holdAwake(app: Context) {
            val lock = wakeLock ?: app.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LFly:alarm")
                .apply { setReferenceCounted(false) }
                .also { wakeLock = it }
            lock.acquire(MAX_RING_MS + 60_000L)
        }

        @Synchronized
        private fun letSleep() {
            wakeLock?.let { if (it.isHeld) it.release() }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val player by lazy { PlaybackManager.getInstance(this) }
    private val volume by lazy { AlarmMusicVolume(this) }
    private var ringJob: Job? = null
    private var closing: Job? = null
    private var tone: AlarmTone? = null

    /** The queue playing is the alarm's own, so the alarm may stop it. */
    private var musicStarted = false
    private var musicHeard = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        application.registerActivityLifecycleCallbacks(showOverLFly)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_RING -> {
                val id = intent.getStringExtra(AlarmReceiver.EXTRA_ALARM).orEmpty()
                // Again, for when it is delivered to a new process: the old one's lock died with it.
                holdAwake(applicationContext)
                if (!goForeground(id)) return START_NOT_STICKY
                // Delivered again: the process died while it rang. No more trying with the music.
                start(id, tryMusic = flags and START_FLAG_REDELIVERY == 0)
                return START_REDELIVER_INTENT
            }
            ACTION_SHOW -> _ringing.value?.let { showNotification() } ?: stopSelf()
            ACTION_SNOOZE -> finish(snooze = true)
            else -> finish(snooze = false)
        }
        return START_NOT_STICKY
    }

    private fun goForeground(id: String): Boolean {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        return try {
            ServiceCompat.startForeground(this, AlarmNotifications.RINGING_ID, AlarmNotifications.ringing(this, id, null), type)
            true
        } catch (e: Exception) {
            Log.e(TAG, "The alarm cannot run in the foreground", e)
            AlarmNotifications.showWithoutService(this, id)
            if (_ringing.value == null) stopSelf()
            false
        }
    }

    private fun start(id: String, tryMusic: Boolean) {
        if (_ringing.value?.alarmId == id) return
        closing?.cancel()
        ringJob?.cancel()
        silence()
        // Not found only if its file was lost: it was set, so it rings anyway.
        val alarm = AlarmCenter.load(this).alarms.firstOrNull { it.id == id } ?: Alarm(id = id)
        _ringing.value = Ringing(id)
        // Works only with LFly on screen; elsewhere the system ignores it and the notification opens it.
        runCatching { startActivity(AlarmActivity.intent(this, id)) }
        ringJob = scope.launch { ring(alarm, tryMusic) }
    }

    private suspend fun ring(alarm: Alarm, tryMusic: Boolean) {
        val startedAt = SystemClock.elapsedRealtime()
        fun elapsed() = SystemClock.elapsedRealtime() - startedAt
        var lastHeard = 0L
        var lastPosition = -1L
        var toneAt = 0L
        var shown: String? = null

        fun ringTone() {
            toneAt = elapsed()
            startTone(if (alarm.gentle) riseLevel(0L, TONE_RISE_MS) else 1f)
        }

        val withMusic = tryMusic && try {
            withTimeoutOrNull(PREPARE_LIMIT_MS) { startMusic(alarm) { volume.begin(if (alarm.gentle) riseLevel(0L, MUSIC_RISE_MS) else 1f, headphones()) } } == true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "The alarm's music did not start", e)
            false
        }
        if (!withMusic) ringTone()

        while (elapsed() < MAX_RING_MS) {
            delay(TICK_MS)
            val playing = tone
            if (playing != null) {
                playing.setLevel(if (alarm.gentle) riseLevel(elapsed() - toneAt, TONE_RISE_MS) else 1f)
                // A song that was still loading when the tone took over must not start on top of it.
                if (musicStarted && !playsElsewhere() && player.playbackState.value.isPlaying) player.pause()
                continue
            }
            val state = player.playbackState.value
            val position = player.livePositionMs()
            val worn = headphones()
            volume.follow(if (alarm.gentle) riseLevel(elapsed(), MUSIC_RISE_MS) else 1f, worn)
            if (state.isPlaying && position != lastPosition && !playsElsewhere() && volume.audible(worn)) {
                lastHeard = elapsed()
                musicHeard = true
            }
            lastPosition = position
            if (needsTone(elapsed(), lastHeard, worn)) {
                Log.w(TAG, "Music not heard enough: the phone's alarm sound takes over")
                ringTone()
            } else if (musicHeard && state.currentTrack?.title != shown) {
                shown = state.currentTrack?.title
                showNotification()
            }
        }
        Log.i(TAG, "Nobody answered the alarm: stopping it")
        finish(snooze = false)
    }

    /** The music would sound on another device (Connect, Cast, the watch) or belongs to a party's host. */
    private fun playsElsewhere(): Boolean =
        player.externalSpeaker != null || player.partyGuestMode || player.connectPlayHandler != null

    /** Playing into something worn, or into a cable: it may be on nobody's ears. */
    private fun headphones(): Boolean = runCatching {
        val active = AudioRouting.outputs(this).firstOrNull { it.isActive }
        active != null && active.kind != AudioRouting.Kind.PHONE && active.form != AudioRouting.Form.SPEAKER
    }.getOrDefault(false)

    /** Starts the alarm's songs; false when there is nothing that can play on this phone. */
    private suspend fun startMusic(alarm: Alarm, onReady: () -> Unit): Boolean {
        if (playsElsewhere()) return false
        val repository = MusicRepository.getInstance(this)
        repository.awaitLibraryLoaded()
        fun onPhone(track: Track): Boolean =
            (PlaybackManager.isLocalStreamUrl(track.streamUrl) && !PlaybackManager.isMissingLocalFile(track.streamUrl)) ||
                DownloadManager.localPathFor(track.id) != null ||
                repository.findLocalTrack(track.title, track.artist) != null

        val songs = withContext(Dispatchers.Default) {
            val queue = alarmQueue(
                sound = alarm.sound,
                favorites = repository.favorites.value,
                history = repository.history.value,
                playlist = alarm.sound.playlistId?.let { repository.getPlaylist(it) }?.tracks,
            )
            when {
                queue.isEmpty() || onPhone(queue.first()) -> queue
                withTimeoutOrNull(NETWORK_WAIT_MS) { NetworkMonitor.isOnline.first { it } } != null -> queue
                // No network: only what is on the phone.
                else -> queue.filter(::onPhone)
            }
        }
        if (songs.isEmpty() || playsElsewhere()) return false
        // A timer left from last night, "at the end of the song", would stop the alarm.
        player.cancelSleepTimer()
        onReady()
        musicStarted = true
        player.playQueue(songs, 0, getString(R.string.alarm_title))
        return true
    }

    private fun startTone(level: Float) {
        if (musicStarted && !playsElsewhere()) player.clearQueue()
        tone = AlarmTone(this).also { it.start(level) }
        _ringing.value = _ringing.value?.copy(tone = true)
        showNotification()
    }

    private fun showNotification() {
        val now = _ringing.value ?: return
        val text = if (now.tone) getString(R.string.alarm_phone_sound)
        else player.playbackState.value.currentTrack?.takeIf { musicHeard }?.let { "${it.title} · ${it.artist}" }
        AlarmNotifications.post(this, AlarmNotifications.RINGING_ID, AlarmNotifications.ringing(this, now.alarmId, text))
    }

    /** Stops whatever sounds. The volume goes back afterwards, in [finish]. */
    private fun silence() {
        val ringingTone = tone
        tone = null
        ringingTone?.stop()
        if (musicStarted && ringingTone == null && !playsElsewhere()) {
            // A song still loading would start after a pause: only the empty queue stops it.
            if (musicHeard && !player.playbackState.value.isLoading) player.pause() else player.clearQueue()
        }
        musicStarted = false
        musicHeard = false
    }

    private fun finish(snooze: Boolean) {
        val rang = _ringing.value
        _ringing.value = null
        ringJob?.cancel()
        silence()
        if (rang != null && snooze) {
            AlarmCenter.snooze(this, rang.alarmId)
            AlarmCenter.load(this).snooze?.let { AlarmNotifications.showSnoozed(this, it.atMs) }
        }
        // Also the one shown without the service, if that is how it started.
        getSystemService(NotificationManager::class.java).cancel(AlarmNotifications.RINGING_ID)
        closing?.cancel()
        closing = scope.launch {
            // The last bit of music leaves the buffers before the volume goes back up.
            delay(400)
            volume.restore()
            ServiceCompat.stopForeground(this@AlarmService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        application.unregisterActivityLifecycleCallbacks(showOverLFly)
        if (_ringing.value != null) {
            _ringing.value = null
            silence()
        }
        volume.restore()
        scope.cancel()
        letSleep()
        super.onDestroy()
    }

    /** LFly opened while it rings: Stop has to be there, also when notifications are off. */
    private val showOverLFly = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            val now = _ringing.value ?: return
            if (activity is MainActivity) runCatching { activity.startActivity(AlarmActivity.intent(activity, now.alarmId)) }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}
