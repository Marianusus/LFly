package org.sonora.android.discord

import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Discord's gateway on 127.0.0.1: what it says when it lets a session go. */
class DiscordGatewayTest {
    private val asked = CopyOnWriteArrayList<Int>()

    /** Greets like Discord, then closes with [code] once asked to sign in. */
    private inner class Discord(private val code: Int) : WebSocketServer(InetSocketAddress("127.0.0.1", 0)) {
        val up = CountDownLatch(1)
        override fun onStart() = up.countDown()
        override fun onOpen(socket: WebSocket, handshake: ClientHandshake) =
            socket.send("""{"op":10,"d":{"heartbeat_interval":41250}}""")

        override fun onMessage(socket: WebSocket, message: String) {
            asked += JSONObject(message).getInt("op")
            socket.close(code, "Authentication failed.")
        }

        override fun onClose(socket: WebSocket, code: Int, reason: String?, remote: Boolean) = Unit
        override fun onError(socket: WebSocket?, error: Exception) = Unit
    }

    private var server: Discord? = null
    private var gateway: DiscordGateway? = null

    private fun connect(code: Int, onAuthFailed: () -> Unit) {
        val discord = Discord(code).apply { isReuseAddr = true; start() }.also { server = it }
        assertTrue(discord.up.await(5, TimeUnit.SECONDS))
        gateway = DiscordGateway("token", onAuthFailed, "ws://127.0.0.1:${discord.port}/").also { it.setPresence(JSONObject()) }
    }

    @After
    fun tearDown() {
        gateway?.close()
        server?.stop(500)
    }

    @Test
    fun `a refused token is told, not tried again for ever`() {
        val told = CountDownLatch(1)
        connect(4004) { told.countDown() }
        assertTrue("Discord refused the token and nobody knows", told.await(5, TimeUnit.SECONDS))
        Thread.sleep(2_500)
        assertEquals(listOf(2), asked)
    }

    @Test
    fun `a session let go for another reason is opened again`() {
        var told = false
        connect(4000) { told = true }
        val deadline = System.currentTimeMillis() + 8_000
        while (asked.size < 2 && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertEquals(2, asked.size)
        assertFalse(told)
    }
}
