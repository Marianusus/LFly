package org.sonora.android.api.potoken

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import java.util.Base64

/**
 * The BotGuard challenge, as the Web Anti-Abuse `Create` endpoint returns it: the interpreter
 * script to run, the bytecode program to feed it and the global name the VM registers itself
 * under. `clientExperimentsStateBlob` is echoed back untouched.
 */
internal data class BotguardChallenge(
    val messageId: String,
    val interpreterJavaScript: String,
    val interpreterUrl: String?,
    val interpreterHash: String,
    val program: String,
    val globalName: String,
    val clientExperimentsStateBlob: String?
) {
    fun toJson(): String = JsonParser.parseString("{}").asJsonObject.apply {
        addProperty("messageId", messageId)
        addProperty("interpreterJavascript", interpreterJavaScript)
        addProperty("interpreterHash", interpreterHash)
        addProperty("program", program)
        addProperty("globalName", globalName)
        clientExperimentsStateBlob?.let { addProperty("clientExperimentsStateBlob", it) }
    }.toString()
}

/**
 * Parses the raw `Create` response. Google may answer in cleartext, as `[[challenge]]`, or
 * scrambled, as `[something, "<base64>"]`: the scrambled body is base64-decoded and each byte is
 * shifted by 97 before it becomes the challenge array again.
 */
internal fun parseChallengeData(raw: String): BotguardChallenge {
    val root = JsonParser.parseString(raw).asJsonArray
    val challenge: JsonArray = if (root.size() > 1 && root[1].isJsonPrimitive && root[1].asJsonPrimitive.isString) {
        JsonParser.parseString(descramble(root[1].asString)).asJsonArray
    } else {
        root[0].asJsonArray
    }

    fun stringAt(index: Int): String? =
        challenge.at(index)?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive?.asString

    // The interpreter and its url are wrapped in arrays of mixed values: the script is the only
    // string, the url the only one that starts with // or https.
    fun stringsAt(index: Int): List<String> =
        challenge.at(index)?.takeIf { it.isJsonArray }?.asJsonArray
            ?.mapNotNull { element -> element.takeIf { it.isJsonPrimitive }?.asJsonPrimitive?.asString }
            .orEmpty()

    val interpreterJavaScript = stringsAt(1).maxByOrNull { it.length }.orEmpty()
    val interpreterUrl = stringsAt(2).firstOrNull { it.startsWith("//") || it.startsWith("https://") }
    val program = stringAt(4) ?: error("BotGuard challenge without program")
    val globalName = stringAt(5) ?: error("BotGuard challenge without global name")

    return BotguardChallenge(
        messageId = stringAt(0) ?: "",
        interpreterJavaScript = interpreterJavaScript,
        interpreterUrl = interpreterUrl,
        interpreterHash = stringAt(3) ?: "",
        program = program,
        globalName = globalName,
        clientExperimentsStateBlob = stringAt(7)
    )
}

/** Parses a `GenerateIT` answer into the integrity token bytes and its lifetime in seconds. */
internal fun parseIntegrityTokenData(raw: String): Pair<ByteArray, Long> {
    val root = JsonParser.parseString(raw).asJsonArray
    val token = root.at(0)?.asString ?: error("GenerateIT answer without token")
    val ttl = root.at(1)?.asLong ?: 3600L
    return base64UrlToBytes(token) to ttl
}

/** Decodes the URL-safe, unpadded base64 Google uses (`+`/`-`, `/`/`_`, `.` for padding). */
internal fun base64UrlToBytes(value: String): ByteArray {
    val normalized = value.replace('-', '+').replace('_', '/').replace('.', '=')
    return Base64.getDecoder().decode(normalized)
}

/** Encodes raw PO token bytes the way YouTube expects them in a query string. */
internal fun bytesToBase64Url(bytes: ByteArray): String =
    Base64.getUrlEncoder().encodeToString(bytes).trimEnd('=')

/** Renders bytes as the source of a `new Uint8Array([...])`. */
internal fun bytesToUint8Array(bytes: ByteArray): String =
    "new Uint8Array([" + bytes.joinToString(",") { (it.toInt() and 0xFF).toString() } + "])"

private fun JsonArray.at(index: Int): JsonElement? =
    if (index >= 0 && index < size()) get(index) else null

private fun descramble(scrambled: String): String =
    base64UrlToBytes(scrambled).map { (it + 97).toByte() }.toByteArray().decodeToString()
