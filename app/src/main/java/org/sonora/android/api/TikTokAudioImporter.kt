package org.sonora.android.api

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.sonora.android.R
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

/** What a TikTok link points to, read from its public page. */
data class TikTokVideo(
    val id: String,
    val title: String,
    val artist: String,
    val coverUrl: String?,
    /** The video (mp4): its audio track is exactly what plays on TikTok. */
    val videoUrl: String?,
    /** The "sound" as an mp3: used when the video cannot be read. */
    val musicUrl: String?,
)

/**
 * Imports the audio of a TikTok video into the local library.
 *
 * The public page of a video carries its data as JSON (`__UNIVERSAL_DATA_FOR_REHYDRATION__`). The
 * video's audio track is copied as it is into an .m4a (no re-encoding); if that fails, the mp3 of
 * the "sound" is saved instead. Media URLs only answer with the cookies the page set, so both
 * requests share one cookie jar. The file goes to the folder the library scans, as
 * "Artist - Title [tt<id>].m4a" with the cover beside it.
 */
class TikTokAudioImporter(
    private val tempDir: File,
) {
    private val cookies = object : CookieJar {
        private val store = mutableMapOf<String, Cookie>()
        @Synchronized
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            cookies.forEach { store["${it.domain}|${it.name}"] = it }
        }
        @Synchronized
        override fun loadForRequest(url: HttpUrl): List<Cookie> = store.values.filter { it.matches(url) }
    }

    private val client = OkHttpClient.Builder()
        .cookieJar(cookies)
        .followRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** Reads the page behind [link] (short vm./vt. links included). */
    suspend fun resolve(link: String): Result<TikTokVideo> = withContext(Dispatchers.IO) {
        runCatching {
            val url = extractTikTokUrl(link) ?: throw PlainError(R.string.tiktok_not_a_link, "Not a TikTok link")
            val html = get(url).use { response ->
                if (response.code == 404) throw PlainError(R.string.tiktok_error_gone, "No such video")
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                response.body?.string().orEmpty()
            }
            parsePage(html) ?: throw PlainError(R.string.tiktok_error_gone, "Video not found or private")
        }
    }

    /**
     * Saves the audio of [video] into [musicDir] and returns the file. [onProgress] goes 0..1 while
     * downloading.
     */
    suspend fun import(video: TikTokVideo, musicDir: File, onProgress: (Float) -> Unit = {}): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                musicDir.mkdirs()
                val base = fileBaseName(video)
                val fromVideo = video.videoUrl?.let { url ->
                    runCatching {
                        val mp4 = File(tempDir, "tiktok_${video.id}.mp4")
                        try {
                            download(url, mp4, onProgress)
                            File(musicDir, "$base.m4a").also { extractAudio(mp4, it) }
                        } finally {
                            mp4.delete()
                        }
                    }.onFailure { Log.w(TAG, "video audio failed, trying the sound: ${it.message}") }.getOrNull()
                }
                val audio = fromVideo ?: video.musicUrl?.let { url ->
                    File(musicDir, "$base.mp3").also { download(url, it, onProgress) }
                } ?: throw PlainError(R.string.tiktok_error_no_audio, "No audio in this video")
                video.coverUrl?.let { cover ->
                    runCatching { download(cover, File(musicDir, "$base.jpg")) {} }
                }
                onProgress(1f)
                audio
            }
        }

    private fun get(url: String) = client.newCall(
        Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", "https://www.tiktok.com/")
            .build()
    ).execute()

    private fun download(url: String, target: File, onProgress: (Float) -> Unit) = whole(target) { partial ->
        get(url).use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("Empty answer")
            val total = body.contentLength()
            body.byteStream().use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 0.99f))
                    }
                }
            }
        }
    }

    /** [target] appears when [write] has written all of it; what a failure leaves halfway goes. */
    private fun whole(target: File, write: (partial: File) -> Unit) {
        val partial = File(target.path + ".part")
        try {
            write(partial)
            if (partial.length() == 0L) throw IOException("Empty file")
            if (!partial.renameTo(target)) throw IOException("Cannot save ${target.name}")
        } finally {
            partial.delete()
        }
    }

    /** Copies the first audio track of [mp4] into [target] as it is (AAC in an m4a). */
    private fun extractAudio(mp4: File, target: File) = whole(target) { partial ->
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(mp4.absolutePath)
            val trackIndex = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("The video has no audio track")
            val format = extractor.getTrackFormat(trackIndex)
            extractor.selectTrack(trackIndex)
            muxer = MediaMuxer(partial.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outTrack = muxer.addTrack(format)
            muxer.start()
            val capacity = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            } else {
                256 * 1024
            }
            val buffer = ByteBuffer.allocate(capacity)
            val info = MediaCodec.BufferInfo()
            while (true) {
                info.size = extractor.readSampleData(buffer, 0)
                if (info.size < 0) break
                info.offset = 0
                info.presentationTimeUs = extractor.sampleTime
                info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                muxer.writeSampleData(outTrack, buffer, info)
                extractor.advance()
            }
            muxer.stop()
        } finally {
            runCatching { muxer?.release() }
            extractor.release()
        }
    }

    companion object {
        private const val TAG = "TikTokImport"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
        private val LINK = Regex("""https?://(?:[a-z0-9-]+\.)*tiktok\.com/\S+""", RegexOption.IGNORE_CASE)
        private val DATA = Regex(
            """<script id="__UNIVERSAL_DATA_FOR_REHYDRATION__"[^>]*>(.*?)</script>""",
            RegexOption.DOT_MATCHES_ALL
        )
        /** What TikTok calls a sound made in the video itself, in the languages its pages use. */
        private val ORIGINAL_SOUND = listOf("original sound", "suono originale", "sunet original", "sonido original", "son original", "originalton")

        /** The TikTok link inside [text] (a share message carries words around it), or null. */
        fun extractTikTokUrl(text: String): String? =
            LINK.find(text)?.value?.trimEnd('.', ',', ')', '"', '\'')

        /** The video described by a TikTok page, or null when the page has no video data. */
        internal fun parsePage(html: String): TikTokVideo? {
            val json = DATA.find(html)?.groupValues?.get(1) ?: return null
            val scope = runCatching { JsonParser.parseString(json).asJsonObject.getAsJsonObject("__DEFAULT_SCOPE__") }
                .getOrNull() ?: return null
            // Desktop pages use "webapp.video-detail", mobile ones "webapp.reflow.video.detail".
            val detail = listOf("webapp.video-detail", "webapp.reflow.video.detail")
                .firstNotNullOfOrNull { scope.obj(it) } ?: return null
            val item = detail.obj("itemInfo")?.obj("itemStruct") ?: return null
            val id = item.str("id") ?: return null
            val video = item.obj("video")
            val music = item.obj("music")
            val author = item.obj("author")
            val musicTitle = music?.str("title")?.trim().orEmpty()
            val original = musicTitle.isBlank() || ORIGINAL_SOUND.any { musicTitle.contains(it, ignoreCase = true) }
            val creator = author?.str("nickname")?.takeIf { it.isNotBlank() }
                ?: author?.str("uniqueId")
                ?: music?.str("authorName")
                ?: "TikTok"
            val caption = item.str("desc").orEmpty()
                .replace(Regex("""[#@]\S+"""), "")
                .replace(Regex("""\s+"""), " ")
                .trim()
                .cut(80)
            val (title, artist) = if (original) {
                caption.ifBlank { "TikTok $id" } to creator
            } else {
                musicTitle to (music?.str("authorName")?.takeIf { it.isNotBlank() } ?: creator)
            }
            return TikTokVideo(
                id = id,
                title = title,
                artist = artist,
                coverUrl = video?.str("cover") ?: music?.str("coverLarge"),
                videoUrl = video?.str("playAddr")?.takeIf { it.isNotBlank() }
                    ?: video?.str("downloadAddr")?.takeIf { it.isNotBlank() },
                musicUrl = music?.str("playUrl")?.takeIf { it.isNotBlank() },
            )
        }

        /** "Artist - Title [tt<id>]", safe as a file name. The marker tells the library it came from TikTok. */
        internal fun fileBaseName(video: TikTokVideo): String {
            // The file system takes names of 255 bytes: 60 letters of Japanese alone are 180.
            fun clean(s: String, bytes: Int) = s.replace(Regex("""[\\/:*?"<>|\n\r\t]"""), " ")
                .replace(" - ", " – ")
                .replace(Regex("""\s+"""), " ")
                .trim()
                .cut(60, bytes)
                .trim()
            return "${clean(video.artist, 80)} - ${clean(video.title, 120)} [tt${video.id}]"
        }

        /** The beginning of the text, in at most [chars] characters and [bytes] bytes; no emoji cut in half. */
        private fun String.cut(chars: Int, bytes: Int = Int.MAX_VALUE): String {
            var end = 0
            var size = 0
            while (end < length) {
                val point = codePointAt(end)
                size += if (point < 0x80) 1 else if (point < 0x800) 2 else if (point < 0x10000) 3 else 4
                if (end + Character.charCount(point) > chars || size > bytes) break
                end += Character.charCount(point)
            }
            return substring(0, end)
        }

        private fun JsonObject.obj(key: String): JsonObject? = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
        private fun JsonObject.str(key: String): String? =
            get(key)?.takeIf { it.isJsonPrimitive }?.asString
    }
}
