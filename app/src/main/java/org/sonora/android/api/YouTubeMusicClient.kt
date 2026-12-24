package org.sonora.android.api

import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import org.sonora.android.api.potoken.PoTokenProvider
import org.sonora.android.api.potoken.PoTokens
import org.sonora.android.auth.GoogleSession
import org.sonora.android.data.NetworkMonitor
import org.sonora.android.auth.YouTubeAccount
import org.sonora.android.auth.YouTubeAuth
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * Selected audio stream format extracted from YouTube InnerTube streamingData.
 */
data class AudioFormatInfo(
    val url: String,
    val mimeType: String,
    val bitrate: Int,
    val codecs: String? = null
)

/**
 * Native YouTube Music client using YouTube InnerTube API (WEB_REMIX client, guest mode).
 * Directly matches the architecture used by desktop Sonora (sonorahq/sonora ytmusic-rs).
 * Allows discovering and streaming all tracks, including recent releases (e.g. Panzerkraken,
 * remixes, independent artists) not indexed by traditional metadata catalogs.
 */
open class YouTubeMusicClient(
    private val invidiousFallback: InvidiousStreamResolver = InvidiousStreamResolver()
) {

    companion object {
        private const val TAG = "YouTubeMusicClient"
        const val BASE_URL = "https://music.youtube.com"
        private const val WEB_REMIX_VERSION = "1.20240722.01.00"
        private const val LIBRARY_PLAYLISTS = "FEmusic_liked_playlists"
        private const val ANDROID_MUSIC_VERSION = "8.12.54"
        private const val LIKED_MUSIC = "LM"

        /** Liked Music (read into Favourites on its own) and Episodes for Later (podcasts). */
        private val NOT_LIBRARY_PLAYLISTS = setOf(LIKED_MUSIC, "SE")
        private const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        private const val YTM_SEARCH_URL = "$BASE_URL/youtubei/v1/search"
        private const val YTM_SUGGESTIONS_URL = "$BASE_URL/youtubei/v1/music/get_search_suggestions"
        private const val BROWSE_URL = "$BASE_URL/youtubei/v1/browse"
        private const val TRANSCRIPT_URL = "$BASE_URL/youtubei/v1/get_transcript"
        private const val NEXT_URL = "$BASE_URL/youtubei/v1/next"
        private const val YTM_PLAYER_URL = "$BASE_URL/youtubei/v1/player?key=AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8&prettyPrint=false"
        private const val SONGS_FILTER_PARAMS = "EgWKAQIIAWoKEAUQAxAEEAkQBQ==" // Filters results to songs
        private const val ALBUMS_FILTER_PARAMS = "EgWKAQIYAWoKEAkQChAFEAMQBA==" // Filters results to albums
        private const val VIDEOS_FILTER_PARAMS = "EgWKAQIQAWoKEAkQChAFEAMQBA==" // Filters results to videos
        private const val PLAYLISTS_FILTER_PARAMS = "EgWKAQIoAWoKEAkQChAFEAMQBA==" // Filters results to playlists
        private const val ARTISTS_FILTER_PARAMS = "EgWKAQIgAWoKEAkQChAFEAMQBA==" // Filters results to artists
        private const val MAX_RADIO_PAGES = 4
        private const val MAX_SEARCH_PAGES = 5
        private const val HOME_CONTINUATIONS = 3
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private const val ANDROID_MUSIC_UA = "com.google.android.apps.youtube.music/6.42.51 (Linux; U; Android 12; en_US; Pixel 5 Build/SQ3A.220705.004)"
        private const val IOS_UA = "com.google.ios.youtube/19.16.2 (iPhone14,3; U; CPU iOS 15_6 like Mac OS X)"

        // Guest VISIONOS client: direct (non-ciphered) URLs, no API key.
        private const val VISIONOS_PLAYER_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false&alt=json"
        private const val VISITOR_URL = "https://www.youtube.com/sw.js_data"
        internal const val VISIONOS_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
        private const val VISIONOS_CLIENT_NAME = "VISIONOS"
        private const val VISIONOS_CLIENT_VERSION = "1.02"

        private const val VISIONOS_CLIENT_ID = "101"
        private const val WEB_ORIGIN = "https://www.youtube.com"
        private val VISITOR_REGEX = Regex("\"(Cg[A-Za-z0-9%_+=-]{20,})\"")
        private const val CPN_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

        private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
        private val DUR_PARAM_REGEX = Regex("[?&]dur=(\\d+(?:\\.\\d+)?)")
        private val CLEN_PARAM_REGEX = Regex("[?&]clen=(\\d+)")

        fun isValidVideoId(id: String): Boolean = VIDEO_ID_REGEX.matches(id)

        /**
         * Pure, network-free selection of the best full-length audio format.
         * Extracts streamingData.adaptiveFormats (then formats), prefers Opus/AAC, highest bitrate.
         * Discards any 30s-truncated preview (URL `dur` param <= 30 or approxDurationMs <= 30000).
         */
        fun selectBestAudioFormat(json: String): AudioFormatInfo? {
            val root = try {
                JsonParser.parseString(json)
            } catch (_: Exception) {
                return null
            }
            if (!root.isJsonObject) return null
            return selectBestAudioFormat(root.asJsonObject)
        }

        fun isPreviewStreamUrl(url: String): Boolean {
            val match = DUR_PARAM_REGEX.find(url) ?: return false
            val dur = match.groupValues[1].toDoubleOrNull() ?: return false
            return dur <= 30.0
        }

        private val STREAM_COUNT_REGEX = Regex("([\\d][\\d.,]*)\\s*([KMB])?\\s*(plays|views)", RegexOption.IGNORE_CASE)

        /** Parses a YouTube "3.6B plays" / "20M views" label into an absolute count. */
        internal fun parseStreamCount(text: String): Long? {
            val match = STREAM_COUNT_REGEX.find(text) ?: return null
            val value = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
            val multiplier = when (match.groupValues[2].uppercase()) {
                "K" -> 1_000L
                "M" -> 1_000_000L
                "B" -> 1_000_000_000L
                else -> 1L
            }
            // Rounded: 4.1 billions is a shade less in binary, and cut it would read 4,099,999,999.
            return Math.round(value * multiplier)
        }

        private fun selectBestAudioFormat(root: JsonObject): AudioFormatInfo? {
            val streaming = root.getAsJsonObject("streamingData") ?: return null
            val formats = mutableListOf<JsonObject>()
            streaming.getAsJsonArray("adaptiveFormats")?.forEach { elem ->
                if (elem != null && elem.isJsonObject) formats.add(elem.asJsonObject)
            }
            if (formats.isEmpty()) {
                streaming.getAsJsonArray("formats")?.forEach { elem ->
                    if (elem != null && elem.isJsonObject) formats.add(elem.asJsonObject)
                }
            }
            if (formats.isEmpty()) return null

            val candidates = formats.mapNotNull { parseAudioFormat(it) }
            if (candidates.isEmpty()) return null

            // Prefer AAC (audio/mp4) at the max bitrate, else the max bitrate direct stream.
            val aac = candidates
                .filter { it.mimeType.startsWith("audio/mp4", ignoreCase = true) }
                .maxByOrNull { it.bitrate }
            return aac ?: candidates.maxByOrNull { it.bitrate }
        }

        private fun parseAudioFormat(format: JsonObject): AudioFormatInfo? {
            val mime = format.get("mimeType")?.takeIf { it.isJsonPrimitive }?.asString ?: return null
            if (!mime.startsWith("audio", ignoreCase = true)) return null

            // Ciphered formats carry no usable direct url: skip them.
            if (format.has("signatureCipher")) return null

            val url = format.get("url")?.takeIf { it.isJsonPrimitive }?.asString
            if (url.isNullOrBlank()) return null
            if (isPreviewStreamUrl(url)) return null

            val approxDurationMs = try {
                format.get("approxDurationMs")?.asLong
            } catch (_: Exception) {
                null
            }
            if (approxDurationMs != null && approxDurationMs in 1..30_000L) return null

            val bitrate = try {
                format.get("bitrate")?.asInt ?: 0
            } catch (_: Exception) {
                0
            }
            val codecs = Regex("codecs=\"?([^\";]+)").find(mime)?.groupValues?.get(1)
            return AudioFormatInfo(url, mime, bitrate, codecs)
        }
    }

    private enum class YtmClient { ANDROID_MUSIC, IOS }


    private val client = HttpClientProvider.fastClient

    /**
     * Searches YouTube Music for tracks.
     * Tries song-filtered search first; falls back to general search, then to Invidious if needed.
     */
    open suspend fun searchTracks(query: String, limit: Int = 25): Result<List<Track>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext Result.success(emptyList())

        // No answer is not "no such song": whoever asked can tell the listener, and ask again.
        var unanswered: Throwable? = null
        try {
            // 1. General search first: it carries YouTube's native ranking, which keeps
            //    Music-Video / video-only entries (old songs YT classified as music) that the
            //    song-only filter strips out. Song-filtered results are then appended as
            //    enrichment so official catalog songs are never lost.
            val general = queryInnerTube(trimmed, params = null, limit = limit)
            val songFiltered = queryInnerTube(trimmed, params = SONGS_FILTER_PARAMS, limit = limit)
            val merged = mergeSearchResults(general, songFiltered, limit)
            if (merged.isNotEmpty()) {
                Log.i(TAG, "✓ YouTube Music InnerTube returned ${general.size} general + ${songFiltered.size} songs (merged ${merged.size}) for '$trimmed'")
                return@withContext Result.success(merged)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "InnerTube search failed for '$trimmed': ${e.message}. Falling back to Invidious...")
            unanswered = e
        }

        // 3. Fallback to Invidious search
        try {
            val invidiousResults = invidiousFallback.searchTracks(trimmed, limit = limit)
            if (invidiousResults.isSuccess) {
                val list = invidiousResults.getOrDefault(emptyList())
                val usable = list.filterNot { isGenericYouTubeArtist(it.artist) }
                if (usable.isNotEmpty()) {
                    Log.i(TAG, "✓ Invidious fallback returned ${usable.size} tracks for '$trimmed'")
                    return@withContext Result.success(usable)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "Invidious search fallback failed: ${e.message}")
        }

        unanswered?.let { Result.failure(it) } ?: Result.success(emptyList())
    }

    /**
     * YouTube Music's own top result for [query] (the card above the results), as the desktop app
     * shows it. Null when the search has no card or fails.
     */
    open suspend fun searchTopResult(query: String): YouTubeItem? = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext null
        runCatching { fetchSearchRoot(trimmed, params = null)?.let { parseSearchTopResult(it) } }
            .onFailure { Log.w(TAG, "top result failed for '$trimmed': ${it.message}") }
            .getOrNull()
    }

    internal fun parseSearchTopResult(root: JsonElement): YouTubeItem? {
        val card = collectRenderers(root, "musicCardShelfRenderer").firstOrNull() ?: return null
        val titleObj = card.optObject("title")
        val title = extractRunsText(titleObj).trim()
        if (title.isBlank()) return null
        val subtitle = extractRunsText(card.optObject("subtitle")).trim()
        val segments = subtitle.split('•').map { it.trim() }.filter { it.isNotBlank() }
        val thumb = extractThumbnail(card)
        val browse = firstBrowseEndpoint(titleObj) ?: card.optObject("navigationEndpoint")?.optObject("browseEndpoint")
        if (browse != null) {
            val browseId = browse.optString("browseId")
            when (classifyEntity(pageType(browse), browseId, subtitle)) {
                YouTubeDiscoveryKind.ARTIST -> return YouTubeItem.ArtistItem(
                    YouTubeArtist(
                        browseId = browseId,
                        channelId = extractChannelId(titleObj) ?: browseId?.takeIf { it.startsWith("UC") },
                        name = title,
                        thumbnailUrl = thumb,
                        subtitle = subtitle.ifBlank { null }
                    )
                )
                YouTubeDiscoveryKind.ALBUM -> return YouTubeItem.AlbumItem(
                    YouTubeAlbum(
                        browseId = browseId,
                        playlistId = null,
                        title = title,
                        artist = firstMeaningfulSegment(segments),
                        year = firstYear(subtitle),
                        thumbnailUrl = thumb
                    )
                )
                YouTubeDiscoveryKind.PLAYLIST -> return YouTubeItem.PlaylistItem(
                    YouTubePlaylist(
                        playlistId = browseId?.removePrefix("VL")?.takeIf { it.isNotBlank() },
                        browseId = browseId,
                        title = title,
                        author = firstMeaningfulSegment(segments),
                        trackCount = parseTrackCount(subtitle),
                        thumbnailUrl = thumb
                    )
                )
                YouTubeDiscoveryKind.UNKNOWN -> Unit
            }
        }
        val videoId = extractVideoId(titleObj)
            ?: card.optObject("onTap")?.optObject("watchEndpoint")?.optString("videoId")
            ?: return null
        if (videoId.isBlank()) return null
        val artist = firstMeaningfulSegment(segments.filterNot { durationRegex.matches(it) }).orEmpty()
        val duration = segments.firstOrNull { durationRegex.matches(it) }
            ?.split(':')?.mapNotNull { it.toLongOrNull() }
            ?.fold(0L) { acc, part -> acc * 60 + part }?.times(1000) ?: 0L
        return YouTubeItem.Song(
            Track(
                id = "yt_$videoId",
                title = title,
                artist = artist,
                album = null,
                durationMs = duration,
                coverUrl = thumb,
                provider = "YouTube",
                isVideo = segments.firstOrNull()?.equals("video", ignoreCase = true) == true
            )
        )
    }

    /**
     * YouTube Music's home as raw pages: the first and up to three continuations, as the desktop
     * app loads it. Signed with the listener's account when one is linked, so the shelves are
     * theirs. [params] filters it by a mood chip. The pages are kept raw so the caller can cache
     * them and parse them again with [parseHomeFeed].
     */
    open suspend fun getHomePages(params: String? = null, hl: String = "en", gl: String = "US"): Result<List<JsonObject>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val account = YouTubeAuth.active
                val first = fetchBrowseRoot("FEmusic_home", params, account = account, hl = hl, gl = gl)
                    ?: error("Empty home")
                val pages = mutableListOf(first)
                var token = homeContinuation(first)
                repeat(HOME_CONTINUATIONS) {
                    val next = token ?: return@repeat
                    token = null
                    val page = runCatching {
                        fetchBrowseRoot("", continuation = next, account = account, hl = hl, gl = gl)
                    }.getOrNull() ?: return@repeat
                    pages += page
                    token = homeContinuation(page)
                }
                pages
            }.onFailure { Log.w(TAG, "home feed failed: ${it.message}") }
        }

    /** Shelves of every page in YouTube's order, and the mood chips of the first. */
    internal fun parseHomeFeed(pages: List<JsonElement>): HomeFeed {
        val shelves = ArrayList<HomeShelfYt>()
        val seen = HashSet<String>()
        for (page in pages) {
            val section = homeSection(page) ?: continue
            val contents = section.get("contents")?.takeIf { it.isJsonArray }?.asJsonArray ?: continue
            for (entry in contents) {
                val carousel = entry.takeIf { it.isJsonObject }?.asJsonObject
                    ?.optObject("musicCarouselShelfRenderer") ?: continue
                val shelf = parseHomeShelf(carousel) ?: continue
                if (seen.add(shelf.title)) shelves += shelf
            }
        }
        val moods = pages.firstOrNull()?.let { first ->
            collectRenderers(first, "chipCloudChipRenderer").mapNotNull { chip ->
                val title = extractRunsText(chip.optObject("text")).trim()
                val params = chip.optObject("navigationEndpoint")?.optObject("browseEndpoint")?.optString("params")
                // A music app: the podcasts chip leads nowhere useful here.
                if (title.isBlank() || params.isNullOrBlank() || title.contains("podcast", ignoreCase = true)) null
                else HomeMood(title, params)
            }.distinctBy { it.title }
        }.orEmpty()
        return HomeFeed(shelves, moods)
    }

    private fun homeSection(page: JsonElement): JsonObject? =
        collectRenderers(page, "sectionListContinuation").firstOrNull()
            ?: collectRenderers(page, "sectionListRenderer").firstOrNull()

    private fun homeContinuation(page: JsonElement): String? {
        val continuations = homeSection(page)?.get("continuations")?.takeIf { it.isJsonArray }?.asJsonArray
        val first = continuations?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        return first.optObject("nextContinuationData")?.optString("continuation")?.takeIf { it.isNotBlank() }
    }

    private fun parseHomeShelf(carousel: JsonObject): HomeShelfYt? {
        val header = carousel.optObject("header")?.optObject("musicCarouselShelfBasicHeaderRenderer")
        val title = extractRunsText(header?.optObject("title")).trim()
        if (title.isBlank()) return null
        val strapline = extractRunsText(header?.optObject("strapline")).trim().ifBlank { null }
        val contents = carousel.get("contents")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        val items = contents.mapNotNull { entry ->
            val obj = entry.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            obj.optObject("musicResponsiveListItemRenderer")?.let { row ->
                return@mapNotNull runCatching { parseTrackFromItem(row) }.getOrNull()?.let { YouTubeItem.Song(it) }
            }
            obj.optObject("musicTwoRowItemRenderer")?.let { card -> runCatching { parseHomeCard(card) }.getOrNull() }
        }
        return if (items.isEmpty()) null else HomeShelfYt(title, strapline, items)
    }

    private fun parseHomeCard(card: JsonObject): YouTubeItem? {
        val title = extractRunsText(card.optObject("title")).trim()
        if (title.isBlank()) return null
        val subtitle = extractRunsText(card.optObject("subtitle")).trim()
        val segments = subtitle.split('•').map { it.trim() }.filter { it.isNotBlank() }
        val thumb = extractThumbnail(card)
        val nav = card.optObject("navigationEndpoint")
        val browse = nav?.optObject("browseEndpoint")
        if (browse != null) {
            val browseId = browse.optString("browseId")
            return when (classifyEntity(pageType(browse), browseId, subtitle)) {
                YouTubeDiscoveryKind.ARTIST -> YouTubeItem.ArtistItem(
                    YouTubeArtist(browseId, browseId?.takeIf { it.startsWith("UC") }, title, thumb, subtitle.ifBlank { null })
                )
                YouTubeDiscoveryKind.ALBUM -> YouTubeItem.AlbumItem(
                    YouTubeAlbum(browseId, null, title, firstMeaningfulSegment(segments), firstYear(subtitle), thumb)
                )
                YouTubeDiscoveryKind.PLAYLIST -> YouTubeItem.PlaylistItem(
                    YouTubePlaylist(
                        playlistId = browseId?.removePrefix("VL")?.takeIf { it.isNotBlank() },
                        browseId = browseId,
                        title = title,
                        author = firstMeaningfulSegment(segments),
                        trackCount = parseTrackCount(subtitle),
                        thumbnailUrl = thumb
                    )
                )
                YouTubeDiscoveryKind.UNKNOWN -> null
            }
        }
        val videoId = nav?.optObject("watchEndpoint")?.optString("videoId")?.takeIf { it.isNotBlank() }
            ?: extractVideoId(card.optObject("title"))
            ?: return null
        val isVideo = segments.firstOrNull()?.equals("video", ignoreCase = true) == true
        // The credits name also an artist like 883 or Maroon 5. Without them, the text: there a
        // number is the plays, in any language.
        val credits = ArtistCredits.fromRuns(card.optObject("subtitle")).filterNot { isGenericYouTubeArtist(it.name) }
        return YouTubeItem.Song(
            Track(
                id = "yt_$videoId",
                title = title,
                artist = ArtistCredits.displayName(credits)
                    .ifBlank { firstMeaningfulSegment(segments.filterNot { it.any(Char::isDigit) }).orEmpty() },
                album = null,
                durationMs = 0L,
                coverUrl = thumb,
                provider = "YouTube",
                isVideo = isVideo,
                artistId = ArtistCredits.firstArtistId(credits),
                artists = credits.takeIf { it.isNotEmpty() }
            )
        )
    }

    /**
     * YouTube Music typeahead completions for the search field.
     *
     * This is the same lightweight endpoint the YouTube Music search box uses:
     * it returns only query strings, not result shelves. Failures are reported
     * as an empty list so the UI can keep the exact-query row and local history
     * without interrupting typing.
     */
    open suspend fun searchSuggestions(input: String, limit: Int = 6): Result<List<String>> = withContext(Dispatchers.IO) {
        val trimmed = input.trim()
        if (trimmed.isBlank()) return@withContext Result.success(emptyList())
        try {
            val payload = JsonObject().apply {
                add("context", webRemixContext())
                addProperty("input", trimmed)
            }
            val request = Request.Builder()
                .url(YTM_SUGGESTIONS_URL)
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .addHeader("Content-Type", "application/json")
                .addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                .addHeader("Origin", "https://music.youtube.com")
                .addHeader("Referer", "https://music.youtube.com/")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code} from suggestions")
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) return@withContext Result.success(emptyList())
                val root = JsonParser.parseString(body)
                Result.success(parseSearchSuggestions(root).take(limit.coerceAtLeast(1)))
            }
        } catch (e: Throwable) {
            Log.d(TAG, "Search suggestions unavailable for '$trimmed': ${e.message}")
            Result.success(emptyList())
        }
    }

    private fun webRemixContext(): JsonObject = JsonObject().apply {
        val clientObj = JsonObject().apply {
            addProperty("clientName", "WEB_REMIX")
            addProperty("clientVersion", "1.20240722.01.00")
            addProperty("hl", "en")
            addProperty("gl", "US")
        }
        add("client", clientObj)
    }

    internal fun parseSearchSuggestions(root: JsonElement): List<String> {
        val renderers = mutableListOf<JsonObject>()
        collectRenderers(root, "searchSuggestionRenderer", renderers)
        return renderers.mapNotNull { renderer ->
            val endpointQuery = renderer
                .objectOrNull("navigationEndpoint")
                ?.objectOrNull("searchEndpoint")
                ?.stringOrNull("query")
            val runsQuery = renderer.objectOrNull("suggestion")
                ?.arrayOrNull("runs")
                ?.mapNotNull { it.asJsonObjectOrNull()?.stringOrNull("text") }
                ?.joinToString("")
            (endpointQuery ?: runsQuery)?.trim()?.takeIf { it.isNotBlank() }
        }.distinct()
    }

    private fun collectRenderers(element: JsonElement, name: String, output: MutableList<JsonObject>, depth: Int = 0) {
        if (depth > 24) return
        if (element.isJsonObject) {
            val obj = element.asJsonObject
            obj.objectOrNull(name)?.let(output::add)
            obj.entrySet().forEach { (_, value) -> collectRenderers(value, name, output, depth + 1) }
        } else if (element.isJsonArray) {
            element.asJsonArray.forEach { collectRenderers(it, name, output, depth + 1) }
        }
    }

    private fun JsonObject.objectOrNull(name: String): JsonObject? =
        get(name)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.arrayOrNull(name: String): JsonArray? =
        get(name)?.takeIf { it.isJsonArray }?.asJsonArray

    private fun JsonObject.stringOrNull(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive }?.asString

    private fun JsonElement.asJsonObjectOrNull(): JsonObject? =
        takeIf { it.isJsonObject }?.asJsonObject

    /**
     * Dedicated video search ("Video" tab). Uses the InnerTube video filter so a music query
     * returns real music videos (with "views" + channel) instead of a handful of video-only
     * entries left over from the general/songs search. All results are flagged `isVideo = true`
     * because the filtered feed drops the explicit "Video" label the parser looks for.
     */
    open suspend fun searchVideos(query: String, limit: Int = 30): Result<List<Track>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext Result.success(emptyList())
        try {
            val videos = queryInnerTube(trimmed, params = VIDEOS_FILTER_PARAMS, limit = limit)
                .filterNot { isGenericYouTubeArtist(it.artist) }
                .map { it.copy(isVideo = true) }
            Log.i(TAG, "✓ YouTube Music video search returned ${videos.size} videos for '$trimmed'")
            Result.success(videos)
        } catch (e: Throwable) {
            Log.w(TAG, "Video search failed for '$trimmed': ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Merges YouTube's general search (native ranking: keeps Music-Video / video-only entries) with
     * the song-filtered search.
     *
     * Order follows the general ranking, so video-only tracks are never pushed out by songs. When the
     * same videoId exists in the song-filtered set, its richer metadata (duration / album / cover)
     * is grafted onto the general entry. Remaining song-only entries are appended afterwards.
     * Dedup: exact id first, then normalized title + the full artist set + duration, so a
     * legitimate feat./remix version is never collapsed into the base song.
     */
    internal fun mergeSearchResults(
        general: List<Track>,
        songs: List<Track>,
        limit: Int
    ): List<Track> {
        val songById = HashMap<String, Track>()
        for (song in songs) songById.putIfAbsent(song.id, song)

        val result = ArrayList<Track>(minOf(limit, general.size + songs.size))
        val seenIds = HashSet<String>()
        val seenKeys = mutableListOf<TrackDedupKey>()
        fun add(track: Track) {
            if (result.size >= limit) return
            if (!seenIds.add(track.id)) return
            val key = dedupKey(track)
            // Same title + same full artist set + same duration (or one unknown)
            // is the same recording. Different feat./remix titles stay distinct.
            val duplicate = key.title.isNotBlank() && seenKeys.any { seen ->
                seen.title == key.title &&
                    seen.artists == key.artists &&
                    (seen.durationMs == key.durationMs || seen.durationMs == 0L || key.durationMs == 0L)
            }
            if (duplicate) return
            seenKeys.add(key)
            result.add(track)
        }

        // 1. General ranking first (videos stay), enriched by the song version of the same video.
        for (item in general) {
            val enriched = songById[item.id]
            add(
                if (enriched == null) item else item.copy(
                    album = item.album ?: enriched.album,
                    durationMs = if (item.durationMs > 0L) item.durationMs else enriched.durationMs,
                    coverUrl = item.coverUrl ?: enriched.coverUrl,
                    artistId = item.artistId ?: enriched.artistId,
                    artists = item.artists?.takeIf { it.isNotEmpty() } ?: enriched.artists
                )
            )
        }
        // 2. Song-only entries not already present.
        for (song in songs) add(song)
        return result
    }

    private data class TrackDedupKey(
        val title: String,
        val artists: String,
        val durationMs: Long
    )

    private fun dedupKey(track: Track): TrackDedupKey {
        val artists = track.artists.orEmpty()
            .map { it.normalized }
            .filter { it.isNotBlank() }
            .sorted()
            .joinToString("|")
            .ifBlank { ArtistCredits.normalize(track.artist) }
        return TrackDedupKey(
            title = ArtistCredits.normalize(track.title),
            artists = artists,
            durationMs = track.durationMs.takeIf { it > 0L } ?: 0L
        )
    }

    /** One search page: the parsed tracks plus the token for the next page, if any. */
    private data class SearchPage(val tracks: List<Track>, val continuation: String?)

    /**
     * Runs the InnerTube search, following continuation tokens until [limit] unique tracks are
     * collected (bounded by [MAX_SEARCH_PAGES]). A single page returns ~20 results, so the
     * "Brani" tab relies on this to reach 50+.
     */
    private fun queryInnerTube(query: String, params: String?, limit: Int): List<Track> {
        val unique = LinkedHashMap<String, Track>()
        var continuation: String? = null
        var pages = 0
        while (pages < MAX_SEARCH_PAGES && unique.size < limit) {
            val page = fetchSearchPage(if (continuation == null) query else null, params, continuation)
            if (page.tracks.isEmpty() && page.continuation == null) break
            for (track in page.tracks) unique.putIfAbsent(track.id, track)
            continuation = page.continuation
            pages++
            if (continuation == null) break
        }
        return unique.values.take(limit)
    }

    private fun fetchSearchPage(query: String?, params: String?, continuation: String?): SearchPage {
        val root = fetchSearchRoot(query, params, continuation) ?: return SearchPage(emptyList(), null)
        return SearchPage(parseSearchTracks(root), findContinuationToken(root))
    }

    internal fun parseSearchTracks(root: JsonElement): List<Track> {
        val renderers = mutableListOf<JsonObject>()
        findResponsiveListItems(root, renderers)
        return renderers.filterNot(::isPodcastEpisode)
            .mapNotNull { parseTrackFromItem(it) }
            .filterNot { isGenericYouTubeArtist(it.artist) }
    }

    /** An episode of a podcast: the search lists them among the songs, "Episode" in the artist's place. */
    private fun isPodcastEpisode(row: JsonObject): Boolean =
        "MUSIC_VIDEO_TYPE_PODCAST_EPISODE" in collectStringField(row, "musicVideoType")

    private fun fetchSearchRoot(query: String?, params: String?, continuation: String? = null): JsonObject? {
        val payloadObj = JsonObject().apply {
            add("context", webRemixContext())
            if (continuation != null) {
                addProperty("continuation", continuation)
            } else {
                addProperty("query", query)
                if (!params.isNullOrBlank()) {
                    addProperty("params", params)
                }
            }
        }

        val requestBody = payloadObj.toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url(YTM_SEARCH_URL)
            .post(requestBody)
            .addHeader("Content-Type", "application/json")
            .addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
            .addHeader("Origin", "https://music.youtube.com")
            .addHeader("Referer", "https://music.youtube.com/")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} from InnerTube search")
            }
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return null
            val root = JsonParser.parseString(body)
            return if (root.isJsonObject) root.asJsonObject else null
        }
    }

    private fun findResponsiveListItems(element: JsonElement, output: MutableList<JsonObject>, depth: Int = 0) {
        if (depth > 20) return
        if (element.isJsonObject) {
            val obj = element.asJsonObject
            if (obj.has("musicResponsiveListItemRenderer") && obj.get("musicResponsiveListItemRenderer").isJsonObject) {
                val renderer = obj.getAsJsonObject("musicResponsiveListItemRenderer")
                output.add(renderer)
            }
            for (entry in obj.entrySet()) {
                findResponsiveListItems(entry.value, output, depth + 1)
            }
        } else if (element.isJsonArray) {
            for (item in element.asJsonArray) {
                findResponsiveListItems(item, output, depth + 1)
            }
        }
    }

    private fun artistFromVideoTitle(title: String): String? {
        if (!title.contains(" - ")) return null
        return title.substringBefore(" - ").trim().takeIf {
            it.isNotBlank() && !isGenericYouTubeArtist(it)
        }
    }

    private fun parseTrackFromItem(item: JsonObject): Track? {
        return try {
            val flexCols = item.getAsJsonArray("flexColumns") ?: return null
            if (flexCols.size() == 0) return null

            // 1. Title & VideoId from Column 0
            val col0Elem = flexCols.get(0)
            if (!col0Elem.isJsonObject) return null
            val col0 = col0Elem.asJsonObject
                .getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
                ?.getAsJsonObject("text")
            val title = extractRunsText(col0).trim()
            if (title.isBlank()) return null

            var videoId = extractVideoId(col0)
            if (videoId == null) {
                val plItemData = item.getAsJsonObject("playlistItemData")
                if (plItemData != null && plItemData.has("videoId") && plItemData.get("videoId").isJsonPrimitive) {
                    videoId = plItemData.get("videoId").asString
                }
            }
            if (videoId == null) {
                val overlay = item.getAsJsonObject("overlay")
                    ?.getAsJsonObject("musicItemThumbnailOverlayRenderer")
                    ?.getAsJsonObject("content")
                    ?.getAsJsonObject("musicPlayButtonRenderer")
                    ?.getAsJsonObject("playNavigationEndpoint")
                    ?.getAsJsonObject("watchEndpoint")
                val vidElem = overlay?.get("videoId")
                if (vidElem != null && vidElem.isJsonPrimitive) {
                    videoId = vidElem.asString
                }
            }
            if (videoId.isNullOrBlank()) return null

            // 2. Artists, album, duration from Column 1
            var artists: List<ArtistCredit> = emptyList()
            var artist = ""
            var album: String? = null
            var albumBrowseId: String? = null
            var durationMs = 0L
            var isVideo = false

            if (flexCols.size() > 1) {
                val col1Elem = flexCols.get(1)
                if (col1Elem.isJsonObject) {
                    val col1 = col1Elem.asJsonObject
                        .getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
                        ?.getAsJsonObject("text")

                    val runs = col1?.getAsJsonArray("runs")
                    if (runs != null && runs.size() > 0) {
                        val parts = mutableListOf<String>()
                        for (r in runs) {
                            if (!r.isJsonObject) continue
                            val run = r.asJsonObject
                            val textElem = run.get("text")
                            if (textElem != null && textElem.isJsonPrimitive) {
                                val t = textElem.asString.trim()
                                if (t.isNotBlank() && t != "•") parts.add(t)
                            }
                        }

                        // Duration (e.g. "3:45" / "1:02:15") and kind label.
                        val durationPart = parts.firstOrNull { durationRegex.matches(it) }
                        if (durationPart != null) {
                            durationMs = parseDurationMs(durationPart)
                            parts.remove(durationPart)
                        }
                        if (parts.firstOrNull()?.equals("Video", ignoreCase = true) == true) isVideo = true

                        // Album comes only from a real album browse endpoint, never
                        // from "the second metadata string" (which is the second artist).
                        val albumInfo = albumInfoFromRuns(col1)
                        albumBrowseId = albumInfo.second
                        val albumTitle = albumInfo.first

                        val textParts = parts.filterNot {
                            durationRegex.matches(it) ||
                                isKindLabel(it) ||
                                parseStreamCount(it) != null ||
                                it.equals("YouTube", ignoreCase = true) ||
                                isGenericYouTubeArtist(it)
                        }
                        val artistPart = textParts.firstOrNull { it != albumTitle }

                        artists = ArtistCredits.fromRuns(col1)
                            .filterNot { isGenericYouTubeArtist(it.name) }
                        if (artists.isEmpty()) {
                            artists = ArtistCredits.fromText(artistPart)
                                .filterNot { isGenericYouTubeArtist(it.name) }
                        }

                        artist = ArtistCredits.displayName(artists)
                        if (artist.isBlank()) {
                            artist = artistFromVideoTitle(title).orEmpty()
                            if (artist.isNotBlank()) artists = ArtistCredits.fromText(artist)
                        }

                        if (!albumTitle.isNullOrBlank() &&
                            !albumTitle.equals(title, ignoreCase = true) &&
                            !albumTitle.equals(artist, ignoreCase = true)) {
                            album = albumTitle
                        }
                    }
                }
            }

            // Duration fallback: fixedColumns / lengthText / any flex column (real YT layouts).
            if (durationMs <= 0L) {
                durationMs = extractDurationMs(item, flexCols)
            }

            // 3. High quality thumbnail artwork
            val artworkUrl = extractThumbnail(item)

            // 4. Popularity ("3.6B plays" for songs, "20M views" for videos)
            val streams = extractStreamCount(flexCols)

            Track(
                id = "yt_$videoId",
                title = title,
                artist = artist,
                album = album,
                // Unknown duration stays 0L; the UI renders "—" instead of a fake "3:00".
                durationMs = durationMs,
                coverUrl = artworkUrl,
                streamUrl = null,
                provider = "YouTube",
                streams = streams,
                isVideo = isVideo,
                albumId = albumBrowseId,
                artistId = ArtistCredits.firstArtistId(artists),
                artists = artists.takeIf { it.isNotEmpty() },
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Failed parsing InnerTube track item: ${t.message}")
            null
        }
    }

    /**
     * Finds an album title/id only when a run really points at an album
     * (`pageType` album or an `MPRE…` browse id). Returns `(title, browseId)`.
     */
    private fun albumInfoFromRuns(textObj: JsonObject?): Pair<String?, String?> {
        val runs = textObj?.get("runs")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null to null
        for (element in runs) {
            if (!element.isJsonObject) continue
            val run = element.asJsonObject
            val browse = run.get("navigationEndpoint")
                ?.takeIf { it.isJsonObject }
                ?.asJsonObject
                ?.get("browseEndpoint")
                ?.takeIf { it.isJsonObject }
                ?.asJsonObject
                ?: continue
            val browseId = browse.optString("browseId")
            val isAlbum = pageType(browse) == "MUSIC_PAGE_TYPE_ALBUM" ||
                browseId?.startsWith("MPRE") == true
            if (!isAlbum) continue
            val title = run.optString("text")?.trim()?.takeIf { it.isNotBlank() }
            return title to browseId
        }
        return null to null
    }

    private fun isKindLabel(value: String): Boolean = when (value.trim().lowercase()) {
        "song", "songs", "video", "videos", "album", "albums",
        "single", "singles", "ep", "eps", "playlist", "playlists" -> true
        else -> false
    }

    private fun extractStreamCount(flexCols: JsonArray): Long? {
        for (index in 0 until flexCols.size()) {
            val column = flexCols.get(index).takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val text = column
                .getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
                ?.getAsJsonObject("text") ?: continue
            val runs = text.getAsJsonArray("runs") ?: continue
            for (run in runs) {
                if (!run.isJsonObject) continue
                val value = run.asJsonObject.get("text")
                    ?.takeIf { it.isJsonPrimitive }?.asString ?: continue
                parseStreamCount(value)?.let { return it }
            }
        }
        return null
    }

    private fun extractRunsText(textObj: JsonObject?): String {
        if (textObj == null) return ""
        val simpleTextElem = textObj.get("simpleText")
        if (simpleTextElem != null && simpleTextElem.isJsonPrimitive) {
            return simpleTextElem.asString
        }
        val runs = textObj.getAsJsonArray("runs") ?: return ""
        val sb = StringBuilder()
        for (elem in runs) {
            if (elem.isJsonObject) {
                val r = elem.asJsonObject
                val textElem = r.get("text")
                if (textElem != null && textElem.isJsonPrimitive) {
                    sb.append(textElem.asString)
                }
            }
        }
        return sb.toString()
    }

    private fun extractVideoId(textObj: JsonObject?): String? {
        val runs = textObj?.getAsJsonArray("runs") ?: return null
        for (elem in runs) {
            if (!elem.isJsonObject) continue
            val nav = elem.asJsonObject.getAsJsonObject("navigationEndpoint") ?: continue
            val watch = nav.getAsJsonObject("watchEndpoint") ?: continue
            val vid = watch.get("videoId")
            if (vid != null && vid.isJsonPrimitive) {
                val s = vid.asString
                if (s.isNotBlank()) return s
            }
        }
        return null
    }

    private fun extractThumbnail(item: JsonObject): String? {
        // `musicResponsiveListItemRenderer` uses `thumbnail`; `musicTwoRowItemRenderer`
        // (artist album/playlist carousels) uses `thumbnailRenderer`.
        val thumbObj = (item.getAsJsonObject("thumbnail") ?: item.getAsJsonObject("thumbnailRenderer"))
            ?.getAsJsonObject("musicThumbnailRenderer")
            ?.getAsJsonObject("thumbnail")
            ?.getAsJsonArray("thumbnails")
            ?: return null

        if (thumbObj.size() == 0) return null
        val last = thumbObj.get(thumbObj.size() - 1)
        if (!last.isJsonObject) return null
        val urlElem = last.asJsonObject.get("url")
        if (urlElem == null || !urlElem.isJsonPrimitive) return null
        val lastThumb = urlElem.asString

        // Enhance resolution from 60x60 / 120x120 to high-res 544x544
        return if (lastThumb.contains("=w") && lastThumb.contains("-h")) {
            lastThumb.replace(Regex("=w\\d+-h\\d+"), "=w544-h544")
        } else {
            lastThumb
        }
    }

    private val durationRegex = Regex("^(\\d{1,2}:)?\\d{1,2}:\\d{2}$")

    /** Extracts a duration (ms) from any real YT Music layout; 0L when unknown. */
    private fun extractDurationMs(item: JsonObject, flexCols: JsonArray): Long {
        for (col in flexCols) {
            if (!col.isJsonObject) continue
            val text = col.asJsonObject
                .getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
                ?.getAsJsonObject("text")
            firstDurationText(text)?.let { return parseDurationMs(it) }
        }
        item.getAsJsonArray("fixedColumns")?.forEach { col ->
            if (col.isJsonObject) {
                val text = col.asJsonObject
                    .getAsJsonObject("musicResponsiveListItemFixedColumnRenderer")
                    ?.getAsJsonObject("text")
                firstDurationText(text)?.let { return parseDurationMs(it) }
            }
        }
        firstDurationText(item.getAsJsonObject("lengthText"))?.let { return parseDurationMs(it) }
        return 0L
    }

    private fun firstDurationText(textObj: JsonObject?): String? {
        if (textObj == null) return null
        val simple = textObj.get("simpleText")
        if (simple != null && simple.isJsonPrimitive) {
            val s = simple.asString.trim()
            if (durationRegex.matches(s)) return s
        }
        textObj.getAsJsonArray("runs")?.forEach { r ->
            if (r.isJsonObject) {
                val t = r.asJsonObject.get("text")
                if (t != null && t.isJsonPrimitive) {
                    val s = t.asString.trim()
                    if (durationRegex.matches(s)) return s
                }
            }
        }
        return null
    }

    private fun parseDurationMs(durationStr: String): Long {
        return try {
            val parts = durationStr.split(":")
            if (parts.size == 2) {
                val min = parts[0].toLong()
                val sec = parts[1].toLong()
                (min * 60 + sec) * 1000L
            } else if (parts.size == 3) {
                val hr = parts[0].toLong()
                val min = parts[1].toLong()
                val sec = parts[2].toLong()
                (hr * 3600 + min * 60 + sec) * 1000L
            } else {
                0L
            }
        } catch (_: Exception) {
            0L
        }
    }

    /**
     * Resolves the best full-length audio stream for a [Track] via /youtubei/v1/player.
     * Tries ANDROID_MUSIC first, then falls back to the IOS client. Never returns 30s previews.
     */
    suspend fun resolveStream(track: Track): StreamSource? = withContext(Dispatchers.IO) {
        try {
            val videoId = resolveVideoId(track) ?: return@withContext null

            // On a mobile network YouTube caps anonymous clients after the first megabyte, so
            // there the signed request goes first; on Wi-Fi the plain one is faster and enough.
            val onCellular = NetworkMonitor.isOnline.value && !NetworkMonitor.isWifiOrEthernet.value

            var info: AudioFormatInfo? = null
            if (onCellular) {
                info = resolveVisionOsWithToken(videoId)?.takeIf { probeStreamUrl(it.url, VISIONOS_UA) }
                if (info != null) Log.i(TAG, "VISIONOS+PO stream resolved for $videoId")
            }

            // 1. Guest VISIONOS client: direct (non-ciphered) urls, no API key.
            if (info == null) {
                info = fetchVisionOsPlayer(videoId)?.let { selectBestAudioFormat(it) }
                if (info != null && !probeStreamUrl(info.url, VISIONOS_UA)) {
                    Log.w(TAG, "VISIONOS stream url refused for $videoId, trying fallback clients")
                    info = null
                }
            }

            // 2. The same client with a PO token: YouTube sees a genuine browser session and
            //    serves the whole song on carriers that cap anonymous clients.
            if (info == null && !onCellular) {
                val signed = resolveVisionOsWithToken(videoId)
                if (signed != null && probeStreamUrl(signed.url, VISIONOS_UA)) info = signed
            }

            // 3. Existing fallback chain: ANDROID_MUSIC, then IOS. One that refuses, or whose url
            //    is refused, leaves the turn to the next.
            for ((client, userAgent) in listOf(YtmClient.ANDROID_MUSIC to ANDROID_MUSIC_UA, YtmClient.IOS to IOS_UA)) {
                if (info != null) break
                info = runCatching { fetchPlayer(videoId, client)?.let { selectBestAudioFormat(it) } }
                    .onFailure { Log.w(TAG, "$client /player failed for $videoId: ${it.message}") }
                    .getOrNull()
                    ?.takeIf { probeStreamUrl(it.url, userAgent) }
            }
            if (info == null) return@withContext null

            StreamSource(
                url = info.url,
                format = info.mimeType,
                quality = qualityForBitrate(info.bitrate),
                provider = "YouTube Music",
                bitrate = if (info.bitrate > 0) info.bitrate / 1000 else null,
                isPreview = false
            )
        } catch (e: Exception) {
            Log.w(TAG, "YouTube Music /player resolution failed for '${track.title}': ${e.message}")
            null
        }
    }

    /**
     * Convenience wrapper returning only the direct audio URL.
     */
    suspend fun resolveStreamUrl(track: Track): String? = resolveStream(track)?.url

    /**
     * The VISIONOS player again, this time with a PO token: YouTube treats the request as coming
     * from a real browser session, so a carrier that throttles anonymous clients cannot cap the
     * song to its first megabyte. Null when BotGuard is unavailable or the request fails.
     */
    private suspend fun resolveVisionOsWithToken(videoId: String): AudioFormatInfo? =
        withContext(Dispatchers.IO) {
            val tokens = PoTokenProvider.tokensFor(videoId) ?: return@withContext null
            var root = requestVisionOsPlayer(videoId, tokens.visitorData, tokens.playerToken)
                ?: return@withContext null
            if (playabilityStatus(root) == "LOGIN_REQUIRED") {
                // The visitor session is spent: a new one (and a new token) is minted once.
                Log.d(TAG, "VISIONOS+PO LOGIN_REQUIRED for $videoId, renewing the visitor")
                PoTokenProvider.invalidate(tokens.visitorData)
                val renewed = PoTokenProvider.tokensFor(videoId) ?: return@withContext null
                root = requestVisionOsPlayer(videoId, renewed.visitorData, renewed.playerToken)
                    ?: return@withContext null
                playabilityStatus(root)?.let { status ->
                    if (status != "OK") Log.d(TAG, "VISIONOS+PO status $status for $videoId")
                }
                val retried = selectBestAudioFormat(root) ?: return@withContext null
                return@withContext retried.copy(
                    url = appendQueryParam(retried.url, "pot", renewed.streamToken)
                )
            }
            playabilityStatus(root)?.let { status ->
                if (status != "OK") Log.d(TAG, "VISIONOS+PO status $status for $videoId")
            }
            val format = selectBestAudioFormat(root) ?: return@withContext null
            // The media url itself must carry the visitor-bound token, or the CDN refuses it.
            format.copy(url = appendQueryParam(format.url, "pot", tokens.streamToken))
        }

    private fun appendQueryParam(url: String, name: String, value: String): String =
        url + (if (url.contains('?')) '&' else '?') + name + "=" + value

    private suspend fun resolveVideoId(track: Track): String? {
        val raw = track.id.removePrefix("yt_").trim()
        if (isValidVideoId(raw)) return raw

        val query = "${track.title} ${track.artist}".trim()
        if (query.isBlank()) return null
        val results = searchTracks(query, limit = 5).getOrNull().orEmpty()
        return results.firstOrNull { it.id.startsWith("yt_") }
            ?.id?.removePrefix("yt_")?.takeIf { isValidVideoId(it) }
    }

    private fun qualityForBitrate(bitrateBps: Int): AudioQuality = when {
        bitrateBps >= 256_000 -> AudioQuality.HIGH
        bitrateBps >= 128_000 -> AudioQuality.MEDIUM
        else -> AudioQuality.LOW
    }

    @Volatile
    private var cachedVisitorData: String? = null
    private val visitorLock = Any()

    private fun getVisitorData(): String? {
        cachedVisitorData?.let { return it }
        synchronized(visitorLock) {
            cachedVisitorData?.let { return it }
            val fetched = fetchVisitorData()
            if (fetched != null) cachedVisitorData = fetched
            return fetched
        }
    }

    private fun fetchVisitorData(): String? = try {
        val request = Request.Builder()
            .url(VISITOR_URL)
            .get()
            .addHeader("User-Agent", VISIONOS_UA)
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            VISITOR_REGEX.find(body)?.groupValues?.getOrNull(1)
        }
    } catch (e: Exception) {
        Log.w(TAG, "Visitor id fetch failed: ${e.message}")
        null
    }

    private fun fetchVisionOsPlayer(videoId: String): JsonObject? {
        var visitor = getVisitorData()
        var root = requestVisionOsPlayer(videoId, visitor)
        if (root != null && playabilityStatus(root) == "LOGIN_REQUIRED") {
            Log.d(TAG, "VISIONOS LOGIN_REQUIRED for $videoId, renewing visitorData and retrying once")
            synchronized(visitorLock) { cachedVisitorData = null }
            visitor = getVisitorData()
            root = requestVisionOsPlayer(videoId, visitor)
        }
        return root
    }

    private fun requestVisionOsPlayer(
        videoId: String,
        visitorData: String?,
        poToken: String? = null
    ): JsonObject? {
        val clientObj = JsonObject().apply {
            addProperty("clientName", VISIONOS_CLIENT_NAME)
            addProperty("clientVersion", VISIONOS_CLIENT_VERSION)
            addProperty("hl", "en")
            addProperty("gl", "US")
            if (!visitorData.isNullOrBlank()) addProperty("visitorData", visitorData)
        }
        val payload = JsonObject().apply {
            add("context", JsonObject().apply { add("client", clientObj) })
            addProperty("videoId", videoId)
            addProperty("contentCheckOk", true)
            addProperty("racyCheckOk", true)
            addProperty("cpn", randomCpn())
            if (!poToken.isNullOrBlank()) {
                add("serviceIntegrityDimensions", JsonObject().apply {
                    addProperty("poToken", poToken)
                })
            }
            add("playbackContext", JsonObject().apply {
                add("contentPlaybackContext", JsonObject().apply {
                    addProperty("html5Preference", "HTML5_PREF_WANTS")
                })
            })
        }
        val builder = Request.Builder()
            .url(VISIONOS_PLAYER_URL)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "*/*")
            .addHeader("Origin", WEB_ORIGIN)
            .addHeader("User-Agent", VISIONOS_UA)
            .addHeader("X-Youtube-Client-Name", VISIONOS_CLIENT_ID)
            .addHeader("X-Youtube-Client-Version", VISIONOS_CLIENT_VERSION)
        if (!visitorData.isNullOrBlank()) {
            builder.addHeader("X-Goog-Visitor-Id", visitorData)
        }
        return try {
            client.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "VISIONOS /player HTTP ${response.code} for $videoId")
                    return null
                }
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) return null
                val parsed = JsonParser.parseString(body)
                if (parsed.isJsonObject) parsed.asJsonObject else null
            }
        } catch (e: Exception) {
            Log.w(TAG, "VISIONOS /player request failed for $videoId: ${e.message}")
            null
        }
    }

    private fun playabilityStatus(root: JsonObject): String? = try {
        root.getAsJsonObject("playabilityStatus")?.get("status")?.asString
    } catch (_: Exception) {
        null
    }

    /**
     * Probes a googlevideo url at its end when its length is known. On some networks (mobile
     * carriers) YouTube serves only the first megabyte of a url and refuses the rest with 403:
     * a probe of the first bytes passes there, and playback then fails on every song.
     */
    private fun probeStreamUrl(url: String, userAgent: String): Boolean {
        val length = CLEN_PARAM_REGEX.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()
        val range = if (length != null && length > 2) "${length - 2}-${length - 1}" else "0-1"
        val served = probeRange(url, userAgent, range)
        if (!served && range != "0-1" && probeRange(url, userAgent, "0-1")) {
            Log.w(TAG, "YouTube serves only the start of this stream on this network: treated as refused")
        }
        return served
    }

    private fun probeRange(url: String, userAgent: String, range: String): Boolean = try {
        val request = Request.Builder()
            .url(url)
            .header("Range", "bytes=$range")
            .header("User-Agent", userAgent)
            .header("Origin", WEB_ORIGIN)
            .header("Referer", "$WEB_ORIGIN/")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            response.isSuccessful || response.code == 206
        }
    } catch (e: Exception) {
        Log.w(TAG, "Stream url probe failed: ${e.message}")
        false
    }

    private fun randomCpn(): String = (0 until 16)
        .map { CPN_ALPHABET[kotlin.random.Random.nextInt(CPN_ALPHABET.length)] }
        .joinToString("")

    private fun fetchPlayer(videoId: String, clientKind: YtmClient): JsonObject? {
        val payload = JsonObject().apply {
            val clientObj = JsonObject().apply {
                when (clientKind) {
                    YtmClient.ANDROID_MUSIC -> {
                        addProperty("clientName", "ANDROID_MUSIC")
                        addProperty("clientVersion", "6.42.51")
                        addProperty("androidSdkVersion", 31)
                        addProperty("osName", "Android")
                        addProperty("osVersion", "12")
                    }
                    YtmClient.IOS -> {
                        addProperty("clientName", "IOS")
                        addProperty("clientVersion", "19.16.2")
                        addProperty("deviceMake", "Apple")
                        addProperty("deviceModel", "iPhone14,3")
                        addProperty("osName", "iPhone")
                        addProperty("osVersion", "15.6.0.19G71")
                    }
                }
                addProperty("hl", "en")
                addProperty("gl", "US")
            }
            add("context", JsonObject().apply { add("client", clientObj) })
            addProperty("videoId", videoId)
            addProperty("contentCheckOk", true)
            addProperty("racyCheckOk", true)
        }

        val userAgent = if (clientKind == YtmClient.ANDROID_MUSIC) ANDROID_MUSIC_UA else IOS_UA
        val request = Request.Builder()
            .url(YTM_PLAYER_URL)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .addHeader("Content-Type", "application/json")
            .addHeader("User-Agent", userAgent)
            .addHeader("Origin", BASE_URL)
            .addHeader("Referer", "$BASE_URL/")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} from InnerTube player")
            }
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return null
            val root = JsonParser.parseString(body)
            return if (root.isJsonObject) root.asJsonObject else null
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Lyrics support: the exact playing video's Lyrics tab and caption transcript.
    // ---------------------------------------------------------------------------------------------

    suspend fun fetchNextJson(videoId: String): JsonObject? = withContext(Dispatchers.IO) {
        if (!isValidVideoId(videoId)) return@withContext null
        val payload = JsonObject().apply {
            add("context", innerTubeContext())
            addProperty("videoId", videoId)
            addProperty("playlistId", "RDAMVM$videoId")
            addProperty("isAudioOnly", true)
        }
        postInnerTube(NEXT_URL, payload)
    }

    suspend fun browseJson(browseId: String, params: String? = null): JsonObject? =
        withContext(Dispatchers.IO) {
            if (browseId.isBlank()) return@withContext null
            val payload = JsonObject().apply {
                add("context", innerTubeContext())
                addProperty("browseId", browseId)
                if (!params.isNullOrBlank()) addProperty("params", params)
            }
            postInnerTube(BROWSE_URL, payload)
        }

    suspend fun fetchTranscriptJson(videoId: String): JsonObject? =
        withContext(Dispatchers.IO) {
            if (!isValidVideoId(videoId)) return@withContext null
            val bytes = byteArrayOf(0x0A, videoId.toByteArray().size.toByte()) +
                videoId.toByteArray()
            val params = java.util.Base64.getEncoder().encodeToString(bytes)
            val payload = JsonObject().apply {
                add("context", innerTubeContext())
                addProperty("params", params)
            }
            postInnerTube(TRANSCRIPT_URL, payload)
        }

    private fun innerTubeContext(): JsonObject = JsonObject().apply {
        add("client", JsonObject().apply {
            addProperty("clientName", "WEB_REMIX")
            addProperty("clientVersion", "1.20240722.01.00")
            addProperty("hl", "en")
            addProperty("gl", "US")
        })
    }

    // ---------------------------------------------------------------------------------------------
    // Signed requests: the listener's YouTube Music account (adapted from BitChord, GPL-3.0).
    // Everything above stays anonymous, as before: search, radio and the player used for streams.
    // ---------------------------------------------------------------------------------------------

    /** A browse page as [account] sees it; null on any failure. */
    suspend fun browseAsAccount(browseId: String, params: String?, account: YouTubeAccount): JsonObject? =
        withContext(Dispatchers.IO) { runCatching { fetchBrowseRoot(browseId, params, account = account) }.getOrNull() }

    /**
     * A browse page as YouTube Music's Android app gets it. Its lyrics page carries the lines as a
     * list (`timedLyricsModel`), with their times when YouTube has them, where the web gets one text.
     */
    suspend fun browseAndroidMusic(browseId: String, params: String?): JsonObject? = withContext(Dispatchers.IO) {
        val payload = JsonObject().apply {
            add("context", JsonObject().apply {
                add("client", JsonObject().apply {
                    addProperty("clientName", "ANDROID_MUSIC")
                    addProperty("clientVersion", ANDROID_MUSIC_VERSION)
                    addProperty("androidSdkVersion", 34)
                    addProperty("osName", "Android")
                    addProperty("hl", "en")
                })
            })
            addProperty("browseId", browseId)
            if (!params.isNullOrBlank()) addProperty("params", params)
        }
        val request = Request.Builder()
            .url("$BROWSE_URL?prettyPrint=false")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .addHeader("Content-Type", "application/json")
            .addHeader("User-Agent", "com.google.android.apps.youtube.music/$ANDROID_MUSIC_VERSION (Linux; U; Android 14) gzip")
            .build()
        runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                JsonParser.parseString(response.body?.string().orEmpty()).takeIf { it.isJsonObject }?.asJsonObject
            }
        }.getOrNull()
    }

    /** Who [account] is, as YouTube Music's own account menu says: name, handle, email, avatar. */
    suspend fun accountInfo(account: YouTubeAccount): Result<YouTubeAccountInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val root = postSigned("account/account_menu", account) {} ?: error("Account menu refused")
            parseAccountMenu(root) ?: error("No signed-in account in the menu")
        }
    }

    /**
     * Posts to InnerTube as [account]: its cookie, a fresh `SAPISIDHASH`, the account of the cookie
     * jar it belongs to (`X-Goog-AuthUser`), its Brand channel (`X-Goog-PageId`) and its identity
     * (`context.user.onBehalfOfUser`). A 401 means Google ended the session: [YouTubeAuth] is told,
     * so the listener is asked to sign in again. Null on any failure.
     */
    internal fun postSigned(
        endpoint: String,
        account: YouTubeAccount,
        hl: String = "en",
        gl: String = "US",
        body: JsonObject.() -> Unit
    ): JsonObject? {
        val sapisid = GoogleSession.sapisidFrom(account.cookie) ?: run {
            YouTubeAuth.markExpired()
            return null
        }
        val version = account.clientVersion?.takeIf { it.isNotBlank() } ?: WEB_REMIX_VERSION
        val payload = JsonObject().apply {
            add("context", JsonObject().apply {
                add("client", JsonObject().apply {
                    addProperty("clientName", "WEB_REMIX")
                    addProperty("clientVersion", version)
                    addProperty("hl", hl)
                    addProperty("gl", gl)
                    account.visitorData?.let { addProperty("visitorData", it) }
                })
                account.dataSyncId?.let { id -> add("user", JsonObject().apply { addProperty("onBehalfOfUser", id) }) }
            })
            body()
        }
        val request = Request.Builder()
            .url("$BASE_URL/youtubei/v1/$endpoint?prettyPrint=false")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .addHeader("Content-Type", "application/json")
            .addHeader("User-Agent", DESKTOP_UA)
            .addHeader("Origin", BASE_URL)
            .addHeader("X-Origin", BASE_URL)
            .addHeader("Referer", "$BASE_URL/")
            .addHeader("Cookie", account.cookie)
            .addHeader("Authorization", GoogleSession.sapisidHash(sapisid))
            .addHeader("X-Goog-AuthUser", account.authUser ?: "0")
            .addHeader("X-Youtube-Client-Name", "67")
            .addHeader("X-Youtube-Client-Version", version)
            .apply {
                account.pageId?.let { addHeader("X-Goog-PageId", it) }
                account.visitorData?.let { addHeader("X-Goog-Visitor-Id", it) }
            }
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    Log.w(TAG, "Signed $endpoint refused: the YouTube Music session has ended")
                    YouTubeAuth.markExpired()
                    return null
                }
                if (!response.isSuccessful) {
                    Log.w(TAG, "Signed $endpoint failed: HTTP ${response.code}")
                    return null
                }
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) return null
                JsonParser.parseString(body).takeIf { it.isJsonObject }?.asJsonObject
            }
        } catch (e: Exception) {
            Log.w(TAG, "Signed $endpoint failed: ${e.javaClass.simpleName}")
            null
        }
    }

    /**
     * The playlists in the listener's library (made or saved), as YouTube Music's Library lists
     * them. Liked Music (`LM`) is left out, as it is read on its own into Favourites, and so is
     * Episodes for Later (`SE`), which holds podcasts.
     */
    suspend fun libraryPlaylists(account: YouTubeAccount): Result<List<YouTubePlaylist>> = withContext(Dispatchers.IO) {
        runCatching {
            val found = LinkedHashMap<String, YouTubePlaylist>()
            var root: JsonObject? = fetchBrowseRoot(LIBRARY_PLAYLISTS, account = account)
                ?: error("Library refused")
            var pages = 0
            while (root != null && pages < 20) {
                pages++
                collectLibraryPlaylists(root, found)
                val next = findContinuationToken(root) ?: break
                root = runCatching { fetchBrowseRoot(LIBRARY_PLAYLISTS, continuation = next, account = account) }.getOrNull()
            }
            found.values.filter { it.playlistId !in NOT_LIBRARY_PLAYLISTS }
        }
    }

    /** Liked Music: the songs the listener gave a thumbs up, newest first. */
    suspend fun likedSongs(account: YouTubeAccount): Result<YouTubePlaylistDetail> =
        getYouTubePlaylist(LIKED_MUSIC, account = account)

    /** Thumbs up ([liked] true), thumbs down (false) or neither (null) on YouTube Music. */
    suspend fun rate(account: YouTubeAccount, videoId: String, liked: Boolean?): Boolean = withContext(Dispatchers.IO) {
        val endpoint = when (liked) {
            true -> "like/like"
            false -> "like/dislike"
            null -> "like/removelike"
        }
        postSigned(endpoint, account) {
            add("target", JsonObject().apply { addProperty("videoId", videoId) })
        } != null
    }

    /** Adds [videoId] to one of the listener's own playlists on YouTube Music. */
    suspend fun addToPlaylist(account: YouTubeAccount, playlistId: String, videoId: String): Boolean = withContext(Dispatchers.IO) {
        postSigned("browse/edit_playlist", account) {
            addProperty("playlistId", playlistId.removePrefix("VL"))
            add("actions", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("action", "ACTION_ADD_VIDEO")
                    addProperty("addedVideoId", videoId)
                    addProperty("dedupeOption", "DEDUPE_OPTION_SKIP")
                })
            })
        }?.get("status")?.asString?.contains("SUCCEEDED") == true
    }

    /** Every playlist card under [root]: a two-row item whose browse endpoint opens a playlist. */
    private fun collectLibraryPlaylists(root: JsonElement, into: MutableMap<String, YouTubePlaylist>) {
        when {
            root.isJsonObject -> {
                val obj = root.asJsonObject
                obj.getAsJsonObject("musicTwoRowItemRenderer")?.let { item ->
                    val browseId = item.getAsJsonObject("navigationEndpoint")
                        ?.getAsJsonObject("browseEndpoint")?.get("browseId")?.asString
                    if (browseId != null && browseId.startsWith("VL")) {
                        val title = item.getAsJsonObject("title")?.getAsJsonArray("runs")
                            ?.joinToString("") { it.asJsonObject.get("text")?.asString.orEmpty() }.orEmpty()
                        // "Author • 9 tracks": only the author, since the count goes stale.
                        val subtitle = item.getAsJsonObject("subtitle")?.getAsJsonArray("runs")
                            ?.firstOrNull()?.asJsonObject?.get("text")?.asString?.takeIf { it.isNotBlank() }
                        val thumb = findObject(item, "thumbnail")?.let { findArrayLastUrl(it) }
                        if (title.isNotBlank()) {
                            val id = browseId.removePrefix("VL")
                            into.putIfAbsent(id, YouTubePlaylist(playlistId = id, browseId = browseId, title = title, author = subtitle, thumbnailUrl = thumb))
                        }
                    }
                }
                for ((_, child) in obj.entrySet()) collectLibraryPlaylists(child, into)
            }
            root.isJsonArray -> root.asJsonArray.forEach { collectLibraryPlaylists(it, into) }
        }
    }

    private fun findArrayLastUrl(element: JsonElement): String? {
        val thumbs = findArray(element, "thumbnails") ?: return null
        return thumbs.lastOrNull()?.asJsonObject?.get("url")?.asString
    }

    private fun findArray(element: JsonElement?, key: String): JsonArray? {
        when {
            element == null -> return null
            element.isJsonObject -> {
                val obj = element.asJsonObject
                obj.get(key)?.takeIf { it.isJsonArray }?.let { return it.asJsonArray }
                for ((_, child) in obj.entrySet()) findArray(child, key)?.let { return it }
            }
            element.isJsonArray -> for (child in element.asJsonArray) findArray(child, key)?.let { return it }
        }
        return null
    }

    private fun parseAccountMenu(root: JsonObject): YouTubeAccountInfo? {
        val header = findObject(root, "activeAccountHeaderRenderer") ?: return null
        fun text(key: String): String = header.get(key)?.let { element ->
            if (!element.isJsonObject) return@let null
            val obj = element.asJsonObject
            obj.get("simpleText")?.asString
                ?: obj.getAsJsonArray("runs")?.joinToString("") { it.asJsonObject.get("text")?.asString.orEmpty() }
        }.orEmpty()
        val avatar = header.getAsJsonObject("accountPhoto")?.getAsJsonArray("thumbnails")
            ?.lastOrNull()?.asJsonObject?.get("url")?.asString
        val name = text("accountName")
        if (name.isBlank()) return null
        return YouTubeAccountInfo(name = name, handle = text("channelHandle"), email = text("email"), avatarUrl = avatar)
    }

    /** The first object under [key] anywhere in [element], depth first. */
    private fun findObject(element: com.google.gson.JsonElement?, key: String): JsonObject? {
        when {
            element == null -> return null
            element.isJsonObject -> {
                val obj = element.asJsonObject
                obj.get(key)?.takeIf { it.isJsonObject }?.let { return it.asJsonObject }
                for ((_, child) in obj.entrySet()) findObject(child, key)?.let { return it }
            }
            element.isJsonArray -> for (child in element.asJsonArray) findObject(child, key)?.let { return it }
        }
        return null
    }

    private fun postInnerTube(url: String, payload: JsonObject): JsonObject? {
        val request = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .addHeader("Content-Type", "application/json")
            .addHeader(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
            )
            .addHeader("Origin", BASE_URL)
            .addHeader("Referer", "$BASE_URL/")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return null
            val root = JsonParser.parseString(body)
            return if (root.isJsonObject) root.asJsonObject else null
        }
    }

    // ---------------------------------------------------------------------------------------------
    // YouTube Music discovery (Milestone 1): artists, albums, playlists (metadata only).
    // ---------------------------------------------------------------------------------------------

    private val artistDetailCache = YouTubeDiscoveryCache<YouTubeArtistDetail>()
    private val albumDetailCache = YouTubeDiscoveryCache<YouTubeAlbumDetail>()
    private val playlistDetailCache = YouTubeDiscoveryCache<YouTubePlaylistDetail>()
    private val radioCache = YouTubeDiscoveryCache<List<Track>>(ttlMs = 15 * 60 * 1000L)
    private val trackMetadataCache = YouTubeDiscoveryCache<TrackMetadata>(ttlMs = 24 * 60 * 60 * 1000L)

    open suspend fun searchArtists(query: String, limit: Int = 20): Result<List<YouTubeArtist>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext Result.success(emptyList())
        try {
            // Dedicated Artists filter first (more real artists, less song noise),
            // then the general ranking as a safety net. Both follow continuations.
            val filtered = queryArtistPages(trimmed, ARTISTS_FILTER_PARAMS, limit)
            val general = if (filtered.size >= limit) {
                emptyList()
            } else {
                queryArtistPages(trimmed, params = null, limit = limit)
            }
            Result.success(mergeArtists(filtered, general, limit))
        } catch (e: Throwable) {
            Log.w(TAG, "searchArtists failed for '$trimmed': ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Follows artist-search continuations until [limit] unique artists are
     * collected (bounded by [MAX_SEARCH_PAGES]). Keeps the upstream order.
     */
    private fun queryArtistPages(
        query: String,
        params: String?,
        limit: Int
    ): List<YouTubeArtist> {
        if (limit <= 0) return emptyList()
        val unique = LinkedHashMap<String, YouTubeArtist>()
        var continuation: String? = null
        var pages = 0
        while (pages < MAX_SEARCH_PAGES && unique.size < limit) {
            val root = fetchSearchRoot(
                query = if (continuation == null) query else null,
                params = params,
                continuation = continuation
            ) ?: break
            val page = parseYouTubeArtistSearch(root, limit - unique.size)
            if (page.isEmpty() && continuation == null) break
            for (artist in page) {
                val key = youTubeArtistKey(artist.browseId, artist.channelId, artist.name)
                unique.putIfAbsent(key, artist)
            }
            continuation = findContinuationToken(root)
            pages++
            if (continuation == null) break
        }
        return unique.values.take(limit)
    }

    /** Merges artist lists (filtered first) with id, then normalized-name dedup. */
    internal fun mergeArtists(
        primary: List<YouTubeArtist>,
        secondary: List<YouTubeArtist>,
        limit: Int
    ): List<YouTubeArtist> {
        val out = ArrayList<YouTubeArtist>(minOf(limit, primary.size + secondary.size))
        val seenIds = HashSet<String>()
        val seenNames = HashSet<String>()
        for (artist in primary + secondary) {
            if (out.size >= limit) break
            val id = artist.browseId?.takeIf { it.isNotBlank() }
                ?: artist.channelId?.takeIf { it.isNotBlank() }
            if (id != null && !seenIds.add(id)) continue
            val nameKey = normalizedNameKey(artist.name)
            if (nameKey.isNotBlank() && !seenNames.add(nameKey)) continue
            out.add(artist)
        }
        return out
    }

    open suspend fun searchAlbums(query: String, limit: Int = 20): Result<List<YouTubeAlbum>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext Result.success(emptyList())
        try {
            // Dedicated Albums filter yields many more results than the general search.
            val albumRoot = fetchSearchRoot(trimmed, params = ALBUMS_FILTER_PARAMS)
            val filtered = albumRoot?.let { parseYouTubeAlbumSearch(it, limit) }.orEmpty()
            if (filtered.size >= limit) return@withContext Result.success(filtered)
            val general = fetchSearchRoot(trimmed, params = null)
                ?.let { parseYouTubeAlbumSearch(it, limit) }.orEmpty()
            Result.success(mergeAlbums(filtered, general, limit))
        } catch (e: Throwable) {
            Log.w(TAG, "searchAlbums failed for '$trimmed': ${e.message}")
            Result.failure(e)
        }
    }

    /** Merges albums (filtered first) with dedup by detail id, then normalized title. */
    internal fun mergeAlbums(
        primary: List<YouTubeAlbum>,
        secondary: List<YouTubeAlbum>,
        limit: Int
    ): List<YouTubeAlbum> {
        val out = ArrayList<YouTubeAlbum>(minOf(limit, primary.size + secondary.size))
        val seenIds = HashSet<String>()
        val seenKeys = HashSet<String>()
        for (album in primary + secondary) {
            if (out.size >= limit) break
            val id = album.detailId
            if (id != null && !seenIds.add(id)) continue
            val key = normalizedNameKey(album.title)
            if (id == null && key.isNotBlank() && !seenKeys.add(key)) continue
            if (key.isNotBlank()) seenKeys.add(key)
            out.add(album)
        }
        return out
    }

    open suspend fun searchPlaylists(query: String, limit: Int = 20): Result<List<YouTubePlaylist>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext Result.success(emptyList())
        try {
            // Dedicated Playlists filter yields many more results than the general search.
            val playlistRoot = fetchSearchRoot(trimmed, params = PLAYLISTS_FILTER_PARAMS)
            val filtered = playlistRoot?.let { parseYouTubePlaylistSearch(it, limit) }.orEmpty()
            if (filtered.size >= limit) return@withContext Result.success(filtered)
            val general = fetchSearchRoot(trimmed, params = null)
                ?.let { parseYouTubePlaylistSearch(it, limit) }.orEmpty()
            Result.success(mergePlaylists(filtered, general, limit))
        } catch (e: Throwable) {
            Log.w(TAG, "searchPlaylists failed for '$trimmed': ${e.message}")
            Result.failure(e)
        }
    }

    /** Merges playlists (filtered first) with dedup by playlist id, then normalized title. */
    internal fun mergePlaylists(
        primary: List<YouTubePlaylist>,
        secondary: List<YouTubePlaylist>,
        limit: Int
    ): List<YouTubePlaylist> {
        val out = ArrayList<YouTubePlaylist>(minOf(limit, primary.size + secondary.size))
        val seenIds = HashSet<String>()
        val seenKeys = HashSet<String>()
        for (playlist in primary + secondary) {
            if (out.size >= limit) break
            val id = playlist.detailId
            if (id != null && !seenIds.add(id)) continue
            val key = normalizedNameKey(playlist.title)
            if (id == null && key.isNotBlank() && !seenKeys.add(key)) continue
            if (key.isNotBlank()) seenKeys.add(key)
            out.add(playlist)
        }
        return out
    }

    open suspend fun getYouTubeArtistDetail(browseId: String): Result<YouTubeArtistDetail> = withContext(Dispatchers.IO) {
        val id = browseId.trim()
        if (id.isBlank()) return@withContext Result.failure(IllegalArgumentException("Blank artist browseId"))
        artistDetailCache.get(id)?.let { return@withContext Result.success(it) }
        try {
            val root = fetchBrowseRoot(id) ?: return@withContext Result.failure(IOException("Empty artist browse response"))
            val detail = parseYouTubeArtistDetail(root)
                ?: return@withContext Result.failure(IllegalStateException("Unparseable artist detail"))
            artistDetailCache.put(id, detail)
            Result.success(detail)
        } catch (e: Throwable) {
            Log.w(TAG, "getYouTubeArtistDetail failed for '$id': ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Resolves the facts the player cannot see from a bare [Track]: the release
     * year YouTube publishes, the channel id, live duration/view count and the
     * artwork title. The playback object is never replaced; callers merge this
     * onto it with [Track.withMetadata].
     *
     * `/player` carries the only reliable publication date for a row that came
     * from search. When the row already knows its album, that album's header is
     * preferred for the year because it is the release year rather than the
     * upload date.
     */
    open suspend fun getTrackMetadata(track: Track): Result<TrackMetadata> = withContext(Dispatchers.IO) {
        val rawId = track.id.removePrefix("yt_").trim()
        if (!isValidVideoId(rawId)) {
            // Spotify/imported rows have no YouTube video to ask. Their album
            // name is still enough to resolve a release year.
            var fallback = fallbackTrackMetadata(track)
            fallback = resolveAlbumMetadata(fallback, track, track.album, track.albumId)
            if (fallback.releaseYear != null) trackMetadataCache.put(track.id, fallback)
            return@withContext Result.success(fallback)
        }
        trackMetadataCache.get(rawId)?.let { return@withContext Result.success(it) }
        try {
            // Each client is independent: one refusing the request must not
            // skip the other two. This was why some tracks had no year at all.
            val root = runCatching { fetchPlayer(rawId, YtmClient.ANDROID_MUSIC) }.getOrNull()
                ?: runCatching { fetchVisionOsPlayer(rawId) }.getOrNull()
                ?: runCatching { fetchPlayer(rawId, YtmClient.IOS) }.getOrNull()

            var resolved = fallbackTrackMetadata(track)
            if (root != null) {
                val parsed = parseTrackMetadata(root, track)
                resolved = resolved.copy(
                    title = parsed.title ?: resolved.title,
                    artist = parsed.artist ?: resolved.artist,
                    artistId = parsed.artistId ?: resolved.artistId,
                    album = parsed.album ?: resolved.album,
                    albumId = parsed.albumId ?: resolved.albumId,
                    durationMs = parsed.durationMs ?: resolved.durationMs,
                    releaseYear = parsed.releaseYear ?: resolved.releaseYear,
                    releaseDate = parsed.releaseDate ?: resolved.releaseDate,
                    streams = parsed.streams ?: resolved.streams,
                    artworkUrl = parsed.artworkUrl ?: resolved.artworkUrl,
                    artists = parsed.artists ?: resolved.artists,
                )
            }

            // BitChord's source: the album header. It wins over the video's
            // upload date when both exist.
            resolved = resolveAlbumMetadata(
                resolved = resolved,
                track = track,
                albumName = resolved.album ?: track.album,
                albumId = resolved.albumId ?: track.albumId,
            )

            // Last chance when this instance never carried an album name/id:
            // the same recording's search row often does.
            if (resolved.releaseYear == null) {
                val found = runCatching {
                    searchTracks("${track.title} ${track.artist}", limit = 8).getOrNull()
                }.getOrNull()?.firstOrNull { it.id == track.id }
                if (found != null) {
                    resolved = resolved.copy(
                        album = resolved.album ?: found.album,
                        albumId = resolved.albumId ?: found.albumId,
                        releaseYear = resolved.releaseYear ?: found.releaseYear,
                        artistId = resolved.artistId ?: found.artistId,
                        artists = resolved.artists?.takeIf { it.isNotEmpty() } ?: found.artists,
                    )
                    resolved = resolveAlbumMetadata(
                        resolved = resolved,
                        track = track,
                        albumName = resolved.album ?: found.album,
                        albumId = resolved.albumId ?: found.albumId,
                    )
                }
            }

            if (resolved.releaseYear != null) trackMetadataCache.put(rawId, resolved)
            Result.success(resolved)
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w(TAG, "getTrackMetadata failed for '$rawId': ${e.message}")
            Result.success(fallbackTrackMetadata(track))
        }
    }

    /**
     * Album header first, like BitChord: the page subtitle/strapline states the
     * release year. Search-by-name is only used when no browse id is known.
     */
    private suspend fun resolveAlbumMetadata(
        resolved: TrackMetadata,
        track: Track,
        albumName: String?,
        albumId: String?,
    ): TrackMetadata {
        var result = resolved
        var id = albumId?.takeIf { it.startsWith("MPRE") }
            ?: result.albumId?.takeIf { it.startsWith("MPRE") }

        if (id != null) {
            val detail = runCatching { getYouTubeAlbumDetail(id).getOrNull() }.getOrNull()
            if (detail != null) {
                result = result.copy(
                    album = result.album ?: detail.album.title,
                    albumId = id,
                    releaseYear = detail.album.releaseYear ?: result.releaseYear,
                    releaseDate = detail.album.releaseDate ?: result.releaseDate,
                )
            }
        }

        if (result.releaseYear == null && !albumName.isNullOrBlank()) {
            val query = "${albumName} ${track.artist}".trim()
            val album = runCatching { searchAlbums(query, limit = 6).getOrNull() }.getOrNull()
                ?.firstOrNull { sameAlbumName(it.title, albumName) }
            if (album != null) {
                id = album.browseId ?: id
                val detail = album.browseId
                    ?.let { runCatching { getYouTubeAlbumDetail(it).getOrNull() }.getOrNull() }
                result = result.copy(
                    album = result.album ?: album.title,
                    albumId = result.albumId ?: album.browseId,
                    releaseYear = detail?.album?.releaseYear ?: album.releaseYear,
                    releaseDate = result.releaseDate ?: detail?.album?.releaseDate,
                )
            }
        }
        return result
    }

    /** Pure parse of the `/player` response; exposed for unit tests. */
    internal fun parseTrackMetadata(root: JsonElement, fallback: Track): TrackMetadata {
        if (!root.isJsonObject) return fallbackTrackMetadata(fallback)
        val obj = root.asJsonObject
        val video = obj.getAsJsonObject("videoDetails")
        val micro = obj.getAsJsonObject("microformat")
            ?.getAsJsonObject("microformatDataRenderer")
        val releaseDate = micro?.stringOrNull("publishDate")
            ?: micro?.stringOrNull("uploadDate")
        val releaseYear = releaseDate
            ?.take(4)
            ?.toIntOrNull()
            ?.takeIf { it in 1900..2100 }
        val durationSeconds = video?.stringOrNull("lengthSeconds")?.toLongOrNull()
        return TrackMetadata(
            title = micro?.stringOrNull("title") ?: video?.stringOrNull("title"),
            artist = video?.stringOrNull("author"),
            artistId = video?.stringOrNull("channelId"),
            album = fallback.album,
            albumId = fallback.albumId,
            durationMs = durationSeconds?.times(1000L)?.takeIf { it > 0L },
            releaseYear = releaseYear,
            releaseDate = releaseDate,
            streams = jsonLong(micro?.get("viewCount")) ?: jsonLong(video?.get("viewCount")),
            artworkUrl = extractMetadataThumbnail(micro ?: JsonObject())
                ?: extractMetadataThumbnail(video ?: JsonObject()),
            artists = fallback.artists?.takeIf { it.isNotEmpty() }
                ?: ArtistCredits.fromText(fallback.artist),
        )
    }

    private fun sameAlbumName(a: String?, b: String?): Boolean {
        fun clean(value: String?): String = value.orEmpty()
            .lowercase()
            .replace(Regex("\\(.*?\\)|\\[.*?]"), " ")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
        val left = clean(a)
        val right = clean(b)
        if (left.isBlank() || right.isBlank()) return false
        if (left == right) return true
        return left.length >= 4 && right.length >= 4 &&
            (left.contains(right) || right.contains(left))
    }

    private fun fallbackTrackMetadata(track: Track) = TrackMetadata(
        title = track.title,
        artist = track.artist,
        artistId = track.artistId,
        album = track.album,
        albumId = track.albumId,
        durationMs = track.durationMs.takeIf { it > 0L },
        releaseYear = track.releaseYear,
        streams = track.streams,
        artworkUrl = track.coverUrl,
        artists = track.artists,
    )

    private fun extractMetadataThumbnail(node: JsonObject): String? {
        val thumbnails = node.getAsJsonObject("thumbnail")
            ?.getAsJsonArray("thumbnails")
            ?: return null
        val last = thumbnails.lastOrNull()?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        return last.stringOrNull("url")?.takeIf { it.isNotBlank() }
    }

    private fun jsonLong(element: JsonElement?): Long? {
        if (element == null || !element.isJsonPrimitive) return null
        val primitive = element.asJsonPrimitive
        return if (primitive.isNumber) primitive.asLong else primitive.asString.toLongOrNull()
    }

    suspend fun getYouTubeAlbumDetail(browseId: String): Result<YouTubeAlbumDetail> = withContext(Dispatchers.IO) {
        val id = browseId.trim()
        if (id.isBlank()) return@withContext Result.failure(IllegalArgumentException("Blank album browseId"))
        albumDetailCache.get(id)?.let { return@withContext Result.success(it) }
        try {
            val root = fetchBrowseRoot(id) ?: return@withContext Result.failure(IOException("Empty album browse response"))
            val detail = parseYouTubeAlbumDetail(root, requestedId = id)
                ?: return@withContext Result.failure(IllegalStateException("Unparseable album detail"))
            albumDetailCache.put(id, detail)
            Result.success(detail)
        } catch (e: Throwable) {
            Log.w(TAG, "getYouTubeAlbumDetail failed for '$id': ${e.message}")
            Result.failure(e)
        }
    }

    suspend fun getYouTubePlaylistDetail(
        playlistId: String,
        account: YouTubeAccount? = null,
        fallbackTitle: String? = null
    ): Result<YouTubePlaylistDetail> = withContext(Dispatchers.IO) {
        val raw = playlistId.trim()
        if (raw.isBlank()) return@withContext Result.failure(IllegalArgumentException("Blank playlist id"))
        val browseId = when {
            raw.startsWith("VL") || raw.startsWith("FEmusic_") || raw.startsWith("MPRE") -> raw
            else -> "VL$raw"
        }
        val bareId = raw.removePrefix("VL")
        // A private playlist read as the listener is never cached for everyone.
        if (account == null) playlistDetailCache.get(browseId)?.let { return@withContext Result.success(it) }
        try {
            var browseError: Throwable? = null
            val root = if (account != null) {
                runCatching { fetchBrowseRoot(browseId, account = account) }
                    .onFailure { browseError = it }
                    .getOrNull()
                    ?: runCatching { fetchBrowseRoot(browseId, account = null) }
                        .onFailure { if (browseError == null) browseError = it }
                        .getOrNull()
            } else {
                runCatching { fetchBrowseRoot(browseId, account = null) }
                    .onFailure { browseError = it }
                    .getOrNull()
            }

            val parsed = root?.let { parseYouTubePlaylistDetail(it, requestedId = browseId, fallbackTitle = fallbackTitle) }
            if (parsed != null && (parsed.tracks.isNotEmpty() || !bareId.startsWith("RD"))) {
                if (account == null) playlistDetailCache.put(browseId, parsed)
                return@withContext Result.success(parsed)
            }

            // Fallback for Radio / Supermix / Mix playlists (RDAMPL, RDTMAK, RDCLAK, RDEM, ...)
            // or dynamic playlists that YouTube Music only serves through /next instead of /browse.
            val nextRoot = fetchPlaylistNextRoot(bareId, account)
            val nextTracks = nextRoot?.let { parseWatchNextTracks(it, limit = 100) }.orEmpty()
            if (nextTracks.isNotEmpty()) {
                val title = parsed?.playlist?.title?.takeIf { it.isNotBlank() }
                    ?: nextRoot?.let { collectRenderers(it, "playlistPanelRenderer").firstOrNull()?.optString("title") }
                        ?.takeIf { it.isNotBlank() }
                    ?: fallbackTitle?.takeIf { it.isNotBlank() }
                    ?: bareId
                val thumb = parsed?.playlist?.thumbnailUrl ?: nextTracks.firstOrNull()?.coverUrl
                val detail = YouTubePlaylistDetail(
                    playlist = YouTubePlaylist(
                        playlistId = bareId,
                        browseId = browseId,
                        title = title,
                        author = parsed?.playlist?.author,
                        trackCount = nextTracks.size,
                        thumbnailUrl = thumb
                    ),
                    tracks = nextTracks,
                    continuation = null
                )
                if (account == null) playlistDetailCache.put(browseId, detail)
                return@withContext Result.success(detail)
            }

            if (parsed != null) {
                if (account == null) playlistDetailCache.put(browseId, parsed)
                return@withContext Result.success(parsed)
            }

            val reason = browseError ?: if (root == null) {
                IOException("Empty playlist browse response")
            } else {
                IllegalStateException("Unparseable playlist detail")
            }
            Log.w(TAG, "getYouTubePlaylistDetail failed for '$browseId': ${reason.message}")
            Result.failure(reason)
        } catch (e: Throwable) {
            Log.w(TAG, "getYouTubePlaylistDetail failed for '$browseId': ${e.message}")
            Result.failure(e)
        }
    }

    private fun fetchPlaylistNextRoot(playlistId: String, account: YouTubeAccount?): JsonObject? {
        if (playlistId.isBlank() || playlistId.startsWith("FEmusic_")) return null
        if (account != null) {
            runCatching {
                postSigned("next", account) {
                    addProperty("playlistId", playlistId)
                    addProperty("isAudioOnly", true)
                }
            }.getOrNull()?.let { return it }
        }
        return runCatching {
            val payloadObj = JsonObject().apply {
                add("context", webRemixContext())
                addProperty("playlistId", playlistId)
                addProperty("isAudioOnly", true)
            }
            val request = Request.Builder()
                .url(NEXT_URL)
                .post(payloadObj.toString().toRequestBody(JSON_MEDIA_TYPE))
                .addHeader("Content-Type", "application/json")
                .addHeader("User-Agent", DESKTOP_UA)
                .addHeader("Origin", "https://music.youtube.com")
                .addHeader("Referer", "https://music.youtube.com/")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) return@use null
                val parsed = JsonParser.parseString(body)
                if (parsed.isJsonObject) parsed.asJsonObject else null
            }
        }.getOrNull()
    }

    /**
     * Fetches a full YouTube Music playlist, following continuation tokens so that playlists
     * larger than the first browse page are returned in their entirety (capped at
     * [MAX_PLAYLIST_SONGS] as a safety guard). Track entries are already playable `yt_` tracks, so
     * no per-track resolution is required. When a page of it cannot be read the result says so, in
     * [YouTubePlaylistDetail.incomplete].
     */
    open suspend fun getYouTubePlaylist(
        playlistId: String,
        onProgress: ((loaded: Int) -> Unit)? = null,
        /** Set to read the playlist as the listener: needed for private ones and Liked Music. */
        account: YouTubeAccount? = null
    ): Result<YouTubePlaylistDetail> = withContext(Dispatchers.IO) {
        val raw = playlistId.trim()
        if (raw.isBlank()) return@withContext Result.failure(IllegalArgumentException("Blank playlist id"))
        try {
            val first = getYouTubePlaylistDetail(raw, account).getOrElse { return@withContext Result.failure(it) }
            onProgress?.invoke(first.tracks.size)
            val whole = restOfYouTubePlaylist(raw, first, account) { onProgress?.invoke(it.tracks.size) }
            Log.i(TAG, "Playlist '$raw' resolved to ${whole.tracks.size} tracks${if (whole.incomplete) ", not to its end" else ""}")
            Result.success(whole)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "getYouTubePlaylist failed for '$raw': ${e.message}")
            Result.failure(e)
        }
    }

    /** [first] with the songs of the pages that follow it; [onPage] gets the playlist as it grows. */
    suspend fun restOfYouTubePlaylist(
        playlistId: String,
        first: YouTubePlaylistDetail,
        account: YouTubeAccount? = null,
        onPage: (YouTubePlaylistDetail) -> Unit = {}
    ): YouTubePlaylistDetail {
        val bareId = playlistId.trim().removePrefix("VL")
        // A mix goes on for as long as it is asked: a couple of hundred songs of it are enough.
        val endless = bareId.startsWith("RD") && !bareId.startsWith("RDCLAK")
        val songs = followSongPages(
            first = YouTubeSongsPage(first.tracks, first.continuation),
            maxSongs = if (endless) MAX_MIX_SONGS else MAX_PLAYLIST_SONGS,
            onPage = { onPage(first.copy(tracks = it)) }
        ) { token -> getYouTubeSongsContinuation("VL$bareId", token, account) }
        return first.copy(tracks = songs.tracks, continuation = null, incomplete = songs.incomplete)
    }

    /** Full artist song list ("Cele mai populare melodii") via the shelf's Show-all endpoint. */
    suspend fun getYouTubeArtistSongs(browseId: String, params: String?): Result<YouTubeSongsPage> =
        withContext(Dispatchers.IO) {
            val id = browseId.trim()
            if (id.isBlank()) return@withContext Result.failure(IllegalArgumentException("Blank songs browseId"))
            try {
                val root = fetchBrowseRoot(id, params)
                    ?: return@withContext Result.failure(IOException("Empty songs browse response"))
                Result.success(parseYouTubeSongsPage(root))
            } catch (e: Throwable) {
                Log.w(TAG, "getYouTubeArtistSongs failed for '$id': ${e.message}")
                Result.failure(e)
            }
        }

    /** Appends the next page of artist songs using the real continuation token. */
    suspend fun getYouTubeSongsContinuation(
        browseId: String,
        continuation: String,
        account: YouTubeAccount? = null
    ): Result<YouTubeSongsPage> =
        withContext(Dispatchers.IO) {
            if (continuation.isBlank()) return@withContext Result.success(YouTubeSongsPage())
            try {
                // The first page may have come without the account, when the signed request was refused.
                val signed = account?.let { runCatching { fetchBrowseRoot(browseId.trim(), null, continuation, it) }.getOrNull() }
                val root = signed ?: fetchBrowseRoot(browseId.trim(), null, continuation)
                    ?: return@withContext Result.failure(IOException("Empty songs continuation response"))
                Result.success(parseYouTubeSongsPage(root))
            } catch (e: Throwable) {
                Log.w(TAG, "getYouTubeSongsContinuation failed: ${e.message}")
                Result.failure(e)
            }
        }

    /**
     * Fetches the YouTube Music "radio"/mix for a seed [videoId] via the InnerTube `/next`
     * (watch-next) endpoint, which returns the auto-generated radio queue
     * (`playlistPanelVideoRenderer` items). Returns only valid playable `yt_` tracks,
     * de-duplicated, capped at [limit]. Cached in-memory for 15 minutes.
     *
     * Note: the bare `browse` endpoint with `browseId=RDAMVM<videoId>` returns HTTP 400; the
     * radio must be requested through `/next` with `playlistId=RDAMVM<videoId>`.
     */
    open suspend fun getYouTubeRadio(videoId: String, limit: Int = 50): Result<List<Track>> =
        withContext(Dispatchers.IO) {
            val vid = videoId.trim().removePrefix("yt_")
            if (!isValidVideoId(vid)) {
                return@withContext Result.failure(IllegalArgumentException("Invalid videoId for radio: $videoId"))
            }
            radioCache.get(vid)?.let { return@withContext Result.success(it.take(limit)) }
            try {
                val root = fetchNextRoot(vid) ?: return@withContext Result.failure(IOException("Empty radio response"))
                val tracks = parseWatchNextTracks(root, limit)
                radioCache.put(vid, tracks)
                Log.i(TAG, "YouTube radio for $vid returned ${tracks.size} tracks")
                Result.success(tracks.take(limit))
            } catch (e: Throwable) {
                Log.w(TAG, "getYouTubeRadio failed for $vid: ${e.message}")
                Result.failure(e)
            }
        }

    /**
     * Artist "top tracks" harvested from the artist detail page. Used as a taste-based
     * recommendation source (followed artists / top played artists) without extra endpoints.
     */
    open suspend fun getYouTubeArtistTopTracks(browseId: String, limit: Int = 20): Result<List<Track>> {
        if (browseId.isBlank()) return Result.failure(IllegalArgumentException("Blank artist browseId"))
        return getYouTubeArtistDetail(browseId).map { detail ->
            detail.topTracks.filter { it.id.startsWith("yt_") }.take(limit)
        }
    }

    private fun fetchBrowseRoot(
        browseId: String,
        params: String? = null,
        continuation: String? = null,
        /** Set to browse as the listener: their library and private playlists. */
        account: YouTubeAccount? = null,
        hl: String = "en",
        gl: String = "US"
    ): JsonObject? {
        if (account != null) {
            return postSigned("browse", account, hl, gl) {
                if (browseId.isNotBlank()) addProperty("browseId", browseId)
                if (!params.isNullOrBlank()) addProperty("params", params)
                if (!continuation.isNullOrBlank()) addProperty("continuation", continuation)
            } ?: throw IOException("Signed browse refused")
        }
        val payloadObj = JsonObject().apply {
            val contextObj = JsonObject().apply {
                val clientObj = JsonObject().apply {
                    addProperty("clientName", "WEB_REMIX")
                    addProperty("clientVersion", "1.20240722.01.00")
                    addProperty("hl", hl)
                    addProperty("gl", gl)
                }
                add("client", clientObj)
            }
            add("context", contextObj)
            if (browseId.isNotBlank()) addProperty("browseId", browseId)
            if (!params.isNullOrBlank()) addProperty("params", params)
            if (!continuation.isNullOrBlank()) addProperty("continuation", continuation)
        }

        val requestBody = payloadObj.toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url(BROWSE_URL)
            .post(requestBody)
            .addHeader("Content-Type", "application/json")
            .addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
            .addHeader("Origin", "https://music.youtube.com")
            .addHeader("Referer", "https://music.youtube.com/")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} from InnerTube browse")
            }
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return null
            val root = JsonParser.parseString(body)
            return if (root.isJsonObject) root.asJsonObject else null
        }
    }

    /** InnerTube `/next` (watch-next) request used to fetch the auto-generated radio queue. */
    private fun fetchNextRoot(videoId: String): JsonObject? {
        val payloadObj = JsonObject().apply {
            val contextObj = JsonObject().apply {
                val clientObj = JsonObject().apply {
                    addProperty("clientName", "WEB_REMIX")
                    addProperty("clientVersion", "1.20240722.01.00")
                    addProperty("hl", "en")
                    addProperty("gl", "US")
                }
                add("client", clientObj)
            }
            add("context", contextObj)
            addProperty("videoId", videoId)
            addProperty("playlistId", "RDAMVM$videoId")
            addProperty("isAudioOnly", true)
        }

        val requestBody = payloadObj.toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url(NEXT_URL)
            .post(requestBody)
            .addHeader("Content-Type", "application/json")
            .addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
            .addHeader("Origin", "https://music.youtube.com")
            .addHeader("Referer", "https://music.youtube.com/")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} from InnerTube next")
            }
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return null
            val root = JsonParser.parseString(body)
            return if (root.isJsonObject) root.asJsonObject else null
        }
    }

    /** Parses the radio queue from a `/next` response (`playlistPanelVideoRenderer` items). */
    internal fun parseWatchNextTracks(root: JsonElement, limit: Int): List<Track> {
        val out = ArrayList<Track>()
        val seen = HashSet<String>()
        for (panel in collectRenderers(root, "playlistPanelVideoRenderer")) {
            if (out.size >= limit) break
            val videoId = panel.optString("videoId")
            if (videoId == null || !isValidVideoId(videoId)) continue
            if (!seen.add(videoId)) continue
            val title = extractRunsText(panel.optObject("title")).trim()
            if (title.isBlank()) continue
            val shortByline = panel.optObject("shortBylineText")
            val longByline = panel.optObject("longBylineText")
            val byline = extractRunsText(shortByline).ifBlank { extractRunsText(longByline) }
            val bylineArtistText = byline.substringBefore('•').trim()
            var artists = ArtistCredits.fromRuns(shortByline)
                .ifEmpty { ArtistCredits.fromRuns(longByline) }
                .filterNot { isGenericYouTubeArtist(it.name) }
            if (artists.isEmpty()) {
                artists = ArtistCredits.fromText(bylineArtistText)
                    .filterNot { isGenericYouTubeArtist(it.name) }
            }
            var artist = ArtistCredits.displayName(artists)
            if (artist.isBlank()) {
                artist = artistFromVideoTitle(title).orEmpty()
                if (artist.isNotBlank()) artists = ArtistCredits.fromText(artist)
            }
            val albumInfo = albumInfoFromRuns(shortByline)
                .let { if (it.first != null) it else albumInfoFromRuns(longByline) }
            val durationMs = parseDurationMs(extractRunsText(panel.optObject("lengthText")))
            val coverUrl = panel.optObject("thumbnail")
                ?.get("thumbnails")
                ?.takeIf { it.isJsonArray }
                ?.asJsonArray
                ?.lastOrNull()
                ?.takeIf { it.isJsonObject }
                ?.asJsonObject
                ?.optString("url")
            out.add(
                Track(
                    id = "yt_$videoId",
                    title = title,
                    artist = artist,
                    album = albumInfo.first,
                    durationMs = durationMs,
                    coverUrl = coverUrl,
                    streamUrl = null,
                    provider = "YouTube",
                    albumId = albumInfo.second,
                    artistId = ArtistCredits.firstArtistId(artists),
                    artists = artists.takeIf { it.isNotEmpty() }
                )
            )
        }
        return out
    }

    // --- Search parsing ---------------------------------------------------------------------------

    internal fun parseYouTubeArtistSearch(root: JsonElement, limit: Int): List<YouTubeArtist> {
        if (limit <= 0) return emptyList()
        val out = ArrayList<YouTubeArtist>()
        val seenIds = HashSet<String>()
        val seenNames = HashSet<String>()

        // 1. Top result (musicCardShelfRenderer) has priority and is emitted first.
        for (card in collectRenderers(root, "musicCardShelfRenderer")) {
            if (out.size >= limit) break
            try {
                val titleObj = card.optObject("title")
                val name = extractRunsText(titleObj).trim()
                if (name.isBlank()) continue
                val subtitleObj = card.optObject("subtitle")
                val subtitle = extractRunsText(subtitleObj).trim()
                // The card title itself must resolve to an artist page. A song
                // top result's title has no artist browse endpoint: falling back
                // to the subtitle artist would classify the *song title* as an
                // artist, which is the bug this guards against.
                val titleBrowse = firstBrowseEndpoint(titleObj)
                val itemBrowse = card.optObject("navigationEndpoint")
                    ?.optObject("browseEndpoint")
                val browse = titleBrowse ?: itemBrowse ?: continue
                val browseId = browse.optString("browseId")
                val titleIsArtist = pageType(titleBrowse) == "MUSIC_PAGE_TYPE_ARTIST" ||
                    browseId?.startsWith("UC") == true
                val kind = classifyEntity(pageType(browse), browseId, subtitle)
                if (kind != YouTubeDiscoveryKind.ARTIST || !titleIsArtist) continue
                val channelId = extractChannelId(titleObj) ?: browseId?.takeIf { it.startsWith("UC") }
                if (!browseId.isNullOrBlank() && !seenIds.add(browseId)) continue
                val nameKey = normalizedNameKey(name)
                if (nameKey.isNotBlank()) seenNames.add(nameKey)
                out.add(YouTubeArtist(browseId, channelId, name, extractThumbnail(card), subtitle.ifBlank { null }))
            } catch (_: Exception) {
            }
        }

        // 2. Responsive list rows (id may live at item level, not on the title run).
        for (item in collectRenderers(root, "musicResponsiveListItemRenderer")) {
            if (out.size >= limit) break
            try {
                val col0 = flexColumnText(item, 0) ?: continue
                val title = extractRunsText(col0).trim()
                if (title.isBlank()) continue
                val subtitle = subtitleText(item)
                val colBrowse = firstBrowseEndpoint(col0)
                val itemBrowse = item.optObject("navigationEndpoint")?.optObject("browseEndpoint")
                val browse = colBrowse ?: itemBrowse
                val browseId = browse?.optString("browseId")
                val kind = classifyEntity(pageType(itemBrowse) ?: pageType(colBrowse), browseId, subtitle)
                if (kind != YouTubeDiscoveryKind.ARTIST) continue
                val channelId = extractChannelId(col0)
                    ?: browseId?.takeIf { pageType(itemBrowse) == "MUSIC_PAGE_TYPE_ARTIST" }
                if (!browseId.isNullOrBlank() && !seenIds.add(browseId)) continue
                val nameKey = normalizedNameKey(title)
                if (nameKey.isNotBlank() && !seenNames.add(nameKey)) continue
                out.add(YouTubeArtist(browseId, channelId, title, extractThumbnail(item), subtitle.ifBlank { null }))
            } catch (_: Exception) {
            }
        }

        // 3. Artist carousels (some queries return a dedicated "Artists" shelf / two-row items).
        for (carousel in collectRenderers(root, "musicCarouselShelfRenderer")) {
            if (out.size >= limit) break
            for (item in collectRenderers(carousel, "musicTwoRowItemRenderer")) {
                if (out.size >= limit) break
                try {
                    val title = extractRunsText(item.optObject("title")).trim()
                    if (title.isBlank()) continue
                    val browseId = item.optObject("navigationEndpoint")
                        ?.optObject("browseEndpoint")?.optString("browseId")
                    if (browseId == null || !browseId.startsWith("UC")) continue
                    val subtitle = extractRunsText(item.optObject("subtitle")).trim()
                    if (!seenIds.add(browseId)) continue
                    val nameKey = normalizedNameKey(title)
                    if (nameKey.isNotBlank() && !seenNames.add(nameKey)) continue
                    out.add(YouTubeArtist(browseId, browseId, title, extractThumbnail(item), subtitle.ifBlank { null }))
                } catch (_: Exception) {
                }
            }
        }
        return out
    }

    internal fun parseYouTubeAlbumSearch(root: JsonElement, limit: Int): List<YouTubeAlbum> {
        if (limit <= 0) return emptyList()
        val out = ArrayList<YouTubeAlbum>()
        val seenIds = HashSet<String>()
        val seenKeys = HashSet<String>()
        for (item in collectRenderers(root, "musicResponsiveListItemRenderer")) {
            if (out.size >= limit) break
            try {
                val col0 = flexColumnText(item, 0) ?: continue
                val title = extractRunsText(col0).trim()
                if (title.isBlank()) continue
                val segments = subtitleSegments(item)
                val subtitle = segments.joinToString(" • ")
                val colBrowse = firstBrowseEndpoint(col0)
                val itemBrowse = item.optObject("navigationEndpoint")?.optObject("browseEndpoint")
                val browseId = (colBrowse ?: itemBrowse)?.optString("browseId")
                val itemWatchPid = item.optObject("navigationEndpoint")?.optObject("watchEndpoint")?.optString("playlistId")
                val playlistId = extractWatchPlaylistId(col0) ?: itemWatchPid
                val kind = classifyEntity(pageType(itemBrowse) ?: pageType(colBrowse), browseId, subtitle)
                if (kind != YouTubeDiscoveryKind.ALBUM) continue
                val artist = firstMeaningfulSegment(segments)
                val year = firstYear(subtitle)
                val idKey = browseId ?: playlistId
                if (idKey != null) {
                    if (!seenIds.add(idKey)) continue
                } else {
                    val key = "${normalizedNameKey(title)}|${normalizedNameKey(artist ?: "")}"
                    if (!seenKeys.add(key)) continue
                }
                out.add(YouTubeAlbum(browseId, playlistId, title, artist, year, extractThumbnail(item)))
            } catch (_: Exception) {
            }
        }

        // Also collect album carousels (two-row items) when the response includes them.
        for (carousel in collectRenderers(root, "musicCarouselShelfRenderer")) {
            if (out.size >= limit) break
            for (item in collectRenderers(carousel, "musicTwoRowItemRenderer")) {
                if (out.size >= limit) break
                try {
                    val title = extractRunsText(item.optObject("title")).trim()
                    if (title.isBlank()) continue
                    val browseId = item.optObject("navigationEndpoint")
                        ?.optObject("browseEndpoint")?.optString("browseId")
                    val playlistId = item.optObject("navigationEndpoint")
                        ?.optObject("watchEndpoint")?.optString("playlistId")
                    val isAlbum = (browseId != null && browseId.startsWith("MPRE")) ||
                        (playlistId != null && playlistId.startsWith("OLAK"))
                    if (!isAlbum) continue
                    val subtitle = extractRunsText(item.optObject("subtitle"))
                    val year = firstYear(subtitle)
                    val artist = subtitle.split('•').map { it.trim() }
                        .firstOrNull { it.any { c -> c.isLetter() } && !Regex("^\\d{4}$").matches(it) }
                    val idKey = browseId ?: playlistId
                    if (idKey != null && !seenIds.add(idKey)) continue
                    out.add(YouTubeAlbum(browseId, playlistId, title, artist, year, extractThumbnail(item)))
                } catch (_: Exception) {
                }
            }
        }
        return out
    }

    internal fun parseYouTubePlaylistSearch(root: JsonElement, limit: Int): List<YouTubePlaylist> {
        if (limit <= 0) return emptyList()
        val out = ArrayList<YouTubePlaylist>()
        val seenIds = HashSet<String>()
        val seenKeys = HashSet<String>()
        for (item in collectRenderers(root, "musicResponsiveListItemRenderer")) {
            if (out.size >= limit) break
            try {
                val col0 = flexColumnText(item, 0) ?: continue
                val title = extractRunsText(col0).trim()
                if (title.isBlank()) continue
                val segments = subtitleSegments(item)
                val subtitle = segments.joinToString(" • ")
                val colBrowse = firstBrowseEndpoint(col0)
                val itemBrowse = item.optObject("navigationEndpoint")?.optObject("browseEndpoint")
                val browseId = (colBrowse ?: itemBrowse)?.optString("browseId")
                val itemWatchPid = item.optObject("navigationEndpoint")?.optObject("watchEndpoint")?.optString("playlistId")
                val playlistFromWatch = extractWatchPlaylistId(col0) ?: itemWatchPid
                val kind = classifyEntity(pageType(itemBrowse) ?: pageType(colBrowse), browseId, subtitle)
                if (kind != YouTubeDiscoveryKind.PLAYLIST) continue
                val author = firstMeaningfulSegment(segments)
                val trackCount = parseTrackCount(subtitle)
                val playlistId = playlistFromWatch ?: browseId?.removePrefix("VL")?.takeIf { it.isNotBlank() }
                val idKey = playlistId ?: browseId
                if (idKey != null) {
                    if (!seenIds.add(idKey)) continue
                } else {
                    val key = "${normalizedNameKey(title)}|${normalizedNameKey(author ?: "")}"
                    if (!seenKeys.add(key)) continue
                }
                out.add(YouTubePlaylist(playlistId, browseId, title, author, trackCount, extractThumbnail(item)))
            } catch (_: Exception) {
            }
        }
        return out
    }

    // --- Detail parsing ---------------------------------------------------------------------------

    internal fun parseYouTubeArtistDetail(root: JsonElement): YouTubeArtistDetail? {
        val header = collectRenderers(root, "musicImmersiveHeaderRenderer").firstOrNull()
            ?: collectRenderers(root, "musicVisualHeaderRenderer").firstOrNull()
            ?: return null
        val name = extractRunsText(header.optObject("title")).trim()
        if (name.isBlank()) return null

        val browseId = collectStringField(header, "browseId").firstOrNull { it.startsWith("UC") }
            ?: collectStringField(root, "browseId").firstOrNull { it.startsWith("UC") }
        // Real audience text: prefer InnerTube "monthlyListenerCount", else the subscriber count.
        val listenerText = extractRunsText(header.optObject("monthlyListenerCount")).trim()
        val subscriberText = collectRenderers(header, "subscribeButtonRenderer").firstOrNull()
            ?.let { extractRunsText(it.optObject("subscriberCountText")).trim() }
            .orEmpty()
        val subtitle = listenerText.ifBlank {
            subscriberText.takeIf { it.isNotBlank() }?.let { "$it subscribers" }.orEmpty()
        }
        val artist = YouTubeArtist(
            browseId = browseId,
            channelId = browseId?.takeIf { it.startsWith("UC") },
            name = name,
            thumbnailUrl = extractThumbnail(header),
            subtitle = subtitle.takeIf { it.isNotBlank() }
        )

        val songsEndpoint = parseArtistSongsEndpoint(root)
        return YouTubeArtistDetail(
            artist = artist,
            topTracks = parseArtistTopTracks(root),
            albums = parseArtistAlbums(root),
            playlists = parseArtistPlaylists(root),
            singlesOrEps = parseArtistSinglesOrEps(root),
            videos = parseArtistVideos(root),
            songsBrowseId = songsEndpoint?.first,
            songsBrowseParams = songsEndpoint?.second
        )
    }

    internal fun parseYouTubeAlbumDetail(root: JsonElement, requestedId: String? = null): YouTubeAlbumDetail? {
        val header = collectRenderers(root, "musicDetailHeaderRenderer").firstOrNull()
            ?: collectRenderers(root, "musicResponsiveHeaderRenderer").firstOrNull()
            ?: return null
        val title = extractRunsText(header.optObject("title")).trim()
        if (title.isBlank()) return null

        val subtitle = extractRunsText(header.optObject("subtitle"))
        val strapline = extractRunsText(header.optObject("straplineTextOne"))
        // BitChord reads both header lines: current albums put the artist in
        // the strapline and "Album • 2024" in the subtitle, older ones pack
        // everything into one of them. Taking only one loses the year.
        val headerLine = listOf(strapline, subtitle)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" • ")
        val segments = headerLine.split('•').map { it.trim() }.filter { it.isNotBlank() }
        val artist = strapline.takeIf { it.isNotBlank() } ?: firstMeaningfulSegment(segments)
        val year = firstYear(headerLine)
        // "Album", "Single" or "EP": the first words of the line are the artist's name.
        val type = segments.firstOrNull(::isKindWord)
        val trackCount = parseTrackCount(extractRunsText(header.optObject("secondSubtitle")))

        // The page does not state its own id: the ids in it are of the other editions of the album.
        val browseId = requestedId?.takeIf { it.startsWith("MPRE") }
            ?: collectStringField(header, "browseId").firstOrNull { it.startsWith("MPRE") }
            ?: collectStringField(root, "browseId").firstOrNull { it.startsWith("MPRE") }
            ?: firstBrowseEndpointDeep(header)?.optString("browseId")?.takeIf { it.startsWith("MPRE") }
        val playlistId = collectStringField(root, "playlistId").firstOrNull()
        val coverUrl = extractThumbnail(header)
        val album = YouTubeAlbum(
            browseId = browseId,
            playlistId = playlistId,
            title = title,
            artist = artist,
            year = year,
            thumbnailUrl = coverUrl,
            releaseYear = year?.toIntOrNull(),
            releaseDate = null,
            trackCount = trackCount,
            type = type
        )
        val fallbackArtist = artist?.takeUnless(::isGenericYouTubeArtist)
            ?: artistFromVideoTitle(title).orEmpty()
        val fallbackCredits = ArtistCredits.fromText(fallbackArtist)
        val tracks = parseFirstShelfTracks(root).map { track ->
            val inheritedArtist = track.artist.takeUnless(::isGenericYouTubeArtist)
                ?: fallbackArtist
            val inheritedCredits = track.artists?.takeIf { it.isNotEmpty() }
                ?: ArtistCredits.fromText(inheritedArtist)
            track.copy(
                artist = inheritedArtist,
                album = track.album ?: title,
                coverUrl = track.coverUrl ?: coverUrl,
                releaseYear = track.releaseYear ?: album.releaseYear,
                albumId = track.albumId ?: browseId,
                artistId = track.artistId ?: ArtistCredits.firstArtistId(inheritedCredits)
                    ?: ArtistCredits.firstArtistId(fallbackCredits),
                artists = inheritedCredits.takeIf { it.isNotEmpty() },
            )
        }
        return YouTubeAlbumDetail(album, tracks)
    }

    internal fun parseYouTubePlaylistDetail(
        root: JsonElement,
        requestedId: String? = null,
        fallbackTitle: String? = null
    ): YouTubePlaylistDetail? {
        val header = collectRenderers(root, "musicDetailHeaderRenderer").firstOrNull()
            ?: collectRenderers(root, "musicEditablePlaylistDetailHeaderRenderer").firstOrNull()?.let { editable ->
                collectRenderers(editable, "musicDetailHeaderRenderer").firstOrNull()
                    ?: collectRenderers(editable, "musicResponsiveHeaderRenderer").firstOrNull()
            }
            ?: collectRenderers(root, "musicResponsiveHeaderRenderer").firstOrNull()
            ?: collectRenderers(root, "musicVisualHeaderRenderer").firstOrNull()
            ?: collectRenderers(root, "musicImmersiveHeaderRenderer").firstOrNull()

        val songs = parseYouTubeSongsPage(root)
        val tracks = songs.tracks
        val headerTitle = header?.let { extractRunsText(it.optObject("title")).trim() }.orEmpty()
        val title = headerTitle.ifBlank { fallbackTitle?.trim().orEmpty() }
        if (title.isBlank() && tracks.isEmpty()) return null

        val subtitle = header?.let { extractRunsText(it.optObject("subtitle")) }.orEmpty()
        val strapline = header?.let { extractRunsText(it.optObject("straplineTextOne")) }.orEmpty()
        val facepileAuthor = header?.optObject("facepile")
            ?.optObject("avatarStackViewModel")
            ?.optObject("text")
            ?.optString("content")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
        val segments = subtitle.ifBlank { strapline }.split('•').map { it.trim() }.filter { it.isNotBlank() }
        val author = strapline.takeIf { it.isNotBlank() } ?: facepileAuthor ?: firstMeaningfulSegment(segments)
        val trackCount = header?.let { parseTrackCount(extractRunsText(it.optObject("secondSubtitle"))) }

        val watchPlaylist = collectStringField(root, "playlistId").firstOrNull()
        val browseId = requestedId ?: collectStringField(root, "browseId").firstOrNull()
        val playlistId = watchPlaylist ?: browseId?.removePrefix("VL")?.takeIf { it.isNotBlank() }
        val thumb = header?.let { extractThumbnail(it) } ?: tracks.firstOrNull()?.coverUrl
        val playlist = YouTubePlaylist(
            playlistId = playlistId,
            browseId = browseId,
            title = title.ifBlank { playlistId.orEmpty() },
            author = author,
            trackCount = trackCount,
            thumbnailUrl = thumb
        )
        return YouTubePlaylistDetail(playlist, tracks, songs.continuation)
    }

    private fun parseArtistTopTracks(root: JsonElement): List<Track> {
        val shelves = collectRenderers(root, "musicShelfRenderer")
        if (shelves.isEmpty()) return emptyList()
        val songShelf = shelves.firstOrNull { shelf ->
            extractRunsText(shelf.optObject("title")).contains("song", ignoreCase = true)
        }
        val candidates = if (songShelf != null) listOf(songShelf) else shelves
        for (shelf in candidates) {
            val tracks = collectRenderers(shelf, "musicResponsiveListItemRenderer")
                .mapNotNull { parseTrackFromItem(it) }
            if (tracks.isNotEmpty()) return tracks
        }
        return emptyList()
    }

    private fun carouselTitle(carousel: JsonObject): String =
        extractRunsText(
            carousel.optObject("header")
                ?.optObject("musicCarouselShelfBasicHeaderRenderer")
                ?.optObject("title")
        ).lowercase()

    private fun artistAlbumsFromCarousels(root: JsonElement, predicate: (String) -> Boolean): List<YouTubeAlbum> {
        val out = ArrayList<YouTubeAlbum>()
        val seen = HashSet<String>()
        for (carousel in collectRenderers(root, "musicCarouselShelfRenderer")) {
            if (!predicate(carouselTitle(carousel))) continue
            for (item in collectRenderers(carousel, "musicTwoRowItemRenderer")) {
                try {
                    val title = extractRunsText(item.optObject("title")).trim()
                    if (title.isBlank()) continue
                    val browseId = item.optObject("navigationEndpoint")
                        ?.optObject("browseEndpoint")?.optString("browseId")
                    if (browseId != null && !browseId.startsWith("MPRE")) continue
                    val subtitle = extractRunsText(item.optObject("subtitle"))
                    val year = firstYear(subtitle)
                    val type = subtitle.split('•').map { it.trim() }
                        .firstOrNull { it.any { c -> c.isLetter() } && !Regex("^\\d{4}$").matches(it) }
                    val key = browseId ?: "${normalizedNameKey(title)}|${year ?: ""}"
                    if (!seen.add(key)) continue
                    out.add(
                        YouTubeAlbum(
                            browseId = browseId,
                            playlistId = null,
                            title = title,
                            artist = null,
                            year = year,
                            thumbnailUrl = extractThumbnail(item),
                            releaseYear = year?.toIntOrNull(),
                            type = type
                        )
                    )
                } catch (_: Exception) {
                }
            }
        }
        return out.take(50)
    }

    private fun parseArtistAlbums(root: JsonElement): List<YouTubeAlbum> =
        artistAlbumsFromCarousels(root) { t -> t.contains("album") && !t.contains("featured") }

    private fun parseArtistSinglesOrEps(root: JsonElement): List<YouTubeAlbum> =
        artistAlbumsFromCarousels(root) { t -> t.contains("single") || t.contains("ep") }

    /** Musical videos (navigationEndpoint.watchEndpoint) as playable `yt_` tracks. */
    private fun parseArtistVideos(root: JsonElement): List<Track> {
        val out = ArrayList<Track>()
        val seen = HashSet<String>()
        for (carousel in collectRenderers(root, "musicCarouselShelfRenderer")) {
            if (!carouselTitle(carousel).contains("video")) continue
            for (item in collectRenderers(carousel, "musicTwoRowItemRenderer")) {
                try {
                    val title = extractRunsText(item.optObject("title")).trim()
                    if (title.isBlank()) continue
                    val videoId = item.optObject("navigationEndpoint")
                        ?.optObject("watchEndpoint")?.optString("videoId")
                        ?: continue
                    val id = "yt_$videoId"
                    if (!seen.add(id)) continue
                    val subtitleObj = item.optObject("subtitle")
                    val artistText = extractRunsText(subtitleObj).substringBefore('•').trim()
                    var artists = ArtistCredits.fromRuns(subtitleObj)
                        .filterNot { isGenericYouTubeArtist(it.name) }
                    if (artists.isEmpty()) {
                        artists = ArtistCredits.fromText(artistText)
                            .filterNot { isGenericYouTubeArtist(it.name) }
                    }
                    var artist = ArtistCredits.displayName(artists)
                    if (artist.isBlank()) {
                        artist = artistFromVideoTitle(title).orEmpty()
                        if (artist.isNotBlank()) artists = ArtistCredits.fromText(artist)
                    }
                    out.add(
                        Track(
                            id = id,
                            title = title,
                            artist = artist,
                            album = null,
                            durationMs = 0L,
                            coverUrl = extractThumbnail(item),
                            streamUrl = null,
                            provider = "YouTube",
                            isVideo = true,
                            artistId = ArtistCredits.firstArtistId(artists),
                            artists = artists.takeIf { it.isNotEmpty() }
                        )
                    )
                } catch (_: Exception) {
                }
            }
        }
        return out.take(50)
    }

    private fun parseArtistPlaylists(root: JsonElement): List<YouTubePlaylist> {
        val out = ArrayList<YouTubePlaylist>()
        val seen = HashSet<String>()
        for (carousel in collectRenderers(root, "musicCarouselShelfRenderer")) {
            for (item in collectRenderers(carousel, "musicTwoRowItemRenderer")) {
                try {
                    val title = extractRunsText(item.optObject("title")).trim()
                    if (title.isBlank()) continue
                    val browseId = item.optObject("navigationEndpoint")
                        ?.optObject("browseEndpoint")?.optString("browseId")
                    if (browseId == null || !browseId.startsWith("VL")) continue
                    val playlistId = browseId.removePrefix("VL")
                    if (playlistId.isBlank() || !seen.add(playlistId)) continue
                    out.add(
                        YouTubePlaylist(
                            playlistId = playlistId,
                            browseId = browseId,
                            title = title,
                            author = null,
                            trackCount = null,
                            thumbnailUrl = extractThumbnail(item)
                        )
                    )
                } catch (_: Exception) {
                }
            }
        }
        return out.take(50)
    }

    private fun parseFirstShelfTracks(root: JsonElement): List<Track> {
        for (shelf in collectRenderers(root, "musicShelfRenderer")) {
            val tracks = collectRenderers(shelf, "musicResponsiveListItemRenderer")
                .mapNotNull { parseTrackFromItem(it) }
            if (tracks.isNotEmpty()) return tracks
        }
        return emptyList()
    }

    /**
     * A page of a song list: the shelf of a playlist or of an artist's songs, or what follows it,
     * which comes as bare rows. The next page is the one the list itself names: the page around it
     * names one too, but of the songs YouTube suggests adding, which are not in the list.
     */
    internal fun parseYouTubeSongsPage(root: JsonElement): YouTubeSongsPage {
        fun page(list: JsonElement) = YouTubeSongsPage(
            tracks = collectRenderers(list, "musicResponsiveListItemRenderer").mapNotNull { parseTrackFromItem(it) },
            continuation = findContinuationToken(list)
        )
        collectRenderers(root, "musicPlaylistShelfRenderer").firstOrNull()?.let { return page(it) }
        collectRenderers(root, "musicShelfRenderer").forEach { shelf ->
            page(shelf).takeIf { it.tracks.isNotEmpty() }?.let { return it }
        }
        val answer = root.asJsonObjectOrNull() ?: return YouTubeSongsPage()
        val following = answer.arrayOrNull("onResponseReceivedActions")
            ?: answer.objectOrNull("continuationContents")
                ?.let { it.objectOrNull("musicPlaylistShelfContinuation") ?: it.objectOrNull("musicShelfContinuation") }
        return following?.let(::page) ?: YouTubeSongsPage()
    }

    /**
     * The token of the page after [root], a search or browse response or a list in one. Only what
     * really holds one is read, so a stray "token" field is never followed.
     */
    internal fun findContinuationToken(root: JsonElement): String? =
        collectRenderers(root, "continuationItemRenderer").firstNotNullOfOrNull { item ->
            item.optObject("continuationEndpoint")?.optObject("continuationCommand")
                ?.optString("token")?.takeIf { it.isNotBlank() }
        } ?: collectRenderers(root, "nextContinuationData").firstNotNullOfOrNull { next ->
            next.optString("continuation")?.takeIf { it.isNotBlank() }
        }

    /** Reads the "Show all songs" browse endpoint from the artist "Top songs" shelf. */
    private fun parseArtistSongsEndpoint(root: JsonElement): Pair<String?, String?>? {
        val shelves = collectRenderers(root, "musicShelfRenderer")
        val shelf = shelves.firstOrNull {
            extractRunsText(it.optObject("title")).contains("song", ignoreCase = true)
        } ?: shelves.firstOrNull() ?: return null
        val browse = shelf.optObject("bottomEndpoint")?.optObject("browseEndpoint") ?: return null
        val id = browse.optString("browseId").orEmpty().takeIf { it.isNotBlank() } ?: return null
        val params = browse.optString("params").orEmpty().takeIf { it.isNotBlank() }
        return id to params
    }

    // --- Parsing helpers --------------------------------------------------------------------------

    private fun collectRenderers(
        element: JsonElement?,
        key: String,
        output: MutableList<JsonObject> = mutableListOf(),
        depth: Int = 0
    ): MutableList<JsonObject> {
        if (element == null || depth > 25) return output
        if (element.isJsonObject) {
            val obj = element.asJsonObject
            val child = obj.get(key)
            if (child != null && child.isJsonObject) output.add(child.asJsonObject)
            for (entry in obj.entrySet()) {
                collectRenderers(entry.value, key, output, depth + 1)
            }
        } else if (element.isJsonArray) {
            for (e in element.asJsonArray) {
                collectRenderers(e, key, output, depth + 1)
            }
        }
        return output
    }

    private fun collectStringField(
        element: JsonElement?,
        field: String,
        output: MutableList<String> = mutableListOf(),
        depth: Int = 0
    ): MutableList<String> {
        if (element == null || depth > 25) return output
        if (element.isJsonObject) {
            val obj = element.asJsonObject
            val v = obj.get(field)
            if (v != null && v.isJsonPrimitive) {
                try {
                    output.add(v.asString)
                } catch (_: Exception) {
                }
            }
            for (entry in obj.entrySet()) {
                collectStringField(entry.value, field, output, depth + 1)
            }
        } else if (element.isJsonArray) {
            for (e in element.asJsonArray) {
                collectStringField(e, field, output, depth + 1)
            }
        }
        return output
    }

    private fun JsonObject.optObject(name: String): JsonObject? {
        val e = get(name) ?: return null
        return if (e.isJsonObject) e.asJsonObject else null
    }

    private fun JsonObject.optString(name: String): String? {
        val e = get(name) ?: return null
        if (!e.isJsonPrimitive) return null
        return try {
            e.asString
        } catch (_: Exception) {
            null
        }
    }

    private fun flexColumnText(item: JsonObject, index: Int): JsonObject? {
        val cols = item.get("flexColumns") ?: return null
        if (!cols.isJsonArray) return null
        val arr = cols.asJsonArray
        if (index < 0 || index >= arr.size()) return null
        val colElem = arr.get(index)
        if (!colElem.isJsonObject) return null
        return colElem.asJsonObject
            .optObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optObject("text")
    }

    private fun subtitleText(item: JsonObject): String {
        val text = flexColumnText(item, 1) ?: return ""
        return extractRunsText(text).replace('•', ' ').replace(Regex("\\s+"), " ").trim()
    }

    private fun subtitleSegments(item: JsonObject): List<String> {
        val text = flexColumnText(item, 1) ?: return emptyList()
        return extractRunsText(text).split('•').map { it.trim() }.filter { it.isNotBlank() }
    }

    private fun firstBrowseEndpoint(textObj: JsonObject?): JsonObject? {
        val runs = textObj?.get("runs") ?: return null
        if (!runs.isJsonArray) return null
        for (run in runs.asJsonArray) {
            if (!run.isJsonObject) continue
            val browse = run.asJsonObject.optObject("navigationEndpoint")?.optObject("browseEndpoint")
            if (browse != null) return browse
        }
        return null
    }

    private fun firstBrowseEndpointDeep(element: JsonElement?, depth: Int = 0): JsonObject? {
        if (element == null || depth > 25) return null
        if (element.isJsonObject) {
            val obj = element.asJsonObject
            obj.optObject("browseEndpoint")?.let { return it }
            for (entry in obj.entrySet()) {
                firstBrowseEndpointDeep(entry.value, depth + 1)?.let { return it }
            }
        } else if (element.isJsonArray) {
            for (e in element.asJsonArray) {
                firstBrowseEndpointDeep(e, depth + 1)?.let { return it }
            }
        }
        return null
    }

    private fun pageType(browseEndpoint: JsonObject?): String? =
        browseEndpoint?.optObject("browseEndpointContextSupportedConfigs")
            ?.optObject("browseEndpointContextMusicConfig")
            ?.optString("pageType")

    private fun classifyByPageType(pt: String?): YouTubeDiscoveryKind = when (pt) {
        "MUSIC_PAGE_TYPE_ARTIST" -> YouTubeDiscoveryKind.ARTIST
        "MUSIC_PAGE_TYPE_ALBUM" -> YouTubeDiscoveryKind.ALBUM
        "MUSIC_PAGE_TYPE_PLAYLIST" -> YouTubeDiscoveryKind.PLAYLIST
        else -> YouTubeDiscoveryKind.UNKNOWN
    }

    /**
     * Resolves the entity kind. A present-but-unsupported [pageType] (e.g. USER_CHANNEL, PODCAST)
     * is authoritative and yields UNKNOWN, so profiles/podcasts are never misclassified by id shape.
     */
    private fun classifyEntity(pageType: String?, browseId: String?, subtitle: String): YouTubeDiscoveryKind {
        if (pageType != null) return classifyByPageType(pageType)
        val byId = classifyDiscoveryBrowseId(browseId)
        if (byId != YouTubeDiscoveryKind.UNKNOWN) return byId
        return classifyBySubtitle(subtitle)
    }

    private fun extractWatchPlaylistId(textObj: JsonObject?): String? {
        val runs = textObj?.get("runs") ?: return null
        if (!runs.isJsonArray) return null
        for (run in runs.asJsonArray) {
            if (!run.isJsonObject) continue
            val nav = run.asJsonObject.optObject("navigationEndpoint") ?: continue
            nav.optObject("watchEndpoint")?.optString("playlistId")?.takeIf { it.isNotBlank() }?.let { return it }
            nav.optObject("watchPlaylistEndpoint")?.optString("playlistId")?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    private fun extractChannelId(textObj: JsonObject?): String? {
        val runs = textObj?.get("runs") ?: return null
        if (!runs.isJsonArray) return null
        for (run in runs.asJsonArray) {
            if (!run.isJsonObject) continue
            val base = run.asJsonObject.optObject("navigationEndpoint")
                ?.optObject("browseEndpoint")?.optString("canonicalBaseUrl") ?: continue
            val match = Regex("/channel/([A-Za-z0-9_-]+)").find(base) ?: continue
            return match.groupValues[1]
        }
        return null
    }

    private fun classifyBySubtitle(subtitle: String): YouTubeDiscoveryKind {
        val s = subtitle.lowercase()
        return when {
            Regex("\\bartist\\b").containsMatchIn(s) -> YouTubeDiscoveryKind.ARTIST
            Regex("\\balbum\\b|\\bsingle\\b|\\bep\\b").containsMatchIn(s) -> YouTubeDiscoveryKind.ALBUM
            Regex("\\bplaylist\\b").containsMatchIn(s) -> YouTubeDiscoveryKind.PLAYLIST
            else -> YouTubeDiscoveryKind.UNKNOWN
        }
    }

    private fun firstMeaningfulSegment(segments: List<String>): String? =
        segments.firstOrNull { it.isNotBlank() && !isKindWord(it) && !isYearToken(it) }

    private fun isKindWord(value: String): Boolean =
        KIND_WORDS.contains(value.trim().lowercase())

    private fun isYearToken(value: String): Boolean = Regex("^\\d{4}$").matches(value.trim())

    private fun firstYear(value: String): String? =
        Regex("\\b(\\d{4})\\b").find(value)?.groupValues?.get(1)

    private fun parseTrackCount(value: String): Int? {
        val match = Regex("(\\d+)\\s*(brano|brani|track|tracks|song|songs)", RegexOption.IGNORE_CASE)
            .find(value) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    private fun normalizedNameKey(value: String): String =
        value.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")

    private val KIND_WORDS = setOf(
        "song", "songs", "video", "videos", "album", "albums", "single", "singles",
        "ep", "eps", "playlist", "playlists", "artist", "artists",
        // The home is asked in the app's language.
        "brano", "brani", "singolo", "singoli", "artista", "artisti", "cântec", "melodie", "albume"
    )
}


/** True for YouTube's generic channel labels, which are not usable as a track artist. */
internal fun isGenericYouTubeArtist(value: String): Boolean {
    val normalized = value.trim().lowercase()
    return normalized.isBlank() ||
        normalized == "youtube" ||
        normalized == "youtube music" ||
        normalized == "youtube music - topic" ||
        normalized == "auto-generated by youtube"
}

/** Who a signed-in YouTube Music identity is, for the account row. */
data class YouTubeAccountInfo(val name: String, val handle: String, val email: String, val avatarUrl: String?)
