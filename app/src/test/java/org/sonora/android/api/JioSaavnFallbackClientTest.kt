package org.sonora.android.api

import org.junit.Assert.assertEquals
import org.junit.Test

class JioSaavnFallbackClientTest {
    @Test
    fun parseRestSongsHandlesValidJsonObject() {
        val client = JioSaavnFallbackClient()
        val method = JioSaavnFallbackClient::class.java.getDeclaredMethod("parseRestSongs", String::class.java)
        method.isAccessible = true
        val payload = """
            {"success":true,"data":{"results":[{
              "id":"s1",
              "name":"Test Song",
              "duration":"210",
              "artists":{"primary":[{"name":"Test Artist"}]},
              "downloadUrl":[{"quality":"320kbps","url":"https://aac.saavncdn.com/test.mp4"}]
            }]}}
        """.trimIndent()
        @Suppress("UNCHECKED_CAST")
        val songs = method.invoke(client, payload) as List<*>
        assertEquals(1, songs.size)
    }
}
