package org.sonora.android.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaGuardTest {
    private fun jpeg(w: Int, h: Int): ByteArray {
        val v = mutableListOf(0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10)
        repeat(14) { v += 0 }
        v += listOf(0xFF, 0xC0, 0x00, 0x11, 0x08, h shr 8, h and 0xFF, w shr 8, w and 0xFF)
        repeat(10) { v += 0 }
        v += listOf(0xFF, 0xD9)
        return ByteArray(v.size) { v[it].toByte() }
    }

    @Test
    fun jpegOnly() {
        assertEquals(640 to 480, MediaGuard.jpegDimensions(jpeg(640, 480)))
        assertTrue(MediaGuard.isSafeJpeg(jpeg(640, 480)))
        assertFalse(MediaGuard.isSafeJpeg(jpeg(60000, 60000)))
        assertFalse(MediaGuard.isSafeJpeg("RIFF....WEBPVP8 ".toByteArray()))
        assertFalse(MediaGuard.isSafeJpeg(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())))
    }

    @Test
    fun voiceAndUrls() {
        assertTrue(MediaGuard.isSafeVoice("\u0000\u0000\u0000\u0018ftypM4A \u0000\u0000\u0000\u0000".toByteArray()))
        assertFalse(MediaGuard.isSafeVoice("#EXTM3U\nhttp://x".toByteArray()))
        assertTrue(MediaGuard.isAllowedImageUrl("https://i.ytimg.com/vi/x/hq.jpg"))
        assertTrue(MediaGuard.isAllowedImageUrl("https://lh3.googleusercontent.com/a/b"))
        assertFalse(MediaGuard.isAllowedImageUrl("http://i.ytimg.com/x"))
        assertFalse(MediaGuard.isAllowedImageUrl("https://evil.com/i.ytimg.com"))
        assertFalse(MediaGuard.isAllowedImageUrl("https://i.ytimg.com@evil.com/x"))
        assertFalse(MediaGuard.isAllowedImageUrl("https://192.168.0.1/x"))
        assertFalse(MediaGuard.isAllowedImageUrl("https://notytimg.com/x"))
        assertFalse(MediaGuard.isAllowedImageUrl("file:///sdcard/x.jpg"))
        assertFalse(MediaGuard.isAllowedImageUrl("https://evil.com\\.ytimg.com/x"))
        assertFalse(MediaGuard.isAllowedImageUrl("https://evil.com%2f.ytimg.com/x"))
        assertFalse(MediaGuard.isAllowedImageUrl("https://evil.com .ytimg.com/x"))
    }
}
