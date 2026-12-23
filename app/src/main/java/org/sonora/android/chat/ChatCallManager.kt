package org.sonora.android.chat

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.util.Log
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentChange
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
import kotlinx.coroutines.launch
import org.sonora.android.playback.PlaybackManager
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.UUID

enum class ChatCallStatus { IDLE, OUTGOING, INCOMING, CONNECTING, CONNECTED }

data class ChatCallState(
    val status: ChatCallStatus = ChatCallStatus.IDLE,
    val chatId: String? = null,
    val callId: String? = null,
    val peerUid: String = "",
    val peerName: String = "",
    val peerPhoto: String? = null,
    val isMuted: Boolean = false,
    val isSpeakerOn: Boolean = true,
    val musicVolume: Float = 0.55f,
    val connectedAtMs: Long = 0L,
    val minimized: Boolean = false,
    val error: String? = null,
) {
    val isActive: Boolean get() = status != ChatCallStatus.IDLE
}

/**
 * Peer-to-peer WebRTC voice call engine for LFly Chat using Firestore signaling
 * (`chats/{chatId}/live/call` + `callerCandidates` / `calleeCandidates`).
 *
 * Works seamlessly alongside [ChatJamManager]: while connected, ExoPlayer drops exclusive
 * audio focus and ducks smoothly according to [ChatCallState.musicVolume], letting friends
 * talk live while listening to synced music together.
 */
object ChatCallManager {
    private const val TAG = "ChatCall"
    private const val RING_FRESH_MS = 60_000L
    private const val RING_TIMEOUT_MS = 45_000L

    /** Asked for each time: deleting the account closes the old one to erase its offline copy. */
    private val db get() = FirebaseFirestore.getInstance()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var appContext: Context? = null
    private var myUid: String = ""
    private var myName: String = ""
    private var myPhoto: String? = null

    private val _state = MutableStateFlow(ChatCallState())
    val state: StateFlow<ChatCallState> = _state.asStateFlow()

    private val incomingWatchers = mutableMapOf<String, ListenerRegistration>()
    private var callDocListener: ListenerRegistration? = null
    private var remoteCandidatesListener: ListenerRegistration? = null
    private var ringTimeoutJob: Job? = null

    private var factoryInitialized = false
    private var factory: PeerConnectionFactory? = null
    private var audioDeviceModule: JavaAudioDeviceModule? = null
    private var peerConnection: PeerConnection? = null
    private var localAudioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null

    private var isCaller = false
    private var remoteDescriptionSet = false
    private val pendingRemoteCandidates = mutableListOf<IceCandidate>()
    private var pendingOfferSdp: String? = null
    private var lastHandledCallId: String? = null

    private val iceServers = listOf(
        PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder("stun:stun.cloudflare.com:3478").createIceServer(),
    )

