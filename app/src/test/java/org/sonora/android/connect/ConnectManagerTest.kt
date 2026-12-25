package org.sonora.android.connect

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.java_websocket.WebSocket
import org.java_websocket.WebSocketImpl
import org.java_websocket.client.WebSocketClient
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.handshake.ServerHandshake
import org.java_websocket.server.WebSocketServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.sonora.android.api.Track
import org.sonora.android.auth.YouTubeAccount
import org.sonora.android.auth.YouTubeAuth
import org.sonora.android.playback.TestPlayback
import org.sonora.android.playback.TestPlayback.Companion.setField
import org.sonora.android.playback.TestPlayback.Companion.song
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.channels.SelectionKey
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.sonora.connect.ConnectProtocol as C

private const val SECRET = "12345678901234567890"

private fun ref(track: Track) = C.TrackRef(track.id, track.title, track.artist, durationMs = track.durationMs, provider = track.provider)

/** Another LFly the phone can pick, speaking the protocol from the host's side as the desktop app does. */
private class OtherDevice(val id: String, private val owner: Owner = Owner.SAME) : WebSocketServer(InetSocketAddress("127.0.0.1", 0)) {
    enum class Owner { SAME, REFUSES, SAYS_YES_LATER }

    private class Link(val mine: C.Ephemeral = C.Ephemeral()) {
        @Volatile var base: ByteArray? = null
        @Volatile var sealer: C.Sealer? = null
        @Volatile var opener: C.Opener? = null
    }

    private val up = CountDownLatch(1)
    private val links = ConcurrentHashMap<WebSocket, Link>()

    /** What the phone sent once it was let in. */
    val got = CopyOnWriteArrayList<C.Message>()

    @Volatile var state = playing(emptyList(), 0, 0L, playing = false)

    val device get() = ConnectDevice(id, id, C.KIND_DESKTOP, true, "127.0.0.1", port)
    val connected get() = links.values.count { it.sealer != null }

    init {
        isReuseAddr = true
        start()
        assertTrue(up.await(5, TimeUnit.SECONDS))
    }

    fun playing(songs: List<Track>, index: Int, positionMs: Long, playing: Boolean = true) = C.State(
        deviceId = id, active = songs.isNotEmpty(), playing = playing, positionMs = positionMs, at = 0L,
        durationMs = 200_000L, index = index, queue = songs.map(::ref)
    )

    fun say(message: C.Message) = links.forEach { (conn, link) -> link.sealer?.let { say(conn, it.seal(message)) } }

    private fun say(conn: WebSocket, message: C.Message) = say(conn, C.encode(message))

    private fun say(conn: WebSocket, text: String) = deliver(conn, text, CoroutineScope(Dispatchers.IO))

    /** Its owner accepts whoever waits. */
    fun accept() = links.forEach { (conn, link) -> if (link.base != null && link.sealer == null) admit(conn, link) }

    private fun admit(conn: WebSocket, link: Link) {
        val (sealer, opener) = C.channel(link.base!!, iAmHost = true)
        link.opener = opener
        say(conn, C.Welcome(true))
        say(conn, sealer.seal(state))
        link.sealer = sealer
    }

    override fun onStart() = up.countDown()
    override fun onOpen(conn: WebSocket, handshake: ClientHandshake) { links[conn] = Link() }
    override fun onClose(conn: WebSocket, code: Int, reason: String?, remote: Boolean) { links.remove(conn) }
    override fun onError(conn: WebSocket?, ex: Exception) = Unit

