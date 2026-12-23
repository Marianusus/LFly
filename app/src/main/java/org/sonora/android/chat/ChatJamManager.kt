package org.sonora.android.chat

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.sonora.android.api.Track
import org.sonora.android.party.SyncEngine
import org.sonora.android.playback.PartyTransportAction
import org.sonora.android.playback.PlaybackManager
import java.util.UUID
import kotlin.math.abs

enum class ChatJamRole { IDLE, HOST, GUEST }

/** Preview of a live Jam active inside a friend's chat (shown in the conversation banner). */
data class RemoteJamPreview(
    val chatId: String,
    val hostUid: String,
    val hostName: String,
    val track: Track?,
    val isPlaying: Boolean,
    val updatedAtMs: Long,
    val allowGuestControl: Boolean,
) {
    fun isFresh(now: Long): Boolean = now - updatedAtMs in -30_000L..ChatJamManager.STALE_MS
}

/** Active synchronized listening session state. */
data class ChatJamSession(
    val role: ChatJamRole = ChatJamRole.IDLE,
    val chatId: String? = null,
    val friendUid: String = "",
    val friendName: String = "",
    val friendPhoto: String? = null,
    val hostUid: String = "",
    val hostName: String = "",
    val allowGuestControl: Boolean = true,
    val track: Track? = null,
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = 0,
    val isPlaying: Boolean = false,
    val nudgeMs: Long = 0L,
) {
    val isActive: Boolean get() = role != ChatJamRole.IDLE
}

/**
 * Online Spotify-style synchronized listening ("Jam") inside LFly Chat.
 *
 * Unlike Bluetooth Nearby Party, Chat Jam works across any distance over Firestore
 * (`chats/{chatId}/live/jam` and `chats/{chatId}/live/jam_cmd`). Only track metadata
 * and playback timestamps travel over Firestore — each phone streams natively through LFly.
 */
object ChatJamManager {
    private const val TAG = "ChatJam"
    private const val PREFS = "lfly_jam"
    private const val KEY_NUDGE = "jam_nudge_ms"
    internal const val STALE_MS = 90_000L

    /** A paused host may be asleep: its silence means it is gone only after much longer. */
    private const val PAUSED_STALE_MS = 10 * 60_000L
    private const val HOST_CHECK_MS = 5_000L
    private const val HEARTBEAT_PLAYING_MS = 2_500L
    private const val HEARTBEAT_PAUSED_MS = 14_000L
    private const val MAX_QUEUE_WINDOW = 30

    /** Asked for each time: deleting the account closes the old one to erase its offline copy. */
    private val db get() = FirebaseFirestore.getInstance()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var appContext: Context? = null
    private var myUid: String = ""
    private var myName: String = ""

    private val _activeJams = MutableStateFlow<Map<String, RemoteJamPreview>>(emptyMap())
    val activeJams: StateFlow<Map<String, RemoteJamPreview>> = _activeJams.asStateFlow()

    private val _session = MutableStateFlow(ChatJamSession())
    val session: StateFlow<ChatJamSession> = _session.asStateFlow()

    private val _sheetOpen = MutableStateFlow(false)
    val sheetOpen: StateFlow<Boolean> = _sheetOpen.asStateFlow()

    fun openSheet() {
        if (_session.value.isActive) _sheetOpen.value = true
    }

    fun closeSheet() {
        _sheetOpen.value = false
    }

    private val chatWatchers = mutableMapOf<String, ListenerRegistration>()
    private val friendUids = mutableMapOf<String, String>()
    private var sessionListener: ListenerRegistration? = null
    private var cmdListener: ListenerRegistration? = null
    private var hostSyncJob: Job? = null
    private var alignBurstJob: Job? = null
    private var guestWatchJob: Job? = null

    /** When a guest last heard from the host (elapsed time of this phone). */
    private var heardHostAt = 0L

