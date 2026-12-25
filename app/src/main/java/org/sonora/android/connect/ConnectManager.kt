package org.sonora.android.connect

import android.content.Context
import android.content.res.Configuration
import android.media.AudioManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.java_websocket.WebSocket
import org.java_websocket.client.WebSocketClient
import org.java_websocket.drafts.Draft_6455
import org.java_websocket.framing.CloseFrame
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.handshake.ServerHandshake
import org.java_websocket.server.WebSocketServer
import org.sonora.android.api.Track
import org.sonora.android.auth.GoogleAccountStore
import org.sonora.android.auth.YouTubeAccount
import org.sonora.android.auth.YouTubeAuth
import org.sonora.android.playback.PartyTransportAction
import org.sonora.android.playback.PlaybackManager
import org.sonora.android.playback.PlaybackState
import org.sonora.android.playback.RemoteEdit
import org.sonora.android.playback.RepeatMode
import org.sonora.connect.ConnectProtocol as C
import java.net.InetSocketAddress
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Another LFly on the network, as the device picker shows it. */
data class ConnectDevice(
    val id: String,
    val name: String,
    val kind: String,
    /** Signed into the same account as this phone (by the public tag; proven on connect). */
    val sameAccount: Boolean,
    val host: String,
    val port: Int
)

/** What the picker shows while this phone asks another device to accept it. */
data class ConnectPairing(val deviceName: String, val code: String)

/** The device picked last did not let this phone in: it said no ([refused]), or never answered. */
data class ConnectFailure(val deviceId: String, val refused: Boolean)

/** Another device asking to control this one; [accept] or [refuse] it. */
class ConnectRequest(
    val deviceName: String,
    val code: String,
    val accept: () -> Unit,
    val refuse: () -> Unit,
    /** The link asking; the request goes away when it closes. */
    internal val link: Any? = null,
)

/** When [deliver] looks again for what it sent, in milliseconds: at once, and later on a phone that is busy. */
private val LOOK_AGAIN_MS = longArrayOf(50, 500, 2_000)

/**
 * Sends [text] to [conn], for good. The library can leave a message lying in its queue when it comes
 * just as the one before it goes out: it would leave with the next one, whenever that is.
 */
internal fun WebSocketServer.deliver(conn: WebSocket, text: String, scope: CoroutineScope) {
    conn.send(text)
    scope.launch {
        for (wait in LOOK_AGAIN_MS) {
            delay(wait)
            if (!conn.hasBufferedData()) return@launch
            onWriteDemand(conn)
        }
    }
}

/**
 * LFly Connect on Android: this phone as a player others can see and control, and as a remote for
 * the other LFly devices on the network. See [C] for the protocol.
 *
 * The phone always serves (announced over NSD while the app runs); it only looks for other devices
 * while the picker is open. Following a device means: its state is shown in the player as if it
 * played here, and every transport button, queue tap and new queue goes to it.
 */
object ConnectManager {
    private const val TAG = "LFlyConnect"
    private const val PREFS = "lfly_connect"
    private const val KEY_ID = "device_id"
    /** Before protocol 2: ids only, which anyone on the network could claim. Removed on start. */
    private const val KEY_TRUSTED_OLD = "trusted"
    /** Devices of other accounts accepted here, as "id=secret" (hex). */
    private const val KEY_TRUSTED = "trusted_keys"
    /** Hosts that accepted this phone with a code, as "id=secret" (hex). */
    private const val KEY_HOSTS = "paired_hosts"

    /** How often a playing host repeats its state, so controllers stay in step. */
    private const val STATE_EVERY_MS = 3_000L

    /** How long a search has to see again the devices an earlier one found: then they count as gone. */
    private const val SEEN_AGAIN_MS = 10_000L

    /** How long a followed device may stay silent before the link counts as lost, in seconds. */
    private const val SILENT_SECONDS = 20

    /** How long a device has to answer: one that left the network, or whose app is frozen, never will. */
    @Volatile internal var answerMs = 6_000L

    /** The wait before a lost device is tried again; longer each time. */
    @Volatile internal var retryMs = 1_500L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var app: Context
    private lateinit var playback: PlaybackManager
    @Volatile private var started = false

    @Volatile private lateinit var self: C.Device
    @Volatile private var server: HostServer? = null
    /** Where this phone listens; 0 until it does. */
    @Volatile private var port = 0
    private var nsd: NsdManager? = null
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null

    private val _devices = MutableStateFlow<List<ConnectDevice>>(emptyList())
    val devices: StateFlow<List<ConnectDevice>> = _devices.asStateFlow()

    /** The device this phone controls, or null when the music plays here. */
    private val _following = MutableStateFlow<ConnectDevice?>(null)
    val following: StateFlow<ConnectDevice?> = _following.asStateFlow()

    /** A device asking to control this phone, for the dialog. */
    private val _request = MutableStateFlow<ConnectRequest?>(null)
    val request: StateFlow<ConnectRequest?> = _request.asStateFlow()

    /** This phone waiting for another device's owner to accept it. */
    private val _pairing = MutableStateFlow<ConnectPairing?>(null)
    val pairing: StateFlow<ConnectPairing?> = _pairing.asStateFlow()

    /** The device the picker is connecting to, for its spinner. */
    private val _connecting = MutableStateFlow<String?>(null)
    val connecting: StateFlow<String?> = _connecting.asStateFlow()

    /** The last pick that did not work, for the line under that device. */
    private val _failure = MutableStateFlow<ConnectFailure?>(null)
    val failure: StateFlow<ConnectFailure?> = _failure.asStateFlow()

    /** The followed device's volume, 0..100, or -1 while this phone plays. */
    private val _remoteVolume = MutableStateFlow(-1)
    val remoteVolume: StateFlow<Int> = _remoteVolume.asStateFlow()

    /** The link to the device this phone controls. It changes on the main thread only, as [opening] does. */
    @Volatile private var remote: RemoteLink? = null

    /** The link to the device just picked: the music stays where it is until that one lets this phone in. */
    @Volatile private var opening: RemoteLink? = null
    private var stateJob: Job? = null
    private var progressJob: Job? = null
    private const val KEY_LAST_DEVICE = "last_device"

    // ==========================================
    // Start
    // ==========================================

