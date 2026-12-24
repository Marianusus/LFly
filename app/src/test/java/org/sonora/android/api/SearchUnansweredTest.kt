package org.sonora.android.api

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Without a connection a search does not find "nothing": it has no answer. */
class SearchUnansweredTest {
    private fun client(answer: () -> String): YouTubeMusicClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(answer().toResponseBody("application/json".toMediaType())).build()
        }.build()
        fun put(target: Any, owner: Class<*>) = owner.getDeclaredField("client").apply { isAccessible = true }.set(target, http)
        val invidious = InvidiousStreamResolver().also { put(it, InvidiousStreamResolver::class.java) }
        return YouTubeMusicClient(invidious).also { put(it, YouTubeMusicClient::class.java) }
    }

    @Test
    fun `songs and videos`() = runBlocking {
        val offline = client { throw IOException("Unable to resolve host") }
        assertTrue(offline.searchTracks("mina").exceptionOrNull() is IOException)
        assertTrue(offline.searchVideos("mina").exceptionOrNull() is IOException)

        val nothing = client { "{}" }
        assertEquals(emptyList<Track>(), nothing.searchTracks("mina").getOrThrow())
        assertEquals(emptyList<Track>(), nothing.searchVideos("mina").getOrThrow())
    }
}
