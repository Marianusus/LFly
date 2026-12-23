package org.sonora.android.update

import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Fetches an update's APK into one file. It is some 90 to 180 MB, and Android freezes an app that is
 * left meanwhile: a connection that drops goes on from the bytes already here (`<name>.part`), now
 * and at the next attempt, instead of starting over.
 */
internal class ApkDownload(
    private val client: OkHttpClient,
    private val attempts: Int = 5,
    private val pause: suspend (failed: Int) -> Unit = { delay(it * 2_000L) },
) {
    /** The server answered, and it was no: asking again gives the same answer. */
    private class Refused(code: Int) : IOException("HTTP $code")

    /** Blocks while it reads: call it off the main thread. [expected] is the size in bytes, 0 if unknown. */
    suspend fun fetch(url: String, target: File, expected: Long, onProgress: (Float) -> Unit) {
        // Whole from an earlier attempt that was not installed.
        if (expected > 0L && target.length() == expected) return
        target.delete()
        val partial = File(target.path + ".part")
        var failed = 0
        var reached = partial.length()
        while (true) {
            try {
                return fetchRest(url, target, partial, expected, onProgress)
            } catch (e: IOException) {
                // One that brought the download further is no failure, however often the connection drops.
                if (partial.length() > reached) {
                    reached = partial.length()
                    failed = 0
                }
                if (e is Refused || ++failed >= attempts) throw e
            }
            pause(failed)
        }
    }

    private fun fetchRest(url: String, target: File, partial: File, expected: Long, onProgress: (Float) -> Unit) {
        val have = partial.length()
        val request = Request.Builder().url(url).header("User-Agent", "LFly-Android")
        if (have > 0L) request.header("Range", "bytes=$have-")
        client.newCall(request.build()).execute().use { response ->
            if (response.code == 416) {
                // Nothing after what is here: it was whole, or it is not this file's beginning.
                if (expected <= 0L || have != expected) {
                    partial.delete()
                    throw IOException("HTTP 416")
                }
                return@use
            }
            if (!response.isSuccessful) {
                if (response.code in 400..499 && response.code != 408 && response.code != 429) throw Refused(response.code)
                throw IOException("HTTP ${response.code}")
            }
            val body = response.body ?: throw IOException("Empty download")
            // A server that ignores the range sends everything again.
            val start = if (response.code == 206) have else 0L
            val total = if (expected > 0L) expected else body.contentLength().let { if (it > 0L) start + it else 0L }
            FileOutputStream(partial, start > 0L).use { output ->
                val buffer = ByteArray(128 * 1024)
                val input = body.byteStream()
                var done = start
                var reported = 0f
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    done += read
                    if (total > 0L) {
                        val progress = (done.toFloat() / total).coerceAtMost(1f)
                        if (progress - reported >= 0.01f) {
                            reported = progress
                            onProgress(progress)
                        }
                    }
                }
            }
        }
        if (expected > 0L && partial.length() != expected) {
            // Shorter: the rest comes at the next attempt. Longer: not the file it should be.
            if (partial.length() > expected) partial.delete()
            throw IOException("Incomplete download")
        }
        if (!partial.renameTo(target)) throw IOException("Cannot save the update")
    }
}
