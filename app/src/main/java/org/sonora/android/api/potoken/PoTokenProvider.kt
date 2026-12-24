package org.sonora.android.api.potoken

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.sonora.android.api.HttpClientProvider

/**
 * The two tokens a stream needs: the visitor id they belong to, the video-bound token for the
 * `/player` request and the visitor-bound token appended to the media url. YouTube accepts the
 * media url only when `pot` matches the visitor that asked for the player.
 */
data class PoTokens(
    val visitorData: String,
    val playerToken: String,
    val streamToken: String
)

/**
 * The app's PO tokens, made by a hidden page ([PoTokenWebView]) that [PoTokenSource] looks after.
 *
 * Everything is best effort: without a WebView, or when BotGuard misbehaves, callers get `null`
 * and the app keeps using the clients that work without a token.
 */
object PoTokenProvider {

    private const val VISITOR_URL = "https://www.youtube.com/sw.js_data"
    private val VISITOR_REGEX = Regex("\"(Cg[A-Za-z0-9%_+=-]{20,})\"")

    @Volatile private var source: PoTokenSource? = null

    /** Called once from [org.sonora.android.SonoraApp] with the application context. */
    fun init(context: Context) {
        val app = context.applicationContext
        source = PoTokenSource(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            clock = SystemClock::elapsedRealtime,
            visitor = ::fetchVisitorData,
            create = { PoTokenWebView.create(app) }
        )
    }

    /** Tokens for [videoId], or null when BotGuard cannot run or fails, or the song has waited enough. */
    suspend fun tokensFor(videoId: String): PoTokens? = source?.tokensFor(videoId)

    /** Throws the generator away when YouTube rejected the visitor [visitorData] it works for. */
    suspend fun invalidate(visitorData: String) {
        source?.invalidate(visitorData)
    }

    /** The phone is on another network: what failed on the old one is asked again. */
    fun onNetworkChanged() {
        source?.onNetworkChanged()
    }

    private suspend fun fetchVisitorData(): String? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(VISITOR_URL)
            .addHeader("User-Agent", PoTokenWebView.DESKTOP_UA)
            .build()
        HttpClientProvider.fastClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use null
            VISITOR_REGEX.find(response.body?.string().orEmpty())?.groupValues?.getOrNull(1)
        }
    }
}