    private var lastSeq = 0L
    private var lastHandledCmdId: String? = null
    private var lastGuestTrackId: String? = null
    private var lastPushedTrackId: String? = null
    private var lastPushedPlaying: Boolean? = null
    private var lastPushedPosMs: Long = -1L
    private var lastPushedAtMs: Long = 0L
    private var lastPushedQueueSig: Int = 0

    /** Keeps lightweight listeners on every friend chat so Jam invites appear instantly. */
    fun watchChats(context: Context, uid: String, displayName: String, threads: List<ChatThread>) {
        val app = context.applicationContext
        appContext = app
        myUid = uid
        myName = displayName.ifBlank { "LFly" }
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (_session.value.nudgeMs == 0L) {
            val saved = prefs.getLong(KEY_NUDGE, 0L)
            if (saved != 0L) _session.update { it.copy(nudgeMs = saved) }
        }

        val wanted = threads.map { it.friend.id }.toSet()
        friendUids.clear()
        threads.forEach { t -> t.friend.uid?.let { friendUids[t.friend.id] = it } }
        chatWatchers.keys.filter { it !in wanted }.toList().forEach { id ->
            chatWatchers.remove(id)?.remove()
            _activeJams.update { it - id }
        }
        wanted.forEach { chatId ->
            if (chatId in chatWatchers) return@forEach
            val reg = db.collection("chats").document(chatId)
                .collection("live").document("jam")
                .addSnapshotListener { doc, err ->
                    if (err != null) return@addSnapshotListener
                    val preview = doc?.let { parsePreview(chatId, it) }
                    _activeJams.update { map ->
                        if (preview != null && preview.isFresh(System.currentTimeMillis())) map + (chatId to preview)
                        else map - chatId
                    }
                }
            chatWatchers[chatId] = reg
        }
    }

    fun stopWatching() {
        leaveJam()
        chatWatchers.values.forEach { it.remove() }
        chatWatchers.clear()
        _activeJams.value = emptyMap()
        myUid = ""
    }

    /** Starts hosting a live Jam inside [chatId]. */
    fun startJam(
        context: Context,
        chatId: String,
        friendName: String,
        friendPhoto: String?,
        allowGuestControl: Boolean = true,
    ) {
        val app = context.applicationContext
        appContext = app
        leaveJam()
        val playback = PlaybackManager.getInstance(app)
        val pb = playback.playbackState.value
        val hostDisplay = myName.ifBlank { "LFly" }
        _session.value = ChatJamSession(
            role = ChatJamRole.HOST,
            chatId = chatId,
            friendUid = friendUids[chatId].orEmpty(),
            friendName = friendName,
            friendPhoto = friendPhoto,
            hostUid = myUid,
            hostName = hostDisplay,
            allowGuestControl = allowGuestControl,
            track = pb.currentTrack,
            queue = pb.queue.take(MAX_QUEUE_WINDOW),
            currentIndex = pb.currentIndex.coerceAtLeast(0),
            isPlaying = pb.isPlaying,
            nudgeMs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_NUDGE, 0L),
        )
        lastSeq = 0L
        lastHandledCmdId = null
        lastPushedTrackId = null
        lastPushedPlaying = null
        lastPushedPosMs = -1L
        lastPushedAtMs = 0L
        lastPushedQueueSig = 0

        if (myUid.isBlank()) return // Demo/offline preview mode

