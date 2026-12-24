package org.sonora.android.api.potoken

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import com.google.gson.JsonArray
import com.google.gson.JsonPrimitive
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.sonora.android.api.HttpClientProvider
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * An off-screen [WebView] that runs Google's BotGuard exactly like the YouTube website does, so
 * YouTube hands out real PO tokens (proof of origin) instead of treating the app as a bot and
 * capping playback to the first megabyte on mobile networks.
 *
 * Nothing is displayed: the page (assets/potoken.html) only exists to host the obfuscated BotGuard
 * virtual machine. Lifecycle: [create] loads the page and obtains an integrity token, [mint] uses it
 * to make PO tokens bound to a visitor id or a video id, and the instance is thrown away once
 * [isExpired] (or broken). One integrity token can mint many tokens, and its lifetime is announced
 * by Google itself.
 */
internal class PoTokenWebView private constructor(private val context: Context) : PoTokenGenerator {

    companion object {
        private const val TAG = "PoTokenWebView"
        const val ORIGIN = "https://www.youtube.com"
        const val INTERFACE = "LflyPoToken"
        const val CREATE_URL = "$ORIGIN/api/jnn/v1/Create"
        const val GENERATE_IT_URL = "$ORIGIN/api/jnn/v1/GenerateIT"

        /** Public BotGuard request key and API key used by the YouTube website itself. */
        private const val REQUEST_KEY = "O43z0dpjhgX20SCx4KAo"
        private const val GOOGLE_API_KEY = "AIzaSyDyT5W0Jh49F30Pqqtyfdf7pDLFKLJoAnw"
        const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.3"

        private const val INIT_TIMEOUT_MS = 30_000L
        private const val MINT_TIMEOUT_MS = 8_000L

        /** Renew ten minutes early, never trusting a lifetime shorter than a minute. */
        private const val EXPIRY_MARGIN_SECS = 600L

        private val JSON = "application/json+protobuf".toMediaType()

        /** Builds a generator and waits until it holds a valid integrity token. */
        suspend fun create(context: Context): PoTokenWebView {
            val view = withContext(Dispatchers.Main.immediate) { PoTokenWebView(context) }
            try {
                view.start()
                return view
            } catch (throwable: Throwable) {
                // A WebView that failed half-way still holds a renderer: release it before giving up.
                runCatching { view.close() }
                throw throwable
            }
        }
    }

    private val webView = WebView(context)
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var initContinuation: CancellableContinuation<Unit>? = null
    private val mintContinuations = LinkedHashMap<String, CancellableContinuation<String>>()

    @Volatile private var expiresAtElapsed = 0L
    @Volatile private var broken = false
    private var rendererGone = false

    override fun isExpired(): Boolean =
        broken || (expiresAtElapsed > 0 && SystemClock.elapsedRealtime() > expiresAtElapsed)

