package org.sonora.android.api.lyrics.sources

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import android.util.Log
import org.sonora.android.api.YouTubeMusicClient
import org.sonora.android.auth.YouTubeAuth
import org.sonora.android.api.lyrics.LyricsHit
import org.sonora.android.api.lyrics.Sheet
import org.sonora.android.api.lyrics.SheetLine

internal object SourceYouTube {
    private val client = YouTubeMusicClient()

    suspend fun music(query: SourceQuery): LyricsHit? {
        val videoId = query.videoId?.takeIf { YouTubeMusicClient.isValidVideoId(it) } ?: return null
        val next = client.fetchNextJson(videoId)
        noteAnswer(next != null)
        if (next == null) return null
        val tabs = next.objectsNamed("tabRenderer").toList()
        val lyricsTab = tabs.firstOrNull { tab ->
            tab.youtubeStrings().any { it.equals("Lyrics", ignoreCase = true) }
        }
        val endpoint = lyricsTab?.endpoint() ?: tabs.drop(1).firstNotNullOfOrNull { it.endpoint() }
            ?: return null
        val browseId = endpoint.string("browseId") ?: return null
        val params = endpoint.string("params")
        // Timed lines first: as the listener when signed in (YouTube keeps real-time lyrics for
        // accounts), else as the Android app, which at least gets the lines one by one.
        val account = YouTubeAuth.active
        val timed = account?.let { client.browseAsAccount(browseId, params, it) }?.let(::timedLines)
            ?: client.browseAndroidMusic(browseId, params)?.let(::timedLines)
        if (timed != null) {
            Log.d(TAG, "YouTube Music lyrics: ${timed.size} lines, ${if (timed.all { it.startMs != null }) "timed" else "untimed"}, signed ${account != null}")
            val synced = timed.mapNotNull { line -> line.startMs?.let { SheetLine(it, line.endMs, line.text) } }
            return if (synced.size == timed.size) {
                lyricsHit(LyricsSource.YOUTUBE_MUSIC, query, Sheet.Synced(synced.sortedBy { it.startMs }.toMutableList()))
            } else {
                lyricsHit(LyricsSource.YOUTUBE_MUSIC, query, Sheet.Plain(timed.joinToString("\n") { it.text }))
            }
        }
        val page = client.browseJson(browseId, params) ?: return null
        val shelf = page.objectsNamed("musicDescriptionShelfRenderer").firstOrNull() ?: return null
        val text = shelf.get("description")?.youtubeStrings()?.joinToString("").orEmpty().trim()
        if (text.isBlank()) return null
        return lyricsHit(LyricsSource.YOUTUBE_MUSIC, query, Sheet.Plain(text))
    }

    suspend fun transcript(query: SourceQuery): LyricsHit? {
        val videoId = query.videoId?.takeIf { YouTubeMusicClient.isValidVideoId(it) } ?: return null
        val response = client.fetchTranscriptJson(videoId)
        // A video without captions is refused, not empty.
        noteAnswer(true)
        if (response == null) return null
        val lines = response.objectsNamed("transcriptCueRenderer").mapNotNull { cue ->
            val start = cue.long("startOffsetMs") ?: return@mapNotNull null
            val text = cue.get("cue")?.youtubeStrings()?.joinToString("").orEmpty()
                .trim(' ', '\n', '♪')
            text.takeIf { it.isNotEmpty() }?.let { SheetLine(start, null, it) }
        }.sortedBy { it.startMs }.toMutableList()
        return lyricsHit(
            LyricsSource.YOUTUBE_TRANSCRIPT,
            query,
            lines.takeIf { it.isNotEmpty() }?.let { Sheet.Synced(it) },
        )
    }

    private class TimedLine(val text: String, val startMs: Long?, val endMs: Long?)

    /** The lines of a `timedLyricsModel`, with their times when it has them; null without one. */
    private fun timedLines(page: JsonObject): List<TimedLine>? {
        val data = page.objectsNamed("lyricsData").firstOrNull()?.getAsJsonArray("timedLyricsData") ?: return null
        val lines = data.mapNotNull { element ->
            val line = element as? JsonObject ?: return@mapNotNull null
            val text = line.get("lyricLine")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            if (text.isEmpty()) return@mapNotNull null
            val cue = line.getAsJsonObject("cueRange")
            TimedLine(
                text,
                cue?.get("startTimeMilliseconds")?.asString?.toLongOrNull(),
                cue?.get("endTimeMilliseconds")?.asString?.toLongOrNull()
            )
        }
        return lines.takeIf { it.isNotEmpty() }
    }

    private const val TAG = "LyricsYouTube"

    private fun JsonObject.endpoint(): JsonObject? =
        objectsNamed("browseEndpoint").firstOrNull()

    private fun JsonElement.objectsNamed(name: String): Sequence<JsonObject> = sequence {
        when (this@objectsNamed) {
            is JsonObject -> for ((key, value) in this@objectsNamed.entrySet()) {
                if (key == name && value is JsonObject) yield(value)
                yieldAll(value.objectsNamed(name))
            }
            is JsonArray -> for (value in this@objectsNamed) yieldAll(value.objectsNamed(name))
            else -> Unit
        }
    }

    private fun JsonElement.youtubeStrings(): List<String> = when (this) {
        is com.google.gson.JsonPrimitive -> if (isString) listOf(asString) else emptyList()
        is JsonArray -> flatMap { it.youtubeStrings() }
        is JsonObject -> {
            val direct = get("text")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString
                ?: get("simpleText")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString
            direct?.let(::listOf) ?: entrySet().flatMap { it.value.youtubeStrings() }
        }
        else -> emptyList()
    }
}