        pushHostState(chatId, force = true)
        startHostCommandListener(chatId, playback)
        hostSyncJob?.cancel()
        hostSyncJob = scope.launch {
            while (isActive && _session.value.role == ChatJamRole.HOST && _session.value.chatId == chatId) {
                val state = playback.playbackState.value
                val livePos = playback.livePositionMs()
                val now = System.currentTimeMillis()
                val queueSig = state.queue.take(MAX_QUEUE_WINDOW).map { it.id }.hashCode() * 31 + state.currentIndex
                val trackChanged = state.currentTrack?.id != lastPushedTrackId
                val playChanged = state.isPlaying != lastPushedPlaying
                val queueChanged = queueSig != lastPushedQueueSig
                val expectedPos = if (lastPushedPlaying == true && lastPushedPosMs >= 0L) {
                    lastPushedPosMs + (now - lastPushedAtMs)
                } else lastPushedPosMs
                val seeked = lastPushedPosMs >= 0L && abs(livePos - expectedPos) > 1_100L
                val interval = if (state.isPlaying) HEARTBEAT_PLAYING_MS else HEARTBEAT_PAUSED_MS
                val due = now - lastPushedAtMs >= interval

                _session.update {
                    it.copy(
                        track = state.currentTrack,
                        queue = state.queue.take(MAX_QUEUE_WINDOW),
                        currentIndex = state.currentIndex.coerceAtLeast(0),
                        isPlaying = state.isPlaying,
                    )
                }
                if (trackChanged || playChanged || queueChanged || seeked || due) {
                    pushHostState(chatId, force = true)
                }
                delay(450L)
            }
        }
    }

    /** Joins a friend's live Jam inside [chatId] as a synchronized guest. */
    fun joinJam(context: Context, chatId: String, friendName: String, friendPhoto: String?) {
        val app = context.applicationContext
        appContext = app
        leaveJam()
        val playback = PlaybackManager.getInstance(app)
        val preview = _activeJams.value[chatId]
        val savedNudge = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_NUDGE, 0L)

        playback.partyGuestMode = true
        playback.partyTransportHandler = { action, posMs ->
            if (_session.value.role == ChatJamRole.GUEST && _session.value.allowGuestControl) {
                val cmd = when (action) {
                    PartyTransportAction.PLAY -> "play"
                    PartyTransportAction.PAUSE -> "pause"
                    PartyTransportAction.PLAY_PAUSE -> if (_session.value.isPlaying) "pause" else "play"
                    PartyTransportAction.NEXT -> "next"
                    PartyTransportAction.PREVIOUS -> "previous"
                    PartyTransportAction.SEEK -> "seek"
                }
                sendGuestCommand(chatId, cmd, positionMs = posMs)
                true
            } else {
                true // Blocked when guest control is disabled by host
            }
        }

        _session.value = ChatJamSession(
            role = ChatJamRole.GUEST,
            chatId = chatId,
            friendUid = preview?.hostUid?.ifBlank { friendUids[chatId].orEmpty() } ?: friendUids[chatId].orEmpty(),
            friendName = friendName,
            friendPhoto = friendPhoto,
            hostUid = preview?.hostUid.orEmpty(),
            hostName = preview?.hostName ?: friendName,
            allowGuestControl = preview?.allowGuestControl ?: true,
            track = preview?.track,
            isPlaying = preview?.isPlaying ?: false,
            nudgeMs = savedNudge,
        )
        lastGuestTrackId = null

        if (myUid.isBlank()) return

        heardHostAt = SystemClock.elapsedRealtime()
        guestWatchJob = scope.launch {
            while (isActive) {
                delay(HOST_CHECK_MS)
                if (hostGone(_session.value.isPlaying, SystemClock.elapsedRealtime() - heardHostAt)) leaveJam()
            }
        }
        sessionListener?.remove()
        sessionListener = db.collection("chats").document(chatId)
            .collection("live").document("jam")
            .addSnapshotListener { doc, err ->
                if (err != null) return@addSnapshotListener
                if (doc == null || !doc.exists() || doc.getBoolean("active") != true) {
                    leaveJam()
                    return@addSnapshotListener
                }
                val updatedAt = doc.millis(FieldPath.of("updatedAt"))
                if (System.currentTimeMillis() - updatedAt > STALE_MS) {
                    leaveJam()
                    return@addSnapshotListener
                }
                val hostUid = doc.getString("hostUid").orEmpty()
                if (hostUid == myUid) return@addSnapshotListener
                heardHostAt = SystemClock.elapsedRealtime()
                val hostName = doc.getString("hostName") ?: friendName
                val allowControl = doc.getBoolean("allowGuestControl") ?: true
                val isPlaying = doc.getBoolean("isPlaying") ?: false
                val posMs = doc.getLong("positionMs") ?: 0L
                @Suppress("UNCHECKED_CAST")
                val track = (doc.get("track") as? Map<String, Any?>)?.let { FirestoreChatBackend.mapToTrack(it) }
                @Suppress("UNCHECKED_CAST")
                val queue = (doc.get("queue") as? List<Any?>).orEmpty()
                    .mapNotNull { (it as? Map<String, Any?>)?.let { m -> FirestoreChatBackend.mapToTrack(m) } }
                val currentIdx = (doc.getLong("currentIndex") ?: 0L).toInt()

                _session.update {
                    it.copy(
                        hostUid = hostUid,
                        hostName = hostName,
                        allowGuestControl = allowControl,
                        track = track,
                        queue = queue,
                        currentIndex = currentIdx,
                        isPlaying = isPlaying,
                    )
                }

                if (queue.isNotEmpty()) {
                    playback.mirrorRemoteQueue(queue, currentIdx)
                }
                if (track != null) {
                    val trackChanged = track.id != lastGuestTrackId
                    lastGuestTrackId = track.id
                    val elapsed = if (isPlaying) (System.currentTimeMillis() - updatedAt).coerceIn(0L, 12_000L) else 0L
                    val targetPos = (posMs + elapsed + _session.value.nudgeMs).coerceAtLeast(0L)
                    playback.applyRemoteState(track, targetPos, isPlaying)
                    if (trackChanged && isPlaying) {
                        scheduleAlignBurst(playback, posMs, updatedAt, true)
                    }
                }
            }
    }

    /** Leaves the active Jam (ends it for everyone if Host). */
    fun leaveJam() {
        val current = _session.value
        val chatId = current.chatId
        hostSyncJob?.cancel()
        hostSyncJob = null
        alignBurstJob?.cancel()
        alignBurstJob = null
        guestWatchJob?.cancel()
        guestWatchJob = null
        sessionListener?.remove()
        sessionListener = null
        cmdListener?.remove()
        cmdListener = null

        appContext?.let { app ->
            val pb = PlaybackManager.getInstance(app)
            if (current.role == ChatJamRole.GUEST) {
                pb.partyGuestMode = false
                pb.partyTransportHandler = null
                pb.resetPartyPlaybackAdjustments()
            }
        }
        if (current.role == ChatJamRole.HOST && !chatId.isNullOrBlank() && myUid.isNotBlank()) {
            db.collection("chats").document(chatId)
                .collection("live").document("jam")
                .set(
                    mapOf(
                        "active" to false,
                        "hostUid" to myUid,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
                .addOnFailureListener { Log.w(TAG, "endJam: ${it.message}") }
        }
        _session.value = ChatJamSession(nudgeMs = current.nudgeMs)
        _sheetOpen.value = false
    }

    /** Host toggles whether the friend can control playback & queue. */
    fun setAllowGuestControl(allowed: Boolean) {
        val s = _session.value
        if (s.role != ChatJamRole.HOST || s.chatId == null) return
        _session.update { it.copy(allowGuestControl = allowed) }
        pushHostState(s.chatId, force = true)
    }

    /** Adjusts local guest headphone sync offset (-500ms .. +500ms). */
    fun setNudgeMs(ms: Long) {
        val clamped = ms.coerceIn(-SyncEngine.NUDGE_RANGE_MS, SyncEngine.NUDGE_RANGE_MS)
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.putLong(KEY_NUDGE, clamped)?.apply()
        _session.update { it.copy(nudgeMs = clamped) }
    }

    /** Collaborative queue: either Host or Guest (when allowed) adds a track to the Jam. */
    fun addTrackToJam(track: Track, asNext: Boolean = false) {
        val app = appContext ?: return
        val s = _session.value
        val chatId = s.chatId ?: return
        val pb = PlaybackManager.getInstance(app)
        when (s.role) {
            ChatJamRole.HOST -> {
                if (pb.playbackState.value.currentTrack == null) pb.playTrack(track)
                else if (asNext) pb.addNext(track)
                else pb.addToQueue(track)
                pushHostState(chatId, force = true)
            }
            ChatJamRole.GUEST -> {
                if (!s.allowGuestControl) return
                sendGuestCommand(chatId, if (asNext) "queue_next" else "queue_add", track = track)
            }
            ChatJamRole.IDLE -> Unit
        }
    }

    /** Plays a specific track immediately in the Jam (Host or allowed Guest). */
    fun playTrackInJam(track: Track) {
        val app = appContext ?: return
        val s = _session.value
        val chatId = s.chatId ?: return
        val pb = PlaybackManager.getInstance(app)
        when (s.role) {
            ChatJamRole.HOST -> {
                pb.playTrack(track)
                pushHostState(chatId, force = true)
            }
            ChatJamRole.GUEST -> {
                if (!s.allowGuestControl) return
                sendGuestCommand(chatId, "play_track", track = track)
            }
            ChatJamRole.IDLE -> Unit
        }
    }

    fun togglePlayPause() {
        val app = appContext ?: return
        val pb = PlaybackManager.getInstance(app)
        pb.togglePlayPause()
    }

    fun playNext() {
        val app = appContext ?: return
        PlaybackManager.getInstance(app).playNext()
    }

    fun playPrevious() {
        val app = appContext ?: return
        PlaybackManager.getInstance(app).playPrevious()
    }

    // ── Internals ────────────────────────────────────────────────────────────

    /**
     * The host's phone closed or lost the network without ending the jam. A guest's player obeys only
     * the host: left waiting, the music would stop at the end of the song and no button would work.
     */
    internal fun hostGone(playing: Boolean, silentMs: Long): Boolean =
        silentMs > if (playing) STALE_MS else PAUSED_STALE_MS

    private fun pushHostState(chatId: String, force: Boolean) {
        val app = appContext ?: return
        if (myUid.isBlank()) return
        val pb = PlaybackManager.getInstance(app)
        val state = pb.playbackState.value
        val livePos = pb.livePositionMs().coerceAtLeast(0L)
        val now = System.currentTimeMillis()
        if (!force && now - lastPushedAtMs < 400L) return

        val queueSlice = buildQueueWindow(state.queue, state.currentIndex)
        lastPushedTrackId = state.currentTrack?.id
        lastPushedPlaying = state.isPlaying
        lastPushedPosMs = livePos
        lastPushedAtMs = now
        lastPushedQueueSig = state.queue.take(MAX_QUEUE_WINDOW).map { it.id }.hashCode() * 31 + state.currentIndex
        lastSeq++

        val payload = mutableMapOf<String, Any?>(
            "active" to true,
            "hostUid" to myUid,
            "hostName" to _session.value.hostName,
            "allowGuestControl" to _session.value.allowGuestControl,
            "isPlaying" to state.isPlaying,
            "positionMs" to livePos,
            "seq" to lastSeq,
            "currentIndex" to queueSlice.second,
            "queue" to queueSlice.first.map { FirestoreChatBackend.trackToMap(it) },
            "updatedAt" to FieldValue.serverTimestamp(),
        )
        state.currentTrack?.let { payload["track"] = FirestoreChatBackend.trackToMap(it) }

        db.collection("chats").document(chatId)
            .collection("live").document("jam")
            .set(payload)
            .addOnFailureListener { Log.w(TAG, "pushHostState: ${it.message}") }
    }

    private fun startHostCommandListener(chatId: String, playback: PlaybackManager) {
        cmdListener?.remove()
        val startedAt = System.currentTimeMillis()
        cmdListener = db.collection("chats").document(chatId)
            .collection("live").document("jam_cmd")
            .addSnapshotListener { doc, err ->
                if (err != null || doc == null || !doc.exists()) return@addSnapshotListener
                val cmdId = doc.getString("id") ?: return@addSnapshotListener
                if (cmdId == lastHandledCmdId) return@addSnapshotListener
                val from = doc.getString("from") ?: return@addSnapshotListener
                if (from == myUid) return@addSnapshotListener
                val at = doc.millis(FieldPath.of("at"))
                if (at > 0L && at < startedAt - 2_000L) return@addSnapshotListener
                lastHandledCmdId = cmdId
                if (!_session.value.allowGuestControl) return@addSnapshotListener

                val action = doc.getString("action") ?: return@addSnapshotListener
                val posMs = doc.getLong("positionMs") ?: 0L
                @Suppress("UNCHECKED_CAST")
                val track = (doc.get("track") as? Map<String, Any?>)?.let { FirestoreChatBackend.mapToTrack(it) }

                when (action) {
                    "play" -> playback.play()
                    "pause" -> playback.pause()
                    "next" -> playback.playNext()
                    "previous" -> playback.playPrevious()
                    "seek" -> playback.seekTo(posMs)
                    "queue_add" -> track?.let {
                        if (playback.playbackState.value.currentTrack == null) playback.playTrack(it)
                        else playback.addToQueue(it)
                    }
                    "queue_next" -> track?.let {
                        if (playback.playbackState.value.currentTrack == null) playback.playTrack(it)
                        else playback.addNext(it)
                    }
                    "play_track" -> track?.let { playback.playTrack(it) }
                }
                pushHostState(chatId, force = true)
            }
    }

    private fun sendGuestCommand(chatId: String, action: String, positionMs: Long = 0L, track: Track? = null) {
        if (myUid.isBlank()) return
        val cmd = mutableMapOf<String, Any?>(
            "id" to UUID.randomUUID().toString(),
            "from" to myUid,
            "action" to action,
            "positionMs" to positionMs,
            "at" to FieldValue.serverTimestamp(),
        )
        track?.let { cmd["track"] = FirestoreChatBackend.trackToMap(it) }
        db.collection("chats").document(chatId)
            .collection("live").document("jam_cmd")
            .set(cmd)
            .addOnFailureListener { Log.w(TAG, "sendGuestCommand: ${it.message}") }
    }

    private fun scheduleAlignBurst(playback: PlaybackManager, basePosMs: Long, updatedAtMs: Long, isPlaying: Boolean) {
        alignBurstJob?.cancel()
        alignBurstJob = scope.launch {
            repeat(4) {
                delay(550L)
                if (_session.value.role != ChatJamRole.GUEST) return@launch
                val elapsed = (System.currentTimeMillis() - updatedAtMs).coerceIn(0L, 15_000L)
                val target = (basePosMs + elapsed + _session.value.nudgeMs).coerceAtLeast(0L)
                playback.applyRemotePosition(target, isPlaying)
            }
        }
    }

    private fun buildQueueWindow(queue: List<Track>, currentIndex: Int): Pair<List<Track>, Int> {
        if (queue.isEmpty()) return emptyList<Track>() to 0
        val idx = currentIndex.coerceIn(0, queue.lastIndex)
        val start = (idx - 3).coerceAtLeast(0)
        val end = (start + MAX_QUEUE_WINDOW).coerceAtMost(queue.size)
        return queue.subList(start, end).toList() to (idx - start)
    }

    private fun parsePreview(chatId: String, doc: DocumentSnapshot): RemoteJamPreview? {
        if (!doc.exists() || doc.getBoolean("active") != true) return null
        val hostUid = doc.getString("hostUid") ?: return null
        val hostName = doc.getString("hostName") ?: ""
        @Suppress("UNCHECKED_CAST")
        val track = (doc.get("track") as? Map<String, Any?>)?.let { FirestoreChatBackend.mapToTrack(it) }
        return RemoteJamPreview(
            chatId = chatId,
            hostUid = hostUid,
            hostName = hostName,
            track = track,
            isPlaying = doc.getBoolean("isPlaying") ?: false,
            updatedAtMs = doc.millis(FieldPath.of("updatedAt")),
            allowGuestControl = doc.getBoolean("allowGuestControl") ?: true,
        )
    }

    private fun DocumentSnapshot.millis(path: FieldPath): Long {
        val v = runCatching { get(path, ServerTimestampBehavior.ESTIMATE) }.getOrNull()
        return (v as? Timestamp)?.toDate()?.time ?: System.currentTimeMillis()
    }
}
