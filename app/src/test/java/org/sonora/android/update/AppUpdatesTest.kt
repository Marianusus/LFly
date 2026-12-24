package org.sonora.android.update

import android.content.pm.PackageInstaller
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonora.android.R
import java.io.IOException
import java.net.UnknownHostException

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

    @Test
    fun theQuietCheckWaitsButNotForAClockSetBack() {
        val now = 1_700_000_000_000L
        val minute = 60_000L
        assertTrue(AppUpdates.checkIsDue(now, 0L))
        assertFalse(AppUpdates.checkIsDue(now, now - 4 * minute))
        assertTrue(AppUpdates.checkIsDue(now, now - 5 * minute))
        // The last check happened "tomorrow": the clock was wrong then, and must not stop the checks.
        assertTrue(AppUpdates.checkIsDue(now, now + 24 * 60 * minute))
    }

    @Test
    fun sayingNoToAndroidKeepsTheUpdateOnOffer() {
        val update = AppUpdate("2.0", "", "https://dl/a.apk", 1L, "")
        assertEquals(UpdateState.Available(update), AppUpdates.stateAfter(PackageInstaller.STATUS_FAILURE_ABORTED, update))
        assertEquals(UpdateState.Failed(R.string.update_error_space, update), AppUpdates.stateAfter(PackageInstaller.STATUS_FAILURE_STORAGE, update))
        assertEquals(UpdateState.Failed(R.string.update_error_refused, update), AppUpdates.stateAfter(PackageInstaller.STATUS_FAILURE_CONFLICT, update))
    }

    @Test
    fun aFailureSaysWhatToDoAboutIt() {
        val noSpace = IOException("write failed: ENOSPC (No space left on device)")
        assertEquals(R.string.update_error_space, AppUpdates.reasonOf(noSpace, online = true))
        assertEquals(R.string.error_no_connection, AppUpdates.reasonOf(UnknownHostException("api.github.com"), online = true))
        assertEquals(R.string.update_error_later, AppUpdates.reasonOf(IOException("GitHub HTTP 403"), online = true))
    }

    @Test
    fun onlyTheApksOfNewerVersionsAreKept() {
        assertTrue(AppUpdates.isNewer("LFly-1.10.3.apk", "1.10.2.7"))
        assertTrue(AppUpdates.isNewer("LFly-1.10.3.apk.part", "1.10.2.7"))
        assertFalse(AppUpdates.isNewer("LFly-1.10.2.7.apk", "1.10.2.7"))
        assertFalse(AppUpdates.isNewer("LFly-1.9.apk.part", "1.10.2.7"))
        assertFalse(AppUpdates.isNewer("something-else", "1.10.2.7"))
    }
}