    /**
     * Mints a PO token for [identifier] (a visitor id for streaming urls, a video id for player
     * requests) and returns it base64url encoded.
     */
    override suspend fun mint(identifier: String): String = withContext(Dispatchers.Main.immediate) {
        check(!broken) { "PoToken generator is broken" }
        check(expiresAtElapsed > 0) { "PoToken generator is not initialized" }
        withTimeout(MINT_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                mintContinuations[identifier] = continuation
                // Called on any thread; the map belongs to the main one.
                continuation.invokeOnCancellation { main.post { mintContinuations.remove(identifier, continuation) } }
                val script = "mintToken(${quote(identifier)}, ${bytesToUint8Array(identifier.toByteArray())})"
                webView.evaluateJavascript(script, null)
            }
        }
    }

    /** Releases the WebView, whatever became of who asked for it. */
    override suspend fun close() = withContext(NonCancellable + Dispatchers.Main.immediate) {
        runCatching {
            if (!rendererGone) {
                webView.removeJavascriptInterface(INTERFACE)
                webView.loadUrl("about:blank")
                webView.stopLoading()
                // The page itself never browses: drop whatever the renderer cached for it.
                webView.clearCache(true)
            }
            webView.destroy()
        }
        scope.cancel()
    }

    // ---------------------------------------------------------------------------------------------

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure() {
        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.userAgentString = DESKTOP_UA
        settings.blockNetworkLoads = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mediaPlaybackRequiresUserGesture = false
        runCatching { settings.safeBrowsingEnabled = false }

        webView.addJavascriptInterface(Bridge(), INTERFACE)
        webView.webViewClient = object : WebViewClient() {
            /** Android took the page's process back to free memory; without this answer it would close the whole app. */
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                rendererGone = true
                failInitialization(IllegalStateException("The page's process is gone"))
                return true
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                if (message.message().contains("Uncaught")) {
                    Log.w(TAG, "WebView console: ${message.message()} (${message.sourceId()}:${message.lineNumber()})")
                }
                return true
            }
        }
    }

    private suspend fun start() = withContext(Dispatchers.Main.immediate) {
        configure()
        withTimeout(INIT_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                initContinuation = continuation
                continuation.invokeOnCancellation {
                    initContinuation = null
                    broken = true
                    scope.coroutineContext[Job]?.cancelChildren()
                }
                val html = runCatching {
                    context.assets.open("potoken.html").bufferedReader().use { it.readText() }
                }.getOrElse { error ->
                    continuation.resumeWithException(error)
                    return@suspendCancellableCoroutine
                }
                webView.loadDataWithBaseURL(ORIGIN, html, "text/html", "utf-8", null)
            }
        }
    }

    /** Called by the page once the DOM is ready: fetch a challenge and run the VM against it. */
    private fun runChallenge() {
        scope.launch {
            try {
                val raw = postForBody(CREATE_URL, JsonArray().apply { add(REQUEST_KEY) }.toString())
                val challenge = parseChallengeData(raw)
                val interpreter = challenge.interpreterJavaScript.ifBlank {
                    challenge.interpreterUrl?.let { fetchText(it, ORIGIN) }.orEmpty()
                }
                val json = challenge.copy(interpreterJavaScript = interpreter).toJson()
                webView.evaluateJavascript("startBotguard($json)", null)
            } catch (throwable: Throwable) {
                failInitialization(throwable)
            }
        }
    }

    /** Called by the page with the BotGuard snapshot: exchange it for an integrity token. */
    private fun exchangeIntegrityToken(botguardResponse: String) {
        scope.launch {
            try {
                val body = JsonArray().apply {
                    add(REQUEST_KEY)
                    add(botguardResponse)
                }.toString()
                val (bytes, lifetimeSecs) = parseIntegrityTokenData(postForBody(GENERATE_IT_URL, body))
                webView.evaluateJavascript("setIntegrityToken(${bytesToUint8Array(bytes)})") {
                    expiresAtElapsed = SystemClock.elapsedRealtime() +
                        (lifetimeSecs - EXPIRY_MARGIN_SECS).coerceAtLeast(60L) * 1_000L
                    initContinuation?.takeIf { it.isActive }?.resume(Unit)
                    initContinuation = null
                }
            } catch (throwable: Throwable) {
                failInitialization(throwable)
            }
        }
    }

    private fun failInitialization(throwable: Throwable) {
        broken = true
        Log.w(TAG, "BotGuard initialization failed: ${throwable.message}")
        initContinuation?.takeIf { it.isActive }?.resumeWithException(throwable)
        initContinuation = null
        val pending = mintContinuations.values.toList()
        mintContinuations.clear()
        pending.forEach { it.resumeWithException(throwable) }
    }

    private fun completeMint(identifier: String, rawBytes: String) {
        val continuation = mintContinuations.remove(identifier) ?: return
        val bytes = rawBytes.split(',').mapNotNull { it.toIntOrNull()?.toByte() }.toByteArray()
        if (bytes.isEmpty()) {
            continuation.resumeWithException(IllegalStateException("Empty PO token for $identifier"))
            return
        }
        continuation.resume(bytesToBase64Url(bytes))
    }

    private fun failMint(identifier: String, throwable: Throwable) {
        Log.w(TAG, "PO token minting failed for $identifier: ${throwable.message}")
        broken = true
        mintContinuations.remove(identifier)?.resumeWithException(throwable)
    }

    private suspend fun postForBody(url: String, body: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .post(body.toRequestBody(JSON))
            .addHeader("Content-Type", "application/json+protobuf")
            .addHeader("Accept", "application/json")
            .addHeader("x-goog-api-key", GOOGLE_API_KEY)
            .addHeader("x-user-agent", "grpc-web-javascript/0.1")
            .addHeader("User-Agent", DESKTOP_UA)
            .addHeader("Origin", ORIGIN)
            .addHeader("Referer", "$ORIGIN/")
            .build()
        HttpClientProvider.fastClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code} from ${url.substringAfterLast('/')}")
            response.body?.string().orEmpty().also {
                if (it.isBlank()) error("Empty answer from ${url.substringAfterLast('/')}")
            }
        }
    }

    private suspend fun fetchText(path: String, referer: String): String = withContext(Dispatchers.IO) {
        val url = when {
            path.startsWith("//") -> "https:$path"
            path.startsWith("/") -> ORIGIN + path
            else -> path
        }
        val request = Request.Builder()
            .url(url)
            .addHeader("User-Agent", DESKTOP_UA)
            .addHeader("Referer", referer)
            .build()
        HttpClientProvider.fastClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code} for the interpreter")
            response.body?.string().orEmpty()
        }
    }

    private fun quote(value: String): String = JsonPrimitive(value).toString()

    private inner class Bridge {
        @JavascriptInterface
        fun onPageReady() {
            main.post { runChallenge() }
        }

        @JavascriptInterface
        fun onSnapshot(botguardResponse: String) {
            main.post { exchangeIntegrityToken(botguardResponse) }
        }

        @JavascriptInterface
        fun onMinted(identifier: String, rawBytes: String) {
            main.post { completeMint(identifier, rawBytes) }
        }

        @JavascriptInterface
        fun onError(stage: String, identifier: String, message: String) {
            main.post {
                val error = IllegalStateException("$stage: $message")
                if (stage == "mint" && identifier.isNotEmpty()) failMint(identifier, error)
                else failInitialization(error)
            }
        }
    }
}
