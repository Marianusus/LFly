package org.sonora.android.cast

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaQueueData
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.sonora.android.api.Track
import org.sonora.android.connect.ConnectManager
import org.sonora.android.playback.DownloadManager
import org.sonora.android.playback.PartyTransportAction
import org.sonora.android.playback.PlaybackManager
import org.sonora.android.playback.RepeatMode
import org.sonora.android.playback.SongBytes
import org.sonora.android.wear.WatchSpeaker

/**
 * A Chromecast (or any Google Cast speaker or TV) as the speaker.
 *
 * Choosing a Cast device used to open a session and nothing more: the music stayed on the phone.
 * Now, while a session is up, the phone keeps the queue (next, previous, shuffle, repeat, autoplay
 * and stream resolution all stay here, like with the watch) and the Cast device plays each song from
 * [CastStreamServer]. Play, pause and seek go to it; what it reports shows in the player.
 *
 * Everything here runs on the main thread, like the player.
 */
object CastSpeaker : PlaybackManager.ExternalSpeaker {
    private const val TAG = "LFlyCast"
    private const val TICK_MS = 500L
    private const val MAX_SKIPPED = 3

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile internal var context: Context? = null
        private set

    private var bound = false
    private var session: CastSession? = null
    private var client: RemoteMediaClient? = null
    private var ticker: Job? = null
    private var loading: Job? = null

    /** The song last sent and the load it belongs to. */
    private var loaded: Track? = null
    private var seq = 0
    private var wantsPlay = false
    private var endHandled = false
    private var retried = false

    /** Songs skipped one after the other because they could not be played: without a network that would never end. */
    private var skipped = 0

    /** Rolling 3-item Cast queue ([prev, current, next]) so Google Assistant voice skip works. */
    private enum class Role { PREV, CURRENT, NEXT }
    private data class QueueSlot(val slotId: Long, val track: Track, var role: Role)

    private var nextSlotId = 0L
    private val activeSlots = LinkedHashMap<Long, QueueSlot>()
    private var currentSlotId: Long = -1L
    private var pendingPrevTrackId: String? = null
    private var pendingNextTrackId: String? = null
    private var lastRepeatMode: Int = MediaStatus.REPEAT_MODE_REPEAT_OFF

    private val manager: PlaybackManager
        get() = PlaybackManager.getInstance(context!!)

    val active: Boolean get() = session != null

    /** Follows the Cast sessions; called once the Cast framework is up ([CastDiscovery]). */
    internal fun bind(app: Context, cast: CastContext) {
        context = app.applicationContext
        if (bound) return
        bound = true
        cast.sessionManager.addSessionManagerListener(sessions, CastSession::class.java)
        // A session that outlived the app (the Cast device kept playing): pick it up.
        cast.sessionManager.currentCastSession?.takeIf { it.isConnected }?.let { begin(it) }
    }

