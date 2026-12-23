package org.sonora.android.api.potoken

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class PoTokenParsingTest {

    private val interpreter = "(function(){window.vm=function(){};})();".repeat(20)

    private fun challengeArray(): JsonArray = JsonArray().apply {
        add("message-id")
        add(JsonArray().apply {
            add(JsonNull.INSTANCE)
            add(interpreter)
        })
        add(JsonArray().apply {
            add(JsonNull.INSTANCE)
            add("//www.google.com/js/bg/abc123.js")
        })
        add("interpreter-hash")
        add("program-bytecode")
        add("vmGlobal")
        add(JsonNull.INSTANCE)
        add("experiments-blob")
    }

    /** The body Google sends: the challenge, base64 encoded with every byte shifted by 97. */
    private fun scramble(challenge: JsonArray): String {
        val shifted = challenge.toString().toByteArray().map { (it - 97).toByte() }.toByteArray()
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(shifted)
        return JsonArray().apply {
            add(JsonNull.INSTANCE)
            add(encoded)
        }.toString()
    }

    @Test
    fun `parses a scrambled Create answer`() {
        val parsed = parseChallengeData(scramble(challengeArray()))

        assertEquals("message-id", parsed.messageId)
        assertEquals("interpreter-hash", parsed.interpreterHash)
        assertEquals("program-bytecode", parsed.program)
        assertEquals("vmGlobal", parsed.globalName)
        assertEquals("experiments-blob", parsed.clientExperimentsStateBlob)
        assertEquals("//www.google.com/js/bg/abc123.js", parsed.interpreterUrl)
        assertTrue(parsed.interpreterJavaScript.startsWith("(function()"))
    }

    @Test
    fun `parses a cleartext Create answer`() {
        val parsed = parseChallengeData(JsonArray().apply { add(challengeArray()) }.toString())

        assertEquals("vmGlobal", parsed.globalName)
        assertEquals("program-bytecode", parsed.program)
    }

    @Test
    fun `json passed to the page keeps every field`() {
        val json = parseChallengeData(scramble(challengeArray())).toJson()

        assertTrue(json.contains("\"globalName\":\"vmGlobal\""))
        assertTrue(json.contains("\"program\":\"program-bytecode\""))
    }

    @Test
    fun `parses the integrity token lifetime`() {
        val body = JsonArray().apply {
            add("AQIDBA")
            add(43_200L)
            add(21_600L)
        }.toString()

        val (bytes, lifetime) = parseIntegrityTokenData(body)

        assertEquals(4, bytes.size)
        assertEquals(43_200L, lifetime)
    }

    @Test
    fun `base64url round trip`() {
        val bytes = ByteArray(130) { (it * 3 and 0xFF).toByte() }

        val encoded = bytesToBase64Url(bytes)

        assertTrue(encoded.none { it == '+' || it == '/' || it == '=' })
        assertTrue(bytes.contentEquals(base64UrlToBytes(encoded)))
    }

    @Test
    fun `integrity token accepts dot padding`() {
        assertTrue(
            base64UrlToBytes("AQI.").contentEquals(byteArrayOf(1, 2))
        )
    }

    @Test
    fun `uint8 array source lists bytes unsigned`() {
        assertEquals("new Uint8Array([1,2,255])", bytesToUint8Array(byteArrayOf(1, 2, -1)))
    }
}
