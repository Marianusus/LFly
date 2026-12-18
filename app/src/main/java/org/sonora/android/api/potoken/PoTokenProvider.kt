package org.sonora.android.api.potoken

import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.sonora.android.api.HttpClientProvider
import java.util.Collections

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
 * Owns the single [PoTokenWebView] of the app: creates it on demand, binds the streaming token to a
 * fresh visitor id, caches player tokens per video id, and throws the WebView away when Google's
 * announced lifetime runs out or something breaks.
 *
 * Everything is best effort: without a WebView, or when BotGuard misbehaves, callers get `null`
 * and the app keeps using the clients that work without a token.
 */
object PoTokenProvider {

    private const val TAG = "PoTokenProvider"
    private const val VISITOR_URL = "https://www.youtube.com/sw.js_data"
    private val VISITOR_REGEX = Regex("\"(Cg[A-Za-z0-9%_+=-]{20,})\"")
    private const val RETRY_AFTER_FAILURES_MS = 30 * 60_000L
    private const val MAX_CONSECUTIVE_FAILURES = 3

    @Volatile private var context: Context? = null

    private val mutex = Mutex()

    private var generator: PoTokenWebView? = null
    private var visitorData: String? = null
    private var streamToken: String? = null

    /** Newest tokens first; a token is only reused while its generator lives. */
    private val playerTokens = Collections.synchronizedMap(
        object : LinkedHashMap<String, CachedToken>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedToken>) = size > 64
        }
    )

    private var generation = 0
    private var consecutiveFailures = 0
    private var retryAfterElapsed = 0L

    private data class CachedToken(val token: String, val generation: Int)

    /** Called once from [org.sonora.android.SonoraApp] with the application context. */
    fun init(context: Context) {
        this.context = context.applicationContext
    }

    /** Tokens for [videoId], or null when BotGuard cannot run or fails. */
    suspend fun tokensFor(videoId: String): PoTokens? {
        if (context == null) return null
        if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES &&
            SystemClock.elapsedRealtime() < retryAfterElapsed
        ) {
            return null
        }

        return try {
            mutex.withLock {
                val (view, visitor, streaming) = ensureReady()
                val cached = playerTokens[videoId]
                val player = if (cached != null && cached.generation == generation) {
                    cached.token
                } else {
                    view.mint(videoId).also { playerTokens[videoId] = CachedToken(it, generation) }
                }
                consecutiveFailures = 0
                PoTokens(visitor, player, streaming)
            }
        } catch (throwable: Throwable) {
            Log.w(TAG, "PO token unavailable: ${throwable.message}")
            mutex.withLock {
                discardGenerator()
                consecutiveFailures++
                if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                    retryAfterElapsed = SystemClock.elapsedRealtime() + RETRY_AFTER_FAILURES_MS
                    Log.w(TAG, "BotGuard keeps failing: pausing PO tokens for 30 minutes")
                }
            }
            null
        }
    }

    /** Throws the current generator away, e.g. when YouTube rejected a visitor session. */
    suspend fun invalidate() {
        mutex.withLock { discardGenerator() }
    }

    /** The generator, a visitor id and the visitor-bound streaming token, ready to mint. */
    private suspend fun ensureReady(): Triple<PoTokenWebView, String, String> {
        val current = generator
        val visitor = visitorData
        val streaming = streamToken
        if (current != null && !current.isExpired() && visitor != null && streaming != null) {
            return Triple(current, visitor, streaming)
        }

        discardGenerator()

        val appContext = context ?: error("PoTokenProvider not initialized")
        val freshVisitor = fetchVisitorData() ?: error("No visitor id from YouTube")
        val view = PoTokenWebView.create(appContext)
        try {
            // YouTube expects this token to be the very first one of a visitor, before any player
            // token, so the player and the media url stay in the same session.
            val firstToken = view.mint(freshVisitor)
            generation++
            generator = view
            visitorData = freshVisitor
            streamToken = firstToken
            playerTokens.clear()
            return Triple(view, freshVisitor, firstToken)
        } catch (throwable: Throwable) {
            view.close()
            throw throwable
        }
    }

    private suspend fun discardGenerator() {
        val old = generator ?: return
        generator = null
        visitorData = null
        streamToken = null
        playerTokens.clear()
        runCatching { old.close() }
    }

    private suspend fun fetchVisitorData(): String? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(VISITOR_URL)
                .addHeader("User-Agent", PoTokenWebView.DESKTOP_UA)
                .build()
            HttpClientProvider.fastClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body?.string().orEmpty()
                VISITOR_REGEX.find(body)?.groupValues?.getOrNull(1)
            }
        }.getOrNull()
    }
}
