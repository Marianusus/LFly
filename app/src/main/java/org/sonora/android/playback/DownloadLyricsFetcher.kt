package org.sonora.android.playback

import android.media.MediaMetadataRetriever
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.sonora.android.api.Track
import org.sonora.android.api.YouTubeMusicClient
import org.sonora.android.api.lyrics.LyricsBridge
import org.sonora.android.api.lyrics.LyricsRepository
import org.sonora.android.api.lyrics.LyricsText
import org.sonora.android.api.lyrics.sources.LyricsSource
import java.io.File

/**
 * Network-only lyrics resolution for offline downloads.
 *
 * Mirrors the lookup the player performs (same normalization, video id and source order)
 * and returns a persistable [OfflineLyrics]. It never touches [DownloadLyricsStore]: the
 * caller decides whether and where to persist the result.
 *
 * Returns `null` when the lookup failed (network/parse error), so no negative marker is
 * written and a later attempt can still succeed. Cancellation is always rethrown.
 */
object DownloadLyricsFetcher {

    /** Reads the actual decoded audio duration of a local file, or 0L if unavailable. */
    suspend fun readLocalDurationMs(path: String): Long = withContext(Dispatchers.IO) {
        val file = File(path.removePrefix("file://"))
        if (!file.isFile || file.length() <= 0L) return@withContext 0L
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    suspend fun fetch(
        track: Track,
        sources: Set<LyricsSource>,
        order: List<LyricsSource>,
        prioritizeSyllableSync: Boolean,
        apiKey: String?,
    ): OfflineLyrics? = try {
        val videoId = track.id.removePrefix("yt_").takeIf { YouTubeMusicClient.isValidVideoId(it) }
        val (title, artist) = LyricsText.splitArtistTitle(track.title, track.artist)
        val localPath = DownloadManager.localPathFor(track.id)
            ?: track.streamUrl?.takeIf { it.startsWith("/") || it.startsWith("file://") }
        val fileDurationMs = if (!localPath.isNullOrBlank()) readLocalDurationMs(localPath) else 0L
        val effectiveDurationMs = fileDurationMs.takeIf { it > 0L } ?: track.durationMs
        val result = LyricsRepository.lookup(
            title = title,
            artist = artist,
            album = track.album,
            durationMs = effectiveDurationMs,
            videoId = videoId,
            sources = sources,
            order = order,
            prioritizeSyllableSync = prioritizeSyllableSync,
            apiKey = apiKey,
        )
        if (result == null) {
            OfflineLyrics(lyrics = null, source = null, notFound = true)
        } else {
            OfflineLyrics(
                lyrics = LyricsBridge.toDomain(result.hit.lyrics, track.id),
                source = result.source.name,
                notFound = false,
            )
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}