    private val sessions = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(session: CastSession, sessionId: String) = begin(session)
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = begin(session)
        override fun onSessionEnded(session: CastSession, error: Int) = finish(resume = true, play = false)
        override fun onSessionSuspended(session: CastSession, reason: Int) = Unit
        override fun onSessionStarting(session: CastSession) = Unit
        override fun onSessionStartFailed(session: CastSession, error: Int) {
            Log.w(TAG, "Cast session failed to start: $error")
            CastDiscovery.refresh()
        }
        override fun onSessionEnding(session: CastSession) = Unit
        override fun onSessionResuming(session: CastSession, sessionId: String) = Unit
        override fun onSessionResumeFailed(session: CastSession, error: Int) = CastDiscovery.refresh()
    }

    // ==========================================
    // Starting and stopping
    // ==========================================

    private fun begin(newSession: CastSession) {
        if (context == null) return
        if (session === newSession) return
        if (session != null) finish(resume = false, play = false)
        if (manager.partyGuestMode) return
        // The music comes back from the watch or an LFly Connect device first, then moves here.
        if (WatchSpeaker.active.value) {
            WatchSpeaker.stop()
            main.post { begin(newSession) }
            return
        }
        if (ConnectManager.following.value != null) {
            ConnectManager.playHere()
            main.post { begin(newSession) }
            return
        }
        val remote = newSession.remoteMediaClient ?: return
        if (!CastStreamServer.start()) {
            Log.w(TAG, "No local server: the Cast device cannot reach this phone")
            return
        }
        val state = manager.playbackState.value
        val position = if (state.isPlaying) manager.livePositionMs() else state.positionMs
        val play = state.isPlaying
        session = newSession
        client = remote
        loaded = null
        retried = false
        remote.registerCallback(status)
        Log.i(TAG, "The music plays on '${newSession.castDevice?.friendlyName}'")
        CastDiscovery.refresh()
        manager.attachExternalSpeaker(this)
        state.currentTrack?.let { load(it, position, play) }
        ticker = scope.launch { tick() }
    }

    /**
     * Ends the Cast device's turn. With [resume] the song goes on on the phone from where the Cast
     * device was, playing or paused as [play] says.
     */
    internal fun finish(resume: Boolean, play: Boolean) {
        val ending = session ?: return
        val position = positionMs()
        Log.i(TAG, "The music leaves '${ending.castDevice?.friendlyName}' (resume here: $resume, playing: $play)")
        runCatching { client?.unregisterCallback(status) }
        ticker?.cancel()
        loading?.cancel()
        ticker = null
        loading = null
        session = null
        client = null
        loaded = null
        activeSlots.clear()
        currentSlotId = -1L
        pendingPrevTrackId = null
        pendingNextTrackId = null
        CastStreamServer.stop()
        CastDiscovery.refresh()
        manager.detachExternalSpeaker(this, if (resume) position else null, play)
    }

    /** The listener picked another output: the song goes on here, playing if it played there. */
    internal fun handBack() {
        if (session == null) return
        finish(resume = true, play = wantsPlay)
    }

    // ==========================================
    // PlaybackManager.ExternalSpeaker
    // ==========================================

    override fun load(track: Track, positionMs: Long) = load(track, positionMs, play = true)

    override fun transport(action: PartyTransportAction, positionMs: Long): Boolean {
        val remote = client ?: return false
        when (action) {
            PartyTransportAction.PLAY_PAUSE -> if (wantsPlay) pause(remote) else play()
            PartyTransportAction.PLAY -> play()
            PartyTransportAction.PAUSE -> pause(remote)
            PartyTransportAction.SEEK -> {
                remote.seek(MediaSeekOptions.Builder().setPosition(positionMs.coerceAtLeast(0L)).build())
                manager.showExternalState(wantsPlay, wantsPlay, positionMs, forcePosition = true)
            }
            // The queue lives here: the phone picks the song and loads it.
            PartyTransportAction.NEXT, PartyTransportAction.PREVIOUS -> return false
        }
        return true
    }

    override fun positionMs(): Long {
        val state = manager.playbackState.value
        val remote = client
        if (remote == null || loaded?.id != state.currentTrack?.id || remote.mediaStatus == null) return state.positionMs
        return remote.approximateStreamPosition.coerceAtLeast(0L)
    }

    override fun onQueueChanged() {
        val remote = client ?: return
        val s = remote.mediaStatus ?: return
        if (loaded == null || currentSlotId <= 0L) return
        val activeSlot = activeSlotIdOf(s)
        if (activeSlot != currentSlotId) return
        syncLiveQueueWindow(remote, s)
    }

    private fun play() {
        val remote = client ?: return
        val track = manager.playbackState.value.currentTrack ?: return
        val idle = remote.mediaStatus?.playerState?.let { it == MediaStatus.PLAYER_STATE_IDLE } ?: true
        if (loaded?.id != track.id || idle) {
            load(loaded?.takeIf { it.id == track.id } ?: track, manager.playbackState.value.positionMs, play = true)
            return
        }
        wantsPlay = true
        remote.play()
        manager.showExternalState(true, true, positionMs(), forcePosition = true)
    }

    private fun pause(remote: RemoteMediaClient) {
        wantsPlay = false
        remote.pause()
        manager.showExternalState(false, false, positionMs(), forcePosition = true)
    }

    private fun load(track: Track, positionMs: Long, play: Boolean) {
        val app = context ?: return
        val remote = client ?: return
        seq += 1
        val mine = seq
        loaded = track
        wantsPlay = play
        endHandled = false
        pendingPrevTrackId = null
        pendingNextTrackId = null
        val prev = manager.peekPreviousTrackForExternal()
        val next = manager.peekNextTrackForExternal()
        activeSlots.clear()
        val prevSlot = prev?.let { allocSlot(it, Role.PREV) }
        val curSlot = allocSlot(track, Role.CURRENT)
        val nextSlot = next?.let { allocSlot(it, Role.NEXT) }
        currentSlotId = curSlot.slotId
        refreshAllowedTracks()
        manager.showExternalState(play, play, positionMs, durationMs = track.durationMs, forcePosition = true)
        loading?.cancel()
        loading = scope.launch {
            // The content type must be known up front; opening the song also warms the cache.
            val mime = withContext(Dispatchers.IO) {
                runCatching { SongBytes.open(app, track, 0L, fresh = false)?.use { it.mime } }.getOrNull()
            }
            if (mine != seq || client !== remote) return@launch
            if (mime == null) {
                Log.w(TAG, "No stream for '${track.title}': skipping")
                skip()
                return@launch
            }
            val items = ArrayList<MediaQueueItem>(3)
            var startIndex = 0
            if (prevSlot != null) {
                buildQueueItem(app, prevSlot.track, mine, prevSlot.slotId, guessMime(prevSlot.track))?.let {
                    items.add(it)
                    startIndex = 1
                }
            }
            val currentItem = buildQueueItem(app, track, mine, curSlot.slotId, mime) ?: run {
                Log.w(TAG, "This phone has no address on the local network")
                finish(resume = true, play = play)
                return@launch
            }
            items.add(currentItem)
            if (nextSlot != null) {
                buildQueueItem(app, nextSlot.track, mine, nextSlot.slotId, guessMime(nextSlot.track))?.let {
                    items.add(it)
                }
            }
            val repeatMode = castRepeatMode()
            lastRepeatMode = repeatMode
            val queueData = MediaQueueData.Builder()
                .setItems(items)
                .setStartIndex(startIndex)
                .setStartTime(positionMs.coerceAtLeast(0L))
                .setRepeatMode(repeatMode)
                .build()
            val request = MediaLoadRequestData.Builder()
                .setQueueData(queueData)
                .setAutoplay(play)
                .setCurrentTime(positionMs.coerceAtLeast(0L))
                .build()
            Log.i(TAG, "Casting '${track.title}' ($mime) from ${positionMs}ms (queue=${items.size}, start=$startIndex)")
            remote.load(request)
        }
    }

    private fun allocSlot(track: Track, role: Role): QueueSlot {
        val id = ++nextSlotId
        return QueueSlot(id, track, role).also { activeSlots[id] = it }
    }

    private fun refreshAllowedTracks() {
        val map = LinkedHashMap<String, Track>()
        loaded?.let { map[it.id] = it }
        activeSlots.values.forEach { map[it.track.id] = it.track }
        CastStreamServer.allowedTracks = map
    }

    private fun castRepeatMode(): Int =
        if (manager.playbackState.value.repeatMode == RepeatMode.ONE) {
            MediaStatus.REPEAT_MODE_REPEAT_SINGLE
        } else {
            MediaStatus.REPEAT_MODE_REPEAT_OFF
        }

    private fun guessMime(track: Track): String {
        val local = DownloadManager.localPathFor(track.id)?.lowercase().orEmpty()
        return when {
            local.endsWith(".flac") -> "audio/flac"
            local.endsWith(".webm") || local.endsWith(".opus") -> "audio/webm"
            local.endsWith(".mp3") -> "audio/mpeg"
            local.endsWith(".ogg") -> "audio/ogg"
            local.endsWith(".wav") -> "audio/wav"
            else -> "audio/mp4"
        }
    }

    private fun buildQueueItem(app: Context, track: Track, seqNum: Int, slotId: Long, mime: String): MediaQueueItem? {
        val url = CastStreamServer.urlFor(app, track, seqNum) ?: return null
        val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
            putString(MediaMetadata.KEY_TITLE, track.title)
            putString(MediaMetadata.KEY_ARTIST, track.artist)
            track.album?.takeIf { it.isNotBlank() }?.let { putString(MediaMetadata.KEY_ALBUM_TITLE, it) }
            track.coverUrl?.takeIf { it.startsWith("http") }?.let { addImage(WebImage(Uri.parse(it))) }
        }
        val info = MediaInfo.Builder(url)
            .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(mime.ifBlank { "audio/mp4" })
            .setMetadata(metadata)
            .apply { if (track.durationMs > 0) setStreamDuration(track.durationMs) }
            .build()
        val custom = JSONObject()
            .put("trackId", track.id)
            .put("slot", slotId)
        return MediaQueueItem.Builder(info)
            .setAutoplay(true)
            .setCustomData(custom)
            .build()
    }

    private fun activeSlotIdOf(s: MediaStatus): Long {
        val item = s.getQueueItemById(s.currentItemId)
        return item?.customData?.optLong("slot", -1L) ?: -1L
    }

    /**
     * Keeps the live Cast queue stocked as a rolling `[prev, current, next]` window without
     * interrupting the currently playing item, so repeated voice skips work in either direction.
     */
    private fun syncLiveQueueWindow(remote: RemoteMediaClient, s: MediaStatus) {
        val app = context ?: return
        val items = s.queueItems
        if (items.isEmpty()) return
        val curIdx = items.indexOfFirst { it.itemId == s.currentItemId }
        if (curIdx < 0) return

        val wantPrev = manager.peekPreviousTrackForExternal()
        val wantNext = manager.peekNextTrackForExternal()

        // Ensure current slot is tagged as CURRENT
        activeSlots[currentSlotId]?.role = Role.CURRENT

        val toRemove = ArrayList<Int>()
        val removeSlots = ArrayList<Long>()

        // --- Trailing window (next) ---
        val after = items.getOrNull(curIdx + 1)
        val afterTrackId = after?.customData?.optString("trackId")
        val afterSlotId = after?.customData?.optLong("slot", -1L) ?: -1L
        if (wantNext != null && afterTrackId == wantNext.id) {
            pendingNextTrackId = null
            if (afterSlotId > 0L) activeSlots[afterSlotId]?.role = Role.NEXT
            for (i in (curIdx + 2) until items.size) {
                toRemove.add(items[i].itemId)
                items[i].customData?.optLong("slot", -1L)?.takeIf { it > 0L }?.let(removeSlots::add)
            }
        } else {
            for (i in (curIdx + 1) until items.size) {
                toRemove.add(items[i].itemId)
                items[i].customData?.optLong("slot", -1L)?.takeIf { it > 0L }?.let(removeSlots::add)
            }
            if (wantNext == null) {
                pendingNextTrackId = null
            } else if (pendingNextTrackId != wantNext.id) {
                pendingNextTrackId = wantNext.id
                val slot = allocSlot(wantNext, Role.NEXT)
                refreshAllowedTracks()
                buildQueueItem(app, wantNext, seq, slot.slotId, guessMime(wantNext))?.let { item ->
                    remote.queueAppendItem(item, null)
                }
            }
        }

        // --- Leading window (prev) ---
        val before = items.getOrNull(curIdx - 1)
        val beforeTrackId = before?.customData?.optString("trackId")
        val beforeSlotId = before?.customData?.optLong("slot", -1L) ?: -1L
        if (wantPrev != null && beforeTrackId == wantPrev.id) {
            pendingPrevTrackId = null
            if (beforeSlotId > 0L) activeSlots[beforeSlotId]?.role = Role.PREV
            for (i in 0 until (curIdx - 1)) {
                toRemove.add(items[i].itemId)
                items[i].customData?.optLong("slot", -1L)?.takeIf { it > 0L }?.let(removeSlots::add)
            }
        } else {
            for (i in 0 until curIdx) {
                toRemove.add(items[i].itemId)
                items[i].customData?.optLong("slot", -1L)?.takeIf { it > 0L }?.let(removeSlots::add)
            }
            if (wantPrev == null) {
                pendingPrevTrackId = null
            } else if (pendingPrevTrackId != wantPrev.id) {
                pendingPrevTrackId = wantPrev.id
                val slot = allocSlot(wantPrev, Role.PREV)
                refreshAllowedTracks()
                buildQueueItem(app, wantPrev, seq, slot.slotId, guessMime(wantPrev))?.let { item ->
                    remote.queueInsertItems(arrayOf(item), s.currentItemId, null)
                }
            }
        }

        if (toRemove.isNotEmpty()) {
            remote.queueRemoveItems(toRemove.toIntArray(), null)
            removeSlots.forEach { activeSlots.remove(it) }
        }

        val wantRepeat = castRepeatMode()
        if (wantRepeat != lastRepeatMode) {
            lastRepeatMode = wantRepeat
            remote.queueSetRepeatMode(wantRepeat, null)
        }
        refreshAllowedTracks()
    }

    // ==========================================
    // What the Cast device reports
    // ==========================================

    private val status = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            val remote = client ?: return
            val s = remote.mediaStatus ?: return
            val activeSlot = activeSlotIdOf(s)
            if (activeSlot > 0L && activeSlot != currentSlotId) {
                val slot = activeSlots[activeSlot]
                if (slot != null && (slot.role == Role.NEXT || slot.role == Role.PREV)) {
                    val direction = if (slot.role == Role.NEXT) +1 else -1
                    Log.i(TAG, "Cast moved ${if (direction > 0) "next" else "previous"} to '${slot.track.title}'")
                    currentSlotId = activeSlot
                    slot.role = Role.CURRENT
                    loaded = slot.track
                    wantsPlay = true
                    retried = false
                    endHandled = false
                    pendingPrevTrackId = null
                    pendingNextTrackId = null
                    manager.adoptExternalTrackChange(slot.track, direction)
                    syncLiveQueueWindow(remote, s)
                }
            } else if (activeSlot == currentSlotId && activeSlot > 0L) {
                syncLiveQueueWindow(remote, s)
            }
            val duration = s.mediaInfo?.streamDuration?.takeIf { it > 0L } ?: loaded?.durationMs ?: 0L
            when (s.playerState) {
                MediaStatus.PLAYER_STATE_PLAYING -> {
                    retried = false
                    skipped = 0
                    manager.showExternalState(true, false, positionMs(), durationMs = duration, forcePosition = true)
                }
                MediaStatus.PLAYER_STATE_BUFFERING, MediaStatus.PLAYER_STATE_LOADING ->
                    manager.showExternalState(wantsPlay, true, positionMs(), durationMs = duration)
                MediaStatus.PLAYER_STATE_PAUSED -> {
                    // Paused from the TV's remote or another phone: follow it.
                    wantsPlay = false
                    manager.showExternalState(false, false, positionMs(), durationMs = duration, forcePosition = true)
                }
                MediaStatus.PLAYER_STATE_IDLE -> onIdle(s.idleReason)
            }
        }
    }

    private fun skip() {
        if (++skipped <= MAX_SKIPPED) {
            manager.playNext()
            return
        }
        Log.w(TAG, "$skipped songs in a row could not be played: stopping")
        skipped = 0
        wantsPlay = false
        manager.showExternalState(false, false, 0L, forcePosition = true)
    }

    private fun onIdle(reason: Int) {
        val track = loaded ?: return
        when (reason) {
            MediaStatus.IDLE_REASON_FINISHED -> {
                if (endHandled) return
                endHandled = true
                manager.onExternalTrackEnded()
            }
            MediaStatus.IDLE_REASON_ERROR -> {
                if (endHandled) return
                if (!retried) {
                    retried = true
                    Log.w(TAG, "The Cast device could not play '${track.title}': trying again")
                    load(track, manager.playbackState.value.positionMs, wantsPlay)
                } else {
                    endHandled = true
                    Log.w(TAG, "The Cast device could not play '${track.title}': skipping")
                    skip()
                }
            }
            // A new load replaced the song, or the session's sender stopped it: nothing to do.
            else -> Unit
        }
    }

    private suspend fun tick() {
        while (true) {
            delay(TICK_MS)
            val remote = client ?: return
            val s = remote.mediaStatus ?: continue
            if (s.playerState == MediaStatus.PLAYER_STATE_PLAYING) {
                val duration = s.mediaInfo?.streamDuration?.takeIf { it > 0L } ?: loaded?.durationMs ?: 0L
                manager.showExternalState(true, false, positionMs(), durationMs = duration)
            }
        }
    }
}