    /** Watches all friend chats for incoming voice calls while signed in. */
    fun watchChats(context: Context, uid: String, displayName: String, photoUrl: String?, threads: List<ChatThread>) {
        val app = context.applicationContext
        appContext = app
        myUid = uid
        myName = displayName.ifBlank { "LFly" }
        myPhoto = photoUrl

        val byId = threads.associateBy { it.friend.id }
        incomingWatchers.keys.filter { it !in byId }.toList().forEach { id ->
            incomingWatchers.remove(id)?.remove()
        }
        byId.forEach { (chatId, thread) ->
            if (chatId in incomingWatchers) return@forEach
            val reg = db.collection("chats").document(chatId)
                .collection("live").document("call")
                .addSnapshotListener { doc, err ->
                    if (err != null || doc == null || !doc.exists()) return@addSnapshotListener
                    val status = doc.getString("state") ?: return@addSnapshotListener
                    val callId = doc.getString("callId") ?: return@addSnapshotListener
                    val callerUid = doc.getString("callerUid") ?: return@addSnapshotListener
                    if (callerUid == myUid) return@addSnapshotListener

                    val current = _state.value
                    if (status == "ended" && current.callId == callId) {
                        tearDownLocal()
                        return@addSnapshotListener
                    }
                    if (status != "ringing") return@addSnapshotListener
                    if (callId == lastHandledCallId || current.isActive) return@addSnapshotListener
                    val createdAt = doc.millis(FieldPath.of("createdAt"))
                    if (System.currentTimeMillis() - createdAt > RING_FRESH_MS) return@addSnapshotListener
                    val offer = doc.getString("offerSdp")?.takeIf { it.isNotBlank() } ?: return@addSnapshotListener

                    pendingOfferSdp = offer
                    isCaller = false
                    val callerName = doc.getString("callerName")?.takeIf { it.isNotBlank() } ?: thread.friend.name
                    val callerPhoto = thread.friend.photoUrl ?: doc.getString("callerPhoto")?.takeIf { MediaGuard.isAcceptablePhoto(it) }
                    _state.value = ChatCallState(
                        status = ChatCallStatus.INCOMING,
                        chatId = chatId,
                        callId = callId,
                        peerUid = callerUid,
                        peerName = callerName,
                        peerPhoto = callerPhoto,
                        minimized = false,
                    )
                    ChatNotifier.notifyIncomingCall(app, chatId, callerName)
                    // A caller whose phone went away never says it hung up.
                    ringTimeoutJob?.cancel()
                    ringTimeoutJob = scope.launch {
                        delay(RING_FRESH_MS)
                        if (_state.value.callId == callId && _state.value.status == ChatCallStatus.INCOMING) {
                            lastHandledCallId = callId
                            tearDownLocal()
                        }
                    }
                }
            incomingWatchers[chatId] = reg
        }
    }

    fun stopWatching() {
        endCall()
        incomingWatchers.values.forEach { it.remove() }
        incomingWatchers.clear()
        myUid = ""
    }

    /** Starts an outgoing WebRTC voice call to the friend in [chatId]. */
    fun startCall(context: Context, chatId: String, peerUid: String, peerName: String, peerPhoto: String?) {
        val app = context.applicationContext
        appContext = app
        if (_state.value.isActive) return
        if (myUid.isBlank()) {
            _state.value = ChatCallState(error = "signed_out")
            return
        }

        val callId = UUID.randomUUID().toString()
        lastHandledCallId = callId
        isCaller = true
        remoteDescriptionSet = false
        pendingRemoteCandidates.clear()

        _state.value = ChatCallState(
            status = ChatCallStatus.OUTGOING,
            chatId = chatId,
            callId = callId,
            peerUid = peerUid,
            peerName = peerName,
            peerPhoto = peerPhoto,
            isMuted = false,
            isSpeakerOn = true,
            musicVolume = 0.55f,
            minimized = false,
        )

        configureAudioForCall(app, speaker = true)
        PlaybackManager.getInstance(app).setCallAudioMixMode(true, _state.value.musicVolume)

        val pc = createPeerConnection(app, chatId, callId, localCandCollection = "callerCandidates")
        if (pc == null) {
            tearDownLocal(error = "webrtc_init_failed")
            return
        }

        val callRef = db.collection("chats").document(chatId).collection("live").document("call")
        clearOldCandidates(callRef.collection("callerCandidates"), callId)
        clearOldCandidates(callRef.collection("calleeCandidates"), callId)

        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
        }
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(sdp: SessionDescription) = onMain(pc) {
                pc.setLocalDescription(SimpleSdpObserver(), sdp)
                callRef.set(
                    mapOf(
                        "callId" to callId,
                        "state" to "ringing",
                        "callerUid" to myUid,
                        "callerName" to myName,
                        "callerPhoto" to myPhoto,
                        "offerSdp" to sdp.description,
                        "createdAt" to FieldValue.serverTimestamp(),
                    )
                ).addOnFailureListener { err ->
                    Log.w(TAG, "write offer failed: ${err.message}")
                    if (peerConnection === pc) tearDownLocal(error = err.message)
                }
                listenToCallDocAsCaller(chatId, callId)
            }

