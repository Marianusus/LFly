package org.sonora.connect

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File

/**
 * The wire vectors in `connect/fixtures/connect-vectors.json` are shared with the desktop app's Rust
 * tests: both sides must read and write every message and derive every key exactly alike.
 */
class ConnectProtocolVectorsTest {
    private val vectors: JsonObject = JsonParser.parseString(fixture().readText()).asJsonObject

    private fun fixture(): File =
        listOf("../connect/fixtures/connect-vectors.json", "connect/fixtures/connect-vectors.json")
            .map(::File)
            .first { it.isFile }

    @Test
    fun linkSecurityMatchesTheVectors() {
        val c = vectors.getAsJsonObject("crypto")
        fun s(k: String) = c[k].asString
        val key = ConnectProtocol.accountKey(s("accountSecret"))
        assertEquals(s("accountKeyHex"), ConnectProtocol.hex(key))
        assertEquals(s("ownerTag"), ConnectProtocol.ownerTag(s("accountSecret")))
        val host = ConnectProtocol.Ephemeral(ByteArray(32) { 0x11 })
        val client = ConnectProtocol.Ephemeral(ByteArray(32) { 0x22 })
        assertEquals(s("hostEpk"), host.public)
        assertEquals(s("clientEpk"), client.public)
        val base = host.agree(client.public, s("hostId"), s("clientId"), true)!!
        assertEquals(s("base"), ConnectProtocol.hex(base))
        assertEquals(s("base"), ConnectProtocol.hex(client.agree(host.public, s("hostId"), s("clientId"), false)!!))
        assertEquals(s("hostAcct"), ConnectProtocol.auth(key, ConnectProtocol.ROLE_HOST, base))
        assertEquals(s("clientAcct"), ConnectProtocol.auth(key, ConnectProtocol.ROLE_CLIENT, base))
        assertEquals(s("pairSecret"), ConnectProtocol.hex(ConnectProtocol.pairSecret(base)))
        assertEquals(s("pairingCode"), ConnectProtocol.pairingCode(base))
        // Same ciphertext as Rust (the JSON keys may come in another order).
        assertEquals(JsonParser.parseString(s("clientFirstSealed")), JsonParser.parseString(ConnectProtocol.channel(base, false).first.seal(s("frame"))))
        assertEquals(JsonParser.parseString(s("hostFirstSealed")), JsonParser.parseString(ConnectProtocol.channel(base, true).first.seal(s("frame"))))
        // The Rust frames open here, once and in order only.
        val (_, hostOpener) = ConnectProtocol.channel(base, true)
        val sealed = ConnectProtocol.decode(s("clientFirstSealed")) as ConnectProtocol.Sealed
        assertEquals(ConnectProtocol.decode(s("frame")), hostOpener.open(sealed)?.let(ConnectProtocol::decode))
        assertEquals(null, hostOpener.open(sealed))
        // Proofs are role- and link-bound.
        val proof = ConnectProtocol.auth(key, ConnectProtocol.ROLE_CLIENT, base)
        assertTrue(ConnectProtocol.verifyAuth(key, ConnectProtocol.ROLE_CLIENT, base, proof))
        assertFalse(ConnectProtocol.verifyAuth(key, ConnectProtocol.ROLE_HOST, base, proof))
        assertFalse(ConnectProtocol.verifyAuth(key, ConnectProtocol.ROLE_CLIENT, base, null))
        assertEquals(null, host.agree("00".repeat(32), "h", "c", true))
    }

    @Test
    fun everyMessageReadsAndWritesBackTheSame() {
        for (element in vectors.getAsJsonArray("messages")) {
            val text = element.toString()
            val message = ConnectProtocol.decode(text)
            assertNotNull("Not understood: $text", message)
            val written = JsonParser.parseString(ConnectProtocol.encode(message!!))
            assertEquals(element, written)
        }
    }

    @Test
    fun messagesMissingRequiredFieldsAreRefused() {
        assertEquals(null, ConnectProtocol.decode("""{"type":"hello"}"""))
        assertEquals(null, ConnectProtocol.decode("""{"type":"pair_pending"}"""))
        assertEquals(null, ConnectProtocol.decode("""{"type":"challenge","device":{"id":"a"}}"""))
    }

    @Test
    fun unknownMessagesAreIgnored() {
        assertEquals(null, ConnectProtocol.decode("""{"type":"from_the_future","x":1}"""))
    }
}
