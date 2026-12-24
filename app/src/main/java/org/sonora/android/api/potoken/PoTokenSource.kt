package org.sonora.android.api.potoken

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** What makes the tokens: [PoTokenWebView] in the app. */
internal interface PoTokenGenerator {
    /** Whether it can no longer mint trustworthy tokens. */
    fun isExpired(): Boolean

    /** A token bound to [identifier]: a visitor id for the media urls, a video id for the player requests. */
    suspend fun mint(identifier: String): String

    /** Must be called once the generator is discarded. */
    suspend fun close()
}

/**
 * Owns the single [PoTokenGenerator] of the app: creates it on demand, binds the streaming token to
 * a fresh visitor id, keeps player tokens per video id, and throws the generator away when Google's
 * announced lifetime runs out or something breaks.
 *
 * All of it runs in [scope], never in the song's own coroutine: a generator takes seconds to get
 * ready and songs are skipped. A song waits [WAIT_MS] at most; what comes later is there for the
 * next one, and a song that went away is no failure of BotGuard.
 */
internal class PoTokenSource(
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val visitor: suspend () -> String?,
    private val create: suspend () -> PoTokenGenerator
) {
    companion object {
        private const val TAG = "PoTokenProvider"

        /** The search for a stream has six seconds: half of them are left to the clients without a token. */
        const val WAIT_MS = 3_000L
        const val MAX_FAILURES = 3
        const val PAUSE_MS = 30 * 60_000L

        /** Without a connection it is not BotGuard that does not work here. */
        const val OFFLINE_PAUSE_MS = 2 * 60_000L
    }

    private class Session(val generator: PoTokenGenerator, val visitorData: String, val streamToken: String) {
        /** By video id, newest first; good only while the generator lives. */
        val playerTokens = object : LinkedHashMap<String, String>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > 64
        }
    }

    private val mutex = Mutex()
    private var session: Session? = null
    private var failures = 0

    @Volatile private var pausedUntil = 0L

    /** Tokens for [videoId], or null when BotGuard cannot run, fails, or needs longer than a song can wait. */
    suspend fun tokensFor(videoId: String): PoTokens? {
        if (clock() < pausedUntil) return null
        val awaited = AtomicBoolean(true)
        val tokens = scope.async { make(videoId, awaited) }
        try {
            return withTimeoutOrNull(WAIT_MS) { tokens.await() }
        } finally {
            awaited.set(false)
        }
    }

    /** YouTube refused the visitor [visitorData]: the next tokens belong to a new one. */
    suspend fun invalidate(visitorData: String) {
        scope.launch { mutex.withLock { if (session?.visitorData == visitorData) discard() } }.join()
    }

    /** What failed on the last network is asked again on this one. */
    fun onNetworkChanged() {
        scope.launch {
            mutex.withLock {
                failures = 0
                pausedUntil = 0L
            }
        }
    }

    private suspend fun make(videoId: String, awaited: AtomicBoolean): PoTokens? = mutex.withLock {
        // The song may have gone, or the pause begun, while another one was being served.
        if (!awaited.get() || clock() < pausedUntil) return null
        try {
            val now = ready()
            val player = now.playerTokens[videoId] ?: run {
                if (!awaited.get()) return null
                now.generator.mint(videoId).also { now.playerTokens[videoId] = it }
            }
            failures = 0
            PoTokens(now.visitorData, player, now.streamToken)
        } catch (error: Throwable) {
            currentCoroutineContext().ensureActive()
            failed(error)
            null
        }
    }

    private suspend fun failed(error: Throwable) {
        Log.w(TAG, "PO token unavailable: ${error.message}")
        discard()
        if (++failures < MAX_FAILURES) return
        val pause = if (error is IOException) OFFLINE_PAUSE_MS else PAUSE_MS
        pausedUntil = clock() + pause
        Log.w(TAG, "BotGuard keeps failing: pausing PO tokens for ${pause / 60_000} minutes")
    }

    /** A generator, its visitor and the visitor's streaming token, ready to mint. */
    private suspend fun ready(): Session {
        session?.let { if (!it.generator.isExpired()) return it }
        discard()
        val visitorData = visitor() ?: error("No visitor id from YouTube")
        val generator = create()
        try {
            // YouTube expects this token to be the very first one of a visitor, before any player
            // token, so the player and the media url stay in the same session.
            return Session(generator, visitorData, generator.mint(visitorData)).also { session = it }
        } catch (error: Throwable) {
            runCatching { generator.close() }
            throw error
        }
    }

    private suspend fun discard() {
        val old = session ?: return
        session = null
        runCatching { old.generator.close() }
    }
}