    override fun onMessage(conn: WebSocket, text: String) {
        val link = links[conn] ?: return
        val opener = link.opener
        when (val message = if (opener == null) C.decode(text) else C.decode(opener.open(C.decode(text) as C.Sealed)!!)) {
            is C.Hello -> {
                val base = link.mine.agree(message.epk, id, message.device.id, true)!!
                link.base = base
                val proof = C.auth(C.accountKey(SECRET), C.ROLE_HOST, base).takeIf { owner == Owner.SAME }
                say(conn, C.Challenge(C.Device(id, id, C.KIND_DESKTOP), C.newNonce(), link.mine.public, proof))
            }
            is C.Proof -> when (owner) {
                Owner.SAME -> admit(conn, link)
                Owner.REFUSES -> say(conn, C.Welcome(false))
                Owner.SAYS_YES_LATER -> say(conn, C.PairPending(C.pairingCode(link.base!!)))
            }
            null -> Unit
            else -> {
                got += message
                // The music goes back to the phone: everything it needs, then silence here.
                if (message == C.Command(C.CMD_RELEASE) && state.queue.isNotEmpty()) {
                    say(C.Transfer(state.queue, state.index, state.positionMs, state.playing, id))
                }
            }
        }
    }
}

/** Another LFly controlling this phone. */
private class OtherRemote(private val id: String, port: Int) : WebSocketClient(URI("ws://127.0.0.1:$port")) {
    private val mine = C.Ephemeral()
    private var base: ByteArray? = null
    private var opener: C.Opener? = null
    private var sealer: C.Sealer? = null
    private val admitted = CountDownLatch(1)
    val got = CopyOnWriteArrayList<C.Message>()

    init {
        connect()
        assertTrue("let in", admitted.await(5, TimeUnit.SECONDS))
    }

    fun say(message: C.Message) = send(sealer!!.seal(message))

    override fun onOpen(handshake: ServerHandshake) = send(C.encode(C.Hello(C.Device(id, id, C.KIND_DESKTOP), C.VERSION, mine.public)))
    override fun onClose(code: Int, reason: String?, remote: Boolean) = Unit
    override fun onError(ex: Exception) = Unit

    override fun onMessage(text: String) {
        val open = opener
        when (val message = if (open == null) C.decode(text) else C.decode(open.open(C.decode(text) as C.Sealed)!!)) {
            is C.Challenge -> {
                base = mine.agree(message.epk, message.device.id, id, false)
                send(C.encode(C.Proof(C.auth(C.accountKey(SECRET), C.ROLE_CLIENT, base!!))))
            }
            is C.Welcome -> {
                val (s, o) = C.channel(base!!, iAmHost = false)
                sealer = s
                opener = o
                admitted.countDown()
            }
            null -> Unit
            else -> got += message
        }
    }
}

/** A server's link on which the library forgets to write the next message, as it can when two come together. */
private class ForgetfulKey(private val key: SelectionKey) : SelectionKey() {
    private var forgets = true
    override fun interestOps(ops: Int): SelectionKey {
        if (forgets && ops and OP_WRITE != 0) forgets = false else key.interestOps(ops)
        return this
    }
    override fun interestOps() = key.interestOps()
    override fun readyOps() = key.readyOps()
    override fun channel() = key.channel()
    override fun selector() = key.selector()
    override fun isValid() = key.isValid
    override fun cancel() = key.cancel()
}

/** This phone among other devices: the real [ConnectManager] and player, and stand-ins on this machine's own network. */
class ConnectManagerTest {

    private val play = TestPlayback()
    private val manager = play.manager
    private val player = play.player
    private val others = ArrayList<OtherDevice>()
    private val queue = listOf(song(1), song(2), song(3))

    private fun other(id: String, owner: OtherDevice.Owner = OtherDevice.Owner.SAME) = OtherDevice(id, owner).also { others += it }

    private fun call(name: String, vararg args: Pair<Class<*>, Any?>) =
        ConnectManager::class.java.getDeclaredMethod(name, *args.map { it.first }.toTypedArray())
            .apply { isAccessible = true }.invoke(ConnectManager, *args.map { it.second }.toTypedArray())

    private fun field(name: String): Any? = ConnectManager::class.java.getDeclaredField(name).apply { isAccessible = true }.get(ConnectManager)

    @Before
    fun setUp() {
        YouTubeAuth.active = YouTubeAccount(id = "me", cookie = "", dataSyncId = SECRET)
        setField(ConnectManager, ConnectManager::class.java, "app", play.context)
        setField(ConnectManager, ConnectManager::class.java, "playback", manager)
        setField(ConnectManager, ConnectManager::class.java, "self", C.Device("phone", "Phone", C.KIND_PHONE, C.ownerTag(SECRET)))
        ConnectManager.answerMs = 1_500L
        ConnectManager.retryMs = 100L
    }

