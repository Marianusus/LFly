package org.sonora.android.chat

import android.util.Base64

/**
 * Checks on media received from other listeners (chat photos, profile photos, Moments, voice
 * notes, cover addresses) before anything decodes, stores or fetches them. Same rules as desktop
 * `lfly-core/src/social/media.rs`. End-to-end messages cannot be inspected by the server, so the
 * receiving phone is the only filter: only real, reasonably sized JPEGs reach Android's image
 * decoders (which pick the format from the bytes, whatever the data URI says).
 */
object MediaGuard {
    const val MAX_JPEG_BYTES = 600_000
    const val MAX_SIDE = 4096
    const val MAX_PIXELS = 16_000_000L
    const val MAX_VOICE_BYTES = 400_000
    private const val JPEG_PREFIX = "data:image/jpeg;base64,"

    /** Width and height from the JPEG frame header, without decoding anything. */
    fun jpegDimensions(b: ByteArray): Pair<Int, Int>? {
        fun u(i: Int) = b[i].toInt() and 0xFF
        if (b.size < 4 || u(0) != 0xFF || u(1) != 0xD8 || u(2) != 0xFF) return null
        var i = 2
        while (i + 4 <= b.size) {
            if (u(i) != 0xFF) return null
            val marker = u(i + 1)
            if (marker == 0xFF) { i += 1; continue }
            if (marker == 0xD8 || marker in 0xD0..0xD7 || marker == 0x01) { i += 2; continue }
            if (marker == 0xD9 || marker == 0xDA) return null
            val len = (u(i + 2) shl 8) or u(i + 3)
            if (len < 2) return null
            val sof = marker in 0xC0..0xC3 || marker in 0xC5..0xC7 || marker in 0xC9..0xCB || marker in 0xCD..0xCF
            if (sof) {
                if (i + 9 > b.size) return null
                val h = (u(i + 5) shl 8) or u(i + 6)
                val w = (u(i + 7) shl 8) or u(i + 8)
                return w to h
            }
            i += 2 + len
        }
        return null
    }

    fun isSafeJpeg(b: ByteArray): Boolean {
        if (b.size > MAX_JPEG_BYTES) return false
        val (w, h) = jpegDimensions(b) ?: return false
        return w in 1..MAX_SIDE && h in 1..MAX_SIDE && w.toLong() * h <= MAX_PIXELS
    }

    /** The bytes of a `data:image/jpeg;base64,` URI when they pass [isSafeJpeg]. */
    fun safeJpeg(dataUri: String): ByteArray? {
        if (!dataUri.startsWith(JPEG_PREFIX) || dataUri.length > MAX_JPEG_BYTES * 4 / 3 + 64) return null
        val bytes = runCatching { Base64.decode(dataUri.substring(JPEG_PREFIX.length), Base64.DEFAULT) }.getOrNull()
            ?: return null
        return bytes.takeIf { isSafeJpeg(it) }
    }

    /** An MP4/M4A container (`ftyp` box first), small enough for a voice note. */
    fun isSafeVoice(b: ByteArray): Boolean =
        b.size in 12..MAX_VOICE_BYTES && b[4] == 'f'.code.toByte() && b[5] == 't'.code.toByte() &&
            b[6] == 'y'.code.toByte() && b[7] == 'p'.code.toByte()

    /** Image hosts of the music and account services LFly uses (same list as desktop). */
    private val IMAGE_HOSTS = listOf(
        "googleusercontent.com", "ggpht.com", "ytimg.com", "dzcdn.net", "resources.tidal.com",
        "scdn.co", "spotifycdn.com", "saavncdn.com", "mzstatic.com", "sndcdn.com",
        "coverartarchive.org", "archive.org", "lastfm.freetls.fastly.net",
    )

    /**
     * An address from someone else that may be loaded: HTTPS on a known image host only, so a
     * friend cannot learn your IP or reach your home network through a cover or a photo.
     */
    fun isAllowedImageUrl(url: String?): Boolean {
        val rest = url?.removePrefix("https://")?.takeIf { it != url } ?: return false
        // A backslash or a space is read as a separator by some parsers and not by others: the
        // host checked here would not be the one contacted.
        if (rest.any { it == '\\' || it <= ' ' }) return false
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if ('@' in authority || '%' in authority) return false
        val host = authority.substringBefore(':').lowercase()
        return IMAGE_HOSTS.any { host == it || host.endsWith(".$it") }
    }

    /** A JPEG data URI (checked again before decoding) or an allowed address. */
    fun isAcceptablePhoto(s: String?): Boolean = s != null && (s.startsWith(JPEG_PREFIX) || isAllowedImageUrl(s))
}
