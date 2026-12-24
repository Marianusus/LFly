package org.sonora.android.api.lyrics.sources

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

/**
 * Every lyrics database Sonora can ask, in default priority order.
 *
 * Ported from BitChord (GPLv3):
 * https://github.com/kushagrasinghx/BitChord
 */
enum class LyricsSource(
    val label: String,
    val wordSynced: Boolean,
    val hidden: Boolean = false,
    val requiresKey: Boolean = false,
) {
    LRC_RED(
        "lrc.red",
        wordSynced = true,
    ),
    BINI_LYRICS(
        "BiniLyrics",
        wordSynced = true,
    ),
    BETTER_LYRICS(
        "BetterLyrics",
        wordSynced = true,
    ),
    BETTER_LYRICS_PORTATO(
        "BetterLyrics Portato",
        wordSynced = true,
    ),
    PAXSENIX(
        "PaxSenix",
        wordSynced = true,
    ),
    PAXSENIX_SPOTIFY(
        "PaxSenix: Spotify",
        wordSynced = false,
        requiresKey = true,
    ),
    PAXSENIX_MUSIXMATCH(
        "PaxSenix: Musixmatch",
        wordSynced = true,
        requiresKey = true,
    ),
    LYRICS_PLUS(
        "LyricsPlus",
        wordSynced = true,
    ),
    SIMP_MUSIC(
        "SimpMusic",
        wordSynced = true,
        hidden = true,
    ),
    UNISON(
        "Unison",
        wordSynced = true,
    ),
    YOUTUBE_TRANSCRIPT(
        "YouTube captions",
        wordSynced = false,
    ),
    YOUTUBE_MUSIC(
        "YouTube Music",
        wordSynced = false,
    ),
    MEGALOBIZ(
        "Megalobiz",
        wordSynced = false,
        hidden = true,
    ),
    KUGOU(
        "KuGou",
        wordSynced = false,
    ),
    LRCLIB(
        "LRCLIB",
        wordSynced = false,
    ),
    MUSIXMATCH(
        "Musixmatch",
        wordSynced = false,
    ),
    GENIUS(
        "Genius",
        wordSynced = false,
    ),
    ;

    companion object {
        val offered: List<LyricsSource> = entries.filterNot { it.hidden }

        fun fromName(value: String?): LyricsSource? =
            entries.firstOrNull { it.name == value }

        fun ordered(saved: List<LyricsSource>): List<LyricsSource> {
            val filtered = saved.filter { !it.hidden }.distinct().toMutableList()
            offered.forEachIndexed { index, source ->
                if (source in filtered) return@forEachIndexed
                val previous = offered.subList(0, index).lastOrNull { it in filtered }
                filtered.add(previous?.let { filtered.indexOf(it) + 1 } ?: 0, source)
            }
            return filtered
        }
    }
}

enum class LyricsProviderState {
    NOT_FETCHED,
    FETCHING,
    FOUND,
    NOT_FOUND,

    /** The service could not be asked: it may well have the lyrics. */
    FAILED,
    REQUIRES_KEY,
    SKIPPED,
}

data class SourceQuery(
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long,
    val videoId: String? = null,
    val isrc: String? = null,
    val apiKey: String? = null,
    val documents: LyricsDocuments? = null,
)

/** One document download shared by every source that wants the same URL. */
class LyricsDocuments(private val scope: CoroutineScope) {
    private class Download(val body: String?, val reached: Boolean)

    private val downloads = HashMap<String, Deferred<Download>>()

    suspend fun get(url: String): String? {
        val job = synchronized(downloads) {
            downloads.getOrPut(url) {
                scope.async {
                    val answer = SourceAnswer()
                    val body = withContext(answer) { SourceHttp.get(url) }
                    Download(body, answer.reached == true)
                }
            }
        }
        val download = job.await()
        noteAnswer(download.reached)
        return download.body
    }

    suspend fun document(url: String): String? = get(url)

    fun cancel() {
        synchronized(downloads) {
            downloads.values.forEach { it.cancel() }
            downloads.clear()
        }
    }

    companion object {
        fun none(): LyricsDocuments? = null
    }
}

private val ISRC_PATTERN = Regex("[A-Z]{2}[A-Z0-9]{3}\\d{7}")

fun String.normalizedIsrc(): String? {
    val compact = filter { it.isLetterOrDigit() }.uppercase()
    return compact.takeIf { ISRC_PATTERN.matches(it) }
}