    @After
    fun tearDown() {
        play.onMain {
            call("cancelOpening")
            call("unfollow")
        }
        (field("server") as WebSocketServer?)?.stop(100)
        setField(ConnectManager, ConnectManager::class.java, "server", null)
        setField(ConnectManager, ConnectManager::class.java, "port", 0)
        others.forEach { it.stop(100) }
        // A link closing after the test would look for a main thread that is gone.
        waitUntil("the links end") { Thread.getAllStackTraces().keys.none { it.isAlive && it.name.startsWith("WebSocket") } }
        ConnectManager.answerMs = 6_000L
        ConnectManager.retryMs = 1_500L
        YouTubeAuth.active = null
        play.close()
    }

    private fun waitUntil(what: String, condition: () -> Boolean) = play.waitUntil(what, condition = condition)

    private fun following() = ConnectManager.following.value?.id

    private fun follow(other: OtherDevice) {
        ConnectManager.playOn(other.device)
        waitUntil("following ${other.id}") { following() == other.id && other.connected == 1 }
    }

    /** Another device of the account takes control of this phone. */
    private fun remote(id: String): OtherRemote {
        call("startServer")
        waitUntil("this phone listens") { field("port") != 0 }
        return OtherRemote(id, field("port") as Int)
    }

    private fun startHere(n: Int = 1) {
        play.onMain { manager.playQueue(queue) }
        waitUntil("the first plays here") { player.heard.size == n }
    }

    @Test
    fun `the music goes to the device picked and this phone falls silent`() {
        val pc = other("pc")
        startHere()

        follow(pc)
        waitUntil("the music arrives there") { pc.got.isNotEmpty() }

        val moved = pc.got.single() as C.Transfer
        assertEquals(queue.map { it.id }, moved.queue.map { it.id })
        assertTrue(moved.playing)
        assertFalse(player.playWhenReady)

        play.onMain { manager.playNext() }
        waitUntil("next goes there") { pc.got.last() == C.Command(C.CMD_NEXT) }
        assertEquals(1, player.heard.size)
    }

    @Test
    fun `music moved here from the device this phone controls plays here`() {
        val pc = other("pc")
        pc.state = pc.playing(queue, 0, 10_000L)
        follow(pc)

        remote("pc").say(C.Transfer(queue.map(::ref), 1, 42_000L, true, "pc"))

        waitUntil("it plays here") { player.heard.isNotEmpty() }
        assertEquals(listOf("${song(2).id} at 42000"), player.heard)
        assertNull(following())
        assertFalse("nothing goes back there", pc.got.any { it is C.Command && it.action == C.CMD_SKIP_TO })
    }

    @Test
    fun `a device that says no leaves this phone in control of the one before`() {
        val pc = other("pc")
        pc.state = pc.playing(queue, 1, 30_000L)
        follow(pc)
        val tv = other("tv", OtherDevice.Owner.REFUSES)

        ConnectManager.playOn(tv.device)
        waitUntil("it said no") { ConnectManager.failure.value != null }

        assertEquals(ConnectFailure("tv", refused = true), ConnectManager.failure.value)
        assertNull(ConnectManager.connecting.value)
        assertEquals("pc", following())
        play.onMain { manager.pause() }
        waitUntil("pause goes to the one before") { C.Command(C.CMD_PAUSE) in pc.got }

        pc.state = pc.playing(queue, 1, 31_000L)
        ConnectManager.playHere()
        waitUntil("the music comes back") { player.heard.isNotEmpty() }
        assertEquals(listOf("${song(2).id} at 31000"), player.heard)
    }

    @Test
    fun `a device that never answers is given up and the music stays here`() {
        startHere()
        // Its system takes the call; the app behind is frozen.
        ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { frozen ->
            ConnectManager.playOn(ConnectDevice("frozen", "frozen", C.KIND_PHONE, true, "127.0.0.1", frozen.localPort))
            waitUntil("the wait starts") { ConnectManager.connecting.value == "frozen" }
            waitUntil("the wait ends") { ConnectManager.connecting.value == null }
        }
        assertEquals(ConnectFailure("frozen", refused = false), ConnectManager.failure.value)
        assertNull(following())
        assertTrue(player.playing)
    }

