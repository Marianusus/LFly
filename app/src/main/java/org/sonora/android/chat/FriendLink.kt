package org.sonora.android.chat

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * What the profile QR code holds: lfly://friend?code=K7M2QX9P&name=Ana. LFly's own scanner reads
 * it back to add the friend by their code, with their name already filled in.
 */
object FriendLink {
    private const val PREFIX = "lfly://friend"

    fun toUri(code: String, name: String?): String {
        val clean = code.filter { it.isLetterOrDigit() }.uppercase()
        val nick = name?.trim()?.takeIf { it.isNotEmpty() }?.let { "&name=" + URLEncoder.encode(it, "UTF-8") } ?: ""
        return "$PREFIX?code=$clean$nick"
    }

    /** (code, name) from a scanned link, or a bare friend code typed or scanned; null otherwise. */
    fun parse(raw: String?): Pair<String, String?>? {
        val value = raw?.trim().orEmpty()
        if (value.startsWith(PREFIX, ignoreCase = true)) {
            val code = Regex("[?&]code=([^&]+)").find(value)?.groupValues?.get(1) ?: return null
            val name = Regex("[?&]name=([^&]+)").find(value)?.groupValues?.get(1)
                ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
            val normalized = LocalChatStore.normalizeFriendCode(code)
            return if (normalized.length == 9) normalized to name else null
        }
        val normalized = LocalChatStore.normalizeFriendCode(value)
        return if (normalized.length == 9 && value.count { it.isLetterOrDigit() } == 8) normalized to null else null
    }
}
