package org.sonora.android.api

import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.sonora.android.data.NetworkMonitor
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class TranslationStatus {
    IDLE,
    TRANSLATING,
    TRANSLATED,
    SAME_LANGUAGE,
    FAILED,
}

data class TranslationOutcome(
    val lines: List<LyricLine>,
    val status: TranslationStatus,
)

/**
 * Disk cache for translated lyrics, keyed by `lyricsId|fingerprint|targetLang`.
 * Pure JVM (Gson) so it is unit-testable without an Android runtime.
 */
class TranslationCache(private val cacheDir: File?) {

    private val gson = Gson()

    private fun fileFor(key: String): File? {
        val base = cacheDir ?: return null
        val dir = File(base, "translations")
        if (!dir.exists() && !dir.mkdirs()) return null
        return File(dir, "${sha1(key)}.json")
    }

    fun read(key: String): List<LyricLine>? {
        val file = fileFor(key) ?: return null
        if (!file.exists()) return null
        return try {
            val parsed = gson.fromJson(file.readText(), Array<LyricLine>::class.java)?.toList()
                ?: return null
            // Ignore previously poisoned caches where every line had translation = null.
            if (parsed.none { !it.translation.isNullOrBlank() }) {
                runCatching { file.delete() }
                null
            } else {
                parsed
            }
        } catch (_: Exception) {
            null
        }
    }

    fun write(key: String, lines: List<LyricLine>) {
        if (lines.none { !it.translation.isNullOrBlank() }) return
        val file = fileFor(key) ?: return
        try {
            file.writeText(gson.toJson(lines))
        } catch (_: Exception) {
        }
    }