            override fun onCreateFailure(err: String?) = onMain(pc) {
                Log.w(TAG, "createOffer failed: $err")
                tearDownLocal(error = err)
            }
        }, constraints)

        ringTimeoutJob?.cancel()
        ringTimeoutJob = scope.launch {
            delay(RING_TIMEOUT_MS)
            if (_state.value.callId == callId && _state.value.status == ChatCallStatus.OUTGOING) {
                endCall()
            }
        }
    }

    /** Answers an incoming voice call. */
    fun answerCall(context: Context) {
        val app = context.applicationContext
        appContext = app
        val s = _state.value
        val chatId = s.chatId ?: return
        val callId = s.callId ?: return
        val offerSdp = pendingOfferSdp ?: return
        if (s.status != ChatCallStatus.INCOMING) return

        lastHandledCallId = callId
        isCaller = false
        remoteDescriptionSet = false
        pendingRemoteCandidates.clear()
        ChatNotifier.cancelIncomingCall(app)

        _state.update { it.copy(status = ChatCallStatus.CONNECTING, minimized = false) }
        configureAudioForCall(app, speaker = s.isSpeakerOn)
        PlaybackManager.getInstance(app).setCallAudioMixMode(true, s.musicVolume)

        val pc = createPeerConnection(app, chatId, callId, localCandCollection = "calleeCandidates")
        if (pc == null) {
            tearDownLocal(error = "webrtc_init_failed")
            return
        }

        val remoteDesc = SessionDescription(SessionDescription.Type.OFFER, offerSdp)
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() = onMain(pc) {
                remoteDescriptionSet = true
                flushPendingRemoteCandidates()
                val constraints = MediaConstraints().apply {
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
                }
                pc.createAnswer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(answer: SessionDescription) = onMain(pc) {
                        pc.setLocalDescription(SimpleSdpObserver(), answer)
                        db.collection("chats").document(chatId)
                            .collection("live").document("call")
                            .update(
                                mapOf(
                                    "state" to "connected",
                                    "answerSdp" to answer.description,
                                    "answeredAt" to FieldValue.serverTimestamp(),
                                )
                            )
                            .addOnFailureListener { Log.w(TAG, "write answer failed: ${it.message}") }
                        listenToRemoteCandidates(chatId, callId, "callerCandidates")
                        listenToCallEnd(chatId, callId)
                    }

                    override fun onCreateFailure(err: String?) = onMain(pc) {
                        Log.w(TAG, "createAnswer failed: $err")
                        tearDownLocal(error = err)
                    }
                }, constraints)
            }

            override fun onSetFailure(err: String?) = onMain(pc) {
                Log.w(TAG, "setRemoteOffer failed: $err")
                tearDownLocal(error = err)
            }
        }, remoteDesc)
    }

    /** Declines an incoming call cleanly. */
    fun declineCall() {
        val s = _state.value
        val chatId = s.chatId
        val callId = s.callId
        lastHandledCallId = callId
        appContext?.let { ChatNotifier.cancelIncomingCall(it) }
        if (!chatId.isNullOrBlank() && !callId.isNullOrBlank() && myUid.isNotBlank()) {
            db.collection("chats").document(chatId)
                .collection("live").document("call")
                .update(mapOf("state" to "ended", "endedBy" to myUid))
                .addOnFailureListener { Log.w(TAG, "decline: ${it.message}") }
        }
        tearDownLocal()
    }

    /** Hangs up an active or outgoing call. */
    fun endCall() {
        val s = _state.value
        val chatId = s.chatId
        val callId = s.callId
        if (callId != null) lastHandledCallId = callId
        appContext?.let { ChatNotifier.cancelIncomingCall(it) }
        if (!chatId.isNullOrBlank() && myUid.isNotBlank() && s.isActive) {
            db.collection("chats").document(chatId)
                .collection("live").document("call")
                .update(mapOf("state" to "ended", "endedBy" to myUid))
                .addOnFailureListener { Log.w(TAG, "endCall: ${it.message}") }
        }
        tearDownLocal()
    }

    fun toggleMute() {
        val next = !_state.value.isMuted
        localAudioTrack?.setEnabled(!next)
        _state.update { it.copy(isMuted = next) }
    }

    fun toggleSpeaker() {
        val next = !_state.value.isSpeakerOn
        appContext?.let { configureAudioForCall(it, speaker = next) }
        _state.update { it.copy(isSpeakerOn = next) }
    }

    fun setMusicVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        _state.update { it.copy(musicVolume = clamped) }
        appContext?.let { PlaybackManager.getInstance(it).setCallMusicVolume(clamped) }
    }

    fun setMinimized(minimized: Boolean) {
        _state.update { it.copy(minimized = minimized) }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    // ── WebRTC & Signaling internals ─────────────────────────────────────────

    /**
     * WebRTC answers on a thread of its own, maybe after a hang-up: what follows runs with everything
     * else on the main one, and only while [pc] is still the call's. Without this, a call ended as it
     * was starting could still ring at the friend's.
     */
    private fun onMain(pc: PeerConnection, block: () -> Unit) {
        scope.launch { if (peerConnection === pc) block() }
    }

    private fun ensureFactory(app: Context): PeerConnectionFactory? = runCatching {
        if (!factoryInitialized) {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(app)
                    .setEnableInternalTracer(false)
                    .createInitializationOptions()
            )
            factoryInitialized = true
        }
        factory ?: run {
            val adm = JavaAudioDeviceModule.builder(app)
                .setUseHardwareAcousticEchoCanceler(true)
                .setUseHardwareNoiseSuppressor(true)
                .createAudioDeviceModule()
            audioDeviceModule = adm
            PeerConnectionFactory.builder()
                .setAudioDeviceModule(adm)
                .createPeerConnectionFactory()
                .also { factory = it }
        }
    }.onFailure { Log.w(TAG, "WebRTC factory error: ${it.message}") }.getOrNull()

    private fun createPeerConnection(
        app: Context,
        chatId: String,
        callId: String,
        localCandCollection: String,
    ): PeerConnection? {
        val f = ensureFactory(app) ?: return null
        val config = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        val pc = f.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                db.collection("chats").document(chatId)
                    .collection("live").document("call")
                    .collection(localCandCollection)
                    .add(
                        mapOf(
                            "callId" to callId,
                            "sdpMid" to candidate.sdpMid,
                            "sdpMLineIndex" to candidate.sdpMLineIndex,
                            "sdp" to candidate.sdp,
                        )
                    )
            }

            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState) {
                scope.launch {
                    if (_state.value.callId != callId) return@launch
                    when (newState) {
                        PeerConnection.IceConnectionState.CONNECTED,
                        PeerConnection.IceConnectionState.COMPLETED -> {
                            ringTimeoutJob?.cancel()
                            _state.update {
                                it.copy(
                                    status = ChatCallStatus.CONNECTED,
                                    connectedAtMs = if (it.connectedAtMs == 0L) System.currentTimeMillis() else it.connectedAtMs
                                )
                            }
                        }
                        PeerConnection.IceConnectionState.FAILED,
                        PeerConnection.IceConnectionState.CLOSED -> tearDownLocal()
                        else -> Unit
                    }
                }
            }

            override fun onSignalingChange(s: PeerConnection.SignalingState) {}
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) {}
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
            override fun onAddStream(stream: MediaStream) {}
            override fun onRemoveStream(stream: MediaStream) {}
            override fun onDataChannel(dc: DataChannel) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) {}
        }) ?: return null

        val audioConstraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
        }
        val source = f.createAudioSource(audioConstraints)
        val track = f.createAudioTrack("lfly_voice_0", source)
        track.setEnabled(!_state.value.isMuted)
        pc.addTrack(track, listOf("lfly_voice_stream"))

        peerConnection = pc
        localAudioSource = source
        localAudioTrack = track
        return pc
    }

    private fun listenToCallDocAsCaller(chatId: String, callId: String) {
        callDocListener?.remove()
        callDocListener = db.collection("chats").document(chatId)
            .collection("live").document("call")
            .addSnapshotListener { doc, err ->
                if (err != null || doc == null || !doc.exists()) return@addSnapshotListener
                if (doc.getString("callId") != callId) return@addSnapshotListener
                when (doc.getString("state")) {
                    "ended" -> tearDownLocal()
                    "connected" -> {
                        val answerSdp = doc.getString("answerSdp")
                        if (!remoteDescriptionSet && !answerSdp.isNullOrBlank()) {
                            _state.update { it.copy(status = ChatCallStatus.CONNECTING) }
                            val desc = SessionDescription(SessionDescription.Type.ANSWER, answerSdp)
                            val pc = peerConnection ?: return@addSnapshotListener
                            pc.setRemoteDescription(object : SimpleSdpObserver() {
                                override fun onSetSuccess() = onMain(pc) {
                                    remoteDescriptionSet = true
                                    flushPendingRemoteCandidates()
                                }
                            }, desc)
                            listenToRemoteCandidates(chatId, callId, "calleeCandidates")
                        }
                    }
                }
            }
    }

    private fun listenToCallEnd(chatId: String, callId: String) {
        callDocListener?.remove()
        callDocListener = db.collection("chats").document(chatId)
            .collection("live").document("call")
            .addSnapshotListener { doc, err ->
                if (err != null || doc == null || !doc.exists()) return@addSnapshotListener
                if (doc.getString("callId") == callId && doc.getString("state") == "ended") {
                    tearDownLocal()
                }
            }
    }

    private fun listenToRemoteCandidates(chatId: String, callId: String, collectionName: String) {
        remoteCandidatesListener?.remove()
        remoteCandidatesListener = db.collection("chats").document(chatId)
            .collection("live").document("call")
            .collection(collectionName)
            .addSnapshotListener { snap, err ->
                if (err != null || snap == null) return@addSnapshotListener
                snap.documentChanges.filter { it.type == DocumentChange.Type.ADDED }.forEach { change ->
                    val d = change.document
                    if (d.getString("callId") != callId) return@forEach
                    val mid = d.getString("sdpMid") ?: return@forEach
                    val idx = d.getLong("sdpMLineIndex")?.toInt() ?: return@forEach
                    val sdp = d.getString("sdp") ?: return@forEach
                    val cand = IceCandidate(mid, idx, sdp)
                    if (remoteDescriptionSet) peerConnection?.addIceCandidate(cand)
                    else pendingRemoteCandidates += cand
                }
            }
    }

    private fun flushPendingRemoteCandidates() {
        val pc = peerConnection ?: return
        pendingRemoteCandidates.forEach { pc.addIceCandidate(it) }
        pendingRemoteCandidates.clear()
    }

    /**
     * Deletes what earlier calls left. The answer comes a round trip later and holds the addresses
     * this phone has added meanwhile for [callId]: those are what the friend needs to connect.
     */
    private fun clearOldCandidates(ref: com.google.firebase.firestore.CollectionReference, callId: String) {
        ref.get().addOnSuccessListener { snap ->
            snap.documents.filter { it.getString("callId") != callId }.forEach { it.reference.delete() }
        }
    }

    private fun configureAudioForCall(app: Context, speaker: Boolean) {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = am.availableCommunicationDevices
                val headset = devices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                }
                val target = when {
                    headset != null && !speaker -> headset
                    speaker -> devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    else -> devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                }
                if (target != null) am.setCommunicationDevice(target)
                else am.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = speaker
            }
        }
    }

    private fun restoreAudioAfterCall(app: Context) {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = false
            }
            am.mode = AudioManager.MODE_NORMAL
        }
    }

    private fun tearDownLocal(error: String? = null) {
        ringTimeoutJob?.cancel()
        ringTimeoutJob = null
        callDocListener?.remove()
        callDocListener = null
        remoteCandidatesListener?.remove()
        remoteCandidatesListener = null
        pendingOfferSdp = null
        remoteDescriptionSet = false
        pendingRemoteCandidates.clear()

        runCatching { localAudioTrack?.setEnabled(false) }
        runCatching { localAudioTrack?.dispose() }
        runCatching { localAudioSource?.dispose() }
        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        localAudioTrack = null
        localAudioSource = null
        peerConnection = null

        appContext?.let { app ->
            restoreAudioAfterCall(app)
            PlaybackManager.getInstance(app).setCallAudioMixMode(false)
            ChatNotifier.cancelIncomingCall(app)
        }
        _state.value = ChatCallState(error = error)
    }

    private fun DocumentSnapshot.millis(path: FieldPath): Long {
        val v = runCatching { get(path, ServerTimestampBehavior.ESTIMATE) }.getOrNull()
        return (v as? Timestamp)?.toDate()?.time ?: System.currentTimeMillis()
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(err: String?) {}
        override fun onSetFailure(err: String?) {}
    }
}