    fun start(context: Context) {
        if (started) return
        started = true
        app = context.applicationContext
        playback = PlaybackManager.getInstance(app)
        self = C.Device(id = deviceId(), name = deviceName(), kind = deviceKind(), owner = accountSecret()?.let { C.ownerTag(it) })
        // Ids trusted without a secret (before protocol 2): those devices pair again once.
        prefs().edit().remove(KEY_TRUSTED_OLD).apply()
        scope.launch {
            runCatching { startServer() }.onFailure { Log.w(TAG, "Connect server did not start: ${it.message}") }
        }
        scope.launch {
            GoogleAccountStore.getInstance(app).state.map { secretOf(it.active) }.distinctUntilChanged().collect(::onAccount)
        }
        // While this phone plays, controllers hear about every change, and a heartbeat while it plays.
        scope.launch {
            playback.playbackState.collect { if (_following.value == null && changed(it)) server?.broadcastState(stateOf(it)) }
        }
        registerDebugHook()
        // Reopened while the music played on another device: find it again and show it, as Spotify does.
        prefs().getString(KEY_LAST_DEVICE, null)?.let { last ->
            scope.launch {
                delay(1_500)
                val found = findDevice(last)
                onMain {
                    when {
                        // Another one was picked meanwhile: that is the one to find next time.
                        remote != null || opening != null -> Unit
                        found != null -> resume(found)
                        else -> forgetLastDevice()
                    }
                }
            }
        }
        stateJob = scope.launch {
            while (isActive) {
                delay(STATE_EVERY_MS)
                val state = playback.playbackState.value
                if (_following.value == null && state.isPlaying) server?.broadcastState(stateOf(state))
            }
        }
    }

    /** Runs [block] on the main thread, after what was asked there before it. */
    private fun onMain(block: () -> Unit) {
        scope.launch(Dispatchers.Main) { block() }
    }

    private fun startServer() {
        val host = HostServer()
        host.isReuseAddr = true
        server = host
        host.start()
    }

    /** Signed in, out or as someone else: the other devices hear it now, not at the next start of the app. */
    private fun onAccount(secret: String?) {
        val owner = secret?.let(C::ownerTag)
        if (owner == self.owner) return
        self = self.copy(owner = owner)
        _devices.update { list -> list.map { it.copy(sameAccount = owner != null && owners[it.id] == owner) } }
        // Devices let in for the old account go with it.
        server?.closeAccountLinks()
        announce()
    }

    // ==========================================
    // Network discovery (NSD = DNS-SD)
    // ==========================================