    private fun sha1(input: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

/**
 * Lyrics translator combining fast online translation (instant on first tap, works on mobile data)
 * with on-device ML Kit translation (offline-capable whenever a language model is already installed
 * or when online translation is unavailable).
 * Never throws: on failure returns the original lines unchanged with [TranslationStatus.FAILED].
 */
class TranslationManager(
    cacheDir: File? = null,
    private val online: () -> Boolean = { NetworkMonitor.isOnline.value },
    http: OkHttpClient? = null
) {

    companion object {
        private const val TAG = "TranslationManager"
        private const val MAX_BATCH_CHARS = 1_400

        fun shouldTranslate(detected: String, target: String): Boolean {
            if (detected.isBlank() || target.isBlank()) return false
            if (detected.equals("und", ignoreCase = true)) return false
            return !normalizeLang(detected).equals(normalizeLang(target), ignoreCase = true)
        }

        internal fun normalizeLang(tag: String): String =
            tag.trim().lowercase().substringBefore('-').substringBefore('_')

        /**
         * Splits non-blank line indices into character-bounded batches so each HTTP request stays
         * well under URL length limits while preserving exact 1-to-1 line alignment.
         */
        internal fun buildBatches(lines: List<LyricLine>, maxChars: Int = MAX_BATCH_CHARS): List<List<Int>> {
            val batches = mutableListOf<List<Int>>()
            var current = mutableListOf<Int>()
            var chars = 0
            for (i in lines.indices) {
                val text = lines[i].text.trim()
                if (text.isEmpty()) continue
                val add = text.length + 1
                if (current.isNotEmpty() && chars + add > maxChars) {
                    batches.add(current)
                    current = mutableListOf()
                    chars = 0
                }
                current.add(i)
                chars += add
            }
            if (current.isNotEmpty()) batches.add(current)
            return batches
        }

        /**
         * Parses Google Translate `client=gtx` JSON payload:
         * `[ [ [translatedSegment, originalSegment, ...], ... ], null, "detectedLang", ... ]`
         * Returns `(translatedText, detectedSourceLang)`.
         */
        internal fun parseGtxResponse(body: String): Pair<String, String?>? {
            return try {
                val root = JsonParser.parseString(body).asJsonArray
                val segments = root.get(0).asJsonArray
                val out = StringBuilder()
                for (el in segments) {
                    val seg = el.asJsonArray
                    if (seg.size() > 0 && !seg.get(0).isJsonNull) {
                        out.append(seg.get(0).asString)
                    }
                }
                val detected = if (root.size() > 2 && !root.get(2).isJsonNull && root.get(2).isJsonPrimitive) {
                    root.get(2).asString
                } else {
                    null
                }
                out.toString() to detected
            } catch (_: Exception) {
                null
            }
        }
    }

    private val cache = TranslationCache(cacheDir)
    private val languageIdentifier by lazy { LanguageIdentification.getClient() }
    private val translators = ConcurrentHashMap<String, Translator>()
    private val readyModels = ConcurrentHashMap.newKeySet<String>()
    private val modelManager by lazy { RemoteModelManager.getInstance() }
    private val httpClient by lazy {
        http ?: OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    // Allow downloading ML Kit models on both Wi-Fi and mobile data because the user explicitly
    // asked to translate lyrics.
    private val downloadConditions = DownloadConditions.Builder().build()

    /** Best-effort on-device language identification (BCP-47 tag), or null when undetermined. */
    suspend fun detectLanguage(text: String): String? {
        if (text.isBlank()) return null
        return try {
            languageIdentifier.identifyLanguage(text).awaitResult()?.takeIf { it != "und" }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.w(TAG, "Language identification failed: ${e.message}")
            null
        }
    }

    suspend fun translateLines(
        lyricsId: String,
        lines: List<LyricLine>,
        targetLang: String
    ): List<LyricLine> = translateLinesWithStatus(lyricsId, lines, targetLang).lines

    suspend fun translateLinesWithStatus(
        lyricsId: String,
        lines: List<LyricLine>,
        targetLang: String
    ): TranslationOutcome {
        if (lines.isEmpty() || targetLang.isBlank()) {
            return TranslationOutcome(lines, TranslationStatus.IDLE)
        }
        val normalizedTarget = normalizeLang(targetLang)
        val key = "$lyricsId|${contentFingerprint(lines)}|$normalizedTarget"
        cache.read(key)?.takeIf { it.size == lines.size }?.let { cached ->
            Log.d(TAG, "Cache hit for $lyricsId -> $normalizedTarget")
            // Only the translations: these lines may be timed word by word, and the saved ones not.
            val translated = lines.zip(cached) { line, saved -> line.copy(translation = saved.translation) }
            return TranslationOutcome(translated, TranslationStatus.TRANSLATED)
        }

        val sample = lines.asSequence()
            .map { it.text }
            .filter { it.isNotBlank() }
            .take(40)
            .joinToString(" ")
        if (sample.isBlank()) {
            return TranslationOutcome(lines, TranslationStatus.IDLE)
        }

        // Best-effort local language check (fast, offline). If ML Kit already recognizes the song
        // as being in the target language, skip translation cleanly.
        val detectedLocal = detectLanguage(sample)
        if (detectedLocal != null && !shouldTranslate(detectedLocal, normalizedTarget)) {
            Log.d(TAG, "Skipping translation: detected=$detectedLocal matches target=$normalizedTarget")
            return TranslationOutcome(lines, TranslationStatus.SAME_LANGUAGE)
        }

        // 1. If ML Kit already has the source & target models downloaded locally, translate
        //    on-device with zero network latency (works 100% offline too).
        val localSource = detectedLocal?.let { TranslateLanguage.fromLanguageTag(it) }
        val localTarget = TranslateLanguage.fromLanguageTag(normalizedTarget)
        if (localSource != null && localTarget != null && localSource != localTarget) {
            val downloaded = downloadedLanguages().toSet()
            if (localSource in downloaded && localTarget in downloaded) {
                val mlResult = translateWithMlKit(lines, localSource, localTarget, allowDownload = false)
                if (mlResult != null) {
                    cache.write(key, mlResult)
                    return TranslationOutcome(mlResult, TranslationStatus.TRANSLATED)
                }
            }
        }

        // What follows needs a connection: a model asked for without one is waited for as long as it takes.
        if (!online()) return TranslationOutcome(lines, TranslationStatus.FAILED)

        // 2. Fast online translation (no 40 MB model wait, handles slang & mobile data smoothly).
        val onlineOutcome = translateOnline(lines, normalizedTarget)
        if (onlineOutcome != null) {
            if (onlineOutcome.status == TranslationStatus.TRANSLATED) {
                cache.write(key, onlineOutcome.lines)
            }
            return onlineOutcome
        }

        // 3. Fallback: download ML Kit model on-device if online endpoint failed.
        if (localSource != null && localTarget != null && localSource != localTarget) {
            val mlResult = translateWithMlKit(lines, localSource, localTarget, allowDownload = true)
            if (mlResult != null) {
                cache.write(key, mlResult)
                return TranslationOutcome(mlResult, TranslationStatus.TRANSLATED)
            }
        }

        Log.w(TAG, "Translation failed for $lyricsId -> $normalizedTarget (detected=$detectedLocal)")
        return TranslationOutcome(lines, TranslationStatus.FAILED)
    }

    private suspend fun translateOnline(
        lines: List<LyricLine>,
        targetLang: String
    ): TranslationOutcome? = withContext(Dispatchers.IO) {
        val batches = buildBatches(lines)
        if (batches.isEmpty()) return@withContext null

        val out = lines.map { it.copy(translation = null) }.toMutableList()
        var detectedCounts = mutableMapOf<String, Int>()
        var translatedCount = 0

        for (batch in batches) {
            // The song may have changed meanwhile.
            ensureActive()
            val joined = batch.joinToString("\n") { lines[it].text.trim().replace("\n", " ") }
            val parsed = requestGtx(joined, targetLang) ?: return@withContext null
            val (translatedBlock, detected) = parsed
            if (!detected.isNullOrBlank()) {
                val norm = normalizeLang(detected)
                detectedCounts[norm] = (detectedCounts[norm] ?: 0) + 1
            }

            val split = translatedBlock.split("\n")
            if (split.size == batch.size) {
                for (j in batch.indices) {
                    val idx = batch[j]
                    val tr = split[j].trim()
                    if (tr.isNotEmpty() && !tr.equals(lines[idx].text.trim(), ignoreCase = true)) {
                        out[idx] = out[idx].copy(translation = tr)
                        translatedCount++
                    }
                }
            } else {
                // Rare case where the translator merged/split newlines: fall back per-line in this batch.
                for (idx in batch) {
                    ensureActive()
                    val single = requestGtx(lines[idx].text.trim(), targetLang) ?: continue
                    val tr = single.first.trim()
                    if (tr.isNotEmpty() && !tr.equals(lines[idx].text.trim(), ignoreCase = true)) {
                        out[idx] = out[idx].copy(translation = tr)
                        translatedCount++
                    }
                }
            }
        }

        if (translatedCount > 0) {
            Log.d(TAG, "Online translated $translatedCount lines -> $targetLang")
            return@withContext TranslationOutcome(out, TranslationStatus.TRANSLATED)
        }
        val dominant = detectedCounts.maxByOrNull { it.value }?.key
        if (dominant != null && dominant.equals(targetLang, ignoreCase = true)) {
            Log.d(TAG, "Online detected same language ($dominant == $targetLang)")
            return@withContext TranslationOutcome(lines, TranslationStatus.SAME_LANGUAGE)
        }
        null
    }

    private fun requestGtx(text: String, targetLang: String): Pair<String, String?>? {
        return try {
            val encoded = URLEncoder.encode(text, "UTF-8")
            val url = "https://translate.googleapis.com/translate_a/single" +
                "?client=gtx&sl=auto&tl=${URLEncoder.encode(targetLang, "UTF-8")}&dt=t&q=$encoded"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "GTX HTTP ${resp.code}")
                    return null
                }
                val body = resp.body?.string() ?: return null
                parseGtxResponse(body)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.w(TAG, "GTX request failed: ${e.message}")
            null
        }
    }

    private suspend fun translateWithMlKit(
        lines: List<LyricLine>,
        source: String,
        target: String,
        allowDownload: Boolean
    ): List<LyricLine>? {
        val key = "$source|$target"
        val translator = translators.getOrPut(key) {
            Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(source)
                    .setTargetLanguage(target)
                    .build()
            )
        }
        if (key !in readyModels) {
            if (!allowDownload) {
                readyModels.add(key)
            } else {
                try {
                    Log.d(TAG, "Downloading ML Kit model $source -> $target")
                    translator.downloadModelIfNeeded(downloadConditions).awaitResult()
                    readyModels.add(key)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    Log.w(TAG, "ML Kit model download failed ($source->$target): ${e.message}")
                    return null
                }
            }
        }

        var translatedCount = 0
        val out = ArrayList<LyricLine>(lines.size)
        for (line in lines) {
            if (line.text.isBlank()) {
                out.add(line.copy(translation = null))
                continue
            }
            val translated = try {
                translator.translate(line.text).awaitResult()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w(TAG, "ML Kit line translate failed: ${e.message}")
                null
            }
            val clean = translated?.trim()?.takeIf {
                it.isNotEmpty() && !it.equals(line.text.trim(), ignoreCase = true)
            }
            if (clean != null) translatedCount++
            out.add(line.copy(translation = clean))
        }
        return if (translatedCount > 0) out else null
    }

