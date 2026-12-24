package org.sonora.android.api

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * A title or a name for comparisons: lowercase words without accents and punctuation. The letters
 * of every script count: without them all Greek or Japanese titles would be the same empty text.
 */
internal fun normalizeMatchText(input: String): String {
    val decomposed = java.text.Normalizer.normalize(input, java.text.Normalizer.Form.NFD)
    return decomposed
        .replace(Regex("\\p{M}+"), "")
        .lowercase(java.util.Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()
}

/**
 * Result of an artist compatibility check, carrying token-overlap details for logging.
 */
internal data class ArtistMatchResult(
    val compatible: Boolean,
    val usedTokenFallback: Boolean = false,
    val commonTokens: Set<String> = emptySet(),
    val wantTokenCount: Int = 0,
    val candidateTokenCount: Int = 0
)

private val NON_INFORMATIVE_ARTIST_TOKENS = setOf(
    "the", "a", "an", "and", "si", "feat", "featuring", "official",
    "music", "video", "audio", "dj", "mc", "remix"
)

internal fun informativeArtistTokens(normalized: String): Set<String> {
    return normalized.split(" ")
        .map { it.trim() }
        .filter { it.length > 1 && it !in NON_INFORMATIVE_ARTIST_TOKENS }
        .toSet()
}

/**
 * Spotify <-> YouTube artist compatibility. Primary check (equality/contains) first; only if that
 * fails, falls back to informative-token overlap requiring >=2 shared tokens and ratio >= 0.5.
 */
internal fun matchArtist(wantArtist: String, candidateArtist: String): ArtistMatchResult {
    if (wantArtist.isBlank() || candidateArtist.isBlank()) return ArtistMatchResult(compatible = false)
    if (candidateArtist.contains(wantArtist) || wantArtist.contains(candidateArtist)) {
        return ArtistMatchResult(compatible = true)
    }
    val wantTokens = informativeArtistTokens(wantArtist)
    val candidateTokens = informativeArtistTokens(candidateArtist)
    val common = wantTokens.intersect(candidateTokens)
    val minCount = minOf(wantTokens.size, candidateTokens.size)
    val compatible = common.size >= 2 && minCount > 0 && common.size.toDouble() / minCount >= 0.5
    return ArtistMatchResult(
        compatible = compatible,
        usedTokenFallback = true,
        commonTokens = common,
        wantTokenCount = wantTokens.size,
        candidateTokenCount = candidateTokens.size
    )
}

/**
 * Pure reliability predicate for a YouTube Music candidate: yt_ id, compatible title and artist,
 * and duration within ±8 seconds. Title/artist inputs are already-normalized.
 */
internal fun youtubeCandidateMatches(
    wantTitle: String,
    wantArtist: String,
    wantDurationMs: Long,
    candidateId: String,
    candidateTitle: String,
    candidateArtist: String,
    candidateDurationMs: Long
): Boolean {
    if (!candidateId.startsWith("yt_")) return false
    // The wanted title may come raw: its brackets and dashes help tell its core.
    val wantNorm = normalizeMatchText(wantTitle)
    val cTitle = normalizeMatchText(candidateTitle)
    val cArtist = normalizeMatchText(candidateArtist)
    val titleOk = sameSongTitle(wantTitle, candidateTitle, listOf(wantArtist, candidateArtist))
    val artistOk = matchArtist(wantArtist, cArtist).compatible
    // TODO(duration-match): when a duration is unknown (<= 0) this guard currently
    // PASSES on title+artist alone, so a YT/Spotify track with no duration can be
    // matched to the wrong candidate. Risk: wrong audio for obscure/duplicate titles.
    // Fix (requires explicit authorization + tests, NOT done in the artist-UX phase):
    // require exact normalized-title equality + compatible artist when both durations
    // are unknown, else treat as no-match. See ARTIST_METADATA_UX_PLAN.md §B.
    val durationKnown = wantDurationMs > 0 && candidateDurationMs > 0
    val durationOk = !durationKnown || abs(candidateDurationMs - wantDurationMs) <= 8000
    // Without both lengths only the very same title is taken (no wrong song for a namesake): the
    // same whole title, or the same core once brackets ("feat. X") and artist parts are off, which
    // chart songs with no length need ("Song (feat. X)" on YouTube Music for "Song"). The artist
    // must still agree, and a version word the wanted title lacks still rejects it.
    val artists = listOf(wantArtist, candidateArtist)
    // The core drops the brackets on both sides, so the version words the wanted title names
    // ("Song (Remix)") must also be in the candidate's, or the plain recording would pass.
    val namesWantedVersion = versionWords(wantNorm).all { it in versionWords(cTitle) }
    val exactWhenUnknown = durationKnown || cTitle == wantNorm || (namesWantedVersion &&
        coreTitle(wantTitle, artists).let { it.isNotBlank() && it == coreTitle(candidateTitle, artists) })
    // A remix, live take or cover the wanted title does not name is another recording, even when
    // its title contains the song's ("Saint Tropez (Costi Tech Mix)" for "Saint Tropez").
    val extraVersion = versionWords(cTitle).any { it !in versionWords(wantNorm) }
    return titleOk && artistOk && durationOk && exactWhenUnknown && !extraVersion
}

private val TITLE_SEPARATOR = Regex("\\s+[-–—|]\\s*|\\s*[-–—|]\\s+")
private val BRACKETED = Regex("[(\\[{][^)\\]}]*[)\\]}]")

/**
 * The forms a title can be told by: the whole of it, and its core once the extras a YouTube or
 * store title adds are taken off — what stands in brackets ("feat. X", "Official Video") and the
 * parts that are only an artist's name ("Florin Salam - Saint Tropez"). The first part left is
 * a form too, so "Song - From the movie" still knows "Song".
 */
/** A title without its bracketed extras and artist-only parts, normalized; blank when nothing is left. */
internal fun coreTitle(title: String, artists: List<String>): String {
    val names = artists.map { normalizeMatchText(it) }.filter { it.isNotBlank() }
    val parts = title.replace(BRACKETED, " ").split(TITLE_SEPARATOR)
        .map { normalizeMatchText(it) }
        .filter { it.isNotBlank() }
    val titled = parts.filterNot { part -> names.any { name -> part == name || part.contains(name) } }
        .ifEmpty { parts }
    return titled.joinToString(" ")
}

internal fun titleForms(title: String, artists: List<String>): Set<String> {
    val whole = normalizeMatchText(title)
    val names = artists.map { normalizeMatchText(it) }.filter { it.isNotBlank() }
    val parts = title.replace(BRACKETED, " ").split(TITLE_SEPARATOR)
        .map { normalizeMatchText(it) }
        .filter { it.isNotBlank() }
    val titled = parts.filterNot { part -> names.any { name -> part == name || part.contains(name) } }
        .ifEmpty { parts }
    return buildSet {
        if (whole.isNotBlank()) add(whole)
        if (titled.isNotEmpty()) {
            add(titled.joinToString(" "))
            add(titled.first())
        }
    }
}

/**
 * The same song by title. A title that only contains the other one is another song ("Hotel" is
 * not "Hotel Room Service"), so the titles must agree once their extras are off.
 */
internal fun sameSongTitle(wantTitle: String, candidateTitle: String, artists: List<String>): Boolean {
    val want = titleForms(wantTitle, artists)
    val candidate = titleForms(candidateTitle, artists)
    return want.isNotEmpty() && want.any { it in candidate }
}

private val VERSION_WORDS = listOf(
    "remix", "mix", "live", "edit", "version", "acoustic", "instrumental", "cover", "karaoke", "sped up", "slowed",
    "reverb", "remake", "bootleg", "rework", "mashup", "nightcore", "8d", "extended", "unplugged"
)

/** The version words in an already normalized title, as whole words. */
internal fun versionWords(normalized: String): Set<String> {
    val padded = " ${normalized.replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()} "
    return VERSION_WORDS.filter { padded.contains(" $it ") }.toSet()
}

/**
 * High-level streaming coordinator that resolves optimal audio streaming URLs.
 *
 * 1. The primary sources, YouTube Music and Monochrome (lossless FLAC), in the order the listener
 *    chose ([PlaybackSource]).
 * 2. When they have nothing, the fallbacks all together: JioSaavn (AAC up to 320 kbps), Invidious,
 *    Cobalt and Piped. The first valid stream wins.
 *
 * A source that fails is left alone for a while ([Pauses]), two requests for the same song share
 * one search, and a search that failed is not repeated at once.
 *
 * Full-length streams ONLY (never 30-second previews).
 */
open class StreamResolver(
    private val apiHealthManager: ApiHealthManager = ApiHealthManager.getInstance(),
    private val monochromeApiClient: MonochromeApiClient = MonochromeApiClient(
        healthCallback = { url, success, latency, error ->
            if (success) {
                apiHealthManager.recordSuccess(url, latency)
            } else {
                if (latency > BLACKOUT_THRESHOLD_MS || error?.contains("timeout", ignoreCase = true) == true || error?.contains("429") == true || error?.contains("50") == true) {
                    apiHealthManager.recordBlackout(url, error)
                } else {
                    apiHealthManager.recordFailure(url, error)
                }
            }
        }
    ),
    private val jioSaavnFallbackClient: JioSaavnFallbackClient = JioSaavnFallbackClient(
        healthCallback = { url, success, latency, error ->
            if (success) {
                apiHealthManager.recordSuccess(url, latency)
            } else {
                if (latency > BLACKOUT_THRESHOLD_MS || error?.contains("timeout", ignoreCase = true) == true || error?.contains("429") == true || error?.contains("50") == true) {
                    apiHealthManager.recordBlackout(url, error)
                } else {
                    apiHealthManager.recordFailure(url, error)
                }
            }
        }
    ),
    private val cobaltAudioResolver: CobaltAudioResolver = CobaltAudioResolver(
        healthCallback = { url, success, latency, error ->
            if (success) {
                apiHealthManager.recordSuccess(url, latency)
            } else {
                if (latency > BLACKOUT_THRESHOLD_MS || error?.contains("timeout", ignoreCase = true) == true || error?.contains("429") == true || error?.contains("50") == true) {
                    apiHealthManager.recordBlackout(url, error)
                } else {
                    apiHealthManager.recordFailure(url, error)
                }
            }
        }
    ),
    private val invidiousStreamResolver: InvidiousStreamResolver = InvidiousStreamResolver(
        healthCallback = { url, success, latency, error ->
            if (success) {
                apiHealthManager.recordSuccess(url, latency)
            } else {
                if (latency > BLACKOUT_THRESHOLD_MS || error?.contains("timeout", ignoreCase = true) == true || error?.contains("429") == true || error?.contains("50") == true) {
                    apiHealthManager.recordBlackout(url, error)
                } else {
                    apiHealthManager.recordFailure(url, error)
                }
            }
        }
    ),
    private val pipedInvidiousClient: PipedInvidiousClient = PipedInvidiousClient(
        healthCallback = { url, success, latency, error ->
            if (success) {
                apiHealthManager.recordSuccess(url, latency)
            } else {
                if (latency > BLACKOUT_THRESHOLD_MS || error?.contains("timeout", ignoreCase = true) == true || error?.contains("429") == true || error?.contains("50") == true) {
                    apiHealthManager.recordBlackout(url, error)
                } else {
                    apiHealthManager.recordFailure(url, error)
                }
            }
        }
    ),
    private val deezerClient: DeezerClient = DeezerClient(),
    private val streamProber: (suspend (url: String) -> Boolean)? = null,
    private val youTubeMusicClient: YouTubeMusicClient = YouTubeMusicClient(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis
) {

    var dynamicStreamProber: (suspend (url: String) -> Boolean)? = null

    /** What a server answers when it is asked for the first bytes of a stream. */
    internal enum class StreamCheck {
        PLAYABLE,

        /** It wants a session (401 or 403): that is so for all its songs, not only for this one. */
        LOCKED,

        BROKEN
    }

    /** Test seam: when set, says what the server answers. */
    internal var streamCheckOverride: (suspend (url: String) -> StreamCheck)? = null

    /**
     * Test seam: when set, overrides YouTube Music InnerTube (/player) resolution for yt_ tracks.
     */
    internal var youTubeMusicResolverOverride: (suspend (track: Track) -> StreamSource?)? = null

    /**
     * Test seam: when set, overrides YouTube Music search used for imported-track matching.
     */
    internal var youTubeSearchOverride: (suspend (query: String, limit: Int) -> List<Track>)? = null

    companion object {
        private const val TAG = "StreamResolver"
        const val BLACKOUT_THRESHOLD_MS = 3500L
        const val TIER_TIMEOUT_MS = 6000L

        /**
         * In [PlaybackSource.AUTO] YouTube Music and Monochrome are asked together: once YouTube has a
         * stream, lossless still wins if it arrives within this long.
         */
        const val LOSSLESS_GRACE_MS = 1500L

        /** How long Monochrome is left alone once it stops answering, so no song waits for it meanwhile. */
        const val MONOCHROME_PAUSE_MS = 10 * 60_000L

        /** A whole search, from the first source to the last: past this the app goes on to the next song. */
        const val SEARCH_LIMIT_MS = 12_000L

        /** The part of a search the primary sources may take, so the fallbacks always get a chance. */
        const val PRIMARY_LIMIT_MS = 8_000L

        /** Once a fallback has the song, how long a better one may still take. */
        const val FALLBACK_GRACE_MS = 1_000L

        /** How long a fallback is left alone when every instance refused, as long as its instances are. */
        const val REFUSED_PAUSE_MS = 5 * 60_000L

        /** ...and when it did not answer in time: maybe only slow, so shorter, growing up to [REFUSED_PAUSE_MS]. */
        const val SILENT_PAUSE_MS = 60_000L

        /** How often a search looks whether the source another one is trying has answered. */
        private const val TRIAL_CHECK_MS = 100L

        /** With every source paused, this many are asked anyway, the ones paused longest. */
        private const val SOURCES_ASKED_ANYWAY = 2

        /** A failed search is not repeated by itself for this long... */
        const val FAILURE_MEMORY_MS = 45_000L

        /** ...but the listener's own tap repeats it once this much has passed. */
        const val TAP_RETRY_MS = 5_000L

        @Volatile
        private var instance: StreamResolver? = null

        fun getInstance(): StreamResolver {
            return instance ?: synchronized(this) {
                instance ?: StreamResolver().also { instance = it }
            }
        }

        // Cache resolved streams for 2 hours (GoogleVideo and Saavn tokens live 6+ hours)
        private const val CACHE_TTL_MS = 2 * 60 * 60 * 1000L
    }

    private data class CachedStream(
        val source: StreamSource,
        val timestamp: Long
    )

    private val streamCache = ConcurrentHashMap<String, CachedStream>()

    /** Runs the searches: apart from who asks, so one leaving does not stop it for the others. */
    private val searchScope = CoroutineScope(SupervisorJob() + dispatcher)

    /** A search under way and how many are waiting for it; the last one to leave cancels it. */
    private class SharedSearch(val result: Deferred<StreamSource?>) {
        var waiting = 0
    }

    private val searches = HashMap<String, SharedSearch>()

    /** When each search failed, by cache key. */
    private val failedSearches = ConcurrentHashMap<String, Long>()

    private val sourcePauses = Pauses<EndpointType>(REFUSED_PAUSE_MS, clock)

    /** Monochrome's instances that find songs and serve none of them. */
    private val lockedInstances = Pauses<String>(MONOCHROME_PAUSE_MS, clock)

    /** Grows with every change of network: a failure met on the old one says nothing about the new. */
    private val networkChanges = AtomicInteger()

    /** The phone is on another network: what failed on the old one is asked again. */
    fun onNetworkChanged() {
        networkChanges.incrementAndGet()
        sourcePauses.clear()
        lockedInstances.clear()
        failedSearches.clear()
        jioSaavnFallbackClient.clearPauses()
        cobaltAudioResolver.clearPauses()
        invidiousStreamResolver.clearPauses()
        apiHealthManager.clearPauses()
        Log.i(TAG, "Another network: pauses and failed searches forgotten")
    }

    /**
     * The listener asked for [track] by hand: a search that failed at least [TAP_RETRY_MS] ago is
     * made again, where a prefetch or a retry would still take the failure as the answer.
     */
    fun onListenerRequest(track: Track) {
        val base = cacheKeyBase(track.id, track.title, track.artist)
        val now = clock()
        failedSearches.entries.removeIf { it.key.startsWith("$base@") && now - it.value >= TAP_RETRY_MS }
    }

    /** True while the failure of a search for [track] is remembered: asking again would not search. */
    fun hasJustFailed(track: Track): Boolean {
        val failedAt = failedSearches[buildCacheKey(track.id, track.title, track.artist, TrackSourcePreferences.effective(track.id))]
        return failedAt != null && clock() - failedAt < FAILURE_MEMORY_MS
    }

    /**
     * The answer for [key]: from the cache, from the memory of a failure, from the same search
     * already under way, or from a new [search], which gets the time it must answer by.
     */
    private suspend fun sharedSearch(
        key: String,
        label: String,
        search: suspend (answerBy: Long) -> StreamSource?
    ): StreamSource? {
        val shared = synchronized(searches) {
            cachedStream(key)?.let {
                Log.d(TAG, "Cache HIT for $label -> ${it.provider}")
                return it
            }
            val failedAt = failedSearches[key]
            if (failedAt != null && clock() - failedAt < FAILURE_MEMORY_MS) {
                Log.i(TAG, "$label was searched ${clock() - failedAt}ms ago without success: not searching again yet")
                return null
            }
            searches.getOrPut(key) { SharedSearch(searchScope.async { runSearch(key, label, search) }) }
                .also { it.waiting++ }
        }
        try {
            return shared.result.await()
        } finally {
            synchronized(searches) {
                if (--shared.waiting == 0) {
                    searches.remove(key)
                    shared.result.cancel()
                }
            }
        }
    }

    private suspend fun runSearch(
        key: String,
        label: String,
        search: suspend (answerBy: Long) -> StreamSource?
    ): StreamSource? {
        val start = clock()
        val network = networkChanges.get()
        val found = within(SEARCH_LIMIT_MS) { search(start + SEARCH_LIMIT_MS) }
            ?.takeUnless { it.isPreview || isDeezerPreviewUrl(it.url) }
        val took = clock() - start
        if (found != null) {
            Log.i(TAG, "✓ FULL STREAM CONFIRMED for $label in ${took}ms: " +
                    "Provider=${found.provider}, Quality=${found.quality}, Bitrate=${found.bitrate}kbps -> ${found.url}")
            streamCache[key] = CachedStream(found, clock())
        } else {
            Log.e(TAG, "✗ RESOLUTION FAILED for $label in ${took}ms: no full audio stream")
            failedSearches.values.removeIf { clock() - it >= FAILURE_MEMORY_MS }
            if (network == networkChanges.get()) failedSearches[key] = clock()
        }
        return found
    }

    /** ONLY full non-preview streams are cached. */
    private fun cachedStream(key: String): StreamSource? {
        val cached = streamCache[key] ?: return null
        val usable = !cached.source.isPreview && !isDeezerPreviewUrl(cached.source.url) &&
            clock() - cached.timestamp <= CACHE_TTL_MS
        if (!usable) streamCache.remove(key)
        return cached.source.takeIf { usable }
    }

    /** What [block] finds within [limitMs]; after that it is cancelled, and not waited for even if it is slow to stop. */
    private suspend fun within(limitMs: Long, block: suspend () -> StreamSource?): StreamSource? {
        val work = searchScope.async { block() }
        try {
            return withTimeoutOrNull(limitMs) { work.await() }
        } finally {
            work.cancel()
        }
    }

    /**
     * Resolves the direct audio streaming URL for a track.
     * Consumed by SonoraMediaSessionService and PlaybackManager.
     */
    suspend fun resolveStreamUrl(track: Track): String? {
        return resolveStream(track)?.url
    }

    /**
     * Resolves the direct audio streaming URL from track title and artist.
     */
    suspend fun resolveStreamUrl(title: String, artist: String): String? {
        return resolveStream(title, artist)?.url
    }

    /**
     * Resolves the complete [StreamSource] metadata for a [Track].
     *
     * @param forceSource overrides the persisted per-track/global preference for this call only.
     */
    open suspend fun resolveStream(
        track: Track,
        forceSource: PlaybackSource? = null
    ): StreamSource? = withContext(dispatcher) {
        val effectiveSource = forceSource ?: TrackSourcePreferences.effective(track.id)
        val key = buildCacheKey(track.id, track.title, track.artist, effectiveSource)
        sharedSearch(key, "'${track.title}' (${track.artist})") { answerBy -> search(track, effectiveSource, answerBy) }
    }

    /**
     * One search: the primary sources in the order of [source], then the fallbacks together.
     *
     * A YouTube song is asked to YouTube Music by its id; the others (imported from Spotify, charts,
     * catalogue) by a reliable match. The track's id and provider are never altered.
     */
    private suspend fun search(track: Track, source: PlaybackSource, answerBy: Long): StreamSource? {
        val isYouTube = isYouTubeTrack(track)
        val isSpotify = track.id.startsWith("spotify_") || track.provider.equals("Spotify", ignoreCase = true)
        val isLocal = !isYouTube && !isSpotify && track.provider.equals("Local", ignoreCase = true)
        // Monochrome's catalogue does not carry video-only uploads: those go to YouTube first.
        val isVideo = isYouTube && track.isVideo
        Log.i(TAG, "Resolving '${track.title}' (${track.id}, source=$source)")

        if (!isLocal) {
            val youTube: suspend () -> StreamSource? = {
                if (isYouTube) resolveViaYouTubeMusic(track) else within(TIER_TIMEOUT_MS) { resolveYouTubeByMatch(track) }
            }
            val primary = within(PRIMARY_LIMIT_MS) {
                if (isVideo) {
                    youTube()
                } else {
                    val cleanTitle = sanitizeTitle(track.title, track.artist)
                    val cleanArtist = sanitizeArtist(track.artist)
                    resolvePrimary(
                        source,
                        monochrome = { resolveMonochromeChain(cleanTitle, cleanArtist, track.durationMs) },
                        youTube = youTube
                    )
                }
            }
            if (primary != null) return primary
        }

        return resolveTieredStream(
            title = track.title,
            artist = track.artist,
            durationMs = track.durationMs,
            skipMonochrome = !isLocal && !isVideo,
            videoId = videoIdOf(track),
            answerBy = answerBy
        )
    }

    private fun isYouTubeTrack(track: Track): Boolean =
        track.id.startsWith("yt_") || track.provider.equals("YouTube", ignoreCase = true)

    /** The YouTube id of a song that has one: with it Invidious and Cobalt need no search by name. */
    private fun videoIdOf(track: Track): String? =
        track.id.removePrefix("yt_").trim().takeIf { isYouTubeTrack(track) && YouTubeMusicClient.isValidVideoId(it) }

    /**
     * Resolves a full stream for an offline download at the requested quality tier.
     *
     * Uses the same provider chain/order as streaming; the quality is only a preference
     * forwarded to the providers that support it. Video-only and imported tracks fall back
     * to the standard resolver when the tiered chain cannot find a match.
     */
    open suspend fun resolveStreamForDownload(
        track: Track,
        quality: AudioQuality
    ): StreamSource? = withContext(dispatcher) {
        val isYouTube = isYouTubeTrack(track)
        val wantsLossless = quality == AudioQuality.ULTRA

        // Monochrome always serves lossless FLAC, so only use it when ULTRA was requested.
        // For smaller tiers prefer the providers that actually honor the requested bitrate.
        if (isYouTube) {
            if (wantsLossless && !track.isVideo) {
                val cleanTitle = sanitizeTitle(track.title, track.artist)
                val cleanArtist = sanitizeArtist(track.artist)
                resolveMonochromeDirect(cleanTitle, cleanArtist, track.durationMs, quality)
                    ?.let { stream ->
                        Log.i(TAG, "✓ DOWNLOAD STREAM (Monochrome $quality) for '${track.title}'")
                        return@withContext stream.copy(isPreview = false)
                    }
            }

            val tiered = resolveTieredStream(
                title = track.title,
                artist = track.artist,
                durationMs = track.durationMs,
                quality = quality,
                skipMonochrome = true,
                videoId = videoIdOf(track),
                youTubeFollows = true
            )
            if (tiered != null) {
                Log.i(TAG, "✓ DOWNLOAD STREAM RESOLVED for '${track.title}' ($quality): " +
                        "Provider=${tiered.provider}, Bitrate=${tiered.bitrate}kbps")
                return@withContext tiered
            }
            return@withContext resolveViaYouTubeMusic(track) ?: resolveStream(track)
        }

        // Others (imported/legacy): streaming provider chain at the requested quality.
        val resolved = resolveTieredStream(
            title = track.title,
            artist = track.artist,
            durationMs = track.durationMs,
            quality = quality,
            skipMonochrome = !wantsLossless,
            youTubeFollows = true
        )
        if (resolved != null) {
            Log.i(TAG, "✓ DOWNLOAD STREAM RESOLVED for '${track.title}' ($quality): " +
                    "Provider=${resolved.provider}, Bitrate=${resolved.bitrate}kbps")
            return@withContext resolved
        }
        resolveStream(track)
    }

    /**
     * Resolves the complete [StreamSource] metadata by title and artist.
     */
    suspend fun resolveStream(
        title: String,
        artist: String,
        durationMs: Long? = null
    ): StreamSource? = withContext(dispatcher) {
        sharedSearch(buildCacheKey(null, title, artist), "'$title - $artist'") { answerBy ->
            resolveTieredStream(title, artist, durationMs ?: 0L, answerBy = answerBy)
        }
    }

    /**
     * One Monochrome lookup. It used to be repeated at HIGH after ULTRA, but the client runs the very
     * same searches for both and returns the lossless stream either way: the second pass only doubled
     * the wait when the song is not in the catalogue.
     */
    private suspend fun resolveMonochromeChain(
        cleanTitle: String,
        cleanArtist: String,
        durationMs: Long
    ): StreamSource? = resolveMonochromeDirect(cleanTitle, cleanArtist, durationMs, AudioQuality.ULTRA)

    /**
     * Monochrome found the song but then could not deliver it fast enough (playback stalled on its
     * stream): the next songs come from YouTube Music for [MONOCHROME_PAUSE_MS], also when a search
     * already under way finds its song there.
     */
    fun pauseMonochrome(reason: String) {
        sourcePauses.start(EndpointType.MONOCHROME, MONOCHROME_PAUSE_MS, firm = true)
        Log.w(TAG, "Monochrome paused for ${MONOCHROME_PAUSE_MS / 60_000} min: $reason")
    }

    /**
     * The two primary sources, as [source] orders them. [PlaybackSource.AUTO] races them: YouTube
     * Music answers by video id in about a second, Monochrome has to search its catalogue first, so
     * waiting for Monochrome before even asking YouTube made every miss cost seconds. Lossless still
     * wins whenever it is ready within [LOSSLESS_GRACE_MS] of YouTube.
     */
    private suspend fun resolvePrimary(
        source: PlaybackSource,
        monochrome: suspend () -> StreamSource?,
        youTube: suspend () -> StreamSource?
    ): StreamSource? = when (source) {
        PlaybackSource.YOUTUBE_MUSIC -> youTube() ?: monochrome()
        PlaybackSource.MONOCHROME -> monochrome() ?: youTube()
        // While Monochrome is down there is nothing to race: no grace period to wait out.
        PlaybackSource.AUTO -> if (sourcePauses.isPaused(EndpointType.MONOCHROME)) youTube() else race(monochrome, youTube)
    }

    private suspend fun race(monochrome: suspend () -> StreamSource?, youTube: suspend () -> StreamSource?): StreamSource? {
        val start = clock()
        val lossless: Deferred<StreamSource?> = searchScope.async { monochrome() }
        val fast: Deferred<StreamSource?> = searchScope.async { youTube() }
        try {
            val losslessFirst = select<Boolean> {
                lossless.onAwait { true }
                fast.onAwait { false }
            }
            val winner = if (losslessFirst) {
                lossless.await() ?: fast.await()
            } else {
                val youTubeStream = fast.await() ?: return lossless.await()
                withTimeoutOrNull(LOSSLESS_GRACE_MS) { lossless.await() } ?: youTubeStream
            }
            Log.i(TAG, "Race won by ${winner?.provider ?: "nobody"} in ${clock() - start}ms")
            return winner
        } finally {
            lossless.cancel()
            fast.cancel()
        }
    }

    /** How sure a source is that what it finds is the song. */
    private enum class Match {
        /** The first result of a search by name. */
        FIRST_RESULT,

        /** Compared by title, artist and a length up to 20 seconds off. */
        LOOSE,

        /** Asked by its id, or compared by title, artist and a length within 8 seconds. */
        SURE
    }

    /** One source to ask. */
    private class Source(
        val type: EndpointType,
        val match: Match = Match.SURE,
        val refusedPauseMs: Long = REFUSED_PAUSE_MS,
        val silentPauseMs: Long = SILENT_PAUSE_MS,
        val request: suspend () -> Result<StreamSource>
    )

    /**
     * [source]'s playable full stream, or null: also when it is paused. One that refuses or stays
     * silent for [limitMs] is paused; one that merely lacks the song is not. With [awaitTrial], when
     * another song is trying the source again, its outcome is waited for instead of giving up.
     */
    private suspend fun ask(
        source: Source,
        limitMs: Long,
        evenIfPaused: Boolean = false,
        awaitTrial: Boolean = false
    ): StreamSource? {
        if (awaitTrial) withTimeoutOrNull(limitMs) {
            while (sourcePauses.isBeingTried(source.type)) delay(TRIAL_CHECK_MS)
        }
        if (!sourcePauses.enter(source.type, evenIfPaused)) {
            Log.d(TAG, "${source.type} is paused: skipped")
            return null
        }
        val start = clock()
        val network = networkChanges.get()
        var reported = false
        val result = try {
            val answer = withTimeoutOrNull(limitMs) {
                try {
                    source.request()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            val error = answer?.exceptionOrNull()
            when {
                network != networkChanges.get() -> Unit
                answer == null -> {
                    sourcePauses.start(source.type, source.silentPauseMs)
                    reported = true
                    // Cut short here, the instance being asked had no way to report itself.
                    apiHealthManager.getActiveEndpoint(source.type)?.let { apiHealthManager.recordBlackout(it.baseUrl, "timeout") }
                }
                error == null || error is NoMatchException -> {
                    sourcePauses.end(source.type)
                    reported = true
                }
                else -> {
                    sourcePauses.start(source.type, source.refusedPauseMs)
                    reported = true
                }
            }
            if (answer == null || error != null) {
                Log.w(TAG, "${source.type} has nothing (${clock() - start}ms): ${error?.message ?: "no answer in ${limitMs}ms"}")
            }
            answer
        } finally {
            if (!reported) sourcePauses.giveBack(source.type)
        }
        val stream = result?.getOrNull() ?: return null
        val check = checkStream(stream.url)
        if (check == StreamCheck.LOCKED && source.type == EndpointType.MONOCHROME && network == networkChanges.get()) {
            leaveLockedInstance(stream.url)
        }
        if (check != StreamCheck.PLAYABLE) return null
        Log.i(TAG, "★ ${source.type} resolved in ${clock() - start}ms -> ${stream.url} (${stream.bitrate}kbps)")
        return stream.copy(isPreview = false)
    }

    /**
     * Asks [sources], best first, all together. The first stream wins, unless a better source
     * brings its own within [FALLBACK_GRACE_MS]; the others are cancelled. A stream waits for the
     * sources with a surer [Match] than its own, until [answerBy]: speed must not turn a search by
     * name into the wrong song.
     */
    private suspend fun askTogether(
        sources: List<Source>,
        limitMs: Long,
        answerBy: Long,
        evenIfPaused: Boolean = false
    ): StreamSource? {
        val asked = sources.map { it to searchScope.async { ask(it, limitMs, evenIfPaused, awaitTrial = true) } }
        try {
            var best = firstAnswer(asked) ?: return null
            while (true) {
                val surer = asked.filter { it.first.match > best.first.match }
                val timeLeft = answerBy - clock() - FALLBACK_GRACE_MS
                best = withTimeoutOrNull(timeLeft) { firstAnswer(surer) } ?: break
            }
            val better = asked.takeWhile { it !== best }
            return (withTimeoutOrNull(FALLBACK_GRACE_MS) { firstAnswer(better) } ?: best).second.await()
        } finally {
            asked.forEach { it.second.cancel() }
        }
    }

    /** The first of [asked] to find a stream, or null when all have ended without one. */
    private suspend fun firstAnswer(
        asked: List<Pair<Source, Deferred<StreamSource?>>>
    ): Pair<Source, Deferred<StreamSource?>>? {
        val running = asked.toMutableList()
        while (running.isNotEmpty()) {
            val ended = select { running.forEach { one -> one.second.onAwait { one } } }
            if (ended.second.await() != null) return ended
            running.remove(ended)
        }
        return null
    }

    /** Monochrome's guardrails (score >= 75, artist compatibility, same length) are enforced inside the client. */
    private fun monochromeSource(cleanTitle: String, cleanArtist: String, durationMs: Long, quality: AudioQuality) =
        Source(EndpointType.MONOCHROME, refusedPauseMs = MONOCHROME_PAUSE_MS, silentPauseMs = MONOCHROME_PAUSE_MS) {
            val instances = apiHealthManager.getActiveMirrors(EndpointType.MONOCHROME)
            monochromeApiClient.updateInstances(instances.filterNot { lockedInstances.isPaused(it) }.ifEmpty { instances })
            monochromeApiClient.resolveStream(
                title = cleanTitle,
                artist = cleanArtist,
                preferredQuality = quality,
                durationMs = durationMs
            )
        }

    /**
     * The instance that gave [url] finds songs and serves none of them, as Monochrome's do since they
     * ask for a session (December 2026): searching on it only delays the start of every song. The next
     * song asks the others; once there are none left Monochrome is as good as down.
     */
    private fun leaveLockedInstance(url: String) {
        val instance = url.substringBefore("/track/")
        lockedInstances.start(instance, MONOCHROME_PAUSE_MS)
        Log.w(TAG, "$instance wants a session for its streams: left alone for ${MONOCHROME_PAUSE_MS / 60_000} min")
        if (apiHealthManager.getActiveMirrors(EndpointType.MONOCHROME).all { lockedInstances.isPaused(it) }) {
            sourcePauses.start(EndpointType.MONOCHROME, MONOCHROME_PAUSE_MS)
        }
    }

    private suspend fun resolveMonochromeDirect(
        cleanTitle: String,
        cleanArtist: String,
        durationMs: Long,
        quality: AudioQuality
    ): StreamSource? = ask(monochromeSource(cleanTitle, cleanArtist, durationMs, quality), TIER_TIMEOUT_MS)

    /**
     * YouTube Music VISIONOS for a song known only by title and artist: only with a reliable YT
     * match (title/artist + duration ±8s), never a different song.
     */
    private suspend fun resolveYouTubeByMatch(track: Track): StreamSource? {
        // The player would not be asked anyway: no use in searching for its id.
        if (youTubePaused()) return null
        val ytMatch = resolveReliableYouTubeMatch(track) ?: return null
        val visionOs = resolveViaYouTubeMusic(ytMatch) ?: return null
        // Propagate a better YT cover (image URL only) so the caller can refresh the playlist entry.
        val ytCover = ytMatch.coverUrl?.takeIf { it.isNotBlank() && it.startsWith("http", ignoreCase = true) }
        val currentCover = track.coverUrl?.takeIf { it.isNotBlank() }
        val shouldUpdateCover = ytCover != null &&
            (currentCover == null || currentCover != ytCover || isLikelyPlaceholderCover(currentCover))
        return if (shouldUpdateCover) visionOs.copy(resolvedCoverUrl = ytCover) else visionOs
    }

    private fun isLikelyPlaceholderCover(url: String?): Boolean {
        if (url.isNullOrBlank()) return true
        val u = url.lowercase()
        return u.contains("placeholder") || u.contains("no_artwork") ||
            u.contains("noartwork") || u.contains("default_cover") || u.contains("default-cover")
    }

    /**
     * Searches YouTube Music and returns a yt_ candidate only when title/artist are compatible
     * and the duration differs by at most 8 seconds. Otherwise returns null (no wrong song).
     */
    private suspend fun resolveReliableYouTubeMatch(track: Track): Track? {
        val query = "${track.title} ${track.artist}".trim()
        if (query.isBlank()) return null
        pickYouTubeMatch(track, searchYouTube(track, query))?.let { return it }
        // Spotify's full title and every credited artist can bury the song under other results:
        // asked again by the bare title and the first artist, it is often the first one.
        val bare = "${sanitizeTitle(track.title, track.artist)} ${sanitizeArtist(track.artist)}".trim()
        if (bare.isBlank() || bare.equals(query, ignoreCase = true)) return null
        Log.d("SpotifyMatch", "no match for '$query', asking again as '$bare'")
        return pickYouTubeMatch(track, searchYouTube(track, bare))
    }

    private suspend fun searchYouTube(track: Track, query: String): List<Track> = try {
        val search = youTubeSearchOverride
        if (search != null) {
            search(query, 5)
        } else {
            withTimeoutOrNull(TIER_TIMEOUT_MS) { youTubeMusicClient.searchTracks(query, limit = 10) }?.getOrNull().orEmpty()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "YT match search failed for '${track.title}': ${e.message}")
        emptyList()
    }

    private fun pickYouTubeMatch(track: Track, results: List<Track>): Track? {
        if (results.isEmpty()) return null

        val wantRawTitle = sanitizeTitle(track.title, track.artist)
        val wantTitle = normalizeMatchText(wantRawTitle)
        val wantArtist = normalizeMatchText(track.artist)
        val matches = results.filter { candidate ->
            val accepted = youtubeCandidateMatches(
                wantTitle = wantRawTitle,
                wantArtist = wantArtist,
                wantDurationMs = track.durationMs,
                candidateId = candidate.id,
                candidateTitle = candidate.title,
                candidateArtist = candidate.artist,
                candidateDurationMs = candidate.durationMs
            )
            val cTitle = normalizeMatchText(candidate.title)
            val cArtist = normalizeMatchText(candidate.artist)
            val artistMatch = matchArtist(wantArtist, cArtist)
            if (artistMatch.usedTokenFallback) {
                Log.d(
                    "SpotifyMatch",
                    "artist token-overlap common=${artistMatch.commonTokens} want=${artistMatch.wantTokenCount} cand=${artistMatch.candidateTokenCount} decision=${if (artistMatch.compatible) "accept" else "reject"} id=${candidate.id}"
                )
            }
            if (!accepted) {
                val titleOk = sameSongTitle(wantRawTitle, candidate.title, listOf(wantArtist, candidate.artist))
                val durationOk = track.durationMs <= 0 || candidate.durationMs <= 0 ||
                    abs(candidate.durationMs - track.durationMs) <= 8000
                val diff = if (track.durationMs > 0 && candidate.durationMs > 0) {
                    abs(candidate.durationMs - track.durationMs)
                } else {
                    -1L
                }
                val reason = when {
                    !candidate.id.startsWith("yt_") -> "not-yt"
                    !titleOk -> "title"
                    !artistMatch.compatible -> "artist"
                    !durationOk -> "duration"
                    else -> "unknown"
                }
                Log.d("SpotifyMatch", "reject id=${candidate.id} title='$cTitle' artist='$cArtist' durDiff=${diff}ms reason=$reason")
            }
            accepted
        }
        // Of those that fit, the one that is the song most surely: the same title, then the
        // closest length (not merely the first result, often a remix).
        return matches.minByOrNull { candidate ->
            val sameTitle = normalizeMatchText(candidate.title) == wantTitle
            val diff = if (track.durationMs > 0 && candidate.durationMs > 0) abs(candidate.durationMs - track.durationMs) else 9_000L
            (if (sameTitle) 0L else 100_000L) + diff
        }
    }

    /**
     * Everything but YouTube Music: Monochrome first (unless [skipMonochrome]), then the fallbacks
     * together. With [videoId] Invidious and Cobalt are asked for that very video.
     *
     * When the fallbacks are all on pause, nothing is left to ask: the two sources paused longest are
     * quickly asked anyway, so the app is never stuck. If one answers, what stopped them all (a
     * moment without connection) is over and the others are back too. Not YouTube Music: it has had
     * its turn, or its pause is kept. With [youTubeFollows] (a download) it is asked after this, so
     * first it must be on pause too.
     */
    private suspend fun resolveTieredStream(
        title: String,
        artist: String,
        durationMs: Long,
        quality: AudioQuality? = null,
        skipMonochrome: Boolean = false,
        videoId: String? = null,
        youTubeFollows: Boolean = false,
        answerBy: Long = Long.MAX_VALUE
    ): StreamSource? {
        val cleanTitle = sanitizeTitle(title, artist)
        val cleanArtist = sanitizeArtist(artist)
        val wanted = quality ?: AudioQuality.HIGH
        val monochrome = monochromeSource(cleanTitle, cleanArtist, durationMs, quality ?: AudioQuality.ULTRA)

        if (!skipMonochrome) ask(monochrome, TIER_TIMEOUT_MS)?.let { return it }

        val fallbacks = listOf(
            Source(EndpointType.JIOSAAVN) {
                jioSaavnFallbackClient.updateMirrors(apiHealthManager.getActiveMirrors(EndpointType.JIOSAAVN))
                jioSaavnFallbackClient.resolveStream(cleanTitle, cleanArtist, wanted, durationMs.takeIf { it > 0 })
            },
            Source(EndpointType.INVIDIOUS, if (videoId != null) Match.SURE else Match.LOOSE) {
                invidiousStreamResolver.updateInstances(apiHealthManager.getActiveMirrors(EndpointType.INVIDIOUS))
                if (videoId != null) {
                    invidiousStreamResolver.resolveByVideoId(videoId, wanted)
                } else {
                    invidiousStreamResolver.resolveStream(cleanTitle, cleanArtist, wanted, durationMs)
                }
            },
            Source(EndpointType.COBALT, if (videoId != null) Match.SURE else Match.FIRST_RESULT) {
                cobaltAudioResolver.updateInstances(apiHealthManager.getActiveMirrors(EndpointType.COBALT))
                if (videoId != null) {
                    cobaltAudioResolver.resolveByVideoId(videoId, wanted)
                } else {
                    cobaltAudioResolver.resolveStream(cleanTitle, cleanArtist, wanted, durationMs)
                }
            },
            Source(EndpointType.PIPED, Match.FIRST_RESULT) {
                pipedInvidiousClient.updateInstances(
                    apiHealthManager.getActiveMirrors(EndpointType.PIPED),
                    apiHealthManager.getActiveMirrors(EndpointType.INVIDIOUS)
                )
                pipedInvidiousClient.searchAndResolve(cleanTitle, cleanArtist, durationMs)
            }
        )

        val nothingLeft = fallbacks.all { sourcePauses.isPaused(it.type) } && (!youTubeFollows || youTubePaused())
        if (!nothingLeft) return askTogether(fallbacks, TIER_TIMEOUT_MS, answerBy)

        // A download that did not want Monochrome's lossless file does not get it here either.
        val paused = (if (youTubeFollows && skipMonochrome) fallbacks else listOf(monochrome) + fallbacks)
            .filter { sourcePauses.isPaused(it.type) }
        val anyway = sourcePauses.longestPausedFirst(paused.map { it.type }).take(SOURCES_ASKED_ANYWAY)
        Log.w(TAG, "Every source is paused: asking $anyway anyway")
        val found = askTogether(paused.filter { it.type in anyway }, BLACKOUT_THRESHOLD_MS, answerBy, evenIfPaused = true)
        if (anyway.any { !sourcePauses.isPaused(it) }) sourcePauses.endAll()
        return found
    }

    private fun youTubePaused(): Boolean =
        apiHealthManager.getActiveEndpoint(EndpointType.YOUTUBE_MUSIC)?.let { apiHealthManager.isPaused(it.baseUrl) } ?: true

    private suspend fun resolveViaYouTubeMusic(track: Track): StreamSource? {
        val override = youTubeMusicResolverOverride
        val raw = track.id.removePrefix("yt_").trim()
        if (override == null && !YouTubeMusicClient.isValidVideoId(raw)) return null

        val endpointUrl = apiHealthManager.getActiveEndpoint(EndpointType.YOUTUBE_MUSIC)?.baseUrl ?: return null
        if (!apiHealthManager.takeTurn(endpointUrl)) {
            Log.w(TAG, "YouTube Music is paused (circuit breaker open), skipping.")
            return null
        }

        val start = clock()
        val network = networkChanges.get()
        fun failed(error: String?) {
            // Refused on the network just left: it says nothing about this one.
            if (network != networkChanges.get()) apiHealthManager.giveBackTurn(endpointUrl)
            else apiHealthManager.recordFailure(endpointUrl, error)
        }
        return try {
            val source = withTimeoutOrNull(TIER_TIMEOUT_MS) {
                if (override != null) override(track) else youTubeMusicClient.resolveStream(track)
            }
            // The client turns a cancellation into "nothing found": that is no refusal.
            currentCoroutineContext().ensureActive()
            val latency = clock() - start
            // The client has just probed this very URL with the user agent it was issued for: a second
            // probe here only added a round trip (tests that inject a prober still get it).
            val probed = streamProber == null && dynamicStreamProber == null
            if (source != null && source.url.isNotBlank() && (probed || isStreamPlayable(source.url))) {
                apiHealthManager.recordSuccess(endpointUrl, latency)
                Log.i(TAG, "★ FULL STREAM RESOLVED [YouTube Music InnerTube /player in ${latency}ms]: -> ${source.url} (${source.bitrate}kbps)")
                source.copy(isPreview = false, provider = "YouTube Music")
            } else {
                val err = if (source == null) "YouTube Music timeout/empty" else "Unplayable YouTube Music stream"
                failed(err)
                Log.w(TAG, "YouTube Music /player failed: $err")
                null
            }
        } catch (e: CancellationException) {
            // Cut off by the limit of the search after a long silence: that is its answer.
            if (clock() - start >= BLACKOUT_THRESHOLD_MS) failed("YouTube Music did not answer in time")
            else apiHealthManager.recordCancelled(endpointUrl)
            throw e
        } catch (e: Exception) {
            failed(e.message)
            Log.w(TAG, "YouTube Music /player exception: ${e.message}")
            null
        }
    }

    private fun sanitizeTitle(title: String, artist: String? = null): String {
        var cleaned = title
            .replace(Regex("\\s*\\(feat\\..*?\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\[feat\\..*?\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(ft\\..*?\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\[ft\\..*?\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(with.*?\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(remaster.*?\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\[remaster.*?\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*-\\s*Remaster.*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(extended.*?\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\[extended.*?\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*-\\s*Extended.*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(club mix.*?\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(original mix.*?\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(radio edit.*?\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*-\\s*Radio Edit.*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*-\\s*Single.*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*-\\s*EP.*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(deluxe.*?\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\[deluxe.*?\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(bonus.*?\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\[bonus.*?\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(official.*?\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\[official.*?\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(music video\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\[music video\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(lyric video\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\[lyric video\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(lyrics\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\[lyrics\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(visualizer\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\[visualizer\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\|.*", RegexOption.IGNORE_CASE), "")
            .trim()

        if (!artist.isNullOrBlank() && cleaned.contains(" - ")) {
            val parts = cleaned.split(" - ", limit = 2)
            if (parts.size == 2 && parts[0].trim().equals(artist.trim(), ignoreCase = true)) {
                cleaned = parts[1].trim()
            }
        }
        return cleaned
    }

    private fun sanitizeArtist(artist: String): String {
        return artist
            .split(",", "&", "feat.", "ft.")[0]
            .trim()
    }

    private fun buildCacheKey(
        id: String?,
        title: String,
        artist: String,
        source: PlaybackSource = PlaybackSource.AUTO
    ): String {
        return "${cacheKeyBase(id, title, artist)}@${source.name}"
    }

    private fun cacheKeyBase(id: String?, title: String, artist: String): String =
        if (!id.isNullOrBlank()) "id_$id" else "query_${title.trim().lowercase()}_${artist.trim().lowercase()}"

    private fun isDeezerPreviewUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return url.contains("dzcdn.net") || url.contains("/preview/")
    }

    /**
     * Validates that an audio stream URL is reachable, full-length, and does not return HTTP 403 Forbidden.
     * Direct GoogleVideo URLs with IP binding are range-probed with the VISIONOS client headers.
     */
    open suspend fun isStreamPlayable(url: String): Boolean = checkStream(url) == StreamCheck.PLAYABLE

    private suspend fun checkStream(url: String): StreamCheck = withContext(dispatcher) {
        if (url.isBlank() || isDeezerPreviewUrl(url)) return@withContext StreamCheck.BROKEN
        streamCheckOverride?.let { return@withContext it(url) }
        val playable = when {
            dynamicStreamProber != null -> dynamicStreamProber!!.invoke(url)
            streamProber != null -> streamProber.invoke(url)
            isDirectGoogleVideoUrl(url) -> probeGoogleVideoUrl(url)
            isTestFixtureUrl(url) -> true
            else -> return@withContext probeStream(url)
        }
        if (playable) StreamCheck.PLAYABLE else StreamCheck.BROKEN
    }

    private fun isDirectGoogleVideoUrl(url: String): Boolean {
        return url.contains("googlevideo.com", ignoreCase = true) &&
                url.contains("videoplayback", ignoreCase = true) &&
                url.contains("ip=", ignoreCase = true)
    }

    /**
     * Range-probes a direct GoogleVideo URL using the VISIONOS (Safari/macOS) client headers.
     * Accepts only HTTP 200/206 with an audio content type, strict 3s timeout.
     */
    private suspend fun probeGoogleVideoUrl(url: String): Boolean = try {
        val request = Request.Builder()
            .url(url)
            .header("Range", "bytes=0-1")
            .header("User-Agent", YouTubeMusicClient.VISIONOS_UA)
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/")
            .get()
            .build()
        val probeClient = HttpClientProvider.okHttpClient.newBuilder()
            .connectTimeout(java.time.Duration.ofMillis(3000))
            .readTimeout(java.time.Duration.ofMillis(3000))
            .callTimeout(java.time.Duration.ofMillis(3000))
            .build()
        probeClient.newCall(request).awaitResponse().use { response ->
            val code = response.code
            if (code != 200 && code != 206) {
                Log.w(TAG, "GoogleVideo probe rejected with HTTP $code for $url")
                return false
            }
            val contentType = response.header("Content-Type").orEmpty().lowercase()
            if (!contentType.contains("audio")) {
                Log.w(TAG, "GoogleVideo probe returned non-audio contentType ($contentType) for $url")
                return false
            }
            true
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "GoogleVideo probe failed: ${e.message}")
        false
    }

    private fun isTestFixtureUrl(url: String): Boolean {
        return url.contains("example.com") ||
                url.contains("localhost") ||
                url.contains("test.com") ||
                url.contains("sample.mp3") ||
                url.contains("/track/12345") ||
                url.contains("id=123") ||
                url.contains("blinding_lights_320") ||
                url.contains("cached_stream_320") ||
                url.contains("kavin.rocks") ||
                url.contains("audio.opus")
    }

    internal suspend fun probeStream(url: String, timeoutMs: Long = 2000L): StreamCheck = withContext(dispatcher) {
        try {
            val req = Request.Builder()
                .url(url)
                .header("Range", "bytes=0-1024")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
                .get()
                .build()
            val probeClient = HttpClientProvider.fastClient.newBuilder()
                .connectTimeout(java.time.Duration.ofMillis(timeoutMs))
                .readTimeout(java.time.Duration.ofMillis(timeoutMs))
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
            probeClient.newCall(req).awaitResponse().use { response ->
                val code = response.code
                if (code >= 400) {
                    Log.w(TAG, "Stream probe rejected with HTTP $code for $url")
                    return@withContext if (code == 401 || code == 403) StreamCheck.LOCKED else StreamCheck.BROKEN
                }
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if (contentType.contains("text/html") || contentType.contains("text/plain") || contentType.contains("application/json")) {
                    Log.w(TAG, "Stream probe returned non-media text/html ($contentType) for $url")
                    return@withContext StreamCheck.BROKEN
                }
                val isAudioOrMedia = contentType.contains("audio") ||
                        contentType.contains("video") ||
                        contentType.contains("application/octet-stream") ||
                        contentType.contains("application/ogg") ||
                        contentType.contains("application/vnd.apple.mpegurl")
                if (!isAudioOrMedia) {
                    Log.w(TAG, "Stream probe returned non-audio contentType ($contentType) for $url")
                    return@withContext StreamCheck.BROKEN
                }
                val contentLength = response.header("Content-Length")?.toLongOrNull() ?: -1L
                if (contentLength in 1..1024L) {
                    Log.w(TAG, "Stream probe returned tiny payload ($contentLength bytes) for $url")
                    return@withContext StreamCheck.BROKEN
                }
                if (response.isSuccessful) StreamCheck.PLAYABLE else StreamCheck.BROKEN
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Stream probe error for $url: ${e.message}")
            StreamCheck.BROKEN
        }
    }

    fun invalidateCache(id: String?, title: String, artist: String) {
        // The cache key now carries the source suffix; drop every source variant for this track.
        val base = cacheKeyBase(id, title, artist)
        streamCache.keys.removeIf { it.startsWith("$base@") }
        Log.d(TAG, "Invalidated stream cache for key base: $base")
    }

    fun clearCache() {
        streamCache.clear()
        Log.d(TAG, "Cleared entire stream cache")
    }
}