    /** Announces this phone; called again (with a new account's tag) it replaces the announcement before. */
    @Synchronized
    private fun announce() {
        if (port == 0) return
        val manager = app.getSystemService(NsdManager::class.java) ?: return
        nsd = manager
        registration?.let { old -> runCatching { manager.unregisterService(old) } }
        val info = NsdServiceInfo().apply {
            serviceName = "LFly ${self.name}"
            serviceType = C.SERVICE_TYPE
            setPort(port)
            setAttribute(C.TXT_ID, self.id)
            setAttribute(C.TXT_NAME, self.name)
            setAttribute(C.TXT_KIND, self.kind)
            self.owner?.let { setAttribute(C.TXT_OWNER, it) }
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) { Log.d(TAG, "Announced as ${info.serviceName}") }
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) { Log.w(TAG, "Announce failed: $error") }
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
        }
        registration = listener
        manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    /** How many want devices looked for (the picker, the watch's list, a device searched by its id). */
    private var searches = 0

    /** Each service found, by its name on the network (which may differ from the device's), and its device's id. */
    private val names = ConcurrentHashMap<String, String>()

    /** When each device was last found. */
    private val seen = ConcurrentHashMap<String, Long>()

    /** Each device's public account tag, to tell again who shares the account when ours changes. */
    private val owners = ConcurrentHashMap<String, String>()

    /**
     * Looks for other LFly devices, until [stopDiscovery] is called as many times as this was: the
     * picker calls this when it opens, and a search of someone else's never ends its own.
     */
    @Synchronized
    fun startDiscovery() {
        if (searches++ == 0) _failure.value = null
        if (!started || discovery != null) return
        val manager = nsd ?: app.getSystemService(NsdManager::class.java) ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "Discovery failed: $errorCode")
                synchronized(ConnectManager) { if (discovery === this) discovery = null }
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceFound(info: NsdServiceInfo) {
                names[info.serviceName]?.let { seen[it] = System.currentTimeMillis() }
                resolve(manager, info)
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                val id = names.remove(info.serviceName) ?: return
                // Renamed, it is there under its new name.
                if (id !in names.values) _devices.update { list -> list.filterNot { it.id == id } }
            }
        }
        discovery = listener
        manager.discoverServices(C.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        // Nobody tells of the devices that left while nothing was looking: they just do not show up again.
        val since = System.currentTimeMillis()
        scope.launch {
            delay(SEEN_AGAIN_MS)
            if (discovery === listener) _devices.update { list -> list.filter { (seen[it.id] ?: since) >= since } }
        }
    }

    @Synchronized
    fun stopDiscovery() {
        searches = (searches - 1).coerceAtLeast(0)
        if (searches > 0) return
        val listener = discovery ?: return
        discovery = null
        runCatching { nsd?.stopServiceDiscovery(listener) }
    }

    /** The device with this id, looked for a while unless it is in the list already. */
    private suspend fun findDevice(id: String): ConnectDevice? {
        startDiscovery()
        try {
            return withTimeoutOrNull(15_000) { devices.mapNotNull { list -> list.firstOrNull { it.id == id } }.first() }
        } finally {
            stopDiscovery()
        }
    }

    /**
     * Development builds only: emulators sit behind their own NAT and cannot see each other over
     * NSD, so a test adds a device by address:
     * `adb shell am broadcast -a org.sonora.android.debug.CONNECT_ADD --es host 10.0.2.2 --ei port 45001 --es name "Emu B"`
     */
    private fun registerDebugHook() {
        if (app.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: android.content.Intent) {
                val host = intent.getStringExtra("host") ?: return
                val port = intent.getIntExtra("port", 0).takeIf { it > 0 } ?: return
                val name = intent.getStringExtra("name") ?: "$host:$port"
                val device = ConnectDevice("manual-$host:$port", name, intent.getStringExtra("kind") ?: C.KIND_PHONE, false, host, port)
                _devices.update { list -> list.filterNot { it.id == device.id } + device }
                Log.i(TAG, "Debug: added '$name' at $host:$port")
            }
        }
        val filter = android.content.IntentFilter("org.sonora.android.debug.CONNECT_ADD")
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") app.registerReceiver(receiver, filter)
    }

    /** Older Android resolves one service at a time; the queue keeps them in line. */
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    private fun resolve(manager: NsdManager, info: NsdServiceInfo) {
        synchronized(resolveQueue) {
            resolveQueue.addLast(info)
            if (resolving) return
            resolving = true
        }
        resolveNext(manager)
    }

    @Suppress("DEPRECATION")
    private fun resolveNext(manager: NsdManager) {
        val next = synchronized(resolveQueue) {
            resolveQueue.removeFirstOrNull().also { if (it == null) resolving = false }
        } ?: return
        manager.resolveService(next, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = resolveNext(manager)
            override fun onServiceResolved(info: NsdServiceInfo) {
                onResolved(next.serviceName, info)
                resolveNext(manager)
            }
        })
    }

    @Suppress("DEPRECATION")
    private fun onResolved(serviceName: String, info: NsdServiceInfo) {
        val attrs = info.attributes
        fun attr(key: String) = attrs[key]?.decodeToString()
        val id = attr(C.TXT_ID) ?: return
        if (id == self.id) return
        // IPv4 first: a computer also announces IPv6 (often link-local, unusable in a ws:// URL
        // without its scope) and loopback addresses.
        val addresses = if (android.os.Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)
        val usable = addresses.filterNot { it.isLoopbackAddress || it.isLinkLocalAddress }
        val host = (usable.firstOrNull { it is java.net.Inet4Address } ?: usable.firstOrNull() ?: addresses.firstOrNull())
            ?.hostAddress?.substringBefore('%') ?: return
        names[serviceName] = id
        seen[id] = System.currentTimeMillis()
        val owner = attr(C.TXT_OWNER)
        if (owner != null) owners[id] = owner else owners.remove(id)
        val device = ConnectDevice(
            id = id,
            name = attr(C.TXT_NAME) ?: info.serviceName.removePrefix("LFly "),
            kind = attr(C.TXT_KIND) ?: C.KIND_PHONE,
            sameAccount = self.owner != null && owner == self.owner,
            host = host,
            port = info.port
        )
        Log.i(TAG, "Found '${device.name}' (${device.kind}) at $host:${info.port}${if (device.sameAccount) ", same account" else ""}")
        _devices.update { list -> (list.filterNot { it.id == id } + device).sortedBy { it.name.lowercase() } }
    }

    // ==========================================
    // Picking where the music plays
    // ==========================================

    /** Moves the music to [device] and controls it from here, like picking a speaker in Spotify. */
    fun playOn(device: ConnectDevice) {
        scope.launch(Dispatchers.Main.immediate) {
            if (_following.value?.id == device.id || opening?.device?.id == device.id) return@launch
            _failure.value = null
            _connecting.value = device.id
            open(device, failed = { link ->
                _connecting.value = null
                _failure.value = ConnectFailure(device.id, link.refused)
            }) { link ->
                _connecting.value = null
                // What moves is what plays by now (its owner may have taken a while to say yes): the
                // music here, or on the device this phone controls.
                val previous = remote
                val moving = if (previous != null) {
                    previous.lastState?.takeIf { it.queue.isNotEmpty() }?.let { s ->
                        C.Transfer(s.queue, s.index.coerceAtLeast(0), positionNow(previous), s.playing, s.deviceId)
                    }
                } else {
                    handOver(playback.playbackState.value)
                }
                if (previous != null) {
                    previous.send(C.Command(C.CMD_RELEASE))
                    previous.closeQuietly()
                } else if (moving != null) {
                    playback.pause()
                    // Whoever controls this phone sees it stop.
                    server?.broadcastState(stateOf(playback.playbackState.value).copy(playing = false))
                }
                moving?.let(link::send)
                follow(link)
            }
        }
    }

    /**
     * Opens a link to [device], and gives it to [ready] once the device lets this phone in. Until
     * then, and when it refuses or does not answer ([failed]), everything stays as it was. A newer
     * pick takes the place of one still being opened. All on the main thread.
     */
    private fun open(device: ConnectDevice, failed: (RemoteLink) -> Unit, ready: (RemoteLink) -> Unit) {
        opening?.closeQuietly()
        val link = RemoteLink(device) { answered, accepted ->
            onMain {
                if (opening !== answered) return@onMain answered.closeQuietly()
                opening = null
                if (accepted && answered.isOpen) ready(answered) else failed(answered)
            }
        }
        opening = link
        link.connect()
        scope.launch {
            delay(answerMs)
            link.giveUpUnlessHeard()
        }
    }

    private fun cancelOpening() {
        val link = opening ?: return
        opening = null
        _connecting.value = null
        link.closeQuietly()
    }

    /** Everything another device needs to play on from here: queue, position and the playing stream. */
    private fun handOver(s: PlaybackState): C.Transfer? {
        if (s.queue.isEmpty()) return null
        val current = s.currentIndex.coerceAtLeast(0)
        return C.Transfer(
            s.queue.mapIndexed { i, track ->
                // The playing track carries the stream it plays from, when it is the same one.
                val playing = s.currentTrack?.takeIf { i == current && it.id == track.id && !it.streamUrl.isNullOrBlank() }
                (playing ?: track).toRef(withStream = i == current)
            },
            // A song still being found or loaded here plays there.
            current, s.positionMs, s.isPlaying || playback.isAboutToPlay(), self.id
        )
    }

    /** Where the followed device's playhead is now, by this phone's clock. */
    private fun positionNow(link: RemoteLink): Long {
        val state = link.lastState ?: return 0
        if (!state.playing) return state.positionMs
        val now = state.positionMs + (System.currentTimeMillis() - link.receivedAt).coerceAtLeast(0)
        // A device not heard from for a while does not play past the end of its song.
        return if (state.durationMs > 0) now.coerceAtMost(maxOf(state.durationMs, state.positionMs)) else now
    }

    /** Takes control of [device] again without moving anything (the app was reopened). */
    private fun resume(device: ConnectDevice) {
        open(device, failed = { forgetLastDevice() }) { link ->
            link.onFirstState = { state ->
                when {
                    // Another one was picked, or music was started here, while this one was found.
                    remote != null || opening != null -> link.closeQuietly()
                    playback.playbackState.value.isPlaying || playback.isAboutToPlay() -> {
                        forgetLastDevice()
                        link.closeQuietly()
                    }
                    // Only if the music is still there: a device that plays nothing gives the player back.
                    state.queue.isNotEmpty() && state.active -> follow(link)
                    else -> {
                        Log.i(TAG, "'${device.name}' has nothing playing: staying here")
                        forgetLastDevice()
                        link.closeQuietly()
                    }
                }
            }
            link.lastState?.let { onRemoteState(link, it) }
        }
    }

    /** The followed device passed its music on to another one: this phone goes on controlling it there. */
    private fun followMusicTo(id: String) {
        val from = remote ?: return
        scope.launch {
            val next = findDevice(id)
            onMain {
                // Something else was picked meanwhile.
                if (remote !== from || opening != null) return@onMain
                if (next == null) return@onMain giveUp(from.device, from, positionNow(from))
                open(next, failed = { giveUp(from.device, from, positionNow(from)) }) { link ->
                    // It plays there already: nothing to move.
                    remote?.closeQuietly()
                    follow(link)
                }
            }
        }
    }

    /** Brings the music back to this phone from the device it plays on, from where it was. */
    fun playHere() {
        scope.launch(Dispatchers.Main.immediate) {
            val link = remote ?: return@launch
            cancelOpening()
            val state = link.lastState
            val position = positionNow(link)
            unfollow()
            val handed = CompletableDeferred<C.Transfer>()
            link.onHandOver = { handed.complete(it) }
            link.send(C.Command(C.CMD_RELEASE))
            val transfer = if (link.isOpen) withTimeoutOrNull(2_500) { handed.await() } else null
            link.closeQuietly()
            // Another device was picked and is playing it by now.
            if (remote != null) return@launch
            when {
                transfer != null -> receiveTransfer(transfer)
                state != null && state.queue.isNotEmpty() ->
                    playback.playHandedOver(state.queue.map { it.toTrack() }, state.index, position, state.playing)
            }
        }
    }

    /** From now on this phone controls the device at the other end of [link]. On the main thread. */
    private fun follow(link: RemoteLink) {
        val device = link.device
        Log.i(TAG, "Now controlling '${device.name}'")
        remote = link
        _following.value = device
        playback.connectTransportHandler = { action, value -> sendTransport(action, value) }
        playback.connectPlayHandler = { tracks, index ->
            remote?.send(C.Transfer(tracks.map { it.toRef() }, index, 0, true, self.id))
            true
        }
        playback.connectSkipHandler = { index ->
            remote?.send(C.Command(C.CMD_SKIP_TO, index.toLong()))
            true
        }
        playback.connectEditHandler = { edit -> sendEdit(edit) }
        prefs().edit().putString(KEY_LAST_DEVICE, device.id).apply()
        // The progress bar runs smoothly between the device's updates.
        progressJob?.cancel()
        progressJob = scope.launch(Dispatchers.Main) {
            while (isActive) {
                delay(500)
                val now = remote ?: continue
                val state = now.lastState ?: continue
                if (state.playing) playback.showRemoteState(playback.playbackState.value.queue, state.index, true, positionNow(now), state.durationMs)
            }
        }
        // It may have said what it plays already.
        link.lastState?.let { onRemoteState(link, it) }
    }

    private fun forgetLastDevice() = prefs().edit().remove(KEY_LAST_DEVICE).apply()

    private fun sendEdit(edit: RemoteEdit): Boolean {
        val link = remote ?: return false
        Log.i(TAG, "-> '${link.device.name}': $edit")
        link.send(
            when (edit) {
                is RemoteEdit.Add -> C.QueueEdit(C.EDIT_ADD, edit.tracks.map { it.toRef() })
                is RemoteEdit.Next -> C.QueueEdit(C.EDIT_NEXT, listOf(edit.track.toRef()))
                is RemoteEdit.Remove -> C.QueueEdit(C.EDIT_REMOVE, index = edit.index)
                is RemoteEdit.Move -> C.QueueEdit(C.EDIT_MOVE, index = edit.from, to = edit.to)
                RemoteEdit.ClearUpcoming -> C.QueueEdit(C.EDIT_CLEAR)
                is RemoteEdit.Shuffle -> C.Command(C.CMD_SHUFFLE, if (edit.on) 1 else 0)
                is RemoteEdit.Repeat -> C.Command(
                    C.CMD_REPEAT,
                    when (edit.mode) {
                        RepeatMode.ONE -> C.REPEAT_ONE
                        RepeatMode.ALL -> C.REPEAT_ALL
                        else -> C.REPEAT_OFF
                    }
                )
            }
        )
        return true
    }

    /** The followed device's volume from the picker's slider, 0..100. */
    fun setRemoteVolume(percent: Int) {
        val link = remote ?: return
        val value = percent.coerceIn(0, 100)
        _remoteVolume.value = value
        link.send(C.Command(C.CMD_VOLUME, value.toLong()))
    }

    /** The phone's volume keys while another device plays: they turn that device up or down. */
    fun nudgeRemoteVolume(up: Boolean): Boolean {
        val link = remote ?: return false
        if (_following.value == null) return false
        // One step of the device's own scale; the number shown is corrected by its answer.
        val current = _remoteVolume.value.takeIf { it >= 0 } ?: 50
        _remoteVolume.value = (current + if (up) 7 else -7).coerceIn(0, 100)
        link.send(C.Command(C.CMD_VOLUME_STEP, if (up) 1 else -1))
        return true
    }

    /** The player is this phone's own again. On the main thread, before anything is played here. */
    private fun unfollow() {
        remote = null
        _following.value = null
        _remoteVolume.value = -1
        progressJob?.cancel()
        forgetLastDevice()
        playback.connectTransportHandler = null
        playback.connectPlayHandler = null
        playback.connectSkipHandler = null
        playback.connectEditHandler = null
    }

    private fun sendTransport(action: PartyTransportAction, value: Long): Boolean {
        val link = remote ?: return false
        Log.i(TAG, "-> '${link.device.name}': $action $value")
        val command = when (action) {
            PartyTransportAction.PLAY_PAUSE -> C.Command(C.CMD_TOGGLE)
            PartyTransportAction.PLAY -> C.Command(C.CMD_PLAY)
            PartyTransportAction.PAUSE -> C.Command(C.CMD_PAUSE)
            PartyTransportAction.NEXT -> C.Command(C.CMD_NEXT)
            PartyTransportAction.PREVIOUS -> C.Command(C.CMD_PREVIOUS)
            PartyTransportAction.SEEK -> C.Command(C.CMD_SEEK, value)
        }
        link.send(command)
        // Shown at once, as Spotify does; the device's next state confirms it.
        link.lastState?.let { state ->
            val now = System.currentTimeMillis()
            val optimistic = when (action) {
                PartyTransportAction.SEEK -> state.copy(positionMs = value)
                PartyTransportAction.PLAY_PAUSE -> state.copy(positionMs = positionNow(link), playing = !state.playing)
                PartyTransportAction.PLAY -> state.copy(positionMs = positionNow(link), playing = true)
                PartyTransportAction.PAUSE -> state.copy(positionMs = positionNow(link), playing = false)
                else -> null
            }
            if (optimistic != null) {
                link.lastState = optimistic
                link.receivedAt = now
                onMain {
                    if (remote === link) playback.showRemoteState(
                        playback.playbackState.value.queue, optimistic.index, optimistic.playing,
                        optimistic.positionMs, optimistic.durationMs
                    )
                }
            }
        }
        return true
    }

    /** The followed device's state, shown in the player as if it played here. On the main thread. */
    private fun onRemoteState(link: RemoteLink, state: C.State) {
        link.onFirstState?.let { first ->
            link.onFirstState = null
            return first(state)
        }
        if (remote !== link) return
        if (!state.active && state.handedTo != null) {
            // The music moved on: to this phone (a Transfer is on its way) or to a third device.
            if (state.handedTo == self.id) {
                unfollow()
                link.closeQuietly()
            } else {
                followMusicTo(state.handedTo)
            }
            return
        }
        if (state.volume >= 0) _remoteVolume.value = state.volume
        val repeat = when (state.repeat) {
            "one" -> RepeatMode.ONE
            "all" -> RepeatMode.ALL
            else -> RepeatMode.OFF
        }
        playback.showRemoteState(state.queue.map { it.toTrack() }, state.index, state.playing, state.positionMs, state.durationMs, state.shuffle, repeat)
    }

    /** The followed device went away: a Wi-Fi blip is tried again a few times before the player comes back here. */
    private fun onRemoteLost(lost: RemoteLink) {
        if (remote !== lost) return
        val device = lost.device
        val position = positionNow(lost)
        scope.launch(Dispatchers.Main) {
            repeat(4) { attempt ->
                val before = remote
                delay(retryMs * (attempt + 1))
                // Something else was picked meanwhile.
                if (before == null || remote !== before) return@launch
                Log.i(TAG, "Reconnecting to '${device.name}' (${attempt + 1})")
                val again = CompletableDeferred<Boolean>()
                val link = RemoteLink(device) { _, accepted -> again.complete(accepted) }
                // What it was playing stays known: "this phone" goes on from there meanwhile.
                link.lastState = lost.lastState
                link.receivedAt = lost.receivedAt
                remote = link
                link.connect()
                if (withTimeoutOrNull(answerMs) { again.await() } == true) return@launch
                link.closeQuietly()
                if (remote !== link) return@launch
            }
            giveUp(device, lost, position)
        }
    }

    /** What [device] was playing stays here, paused where it was: play goes on with it on this phone. */
    private fun giveUp(device: ConnectDevice, last: RemoteLink, positionMs: Long) {
        Log.i(TAG, "Lost '${device.name}'")
        val link = remote
        unfollow()
        link?.closeQuietly()
        val state = last.lastState?.takeIf { it.queue.isNotEmpty() } ?: return
        playback.playHandedOver(state.queue.map { it.toTrack() }, state.index, positionMs, play = false)
    }

    // ==========================================
    // This phone as the host
    // ==========================================

    /**
     * One controller's link. [sameAccount]: proved the account (not only paired with a code); only
     * then the library is shared. Once [sealer] is set, everything goes encrypted, in order.
     */
    private class Session(private val host: HostServer, val mine: C.Ephemeral = C.Ephemeral()) {
        @Volatile var device: C.Device? = null
        @Volatile var base: ByteArray? = null
        @Volatile var sealer: C.Sealer? = null
        @Volatile var opener: C.Opener? = null
        @Volatile var sameAccount = false
        @Volatile var asked = false

        /** Sealing and sending under one lock keeps the counter and the wire in the same order. */
        fun send(conn: WebSocket, message: C.Message) = synchronized(this) {
            val s = sealer ?: return@synchronized
            if (conn.isOpen) runCatching { host.deliver(conn, s.seal(message), scope) }
        }
    }

    /** Listens on a port the system picks; announced only then, so whoever finds this phone can reach it. */
    private class HostServer : WebSocketServer(InetSocketAddress(0)) {
        private val sessions = ConcurrentHashMap<WebSocket, Session>()

        override fun onStart() {
            ConnectManager.port = getPort()
            Log.i(TAG, "Serving as '${self.name}' on port ${ConnectManager.port}")
            runCatching { announce() }.onFailure { Log.w(TAG, "Not announced: ${it.message}") }
        }

        override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
            sessions[conn] = Session(this)
        }

        override fun onClose(conn: WebSocket, code: Int, reason: String?, remote: Boolean) {
            sessions.remove(conn)
            _request.value?.takeIf { it.link === conn }?.let { _request.value = null }
        }

        override fun onError(conn: WebSocket?, ex: Exception) {
            Log.w(TAG, "Host: ${ex.message}")
        }

        private fun say(conn: WebSocket, message: C.Message) = deliver(conn, C.encode(message), scope)

        override fun onMessage(conn: WebSocket, text: String) {
            val session = sessions[conn] ?: return
            val decoded = C.decode(text)
            // Read under the lock [admit] opens the link with, so no message slips between.
            val opener = synchronized(session) { session.opener }
            val open = opener != null
            // An open link only takes encrypted messages, in order; anything else ends it. One that
            // opens but is of a newer kind is skipped.
            val message = if (opener != null) {
                val inner = (decoded as? C.Sealed)?.let(opener::open) ?: return conn.close()
                C.decode(inner) ?: return
            } else decoded
            when (message) {
                is C.Hello -> {
                    if (session.device != null || open) return
                    val base = session.mine.agree(message.epk, self.id, message.device.id, true)
                    if (base == null || message.protocol < C.VERSION) {
                        // An older LFly, or a bad key: it cannot link safely.
                        Log.i(TAG, "'${message.device.name}' uses an older LFly Connect: refused")
                        say(conn, C.Welcome(false))
                        conn.close()
                        return
                    }
                    session.device = message.device
                    session.base = base
                    val acct = accountSecret()?.let { C.auth(C.accountKey(it), C.ROLE_HOST, base) }
                    val pair = trustedSecret(message.device.id)?.let { C.auth(it, C.ROLE_HOST, base) }
                    say(conn, C.Challenge(self, C.newNonce(), session.mine.public, acct, pair))
                }
                is C.Proof -> {
                    val device = session.device ?: return
                    val base = session.base ?: return
                    if (open || session.asked) return
                    val key = accountSecret()?.let { C.accountKey(it) }
                    val sameAccount = key != null && C.verifyAuth(key, C.ROLE_CLIENT, base, message.hmac)
                    val paired = trustedSecret(device.id)?.let { C.verifyAuth(it, C.ROLE_CLIENT, base, message.pair) } == true
                    session.sameAccount = sameAccount
                    if (sameAccount || paired) {
                        admit(conn, session)
                    } else {
                        session.asked = true
                        val code = C.pairingCode(base)
                        say(conn, C.PairPending(code))
                        _request.value = ConnectRequest(
                            deviceName = device.name,
                            code = code,
                            accept = {
                                _request.value = null
                                if (conn.isOpen && session.sealer == null) {
                                    trust(device.id, C.pairSecret(base))
                                    admit(conn, session)
                                }
                            },
                            refuse = {
                                _request.value = null
                                runCatching { say(conn, C.Welcome(false)) }
                                conn.close()
                            },
                            link = conn,
                        )
                    }
                }
                is C.Command -> if (open) {
                    Log.i(TAG, "Command from '${session.device?.name}': ${message.action} ${message.value}")
                    if (message.action == C.CMD_RELEASE) {
                        // The music goes back to that device: hand it everything, the stream included,
                        // so it starts at once.
                        onMain {
                            handOver(playback.playbackState.value)?.let { session.send(conn, it) }
                            runCommand(message)
                        }
                    } else {
                        onMain { runCommand(message) }
                    }
                }
                is C.QueueEdit -> if (open) {
                    Log.i(TAG, "Queue edit from '${session.device?.name}': ${message.op}")
                    onMain { runEdit(message) }
                }
                is C.Library -> if (open && session.sameAccount && !message.reply) {
                    val offered = message.library ?: return
                    val device = session.device
                    // Off the socket thread: the merge reads and writes the library.
                    scope.launch {
                        val merged = runCatching {
                            org.sonora.android.account.LibrarySync.answer(org.sonora.android.SonoraApp.instance.musicRepository, device?.id ?: return@launch, device.name, offered)
                        }.onFailure { Log.w(TAG, "Library sync failed", it) }.getOrNull()
                        if (merged != null) session.send(conn, C.Library(merged, reply = true))
                    }
                }
                is C.Transfer -> if (open) {
                    Log.i(TAG, "Music moved here from '${session.device?.name}': ${message.queue.size} tracks, #${message.index} at ${message.positionMs} ms")
                    onMain { receiveTransfer(message) }
                }
                else -> Unit
            }
        }

        /** Opens the link, once: [C.Welcome] in clear, then everything encrypted. */
        private fun admit(conn: WebSocket, session: Session) {
            val base = session.base ?: return
            synchronized(session) {
                // A second accept (double tap) must not start the counters again under the same keys.
                if (session.sealer != null) return
                val (sealer, opener) = C.channel(base, iAmHost = true)
                // Ready to read before the controller can answer the Welcome.
                session.opener = opener
                session.sealer = sealer
                if (runCatching { say(conn, C.Welcome(true)) }.isFailure) return
            }
            Log.i(TAG, "'${session.device?.name}' connected")
            session.send(conn, stateOf(playback.playbackState.value))
        }

        fun broadcastState(state: C.State) {
            sessions.forEach { (conn, session) -> session.send(conn, state) }
        }

        fun closeAccountLinks() = sessions.forEach { (conn, session) -> if (session.sameAccount) conn.close() }
    }

    /** A controller's command, run on this phone's player. */
    private fun runCommand(command: C.Command) {
        // A phone that controls another device hands commands meant for it to that device.
        when (command.action) {
            C.CMD_PLAY -> playback.play()
            C.CMD_PAUSE -> playback.pause()
            C.CMD_TOGGLE -> playback.togglePlayPause()
            C.CMD_NEXT -> playback.playNext()
            C.CMD_PREVIOUS -> playback.playPrevious()
            C.CMD_SEEK -> playback.seekTo(command.value)
            C.CMD_SKIP_TO -> playback.playFromQueueIndex(command.value.toInt())
            C.CMD_VOLUME -> {
                setVolume(command.value.toInt())
                server?.broadcastState(stateOf(playback.playbackState.value))
            }
            C.CMD_VOLUME_STEP -> {
                app.getSystemService(AudioManager::class.java)?.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    if (command.value > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                    0
                )
                server?.broadcastState(stateOf(playback.playbackState.value))
            }
            C.CMD_SHUFFLE -> if ((command.value == 1L) != playback.playbackState.value.isShuffle) playback.toggleShuffle()
            C.CMD_REPEAT -> playback.setRepeatMode(
                when (command.value) {
                    C.REPEAT_ONE -> RepeatMode.ONE
                    C.REPEAT_ALL -> RepeatMode.ALL
                    else -> RepeatMode.OFF
                }
            )
            C.CMD_RELEASE -> {
                playback.pause()
                server?.broadcastState(stateOf(playback.playbackState.value).copy(active = false))
            }
        }
    }

    private fun runEdit(edit: C.QueueEdit) {
        val tracks = edit.tracks.map { it.toTrack() }
        when (edit.op) {
            C.EDIT_ADD -> if (tracks.isNotEmpty()) playback.addToQueue(tracks)
            C.EDIT_NEXT -> tracks.asReversed().forEach { playback.addNext(it) }
            C.EDIT_REMOVE -> playback.removeFromQueue(edit.index)
            C.EDIT_MOVE -> playback.moveQueueItem(edit.index, edit.to)
            C.EDIT_CLEAR -> playback.clearUpcoming()
        }
    }

    /** The music moves to this phone. If it was controlling another device, it stops doing so. */
    private fun receiveTransfer(transfer: C.Transfer) {
        remote?.let { link ->
            // First: still following, the player would send this back to the device it comes from.
            unfollow()
            link.closeQuietly()
        }
        playback.playHandedOver(transfer.queue.map { it.toTrack() }, transfer.index, transfer.positionMs, transfer.playing)
    }

    /** What the controllers were last told, to send only real changes, not every position tick. */
    private data class Sent(
        val trackId: String?, val index: Int, val playing: Boolean, val queue: Int, val shuffle: Boolean,
        val repeat: RepeatMode, val duration: Long, val position: Long, val at: Long
    )
    @Volatile private var sent: Sent? = null

    private fun changed(state: PlaybackState): Boolean {
        val now = System.currentTimeMillis()
        val next = Sent(
            state.currentTrack?.id, state.currentIndex, state.isPlaying, state.queue.hashCode(), state.isShuffle,
            state.repeatMode, state.durationMs, state.positionMs, now
        )
        val last = sent
        val expected = last?.let { it.position + if (it.playing) now - it.at else 0 } ?: 0
        val same = last != null && last.copy(position = 0, at = 0) == next.copy(position = 0, at = 0) &&
            kotlin.math.abs(expected - state.positionMs) < 2_000
        if (same) return false
        sent = next
        return true
    }

    private fun stateOf(state: PlaybackState): C.State = C.State(
        deviceId = self.id,
        active = state.currentTrack != null,
        playing = state.isPlaying,
        positionMs = state.positionMs,
        at = System.currentTimeMillis(),
        durationMs = state.durationMs,
        index = state.currentIndex,
        queue = state.queue.map { it.toRef() },
        shuffle = state.isShuffle,
        repeat = when (state.repeatMode) {
            RepeatMode.ONE -> "one"
            RepeatMode.ALL -> "all"
            else -> "off"
        },
        volume = volume()
    )

    // ==========================================
    // This phone as a controller
    // ==========================================

    private class RemoteLink(val device: ConnectDevice, private val onReady: (RemoteLink, Boolean) -> Unit) :
        WebSocketClient(
            URI("ws://${if (':' in device.host) "[${device.host}]" else device.host}:${device.port}"),
            Draft_6455(), null, answerMs.toInt()
        ) {
        init {
            connectionLostTimeout = SILENT_SECONDS
        }

        @Volatile var lastState: C.State? = null

        /** This phone's clock when [lastState] arrived: positions are extrapolated from it. */
        @Volatile var receivedAt = 0L
        @Volatile private var quiet = false

        /** Called once with the first state, instead of showing it (resuming after a restart). */
        @Volatile var onFirstState: ((C.State) -> Unit)? = null

        /** The device said no, or is not the one it claims to be. */
        @Volatile var refused = false
            private set

        /** Set while this phone takes the music back: the host answers with a hand-over. */
        @Volatile var onHandOver: ((C.Transfer) -> Unit)? = null
        private val answered = AtomicBoolean()

        /** It spoke: from here on it may just be waiting for its owner's yes. */
        @Volatile private var heard = false
        private var shownPairing: ConnectPairing? = null
        private val mine = C.Ephemeral()
        private var base: ByteArray? = null
        private var hostId: String? = null
        private var pairing = false
        private var hostProved = false
        /** Opened and admitted: only then a closed link counts as a lost device. */
        @Volatile private var admitted = false
        @Volatile private var sealer: C.Sealer? = null
        private var opener: C.Opener? = null

        /** Closes without counting as a lost device (no reconnect). */
        fun closeQuietly() {
            quiet = true
            close()
        }

        /** Nothing came back: the device left, or its app is frozen (the system still takes the call for it). */
        fun giveUpUnlessHeard() {
            if (heard) return
            Log.i(TAG, "'${device.name}' does not answer")
            quiet = true
            // Not close(), which waits for the other end.
            closeConnection(CloseFrame.ABNORMAL_CLOSE, "no answer")
            ready(false)
        }

        private fun refuse() {
            refused = true
            closeQuietly()
            ready(false)
        }

        override fun onOpen(handshake: ServerHandshake) {
            // Let go while it was still connecting, when close() has nothing to close yet.
            if (quiet) return close()
            send(C.encode(C.Hello(self, C.VERSION, mine.public)))
        }

        override fun onMessage(text: String) {
            heard = true
            val decoded = C.decode(text)
            val open = opener
            // An open link only takes encrypted messages, in order; anything else ends it.
            val message = if (open != null) {
                val inner = (decoded as? C.Sealed)?.let(open::open) ?: return close()
                C.decode(inner) ?: return
            } else decoded
            when (message) {
                is C.Challenge -> {
                    if (base != null || open != null) return
                    // The device picked, under the id it announced (a debug-added one has none).
                    if (message.device.id != device.id && !device.id.startsWith("manual-")) {
                        Log.w(TAG, "'${device.name}' answered as another device: link closed")
                        return refuse()
                    }
                    val agreed = mine.agree(message.epk, message.device.id, self.id, false)
                    if (agreed == null) {
                        Log.i(TAG, "'${device.name}' uses an older LFly Connect")
                        return refuse()
                    }
                    base = agreed
                    hostId = message.device.id
                    val key = accountSecret()?.let { C.accountKey(it) }
                    val secret = pairedSecret(message.device.id)
                    // The host proved itself on this link: same account, or paired before.
                    hostProved = (key != null && C.verifyAuth(key, C.ROLE_HOST, agreed, message.acct)) ||
                        (secret != null && C.verifyAuth(secret, C.ROLE_HOST, agreed, message.pair))
                    send(C.encode(C.Proof(key?.let { C.auth(it, C.ROLE_CLIENT, agreed) }, secret?.let { C.auth(it, C.ROLE_CLIENT, agreed) })))
                }
                is C.PairPending -> if (open == null) {
                    val agreed = base ?: return
                    pairing = true
                    // Shown from this phone's own key exchange, never from the wire: a device in the
                    // middle has a different exchange with each end, so the two screens differ.
                    val code = C.pairingCode(agreed)
                    if (code != message.code) Log.w(TAG, "Pairing code from '${device.name}' does not match this link")
                    _pairing.value = ConnectPairing(device.name, code).also { shownPairing = it }
                }
                is C.Welcome -> {
                    if (open != null) return
                    hidePairing()
                    val agreed = base
                    if (!message.accepted || agreed == null) {
                        refuse()
                    } else if (!hostProved && !pairing) {
                        // Accepted without proving itself and without a pairing on its screen:
                        // not the device it claims to be.
                        Log.w(TAG, "'${device.name}' did not prove itself: link closed")
                        refuse()
                    } else {
                        val (s, o) = C.channel(agreed, iAmHost = false)
                        opener = o
                        sealer = s
                        if (pairing) hostId?.let { rememberHost(it, C.pairSecret(agreed)) }
                        admitted = true
                        ready(true)
                    }
                }
                is C.Transfer -> if (open != null) onHandOver?.invoke(message)
                is C.State -> {
                    if (open == null) return
                    receivedAt = System.currentTimeMillis()
                    lastState = message
                    onMain { onRemoteState(this, message) }
                }
                else -> Unit
            }
        }

        override fun onClose(code: Int, reason: String?, remote: Boolean) {
            hidePairing()
            ready(false)
            if (!quiet && admitted) onMain { onRemoteLost(this) }
        }

        /** Only this link's own code: a newer pick may be showing its. */
        private fun hidePairing() {
            shownPairing?.let { _pairing.compareAndSet(it, null) }
        }

        override fun onError(ex: Exception) {
            Log.w(TAG, "Link to '${device.name}': ${ex.message}")
        }

        /** Nothing is sent before the link is open, and then only encrypted, in order. */
        fun send(message: C.Message) = synchronized(this) {
            val s = sealer ?: return@synchronized
            if (isOpen) runCatching { send(s.seal(message)) }
        }

        private fun ready(ok: Boolean) {
            if (answered.compareAndSet(false, true)) onReady(this, ok)
        }
    }

    // ==========================================
    // Identity, trust and helpers
    // ==========================================

    /** The signed-in Google account's sync id: the same on every device of that account. */
    private fun accountSecret(): String? = secretOf(YouTubeAuth.active)

    private fun secretOf(account: YouTubeAccount?): String? = account?.dataSyncId?.substringBefore("||")?.takeIf { it.isNotBlank() }

    private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun deviceId(): String = prefs().getString(KEY_ID, null) ?: UUID.randomUUID().toString().also {
        prefs().edit().putString(KEY_ID, it).apply()
    }

    private fun deviceName(): String =
        Settings.Global.getString(app.contentResolver, "device_name")?.trim()?.takeIf { it.isNotBlank() }
            ?: Build.MODEL

    private fun deviceKind(): String =
        if (app.resources.configuration.smallestScreenWidthDp >= 600 &&
            app.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK != Configuration.UI_MODE_TYPE_TELEVISION
        ) C.KIND_TABLET else C.KIND_PHONE

    private fun secretIn(key: String, id: String): ByteArray? =
        prefs().getStringSet(key, emptySet())!!.firstNotNullOfOrNull { entry ->
            entry.substringBeforeLast('=').takeIf { it == id }?.let { C.unhex(entry.substringAfterLast('=')) }?.takeIf { it.size == 32 }
        }

    private fun putSecret(key: String, id: String, secret: ByteArray) {
        val set = prefs().getStringSet(key, emptySet())!!.filterNot { it.substringBeforeLast('=') == id }.toMutableSet()
        set += "$id=${C.hex(secret)}"
        prefs().edit().putStringSet(key, set).apply()
    }

    /** The secret a device accepted here proves on every link, or null. */
    private fun trustedSecret(id: String) = secretIn(KEY_TRUSTED, id)

    private fun trust(id: String, secret: ByteArray) = putSecret(KEY_TRUSTED, id, secret)

    /** The secret this phone proves to a host that accepted it, or null. */
    private fun pairedSecret(hostId: String) = secretIn(KEY_HOSTS, hostId)

    private fun rememberHost(hostId: String, secret: ByteArray) = putSecret(KEY_HOSTS, hostId, secret)

    private fun volume(): Int {
        val audio = app.getSystemService(AudioManager::class.java) ?: return -1
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
    }

    private fun setVolume(percent: Int) {
        val audio = app.getSystemService(AudioManager::class.java) ?: return
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, (percent.coerceIn(0, 100) * max) / 100, 0) }
    }

    private fun Track.toRef(withStream: Boolean = false) = C.TrackRef(
        id = id, title = title, artist = artist, album = album, durationMs = durationMs,
        coverUrl = coverUrl?.takeIf { it.startsWith("http") }, provider = provider,
        artistId = artistId, albumId = albumId, isVideo = isVideo,
        // A web stream only: a local file path means nothing on another device.
        streamUrl = streamUrl?.takeIf { withStream && it.startsWith("https://") }
    )

    private fun C.TrackRef.toTrack() = Track(
        id = id, title = title, artist = artist, album = album, durationMs = durationMs,
        coverUrl = coverUrl?.takeIf { it.startsWith("https://") || it.startsWith("http://") },
        provider = provider, artistId = artistId, albumId = albumId, isVideo = isVideo,
        streamUrl = streamUrl?.takeIf { it.startsWith("https://") }
    )
}