    private fun contentFingerprint(lines: List<LyricLine>): String {
        var hash = 1125899906842597L // prime seed
        for (line in lines) {
            val text = line.text
            for (ch in text) hash = 31 * hash + ch.code
            hash = 31 * hash + line.timeMs
        }
        return hash.toString(16)
    }

    /** Languages whose translation model is currently downloaded on this device. */
    suspend fun downloadedLanguages(): List<String> = try {
        modelManager.getDownloadedModels(TranslateRemoteModel::class.java).awaitResult()
            ?.map { it.language }
            ?: emptyList()
    } catch (_: Exception) {
        emptyList()
    }

    /** Deletes every downloaded translation model, freeing the space they occupy (~40 MB each). */
    suspend fun deleteAllModels(): Int {
        val models = try {
            modelManager.getDownloadedModels(TranslateRemoteModel::class.java).awaitResult()
        } catch (_: Exception) {
            return 0
        } ?: return 0
        var deleted = 0
        models.forEach { model ->
            try {
                modelManager.deleteDownloadedModel(model).awaitResult()
                deleted++
            } catch (_: Exception) {
            }
        }
        translators.values.forEach {
            try {
                it.close()
            } catch (_: Exception) {
            }
        }
        translators.clear()
        readyModels.clear()
        return deleted
    }

    fun close() {
        try {
            languageIdentifier.close()
        } catch (_: Exception) {
        }
        translators.values.forEach {
            try {
                it.close()
            } catch (_: Exception) {
            }
        }
        translators.clear()
        readyModels.clear()
    }
}

private suspend fun <T> Task<T>.awaitResult(): T? = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { value -> cont.resume(value) }
    addOnFailureListener { error -> cont.resumeWithException(error) }
    addOnCanceledListener { cont.cancel() }
}