    @Test
    fun `what moves is what plays when the other device says yes`() {
        val tv = other("tv", OtherDevice.Owner.SAYS_YES_LATER)
        startHere()
        ConnectManager.playOn(tv.device)
        waitUntil("the code is shown") { ConnectManager.pairing.value != null }
        play.onMain { manager.playNext() }
        waitUntil("the second plays meanwhile") { player.heard.size == 2 }

        tv.accept()
        waitUntil("the music arrives there") { tv.got.isNotEmpty() }

        assertEquals(1, (tv.got.first() as C.Transfer).index)
        assertNull(ConnectManager.pairing.value)
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `another pick takes the place of one still waiting for its owner`() {
        val tv = other("tv", OtherDevice.Owner.SAYS_YES_LATER)
        val pc = other("pc")
        startHere()
        ConnectManager.playOn(tv.device)
        waitUntil("the code is shown") { ConnectManager.pairing.value != null }

        follow(pc)
        waitUntil("the code goes away") { ConnectManager.pairing.value == null }
        tv.accept()
        Thread.sleep(200)

        assertEquals("pc", following())
        assertEquals(emptyList<C.Message>(), tv.got)
        assertTrue(pc.got.single() is C.Transfer)
    }

    @Test
    fun `a song still being found here plays there`() {
        val pc = other("pc")
        play.slow[song(1).id] = CompletableDeferred()
        play.onMain { manager.playQueue(queue) }

        follow(pc)
        waitUntil("the music arrives there") { pc.got.isNotEmpty() }
        play.slow.getValue(song(1).id).complete(Unit)
        Thread.sleep(200)

        assertTrue((pc.got.single() as C.Transfer).playing)
        assertEquals("and not here too", emptyList<String>(), player.heard)
    }

    @Test
    fun `music the followed device passes on to another one plays on there`() {
        val pc = other("pc")
        val tv = other("tv")
        pc.state = pc.playing(queue, 1, 30_000L)
        tv.state = tv.playing(queue, 1, 30_500L)
        follow(pc)
        @Suppress("UNCHECKED_CAST")
        (field("_devices") as MutableStateFlow<List<ConnectDevice>>).value = listOf(pc.device, tv.device)

        pc.say(pc.playing(queue, 1, 30_400L, playing = false).copy(active = false, handedTo = "tv"))
        waitUntil("following the other one") { following() == "tv" }
        waitUntil("its state is shown") { manager.playbackState.value.positionMs >= 30_500L && manager.playbackState.value.isPlaying }

        assertEquals("nothing is moved twice", emptyList<C.Message>(), tv.got)
        assertEquals(emptyList<C.Message>(), pc.got)
        waitUntil("the first link is closed") { pc.connected == 0 }
    }

    @Test
    fun `back on this phone while the link is down the music goes on from where it was`() {
        val pc = other("pc")
        pc.state = pc.playing(queue, 1, 60_000L)
        follow(pc)
        waitUntil("its state is shown") { manager.playbackState.value.isPlaying }
        ConnectManager.retryMs = 700L

        pc.stop(0)
        Thread.sleep(1_000)
        assertEquals("still trying", "pc", following())
        ConnectManager.playHere()
        waitUntil("it plays here") { player.heard.isNotEmpty() }

        val (id, at) = player.heard.single().split(" at ")
        assertEquals(song(2).id, id)
        assertTrue("from $at", at.toLong() in 60_000L..70_000L)
    }

    @Test
    fun `a device that is gone for good leaves its song here, paused`() {
        val pc = other("pc")
        startHere()
        follow(pc)
        pc.say(pc.playing(queue, 2, 60_000L))
        waitUntil("the third plays there") { manager.playbackState.value.currentTrack?.id == song(3).id }

        pc.stop(0)
        waitUntil("given up") { following() == null }
        waitUntil("its song gets ready here") { player.item?.mediaId == song(3).id }
        Thread.sleep(100)
        assertEquals("nothing starts by itself", 1, player.heard.size)

        play.onMain { manager.play() }
        waitUntil("play goes on with it") { player.heard.size == 2 }
        val (id, at) = player.heard.last().split(" at ")
        assertEquals(song(3).id, id)
        assertTrue("from $at", at.toLong() in 60_000L..70_000L)
    }

    @Test
    fun `a link that comes back goes on as before`() {
        val pc = other("pc")
        pc.state = pc.playing(queue, 1, 60_000L)
        follow(pc)
        ConnectManager.retryMs = 300L

        pc.connections.toList().forEach { it.closeConnection(1006, "Wi-Fi gone") }
        waitUntil("the link is down") { pc.connected == 0 }
        waitUntil("it is back") { pc.connected == 1 }
        Thread.sleep(100)
        play.onMain { manager.pause() }

        waitUntil("commands arrive again") { C.Command(C.CMD_PAUSE) in pc.got }
        assertEquals("pc", following())
    }

    @Test
    fun `the last device found again shows what it plays`() {
        val pc = other("pc")
        pc.state = pc.playing(queue, 1, 60_000L)

        play.onMain { call("resume", ConnectDevice::class.java to pc.device) }

        waitUntil("its song is shown") { manager.playbackState.value.currentTrack?.id == song(2).id }
        assertEquals("pc", following())
        assertEquals("nothing is moved", emptyList<C.Message>(), pc.got)
    }

    @Test
    fun `the last device found again leaves alone the music started here meanwhile`() {
        val pc = other("pc")
        pc.state = pc.playing(listOf(song(8), song(9)), 1, 60_000L)
        startHere()

        play.onMain { call("resume", ConnectDevice::class.java to pc.device) }
        waitUntil("it answers") { pc.connected == 1 }
        waitUntil("it is let go") { pc.connected == 0 }

        assertNull(following())
        assertEquals(song(1).id, manager.playbackState.value.currentTrack?.id)
        assertTrue(player.playing)
    }

    @Test
    fun `whoever controls this phone sees the music leave it`() {
        val pc = other("pc")
        startHere()
        val tablet = remote("tablet")
        fun shown() = tablet.got.filterIsInstance<C.State>().lastOrNull()
        waitUntil("the tablet sees it play") { shown()?.playing == true }

        follow(pc)

        waitUntil("the tablet sees it stop") { shown()?.playing == false }
    }

    @Test
    fun `a message the library leaves behind still arrives`() {
        val tablet = remote("tablet")
        waitUntil("the tablet hears how things are") { tablet.got.size == 1 }
        val link = (field("server") as WebSocketServer).connections.single() as WebSocketImpl
        link.selectionKey = ForgetfulKey(link.selectionKey)

        tablet.say(C.Command(C.CMD_VOLUME, 30))

        waitUntil("the tablet hears of the volume") { tablet.got.size == 2 }
    }

    @Test
    fun `a new account is another owner, and lets the devices of the old one go`() {
        val tablet = remote("tablet")
        @Suppress("UNCHECKED_CAST")
        val devices = field("_devices") as MutableStateFlow<List<ConnectDevice>>
        @Suppress("UNCHECKED_CAST")
        val owners = field("owners") as MutableMap<String, String>
        devices.value = listOf(ConnectDevice("mine", "mine", C.KIND_DESKTOP, true, "127.0.0.1", 1), ConnectDevice("theirs", "theirs", C.KIND_DESKTOP, false, "127.0.0.1", 2))
        owners["mine"] = C.ownerTag(SECRET)
        owners["theirs"] = C.ownerTag("another")

        call("onAccount", String::class.java to "another")

        assertEquals(listOf(false, true), devices.value.map { it.sameAccount })
        assertEquals(C.ownerTag("another"), (field("self") as C.Device).owner)
        waitUntil("the old account's device is let go") { !tablet.isOpen }

        call("onAccount", String::class.java to null)
        assertEquals(listOf(false, false), devices.value.map { it.sameAccount })
        assertNull((field("self") as C.Device).owner)
        devices.value = emptyList()
        owners.clear()
    }
}
