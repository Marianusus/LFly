package org.sonora.android.update

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdatesTest {

    private fun release(tag: String, vararg apks: String, draft: Boolean = false, pre: Boolean = false) = """
        {"tag_name":"$tag","draft":$draft,"prerelease":$pre,"body":"**Note** $tag","html_url":"https://github.com/x/$tag",
         "assets":[${apks.joinToString(",") { """{"name":"$it","size":1000,"browser_download_url":"https://dl/$it"}""" }}]}
    """.trimIndent()

    private fun releases(vararg r: String) = JsonParser.parseString("[" + r.joinToString(",") + "]").asJsonArray

    private val list = releases(
        release("desktop-v0.2.0", "LFly-desktop.AppImage"),
        release("v1.10", "LFly-v1.10-arm64.apk", "LFly-v1.10.apk"),
        release("v1.9", "LFly-v1.9-arm64.apk", "LFly-v1.9.apk"),
        release("v2.0", "LFly-v2.0.apk", pre = true),
        release("v1.8.1", "LFly-v1.8.1-arm64.apk", "LFly-v1.8.1.apk"),
    )

    @Test
    fun theNewestPhoneReleaseWinsWithTheApkForThePhone() {
        val arm = AppUpdates.pickUpdate(list, "1.8.1", listOf("arm64-v8a"))!!
        assertEquals("1.10", arm.version)
        assertEquals("https://dl/LFly-v1.10-arm64.apk", arm.apkUrl)
        val other = AppUpdates.pickUpdate(list, "1.8.1", listOf("x86_64"))!!
        assertEquals("https://dl/LFly-v1.10.apk", other.apkUrl)
    }

    @Test
    fun nothingWhenUpToDate() {
        assertNull(AppUpdates.pickUpdate(list, "1.10", listOf("arm64-v8a")))
    }

    @Test
    fun versionsCompareByNumber() {
        assertTrue(AppUpdates.compareVersions("1.10", "1.9") > 0)
        assertTrue(AppUpdates.compareVersions("1.8.1", "1.8") > 0)
        assertEquals(0, AppUpdates.compareVersions("1.8", "1.8.0"))
    }
}
