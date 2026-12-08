package org.sonora.android.data

import android.content.Context
import android.util.Log
import org.sonora.android.playback.automix.MixStyle
import org.sonora.android.playback.automix.MixTransition
import org.sonora.android.playback.automix.PlaylistMix
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.sonora.android.playback.CrossfadeMath
import org.sonora.android.api.ArtistCredit
import org.sonora.android.api.ArtistCredits
import org.sonora.android.api.HighlightMode
import org.sonora.android.api.lyrics.sources.LyricsSource
import org.sonora.android.api.HttpClientProvider
import org.sonora.android.api.Track
import org.sonora.android.ui.theme.AppearanceMode
import org.sonora.android.ui.theme.AccentPalette
import org.sonora.android.ui.theme.ThemeStyle
import androidx.compose.ui.graphics.toArgb
import android.media.MediaMetadataRetriever
import java.io.File
import java.lang.reflect.Type

/**
 * Repository managing persistent local data: favorites, play history, and user playlists.
 * Persists data as JSON files in [Context.getFilesDir] with thread-safe Mutex locks
 * and exposes reactive StateFlows for Compose UI observation.
 */
class MusicRepository(
    private val context: Context,
    private val storageDir: File? = null
) {

    companion object {
        private val TIKTOK_MARKER = Regex("\\s*\\[tt\\d+]$")
        private const val TAG = "MusicRepository"
        private const val FILE_FAVORITES = "favorites.json"
        private const val FILE_HISTORY = "history.json"
        private const val FILE_PLAYLISTS = "playlists.json"
        private const val FILE_DISLIKED = "disliked_tracks.json"
        private const val FILE_FOLLOWED_ARTISTS = "followed_artists.json"

        /** Mix settings of the listener's playlists, apart from the playlists so their schema stays as it is. */
        private const val FILE_PLAYLIST_MIXES = "playlist_mixes.json"
        private const val FILE_PLAY_STATS = "play_stats.json"
        private const val FILE_PLAYLIST_STATS = "playlist_stats.json"
        private const val FILE_MIXES = "mixes.json"
        private const val PREF_KEY_MIXES_LAST_BUILD = "mixes_last_build"
        private const val PREF_SONORA = "sonora_prefs"
        private const val KEY_THEME_STYLE = "selected_theme_style"
        private const val KEY_APPEARANCE_MODE = "appearance_mode"
        private const val KEY_REDUCE_MOTION = "reduce_motion"
        private const val KEY_AMBIENT_ROTATION = "ambient_rotation"
        private const val KEY_CROSSFADE_SECONDS = "crossfade_seconds"
        private const val KEY_AUTOMIX = "automix"
        private const val KEY_AUTOMIX_STYLE = "automix_style"
        private const val KEY_DJ_VOICE = "dj_voice"
        private const val KEY_LIQUID_GLASS = "liquid_glass"
        private const val KEY_ACCENT_COLOR = "accent_color"
        private const val KEY_TRANSLATE_LYRICS = "translate_lyrics"
        private const val KEY_TRANSLATION_TARGET_LANG = "translation_target_lang"
        private const val KEY_LYRICS_HIGHLIGHT_MODE = "lyrics_highlight_mode"
        private const val KEY_LYRICS_PROVIDER_MUSIXMATCH = "lyrics_provider_musixmatch"
        private const val KEY_LYRICS_PROVIDER_LRCLIB = "lyrics_provider_lrclib"
        private const val KEY_LYRICS_SOURCES = "lyrics_sources"
        private const val KEY_LYRICS_SOURCE_ORDER = "lyrics_source_order"
        private const val KEY_LYRICS_PRIORITIZE_SYLLABLE = "lyrics_prioritize_syllable"
        private const val KEY_PAXSENIX_API_KEY = "paxsenix_api_key"
        private const val KEY_LYRICS_SOURCE_PREFIX = "lyrics_source_"
        private const val KEY_LYRICS_OFFSET_PREFIX = "lyrics_offset_"
        private const val KEY_LYRICS_CONFIG_VERSION = "lyrics_config_version"
        private const val MAX_HISTORY_SIZE = 100
        private const val COMPLETION_THRESHOLD = 0.85
        const val PLAYLIST_DOWNLOADED_ID = "playlist_downloaded_ytdlp"
        const val PLAYLIST_DOWNLOADED_NAME = "Brani Scaricati (yt-dlp)"
        /** Legacy id, kept only to migrate the old read-only On Repeat playlist. */
        const val PLAYLIST_ON_REPEAT_ID = "system_on_repeat"

        @Volatile
        private var instance: MusicRepository? = null

        fun getInstance(context: Context): MusicRepository {
            return instance ?: synchronized(this) {
                instance ?: MusicRepository(context.applicationContext).also { instance = it }
            }
        }
    }

    private val baseFilesDir: File?
        get() = storageDir ?: try { context.filesDir } catch (_: Exception) { null }

    // Serial dispatch: saves start in the order they were requested, so an older snapshot can
    // never overwrite a newer one. Disk work still runs on Dispatchers.IO.
    private val repositoryScope = CoroutineScope(Dispatchers.IO.limitedParallelism(1) + SupervisorJob())
    private val libraryLoaded = CompletableDeferred<Unit>()
    private val gson: Gson = HttpClientProvider.gson
    private val prefs by lazy {
        context.getSharedPreferences(PREF_SONORA, Context.MODE_PRIVATE)
    }

    private val favoritesMutex = Mutex()
    private val historyMutex = Mutex()
    private val playlistsMutex = Mutex()
    private val dislikedMutex = Mutex()
    private val playStatsMutex = Mutex()
    private val playlistPlayStatsMutex = Mutex()
    private val mixesMutex = Mutex()
    private val followedArtistsMutex = Mutex()

    private val _favorites = MutableStateFlow<List<Track>>(emptyList())
    val favorites: StateFlow<List<Track>> = _favorites.asStateFlow()

    private val _history = MutableStateFlow<List<Track>>(emptyList())
    val history: StateFlow<List<Track>> = _history.asStateFlow()

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    private val _dislikedTrackIds = MutableStateFlow<Set<String>>(emptySet())
    val dislikedTrackIds: StateFlow<Set<String>> = _dislikedTrackIds.asStateFlow()

    private val _dislikedArtists = MutableStateFlow<Set<String>>(emptySet())
    val dislikedArtists: StateFlow<Set<String>> = _dislikedArtists.asStateFlow()

    private val _dislikedTracks = MutableStateFlow<List<Track>>(emptyList())
    val dislikedTracks: StateFlow<List<Track>> = _dislikedTracks.asStateFlow()

    private val _followedArtists = MutableStateFlow<List<FollowedArtist>>(emptyList())
    val followedArtists: StateFlow<List<FollowedArtist>> = _followedArtists.asStateFlow()

    private val _playStats = MutableStateFlow<List<PlayStat>>(emptyList())
    val playStats: StateFlow<List<PlayStat>> = _playStats.asStateFlow()

    private val _playlistPlayStats = MutableStateFlow<List<PlaylistPlayStat>>(emptyList())
    val playlistPlayStats: StateFlow<List<PlaylistPlayStat>> = _playlistPlayStats.asStateFlow()

    private val _mixes = MutableStateFlow<List<Mix>>(emptyList())
    val mixes: StateFlow<List<Mix>> = _mixes.asStateFlow()

    private val _localTracks = MutableStateFlow<List<Track>>(emptyList())
    val localTracks: StateFlow<List<Track>> = _localTracks.asStateFlow()

    private val _themeStyle = MutableStateFlow(loadSavedThemeStyle())
    val themeStyle: StateFlow<ThemeStyle> = _themeStyle.asStateFlow()

    fun setThemeStyle(style: ThemeStyle) {
        _themeStyle.value = style
        prefs?.edit()?.putString(KEY_THEME_STYLE, style.name)?.apply()
        Log.i(TAG, "Theme style persisted: ${style.name}")
    }

    private fun loadSavedThemeStyle(): ThemeStyle {
        val name = prefs?.getString(KEY_THEME_STYLE, ThemeStyle.SONORA_AMOLED.name)
        return ThemeStyle.fromString(name)
    }

    private val _appearanceMode = MutableStateFlow(loadSavedAppearanceMode())
    val appearanceMode: StateFlow<AppearanceMode> = _appearanceMode.asStateFlow()

    fun setAppearanceMode(mode: AppearanceMode) {
        _appearanceMode.value = mode
        prefs?.edit()?.putString(KEY_APPEARANCE_MODE, mode.name)?.apply()
        Log.i(TAG, "Appearance mode persisted: ${mode.name}")
    }

    private fun loadSavedAppearanceMode(): AppearanceMode {
        val stored = prefs?.getString(KEY_APPEARANCE_MODE, null)
        if (stored != null) return AppearanceMode.fromString(stored)
        // One-time migration from the legacy ThemeStyle preference (kept intact).
        val migrated = AppearanceMode.migrateFromLegacy(prefs?.getString(KEY_THEME_STYLE, null))
        prefs?.edit()?.putString(KEY_APPEARANCE_MODE, migrated.name)?.apply()
        Log.i(TAG, "Appearance mode migrated from legacy theme -> ${migrated.name}")
        return migrated
    }

    private val _reduceMotion = MutableStateFlow(loadSavedReduceMotion())
    val reduceMotion: StateFlow<Boolean> = _reduceMotion.asStateFlow()

    fun setReduceMotion(enabled: Boolean) {
        _reduceMotion.value = enabled
        prefs?.edit()?.putBoolean(KEY_REDUCE_MOTION, enabled)?.apply()
    }

    private fun loadSavedReduceMotion(): Boolean =
        prefs?.getBoolean(KEY_REDUCE_MOTION, false) ?: false

    private val _ambientRotationEnabled = MutableStateFlow(loadSavedAmbientRotationEnabled())
    val ambientRotationEnabled: StateFlow<Boolean> = _ambientRotationEnabled.asStateFlow()

    fun setAmbientRotationEnabled(enabled: Boolean) {
        _ambientRotationEnabled.value = enabled
        prefs?.edit()?.putBoolean(KEY_AMBIENT_ROTATION, enabled)?.apply()
    }

    private fun loadSavedAmbientRotationEnabled(): Boolean =
        prefs?.getBoolean(KEY_AMBIENT_ROTATION, true) ?: true

    /** Seconds two songs overlap at a change; 0 turns crossfade off. */
    private val _crossfadeSeconds = MutableStateFlow(loadSavedCrossfadeSeconds())
    val crossfadeSeconds: StateFlow<Int> = _crossfadeSeconds.asStateFlow()

    fun setCrossfadeSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(0, CrossfadeMath.MAX_SECONDS)
        _crossfadeSeconds.value = clamped
        prefs?.edit()?.putInt(KEY_CROSSFADE_SECONDS, clamped)?.apply()
    }

    /** DJ-style transitions planned by the on-device beat model. */
    private val _automixEnabled = MutableStateFlow(prefs?.getBoolean(KEY_AUTOMIX, false) ?: false)
    val automixEnabled: StateFlow<Boolean> = _automixEnabled.asStateFlow()

    fun setAutomixEnabled(enabled: Boolean) {
        _automixEnabled.value = enabled
        prefs?.edit()?.putBoolean(KEY_AUTOMIX, enabled)?.apply()
    }

    /** How Automix moves between songs; AUTO picks a style for each transition. */
    private val _automixStyle = MutableStateFlow(MixStyle.fromKey(prefs?.getString(KEY_AUTOMIX_STYLE, null)))
    val automixStyle: StateFlow<MixStyle> = _automixStyle.asStateFlow()

    fun setAutomixStyle(style: MixStyle) {
        _automixStyle.value = style
        prefs?.edit()?.putString(KEY_AUTOMIX_STYLE, style.name)?.apply()
    }

    /** The voice picked for the DJ in Settings, by the engine's name; null lets the DJ choose. */
    private val _djVoiceName = MutableStateFlow(prefs?.getString(KEY_DJ_VOICE, null))
    val djVoiceName: StateFlow<String?> = _djVoiceName.asStateFlow()

    fun setDjVoiceName(name: String?) {
        _djVoiceName.value = name
        prefs?.edit()?.apply { if (name == null) remove(KEY_DJ_VOICE) else putString(KEY_DJ_VOICE, name) }?.apply()
    }

    private fun loadSavedCrossfadeSeconds(): Int =
        (prefs?.getInt(KEY_CROSSFADE_SECONDS, 0) ?: 0).coerceIn(0, CrossfadeMath.MAX_SECONDS)

    private val _liquidGlass = MutableStateFlow(loadSavedLiquidGlass())
    val liquidGlass: StateFlow<Boolean> = _liquidGlass.asStateFlow()

    fun setLiquidGlass(enabled: Boolean) {
        _liquidGlass.value = enabled
        prefs?.edit()?.putBoolean(KEY_LIQUID_GLASS, enabled)?.apply()
        Log.i(TAG, "Liquid Glass chrome persisted: $enabled")
    }

    private fun loadSavedLiquidGlass(): Boolean =
        prefs?.getBoolean(KEY_LIQUID_GLASS, false) ?: false

    private val _accentColor = MutableStateFlow(loadSavedAccentColor())
    val accentColor: StateFlow<Int> = _accentColor.asStateFlow()

    fun setAccentColor(argb: Int) {
        _accentColor.value = argb
        prefs?.edit()?.putInt(KEY_ACCENT_COLOR, argb)?.apply()
        Log.i(TAG, "Accent color persisted: ${Integer.toHexString(argb)}")
    }

    private fun loadSavedAccentColor(): Int =
        prefs?.getInt(KEY_ACCENT_COLOR, AccentPalette.defaultArgb()) ?: AccentPalette.defaultArgb()

    private val _translateLyrics = MutableStateFlow(loadSavedTranslateLyrics())
    val translateLyrics: StateFlow<Boolean> = _translateLyrics.asStateFlow()

    fun setTranslateLyrics(enabled: Boolean) {
        _translateLyrics.value = enabled
        prefs?.edit()?.putBoolean(KEY_TRANSLATE_LYRICS, enabled)?.apply()
    }

    private fun loadSavedTranslateLyrics(): Boolean =
        prefs?.getBoolean(KEY_TRANSLATE_LYRICS, false) ?: false

    private val _translationTargetLang = MutableStateFlow(loadSavedTranslationTargetLang())
    val translationTargetLang: StateFlow<String> = _translationTargetLang.asStateFlow()

    fun setTranslationTargetLang(lang: String) {
        _translationTargetLang.value = lang
        prefs?.edit()?.putString(KEY_TRANSLATION_TARGET_LANG, lang)?.apply()
    }

    private fun loadSavedTranslationTargetLang(): String =
        prefs?.getString(KEY_TRANSLATION_TARGET_LANG, "it") ?: "it"

    private val _lyricsHighlightMode = MutableStateFlow(
        HighlightMode.fromString(prefs?.getString(KEY_LYRICS_HIGHLIGHT_MODE, null))
    )
    val lyricsHighlightMode: StateFlow<HighlightMode> = _lyricsHighlightMode.asStateFlow()

    fun setLyricsHighlightMode(mode: HighlightMode) {
        _lyricsHighlightMode.value = mode
        prefs?.edit()?.putString(KEY_LYRICS_HIGHLIGHT_MODE, mode.name.lowercase())?.apply()
    }

    // Lyrics provider toggles (ported engine: Musixmatch = word-level, LRCLIB = fallback).

    private val _lyricsProviderMusixmatch =
        MutableStateFlow(prefs?.getBoolean(KEY_LYRICS_PROVIDER_MUSIXMATCH, true) ?: true)
    val lyricsProviderMusixmatch: StateFlow<Boolean> = _lyricsProviderMusixmatch.asStateFlow()

    fun setLyricsProviderMusixmatch(enabled: Boolean) {
        _lyricsProviderMusixmatch.value = enabled
        prefs?.edit()?.putBoolean(KEY_LYRICS_PROVIDER_MUSIXMATCH, enabled)?.apply()
    }

    private val _lyricsProviderLrclib =
        MutableStateFlow(prefs?.getBoolean(KEY_LYRICS_PROVIDER_LRCLIB, true) ?: true)
    val lyricsProviderLrclib: StateFlow<Boolean> = _lyricsProviderLrclib.asStateFlow()

    fun setLyricsProviderLrclib(enabled: Boolean) {
        _lyricsProviderLrclib.value = enabled
        prefs?.edit()?.putBoolean(KEY_LYRICS_PROVIDER_LRCLIB, enabled)?.apply()
    }

    // Multi-source lyrics preferences (BitChord source model).

    private fun initialLyricsSources(): Set<LyricsSource> {
        val saved = prefs?.getStringSet(KEY_LYRICS_SOURCES, null)
        if (!saved.isNullOrEmpty()) {
            val restored = saved.mapNotNull(LyricsSource::fromName).filterNot { it.hidden }.toMutableSet()
            if (restored.isNotEmpty()) return restored
        }
        val defaults = LyricsSource.offered.toMutableSet()
        if (prefs?.getBoolean(KEY_LYRICS_PROVIDER_MUSIXMATCH, true) == false) {
            defaults.remove(LyricsSource.MUSIXMATCH)
        }
        if (prefs?.getBoolean(KEY_LYRICS_PROVIDER_LRCLIB, true) == false) {
            defaults.remove(LyricsSource.LRCLIB)
        }
        return defaults
    }

    private fun initialLyricsOrder(): List<LyricsSource> {
        val saved = prefs?.getString(KEY_LYRICS_SOURCE_ORDER, null)
            ?.split(',')
            ?.mapNotNull(LyricsSource::fromName)
            .orEmpty()
        return LyricsSource.ordered(saved)
    }

    private val _lyricsSources = MutableStateFlow(initialLyricsSources())
    val lyricsSources: StateFlow<Set<LyricsSource>> = _lyricsSources.asStateFlow()

    private val _lyricsSourceOrder = MutableStateFlow(initialLyricsOrder())
    val lyricsSourceOrder: StateFlow<List<LyricsSource>> = _lyricsSourceOrder.asStateFlow()

    private var _lyricsConfigVersion: Long =
        prefs?.getLong(KEY_LYRICS_CONFIG_VERSION, 0L) ?: 0L
    val lyricsConfigVersion: Long get() = _lyricsConfigVersion

    private fun bumpLyricsConfigVersion() {
        val now = System.currentTimeMillis()
        _lyricsConfigVersion = now
        prefs?.edit()?.putLong(KEY_LYRICS_CONFIG_VERSION, now)?.apply()
    }

    fun setLyricsSources(sources: Set<LyricsSource>) {
        val allowed = sources.filterNot { it.hidden }.toSet().ifEmpty { setOf(LyricsSource.LRCLIB) }
        _lyricsSources.value = allowed
        prefs?.edit()?.putStringSet(KEY_LYRICS_SOURCES, allowed.map { it.name }.toSet())?.apply()
        bumpLyricsConfigVersion()
    }

    fun setLyricsSourceEnabled(source: LyricsSource, enabled: Boolean) {
        if (source.hidden) return
        val current = _lyricsSources.value.toMutableSet()
        if (enabled) current.add(source) else current.remove(source)
        setLyricsSources(current)
    }

    fun setLyricsSourceOrder(order: List<LyricsSource>) {
        val normalized = LyricsSource.ordered(order)
        _lyricsSourceOrder.value = normalized
        prefs?.edit()?.putString(KEY_LYRICS_SOURCE_ORDER, normalized.joinToString(",") { it.name })?.apply()
        bumpLyricsConfigVersion()
    }

    fun resetLyricsSources() {
        _lyricsSources.value = LyricsSource.offered.toSet()
        _lyricsSourceOrder.value = LyricsSource.ordered(emptyList())
        prefs?.edit()
            ?.putStringSet(KEY_LYRICS_SOURCES, LyricsSource.offered.map { it.name }.toSet())
            ?.putString(KEY_LYRICS_SOURCE_ORDER, LyricsSource.entries.joinToString(",") { it.name })
            ?.apply()
        bumpLyricsConfigVersion()
    }

    private val _prioritizeSyllableSync =
        MutableStateFlow(prefs?.getBoolean(KEY_LYRICS_PRIORITIZE_SYLLABLE, false) ?: false)
    val prioritizeSyllableSync: StateFlow<Boolean> = _prioritizeSyllableSync.asStateFlow()

    fun setPrioritizeSyllableSync(enabled: Boolean) {
        _prioritizeSyllableSync.value = enabled
        prefs?.edit()?.putBoolean(KEY_LYRICS_PRIORITIZE_SYLLABLE, enabled)?.apply()
        bumpLyricsConfigVersion()
    }

    private val _paxsenixApiKey =
        MutableStateFlow(prefs?.getString(KEY_PAXSENIX_API_KEY, "").orEmpty())
    val paxsenixApiKey: StateFlow<String> = _paxsenixApiKey.asStateFlow()

    fun setPaxsenixApiKey(value: String) {
        val normalized = value.trim().removePrefix("Bearer ").trim()
        _paxsenixApiKey.value = normalized
        prefs?.edit()?.putString(KEY_PAXSENIX_API_KEY, normalized)?.apply()
    }

    /** Per-track source the listener picked manually, or null for the global source order. */
    fun lyricsSourceFor(trackId: String): LyricsSource? =
        prefs?.getString(KEY_LYRICS_SOURCE_PREFIX + trackId, null)?.let(LyricsSource::fromName)

    fun setLyricsSourceFor(trackId: String, source: LyricsSource?) {
        val editor = prefs?.edit() ?: return
        if (source == null) {
            editor.remove(KEY_LYRICS_SOURCE_PREFIX + trackId).apply()
        } else {
            editor.putString(KEY_LYRICS_SOURCE_PREFIX + trackId, source.name).apply()
        }
    }

    /** Per-track lyrics sync offset in milliseconds (positive = lyrics earlier, negative = later). */
    fun lyricsOffsetFor(trackId: String): Long =
        prefs?.getLong(KEY_LYRICS_OFFSET_PREFIX + trackId, 0L) ?: 0L

    fun setLyricsOffsetFor(trackId: String, offsetMs: Long): Long {
        val clamped = offsetMs.coerceIn(-15_000L, 15_000L)
        val editor = prefs?.edit() ?: return clamped
        if (clamped == 0L) {
            editor.remove(KEY_LYRICS_OFFSET_PREFIX + trackId).apply()
        } else {
            editor.putLong(KEY_LYRICS_OFFSET_PREFIX + trackId, clamped).apply()
        }
        return clamped
    }

    init {
        loadAllData()
    }

    private fun loadAllData() {
        repositoryScope.launch {
            loadFavorites()
            repairMissingLocalFavorites()
            loadHistory()
            loadPlaylists()
            pruneMissingManagedLocalTracks()
            loadDislikedTracks()
            loadPlayStats()
            loadPlaylistPlayStats()
            loadMixes()
            migrateOnRepeatPlaylist()
            loadFollowedArtists()
            loadPlaylistMixes()
            healMissingLocalCovers()
            libraryLoaded.complete(Unit)
            syncLocalMusic()
            refreshMixes()
        }
    }

    /** Suspends until the saved library is in memory, for callers that can run on a cold start. */
    suspend fun awaitLibraryLoaded() {
        libraryLoaded.await()
    }

    // ==========================================
    // Favorites Management
    // ==========================================

    fun isFavorite(trackId: String): Boolean {
        return _favorites.value.any { it.id == trackId }
    }

    fun toggleFavorite(track: Track): Boolean {
        synchronized(this) {
            val current = _favorites.value.toMutableList()
            val existingIndex = current.indexOfFirst { it.id == track.id }
            val isNowFavorite = if (existingIndex != -1) {
                current.removeAt(existingIndex)
                false
            } else {
                current.add(0, track)
                true
            }
            // Update in-memory state immediately and synchronously
            _favorites.value = current

            val snapshot = current.toList()
            repositoryScope.launch {
                favoritesMutex.withLock {
                    saveToFile(FILE_FAVORITES, snapshot)
                    Log.d(TAG, "Persisted favorites to disk (${snapshot.size} tracks)")
                }
            }
            return isNowFavorite
        }
    }

    fun addFavorite(track: Track) {
        synchronized(this) {
            val current = _favorites.value.toMutableList()
            if (current.none { it.id == track.id }) {
                current.add(0, track)
                _favorites.value = current
                val snapshot = current.toList()
                repositoryScope.launch {
                    favoritesMutex.withLock {
                        saveToFile(FILE_FAVORITES, snapshot)
                        Log.d(TAG, "Added track to favorites: ${track.title}")
                    }
                }
            }
        }
    }

    /**
     * Adds every track of [tracks] not already a favourite, ahead of the ones there are, in one write:
     * an import of hundreds of liked songs is saved once. Returns how many were added.
     */
    fun addFavorites(tracks: List<Track>): Int {
        var added = 0
        val snapshot = synchronized(this) {
            val current = _favorites.value
            val known = current.mapTo(HashSet()) { it.id }
            val fresh = tracks.filter { known.add(it.id) }
            if (fresh.isEmpty()) return 0
            added = fresh.size
            // Newly liked songs go on top, as a heart in LFly puts them: Spotify and YouTube list
            // their likes newest first, so their order is kept.
            (fresh + current).also { _favorites.value = it }
        }
        repositoryScope.launch {
            favoritesMutex.withLock {
                saveToFile(FILE_FAVORITES, snapshot)
                Log.d(TAG, "Imported favorites, now ${snapshot.size} tracks")
            }
        }
        return added
    }

    fun removeFavorite(trackId: String) {
        synchronized(this) {
            val current = _favorites.value.toMutableList()
            val removed = current.removeAll { it.id == trackId }
            if (removed) {
                _favorites.value = current
                val snapshot = current.toList()
                repositoryScope.launch {
                    favoritesMutex.withLock {
                        saveToFile(FILE_FAVORITES, snapshot)
                        Log.d(TAG, "Removed track from favorites: $trackId")
                    }
                }
            }
        }
    }

    /**
     * Re-points Local favorites at the catalog track that produced the download.
     *
     * [normalize] receives each Local favorite and returns the canonical track (stable
     * provider/id) when a matching download exists, or null when it does not. Order is
     * preserved and no favorite is ever removed: when no canonical track is available the
     * original snapshot stays in place. The file is rewritten only when something changed.
     */
    fun repairFavorites(normalize: (Track) -> Track?) {
        var repaired: List<Track>? = null
        synchronized(this) {
            val current = _favorites.value
            val updated = current.map { track ->
                if (!track.provider.equals("Local", ignoreCase = true)) {
                    track
                } else {
                    runCatching { normalize(track) }.getOrNull() ?: track
                }
            }
            if (updated != current) {
                _favorites.value = updated
                repaired = updated
            }
        }
        val snapshot = repaired ?: return
        repositoryScope.launch {
            favoritesMutex.withLock {
                saveToFile(FILE_FAVORITES, snapshot)
                Log.i(TAG, "Repaired ${snapshot.size} favorite tracks to catalog identity")
            }
        }
    }

    /**
     * Covers that point at a local file which no longer exists (a reinstall or "clear data" wipes
     * the app's music folder, while a restored backup still names those files) show as empty
     * squares, and a mix shows its first song's. Each such cover is swapped for the same song's
     * online cover found anywhere in the library (same id, else same title and artist), or dropped.
     * Only the cover changes: the songs and their places stay as they are.
     */
    fun healMissingLocalCovers() {
        fun dead(url: String?): Boolean =
            url != null && url.startsWith("file://") && !File(url.removePrefix("file://")).exists()
        fun key(track: Track) = "${track.title.trim().lowercase()}|${track.artist.trim().lowercase()}"

        val all = _favorites.value + _history.value + _playlists.value.flatMap { it.tracks } +
            _playStats.value.map { it.track } + _mixes.value.flatMap { it.tracks + it.savedTracks.orEmpty() } + _localTracks.value
        if (all.none { dead(it.coverUrl) }) return
        val online = all.filter { it.coverUrl?.startsWith("http", ignoreCase = true) == true }
        val byId = online.associate { it.id to it.coverUrl }
        val byName = online.associate { key(it) to it.coverUrl }
        fun heal(track: Track): Track =
            if (!dead(track.coverUrl)) track else track.copy(coverUrl = byId[track.id] ?: byName[key(track)])
        fun healAll(tracks: List<Track>): List<Track> = tracks.map(::heal)

        var healed = 0
        synchronized(this) {
            healed = all.count { dead(it.coverUrl) }
            _favorites.value.let { old -> healAll(old).takeIf { it != old }?.let { _favorites.value = it } }
            _history.value.let { old -> healAll(old).takeIf { it != old }?.let { _history.value = it } }
            _playlists.value.let { old ->
                old.map { it.copy(tracks = healAll(it.tracks), coverUrl = it.coverUrl.takeUnless(::dead)) }
                    .takeIf { it != old }?.let { _playlists.value = it }
            }
            _playStats.value.let { old -> old.map { it.copy(track = heal(it.track)) }.takeIf { it != old }?.let { _playStats.value = it } }
            _mixes.value.let { old ->
                old.map { mix ->
                    mix.copy(
                        tracks = healAll(mix.tracks),
                        savedTracks = mix.savedTracks?.let(::healAll),
                        savedCover = mix.savedCover.takeUnless(::dead)
                    )
                }.takeIf { it != old }?.let { _mixes.value = it }
            }
        }
        Log.i(TAG, "Healed $healed covers pointing at deleted local files")
        val favorites = _favorites.value
        val history = _history.value
        val playlists = _playlists.value
        val stats = _playStats.value
        val mixes = _mixes.value
        repositoryScope.launch {
            favoritesMutex.withLock { saveToFile(FILE_FAVORITES, favorites) }
            historyMutex.withLock { saveToFile(FILE_HISTORY, history) }
            playlistsMutex.withLock { saveToFile(FILE_PLAYLISTS, playlists) }
            playStatsMutex.withLock { saveToFile(FILE_PLAY_STATS, stats) }
            mixesMutex.withLock { saveToFile(FILE_MIXES, mixes) }
        }
    }

    /**
     * Clears dead `file://` playback paths from Local favorites after a download is removed,
     * keeping the favorite itself and restoring the catalog provider when the id can tell us.
     */
    fun repairMissingLocalFavorites() {
        var repaired: List<Track>? = null
        synchronized(this) {
            val current = _favorites.value
            val updated = current.map { track ->
                if (!track.provider.equals("Local", ignoreCase = true)) return@map track
                val rawPath = track.streamUrl?.removePrefix("file://")?.takeIf { it.isNotBlank() }
                if (rawPath == null || File(rawPath).exists()) return@map track
                val provider = when {
                    track.id.startsWith("yt_") -> "YouTube"
                    track.id.startsWith("spotify_") -> "Spotify"
                    else -> track.provider
                }
                track.copy(
                    streamUrl = null,
                    coverUrl = track.coverUrl?.takeIf { it.startsWith("http", ignoreCase = true) },
                    provider = provider,
                )
            }
            if (updated != current) {
                _favorites.value = updated
                repaired = updated
            }
        }
        val snapshot = repaired ?: return
        repositoryScope.launch {
            favoritesMutex.withLock { saveToFile(FILE_FAVORITES, snapshot) }
        }
    }

    private suspend fun loadFavorites() = withContext(Dispatchers.IO) {
        val dir = baseFilesDir ?: return@withContext
        favoritesMutex.withLock {
            try {
                val file = File(dir, FILE_FAVORITES)
                if (file.exists() || DurableJsonFile.backupOf(file).exists()) {
                    val type = object : TypeToken<List<Track>>() {}.type
                    val list: List<Track>? = readDurable(file, type)
                    if (list != null) {
                        synchronized(this@MusicRepository) {
                            val inMemoryIds = _favorites.value.map { it.id }.toSet()
                            val combined = _favorites.value + list.filter { it.id !in inMemoryIds }
                            _favorites.value = combined
                        }
                    }
                    Log.i(TAG, "Loaded ${_favorites.value.size} favorite tracks")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error loading favorites", e)
            }
        }
    }

    // ==========================================
    // Recent Play History Management
    // ==========================================

    fun addToHistory(track: Track) {
        // Stream URLs from YouTube/imports expire: persist only stable ids, re-resolve on next playback.
        val persisted = if (track.id.startsWith("yt_") || track.id.startsWith("spotify_") || track.provider.equals("Spotify", ignoreCase = true)) {
            track.copy(streamUrl = null)
        } else {
            track
        }
        synchronized(this) {
            val current = _history.value.toMutableList()
            // Remove if already exists so we move it to the front
            current.removeAll { it.id == persisted.id }
            current.add(0, persisted)

            // Limit history capacity
            if (current.size > MAX_HISTORY_SIZE) {
                current.subList(MAX_HISTORY_SIZE, current.size).clear()
            }

            _history.value = current
        }
        val snapshot = _history.value
        repositoryScope.launch {
            historyMutex.withLock {
                saveToFile(FILE_HISTORY, snapshot)
                Log.d(TAG, "Added track to play history: ${track.title}")
            }
        }
    }

    fun clearHistory() {
        synchronized(this) {
            _history.value = emptyList()
        }
        repositoryScope.launch {
            historyMutex.withLock {
                saveToFile(FILE_HISTORY, emptyList<Track>())
                Log.i(TAG, "Cleared play history")
            }
        }
    }

    private suspend fun loadHistory() = withContext(Dispatchers.IO) {
        val dir = baseFilesDir ?: return@withContext
        historyMutex.withLock {
            try {
                val file = File(dir, FILE_HISTORY)
                if (file.exists() || DurableJsonFile.backupOf(file).exists()) {
                    val type = object : TypeToken<List<Track>>() {}.type
                    val list: List<Track>? = readDurable(file, type)
                    _history.value = list ?: emptyList()
                    Log.i(TAG, "Loaded ${_history.value.size} history tracks")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error loading history", e)
            }
        }
    }

    /**
     * Removes references to a deleted local file from history and playlists.
     * Favorites are intentionally never pruned: deleting a download must not delete a liked
     * track, and their catalog identity is re-pointed separately by [repairFavorites].
     * Only Local-provider snapshots are touched: the same id may also exist as a streamable
     * YouTube track, which must stay untouched.
     */
    fun pruneDeletedLocalTrack(filePath: String, manifestId: String? = null) {
        val normalizedPath = filePath.removePrefix("file://")
        pruneTrackReferences { track ->
            if (!track.provider.equals("Local", ignoreCase = true)) {
                false
            } else {
                val trackPath = track.streamUrl?.removePrefix("file://")
                (trackPath != null && trackPath == normalizedPath) ||
                    (manifestId != null && track.id == manifestId)
            }
        }
    }

    /**
     * Startup safety net: drops Local entries from history and playlists whose app-managed file
     * no longer exists. Favorites are never touched, so an interrupted download cannot silently
     * remove a liked track.
     */
    fun pruneMissingManagedLocalTracks() {
        val dirs = listOfNotNull(
            context.getExternalFilesDir("music"),
            File(context.filesDir, "music")
        ).mapNotNull { runCatching { it.canonicalPath }.getOrNull() }
        if (dirs.isEmpty()) return
        pruneTrackReferences { track ->
            if (!track.provider.equals("Local", ignoreCase = true)) return@pruneTrackReferences false
            // Local snapshots saved from an offline download may keep only a file:// cover.
            val candidate = track.streamUrl?.removePrefix("file://")?.takeIf { it.isNotBlank() }
                ?: track.coverUrl?.removePrefix("file://")?.takeIf { it.isNotBlank() }
                ?: return@pruneTrackReferences false
            val canonical = runCatching { File(candidate).canonicalPath }.getOrNull()
                ?: return@pruneTrackReferences false
            dirs.any { canonical.startsWith(it + File.separator) } && !File(candidate).exists()
        }
    }

    private fun pruneTrackReferences(shouldRemove: (Track) -> Boolean) {
        val newHistory = synchronized(this) {
            val current = _history.value
            if (current.none(shouldRemove)) null
            else current.filterNot(shouldRemove).also { _history.value = it }
        }
        if (newHistory != null) {
            repositoryScope.launch {
                historyMutex.withLock { saveToFile(FILE_HISTORY, newHistory) }
                Log.i(TAG, "Pruned ${newHistory.size} history tracks")
            }
        }

        // Favorites are deliberately excluded: unlike history/playlists, losing the local file
        // must never drop a liked track. Stale Local snapshots are re-pointed by repairFavorites.

        val newPlaylists = synchronized(this) {
            val current = _playlists.value
            var changed = false
            val filtered = current.map { playlist ->
                val tracks = playlist.tracks.filterNot(shouldRemove)
                if (tracks.size != playlist.tracks.size) {
                    changed = true
                    playlist.copy(tracks = tracks)
                } else {
                    playlist
                }
            }
            if (!changed) null else filtered.also { _playlists.value = it }
        }
        if (newPlaylists != null) {
            repositoryScope.launch {
                playlistsMutex.withLock { saveToFile(FILE_PLAYLISTS, newPlaylists) }
                Log.i(TAG, "Pruned deleted local tracks from playlists")
            }
        }
    }

    // ==========================================
    // Playlists Management
    // ==========================================

    fun getPlaylist(playlistId: String): Playlist? {
        return _playlists.value.find { it.id == playlistId }
    }

    fun createPlaylist(name: String, description: String? = null, coverUrl: String? = null): Playlist {
        val newPlaylist = Playlist(
            name = name.trim(),
            description = description?.trim()?.takeIf { it.isNotBlank() },
            coverUrl = coverUrl?.trim()?.takeIf { it.isNotBlank() }
        )
        synchronized(this) {
            val current = _playlists.value.toMutableList()
            current.add(0, newPlaylist)
            _playlists.value = current
        }
        val snapshot = _playlists.value
        repositoryScope.launch {
            playlistsMutex.withLock {
                saveToFile(FILE_PLAYLISTS, snapshot)
                Log.i(TAG, "Created playlist: ${newPlaylist.name} (${newPlaylist.id})")
            }
        }
        return newPlaylist
    }

    fun createPlaylistWithTracks(
        name: String,
        tracks: List<Track>,
        description: String? = null,
        coverUrl: String? = null
    ): Playlist {
        val newPlaylist = Playlist(
            name = name.trim(),
            description = description?.trim()?.takeIf { it.isNotBlank() },
            coverUrl = coverUrl?.trim()?.takeIf { it.isNotBlank() },
            tracks = tracks
        )
        synchronized(this) {
            val current = _playlists.value.toMutableList()
            current.add(0, newPlaylist)
            _playlists.value = current
        }
        val snapshot = _playlists.value
        repositoryScope.launch {
            playlistsMutex.withLock {
                saveToFile(FILE_PLAYLISTS, snapshot)
                Log.i(TAG, "Created playlist with ${tracks.size} tracks: ${newPlaylist.name} (${newPlaylist.id})")
            }
        }
        return newPlaylist
    }

    fun savePlaylist(playlist: Playlist) {
        if (isSavedMix(playlist.id)) {
            editSavedMix(playlist.id) { it.copy(savedTracks = playlist.tracks.map(::stabilizeForPersistence)) }
            return
        }
        synchronized(this) {
            val current = _playlists.value.toMutableList()
            val index = current.indexOfFirst { it.id == playlist.id }
            if (index != -1) {
                current[index] = playlist
            } else {
                current.add(0, playlist)
            }
            _playlists.value = current
        }
        val snapshot = _playlists.value
        repositoryScope.launch {
            playlistsMutex.withLock {
                saveToFile(FILE_PLAYLISTS, snapshot)
                Log.i(TAG, "Saved playlist: ${playlist.name} (${playlist.id}) with ${playlist.tracks.size} tracks")
            }
        }
    }

    fun addTrackToPlaylist(playlistId: String, track: Track) {
        if (playlistId == PLAYLIST_ON_REPEAT_ID) return
        if (isSavedMix(playlistId)) {
            editSavedMix(playlistId) { mix ->
                val tracks = mix.savedTracks.orEmpty()
                if (tracks.any { it.id == track.id }) null else mix.copy(savedTracks = tracks + stabilizeForPersistence(track))
            }
            return
        }
        var playlistModified = false
        synchronized(this) {
            val current = _playlists.value.toMutableList()
            val index = current.indexOfFirst { it.id == playlistId }
            if (index != -1) {
                val target = current[index]
                val updatedTracks = target.tracks.toMutableList()
                if (updatedTracks.none { it.id == track.id }) {
                    updatedTracks.add(track)
                    val updatedPlaylist = target.copy(
                        tracks = updatedTracks,
                        updatedAt = System.currentTimeMillis()
                    )
                    current[index] = updatedPlaylist
                    _playlists.value = current
                    playlistModified = true
                    Log.d(TAG, "Added track ${track.title} to playlist ${target.name}")
                }
            }
        }
        if (playlistModified) {
            val snapshot = _playlists.value
            repositoryScope.launch {
                playlistsMutex.withLock {
                    saveToFile(FILE_PLAYLISTS, snapshot)
                }
            }
        }
    }

    fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
        if (playlistId == PLAYLIST_ON_REPEAT_ID) return
        if (isSavedMix(playlistId)) {
            editSavedMix(playlistId) { mix -> mix.copy(savedTracks = mix.savedTracks.orEmpty().filterNot { it.id == trackId }) }
            return
        }
        var playlistModified = false
        synchronized(this) {
            val current = _playlists.value.toMutableList()
            val index = current.indexOfFirst { it.id == playlistId }
            if (index != -1) {
                val target = current[index]
                val updatedTracks = target.tracks.toMutableList()
                val removed = updatedTracks.removeAll { it.id == trackId }
                if (removed) {
                    val updatedPlaylist = target.copy(
                        tracks = updatedTracks,
                        updatedAt = System.currentTimeMillis()
                    )
                    current[index] = updatedPlaylist
                    _playlists.value = current
                    playlistModified = true
                    Log.d(TAG, "Removed track $trackId from playlist ${target.name}")
                }
            }
        }
        if (playlistModified) {
            val snapshot = _playlists.value
            repositoryScope.launch {
                playlistsMutex.withLock {
                    saveToFile(FILE_PLAYLISTS, snapshot)
                }
            }
        }
    }

    fun reorderPlaylist(playlistId: String, from: Int, to: Int) {
        if (playlistId == PLAYLIST_ON_REPEAT_ID) return
        if (isSavedMix(playlistId)) {
            editSavedMix(playlistId) { mix ->
                val tracks = mix.savedTracks.orEmpty().toMutableList()
                if (from !in tracks.indices || to !in tracks.indices || from == to) return@editSavedMix null
                tracks.add(to, tracks.removeAt(from))
                mix.copy(savedTracks = tracks)
            }
            return
        }
        var playlistModified = false
        synchronized(this) {
            val current = _playlists.value.toMutableList()
            val index = current.indexOfFirst { it.id == playlistId }
            if (index != -1) {
                val target = current[index]
                val updatedTracks = target.tracks.toMutableList()
                if (from in updatedTracks.indices && to in updatedTracks.indices && from != to) {
                    val item = updatedTracks.removeAt(from)
                    updatedTracks.add(to, item)
                    val updatedPlaylist = target.copy(
                        tracks = updatedTracks,
                        updatedAt = System.currentTimeMillis()
                    )
                    current[index] = updatedPlaylist
                    _playlists.value = current
                    playlistModified = true
                    Log.d(TAG, "Reordered playlist $playlistId from $from to $to")
                }
            }
        }
        if (playlistModified) {
            val snapshot = _playlists.value
            repositoryScope.launch {
                playlistsMutex.withLock {
                    saveToFile(FILE_PLAYLISTS, snapshot)
                }
            }
        }
    }

    /**
     * Reorders the favorites list (Liked Songs behaves like a big playlist). Persisted to
     * `favorites.json` using the same pattern as playlists. No-op when indices are invalid.
     */
    fun reorderFavorites(from: Int, to: Int) {
        var modified = false
        synchronized(this) {
            val current = _favorites.value.toMutableList()
            if (from in current.indices && to in current.indices && from != to) {
                val item = current.removeAt(from)
                current.add(to, item)
                _favorites.value = current
                modified = true
                Log.d(TAG, "Reordered favorites from $from to $to")
            }
        }
        if (modified) {
            val snapshot = _favorites.value
            repositoryScope.launch {
                favoritesMutex.withLock {
                    saveToFile(FILE_FAVORITES, snapshot)
                }
            }
        }
    }

    fun renamePlaylist(playlistId: String, newName: String) {
        if (playlistId == PLAYLIST_ON_REPEAT_ID) return
        if (isSavedMix(playlistId)) {
            editSavedMix(playlistId) { it.copy(savedName = newName.trim().takeIf(String::isNotBlank)) }
            return
        }
        var playlistModified = false
        synchronized(this) {
            val current = _playlists.value.toMutableList()
            val index = current.indexOfFirst { it.id == playlistId }
            if (index != -1) {
                current[index] = current[index].copy(
                    name = newName.trim(),
                    updatedAt = System.currentTimeMillis()
                )
                _playlists.value = current
                playlistModified = true
            }
        }
        if (playlistModified) {
            val snapshot = _playlists.value
            repositoryScope.launch {
                playlistsMutex.withLock {
                    saveToFile(FILE_PLAYLISTS, snapshot)
                }
            }
        }
    }

    fun updatePlaylist(playlistId: String, name: String, description: String? = null, coverUrl: String? = null) {
        if (playlistId == PLAYLIST_ON_REPEAT_ID) return
        if (isSavedMix(playlistId)) {
            editSavedMix(playlistId) {
                it.copy(
                    savedName = name.trim().takeIf(String::isNotBlank),
                    savedDescription = description?.trim()?.takeIf { d -> d.isNotBlank() },
                    savedCover = coverUrl?.trim()?.takeIf { c -> c.isNotBlank() }
                )
            }
            return
        }
        var playlistModified = false
        synchronized(this) {
            val current = _playlists.value.toMutableList()
            val index = current.indexOfFirst { it.id == playlistId }
            if (index != -1) {
                current[index] = current[index].copy(
                    name = name.trim(),
                    description = description?.trim()?.takeIf { it.isNotBlank() },
                    coverUrl = coverUrl?.trim()?.takeIf { it.isNotBlank() },
                    updatedAt = System.currentTimeMillis()
                )
                _playlists.value = current
                playlistModified = true
            }
        }
        if (playlistModified) {
            val snapshot = _playlists.value
            repositoryScope.launch {
                playlistsMutex.withLock {
                    saveToFile(FILE_PLAYLISTS, snapshot)
                }
            }
        }
    }

    /**
     * Updates ONLY the coverUrl of an imported (spotify_) track, in the single playlist that
     * contains it. Idempotent; never touches id/provider/streamUrl/history/other playlists.
     * If more than one playlist contains the trackId, nothing is persisted (ambiguous).
     */
    fun updateImportedTrackCover(trackId: String, coverUrl: String?) {
        if (trackId.isBlank() || !trackId.startsWith("spotify_")) return
        val url = coverUrl?.trim()
        if (url.isNullOrBlank() || !(url.startsWith("http://") || url.startsWith("https://"))) return

        val matching = _playlists.value.filter { pl ->
            pl.tracks.any { it.id == trackId && it.provider.equals("Spotify", ignoreCase = true) }
        }
        if (matching.isEmpty()) return
        if (matching.size > 1) {
            Log.w(TAG, "Ambiguous cover update for $trackId in ${matching.size} playlists; skipping")
            return
        }

        val target = matching.first()
        var changed = false
        val updatedTracks = target.tracks.map { t ->
            if (t.id == trackId && t.provider.equals("Spotify", ignoreCase = true)) {
                if (t.coverUrl == url) {
                    t
                } else {
                    changed = true
                    t.copy(coverUrl = url)
                }
            } else {
                t
            }
        }
        if (!changed) return

        val updatedPlaylist = target.copy(tracks = updatedTracks, updatedAt = System.currentTimeMillis())
        synchronized(this) {
            val current = _playlists.value.toMutableList()
            val index = current.indexOfFirst { it.id == target.id }
            if (index != -1) {
                current[index] = updatedPlaylist
                _playlists.value = current
            }
        }
        val snapshot = _playlists.value
        repositoryScope.launch {
            playlistsMutex.withLock {
                saveToFile(FILE_PLAYLISTS, snapshot)
                Log.i(TAG, "Updated imported track cover for $trackId")
            }
        }
    }

    /**
     * The library merged with the computer's through Google Drive ([org.sonora.android.account.DriveSync]):
     * replaces favourites, playlists and history, and saves them.
     */
    fun applySyncedLibrary(favorites: List<Track>, playlists: List<Playlist>, history: List<Track>) {
        _favorites.value = favorites
        _playlists.value = playlists
        _history.value = history
        repositoryScope.launch {
            favoritesMutex.withLock { saveToFile(FILE_FAVORITES, favorites) }
            historyMutex.withLock { saveToFile(FILE_HISTORY, history) }
            playlistsMutex.withLock { saveToFile(FILE_PLAYLISTS, playlists) }
        }
    }

    fun deletePlaylist(playlistId: String) {
        if (playlistId == PLAYLIST_ON_REPEAT_ID) return
        // Deleting a saved mix takes its copy out of the Library; the mix itself stays in Home.
        if (isSavedMix(playlistId)) {
            removeMixFromLibrary(playlistId)
            return
        }
        var playlistModified = false
        synchronized(this) {
            val current = _playlists.value.toMutableList()
            val removed = current.removeAll { it.id == playlistId }
            if (removed) {
                _playlists.value = current
                playlistModified = true
                Log.i(TAG, "Deleted playlist: $playlistId")
            }
        }
        if (playlistModified) {
            val snapshot = _playlists.value
            repositoryScope.launch {
                playlistsMutex.withLock {
                    saveToFile(FILE_PLAYLISTS, snapshot)
                    Log.i(TAG, "Deleted playlist: $playlistId")
                }
            }
        }
    }

    private suspend fun loadPlaylists() = withContext(Dispatchers.IO) {
        val dir = baseFilesDir ?: return@withContext
        playlistsMutex.withLock {
            try {
                val file = File(dir, FILE_PLAYLISTS)
                if (file.exists() || DurableJsonFile.backupOf(file).exists()) {
                    val type = object : TypeToken<List<Playlist>>() {}.type
                    val rawList: List<Playlist>? = readDurable(file, type)
                    if (rawList != null) {
                        // Idempotent migration: strip runtime stream URLs and stabilize ids.
                        val migrated = rawList.map { migratePlaylist(it) }
                        val needsSave = rawList != migrated
                        synchronized(this@MusicRepository) {
                            val inMemoryIds = _playlists.value.map { it.id }.toSet()
                            val combined = _playlists.value + migrated.filter { it.id !in inMemoryIds }
                            _playlists.value = combined
                        }
                        if (needsSave) {
                            saveToFile(FILE_PLAYLISTS, _playlists.value)
                            Log.i(TAG, "Migrated imported playlists to schema v$PLAYLIST_SCHEMA_VERSION")
                        }
                    }
                    Log.i(TAG, "Loaded ${_playlists.value.size} custom playlists")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error loading playlists", e)
            }
        }
    }

    // ==========================================
    // Disliked Tracks Management
    // ==========================================

    fun isDisliked(trackId: String): Boolean {
        return _dislikedTrackIds.value.contains(trackId)
    }

    fun toggleDislike(track: Track): Boolean {
        synchronized(this) {
            val currentTracks = _dislikedTracks.value.toMutableList()
            val currentIds = _dislikedTrackIds.value.toMutableSet()
            val currentArtists = _dislikedArtists.value.toMutableSet()
            val normArtist = normalizeArtist(track.artist)

            val isNowDisliked: Boolean
            if (currentIds.contains(track.id)) {
                // Remove dislike
                currentTracks.removeAll { it.id == track.id }
                currentIds.remove(track.id)
                // If no other tracks by this artist are disliked, remove artist
                if (currentTracks.none { normalizeArtist(it.artist) == normArtist }) {
                    currentArtists.remove(normArtist)
                }
                isNowDisliked = false
            } else {
                // Add dislike
                currentTracks.add(0, track)
                currentIds.add(track.id)
                if (normArtist.isNotBlank()) {
                    currentArtists.add(normArtist)
                }
                // Automatically remove from favorites if present
                if (isFavorite(track.id)) {
                    removeFavorite(track.id)
                }
                isNowDisliked = true
            }

            _dislikedTracks.value = currentTracks
            _dislikedTrackIds.value = currentIds
            _dislikedArtists.value = currentArtists

            val snapshot = currentTracks.toList()
            repositoryScope.launch {
                dislikedMutex.withLock {
                    saveToFile(FILE_DISLIKED, snapshot)
                    Log.d(TAG, "Persisted disliked tracks to disk (${snapshot.size} tracks)")
                }
            }
            return isNowDisliked
        }
    }

    fun addDislike(track: Track) {
        if (!isDisliked(track.id)) {
            toggleDislike(track)
        }
    }

    fun removeDislike(trackId: String) {
        val existing = _dislikedTracks.value.firstOrNull { it.id == trackId }
        if (existing != null) {
            toggleDislike(existing)
        } else if (_dislikedTrackIds.value.contains(trackId)) {
            val currentIds = _dislikedTrackIds.value.toMutableSet()
            currentIds.remove(trackId)
            _dislikedTrackIds.value = currentIds
        }
    }

    private suspend fun loadDislikedTracks() = withContext(Dispatchers.IO) {
        val dir = baseFilesDir ?: return@withContext
        dislikedMutex.withLock {
            try {
                val file = File(dir, FILE_DISLIKED)
                if (file.exists() || DurableJsonFile.backupOf(file).exists()) {
                    val type = object : TypeToken<List<Track>>() {}.type
                    val list: List<Track>? = readDurable(file, type)
                    if (list != null) {
                        synchronized(this@MusicRepository) {
                            _dislikedTracks.value = list
                            _dislikedTrackIds.value = list.map { it.id }.toSet()
                            _dislikedArtists.value = list.map { normalizeArtist(it.artist) }.filter { it.isNotBlank() }.toSet()
                        }
                    }
                    Log.i(TAG, "Loaded ${_dislikedTracks.value.size} disliked tracks")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error loading disliked tracks", e)
            }
        }
    }

    // ==========================================
    // Play Statistics (taste-based recommendations)
    // ==========================================

    /** Stable, persistable copy: remote stream URLs expire and are re-resolved on playback. */
    private fun stabilizeForPersistence(track: Track): Track {
        return if (track.id.startsWith("yt_") ||
            track.id.startsWith("spotify_") ||
            track.provider.equals("Spotify", ignoreCase = true)
        ) {
            track.copy(streamUrl = null)
        } else {
            track
        }
    }

    fun playCountOf(trackId: String): Int =
        _playStats.value.firstOrNull { it.track.id == trackId }?.playCount ?: 0

    fun completionCountOf(trackId: String): Int =
        _playStats.value.firstOrNull { it.track.id == trackId }?.completionCount ?: 0

    /** Increments the play count for [track]; called when playback of the track actually starts. */
    fun incrementPlayCount(track: Track) {
        val stable = stabilizeForPersistence(track)
        synchronized(this) {
            val current = _playStats.value.toMutableList()
            val index = current.indexOfFirst { it.track.id == stable.id }
            val now = System.currentTimeMillis()
            if (index >= 0) {
                val existing = current[index]
                current[index] = existing.copy(
                    track = stable,
                    playCount = existing.playCount + 1,
                    lastPlayedAtEpochMs = now
                )
            } else {
                current.add(0, PlayStat(track = stable, playCount = 1, completionCount = 0, lastPlayedAtEpochMs = now))
            }
            _playStats.value = current
        }
        persistPlayStats()
    }

    /**
     * Records a completion when [positionMs] reaches ~85% of the track duration.
     * When the duration is unknown (<= 0), a natural end (position reported) counts as completed.
     */
    fun recordCompletion(track: Track, positionMs: Long) {
        val duration = track.durationMs
        val completed = duration <= 0L || positionMs >= (duration * COMPLETION_THRESHOLD).toLong()
        if (!completed) return

        val stable = stabilizeForPersistence(track)
        synchronized(this) {
            val current = _playStats.value.toMutableList()
            val index = current.indexOfFirst { it.track.id == stable.id }
            val now = System.currentTimeMillis()
            if (index >= 0) {
                val existing = current[index]
                current[index] = existing.copy(
                    track = stable,
                    completionCount = existing.completionCount + 1,
                    lastPlayedAtEpochMs = now
                )
            } else {
                current.add(0, PlayStat(track = stable, playCount = 0, completionCount = 1, lastPlayedAtEpochMs = now))
            }
            _playStats.value = current
        }
        persistPlayStats()
    }

    /** Top played tracks ordered by play count (desc), then most recently played. */
    fun topPlayedTracks(limit: Int): List<Track> =
        _playStats.value
            .filter { it.playCount > 0 }
            .sortedWith(
                compareByDescending<PlayStat> { it.playCount }
                    .thenByDescending { it.lastPlayedAtEpochMs }
            )
            .take(limit)
            .map { it.track }

    /** Top played artists aggregated by play count, counting every credited artist. */
    fun topPlayedArtists(limit: Int): List<Pair<String, Int>> {
        val aggregated = LinkedHashMap<String, Pair<String, Int>>()
        for (stat in _playStats.value) {
            if (stat.playCount <= 0) continue
            val credits = stat.track.artists?.takeIf { it.isNotEmpty() }
                ?: ArtistCredits.fromText(stat.track.artist)
            val names = credits.map { it.displayName }.ifEmpty { listOf(stat.track.artist.trim()) }
            for (name in names.distinctBy { ArtistCredits.normalize(it) }) {
                val key = ArtistCredits.normalize(name)
                if (key.isBlank()) continue
                val existing = aggregated[key]
                aggregated[key] = if (existing == null) {
                    name to stat.playCount
                } else {
                    existing.first to (existing.second + stat.playCount)
                }
            }
        }
        return aggregated.values
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.lowercase() })
            .take(limit)
    }

    private fun persistPlayStats() {
        val snapshot = _playStats.value
        repositoryScope.launch {
            playStatsMutex.withLock {
                saveToFile(FILE_PLAY_STATS, snapshot)
            }
        }
    }

    private suspend fun loadPlayStats() = withContext(Dispatchers.IO) {
        val dir = baseFilesDir ?: return@withContext
        playStatsMutex.withLock {
            try {
                val file = File(dir, FILE_PLAY_STATS)
                if (file.exists() || DurableJsonFile.backupOf(file).exists()) {
                    val type = object : TypeToken<List<PlayStat>>() {}.type
                    val list: List<PlayStat>? = readDurable(file, type)
                    if (list != null) {
                        synchronized(this@MusicRepository) { _playStats.value = list }
                    }
                    Log.i(TAG, "Loaded ${_playStats.value.size} play stats")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error loading play stats", e)
            }
        }
    }

    // ==========================================
    // Listening stats: playlists + auto "On Repeat"
    // ==========================================

    /** Records an explicit playlist start (Play/Shuffle), used by the Home top-shelf. */
    fun recordPlaylistPlay(playlistId: String) {
        if (playlistId.isBlank() ||
            playlistId == PLAYLIST_DOWNLOADED_ID ||
            playlistId == PLAYLIST_ON_REPEAT_ID
        ) return

        synchronized(this) {
            val current = _playlistPlayStats.value.toMutableList()
            val index = current.indexOfFirst { it.playlistId == playlistId }
            val now = System.currentTimeMillis()
            if (index >= 0) {
                val existing = current[index]
                current[index] = existing.copy(
                    playCount = existing.playCount + 1,
                    lastPlayedAtEpochMs = now
                )
            } else {
                current.add(PlaylistPlayStat(playlistId, playCount = 1, lastPlayedAtEpochMs = now))
            }
            _playlistPlayStats.value = current
        }
        val snapshot = _playlistPlayStats.value
        repositoryScope.launch {
            playlistPlayStatsMutex.withLock {
                saveToFile(FILE_PLAYLIST_STATS, snapshot)
            }
        }
    }

    // ==========================================
    // Generated mixes (Home only) + saved snapshots
    // ==========================================

    /**
     * Rebuilds the Home mixes at most every five days. Saved snapshots are preserved:
     * the live [Mix.tracks] can change, while [Mix.savedTracks] stays frozen.
     */
    fun refreshMixes(force: Boolean = false, nowMs: Long = System.currentTimeMillis()) {
        val lastBuild = getPrefLong(PREF_KEY_MIXES_LAST_BUILD)
        if (!force && !shouldRefreshOnRepeat(lastBuild, nowMs)) return

        val ranked = rankTopTracks(
            stats = _playStats.value,
            dislikedTrackIds = _dislikedTrackIds.value,
            limit = 300
        )
        if (ranked.isEmpty()) return

        val built = buildMixes(ranked = ranked, existing = _mixes.value, now = nowMs)
        if (built.isEmpty()) {
            Log.i(TAG, "Mixes skipped: not enough listening data")
            return
        }

        val stabilized = built.map { mix ->
            mix.copy(
                tracks = mix.tracks.map { stabilizeForPersistence(it) },
                savedTracks = mix.savedTracks?.map { stabilizeForPersistence(it) }
            )
        }
        _mixes.value = stabilized
        persistMixes()
        putPrefLong(PREF_KEY_MIXES_LAST_BUILD, nowMs)
        Log.i(TAG, "Mixes refreshed: ${stabilized.joinToString { "${it.name}(${it.trackCount})" }}")
    }

    /** Freezes the current [mixId] contents into the Library (static snapshot). */
    fun saveMixToLibrary(mixId: String) {
        var changed = false
        synchronized(this) {
            val current = _mixes.value
            val index = current.indexOfFirst { it.id == mixId }
            if (index < 0) return
            val mix = current[index]
            if (mix.isSaved || mix.tracks.isEmpty()) return
            val updated = current.toMutableList()
            updated[index] = mix.copy(
                savedTracks = mix.tracks.map { stabilizeForPersistence(it) },
                savedAt = System.currentTimeMillis()
            )
            _mixes.value = updated
            changed = true
        }
        if (changed) {
            persistMixes()
            Log.i(TAG, "Mix saved to library: $mixId")
        }
    }

    /** Removes the saved snapshot. The live mix stays available in Home. */
    fun removeMixFromLibrary(mixId: String) {
        var changed = false
        synchronized(this) {
            val current = _mixes.value
            val index = current.indexOfFirst { it.id == mixId }
            if (index < 0) return
            val mix = current[index]
            if (!mix.isSaved) return
            val updated = current.toMutableList()
            updated[index] = mix.copy(savedTracks = null, savedAt = null, savedName = null, savedDescription = null, savedCover = null)
            _mixes.value = updated
            changed = true
        }
        if (changed) {
            persistMixes()
            // Its Mix settings went with the copy, so saving the mix again starts fresh.
            if (_playlistMixes.value.containsKey(mixId)) updatePlaylistMix(mixId) { PlaylistMix() }
            Log.i(TAG, "Mix removed from library: $mixId")
        }
    }

    /** True when [id] is a mix saved to the Library: the playlist actions then edit its saved copy. */
    fun isSavedMix(id: String): Boolean = _mixes.value.any { it.id == id && it.isSaved }

    /**
     * Applies [change] to the saved copy of mix [mixId] and saves it; a null change leaves it alone.
     * The live mix in Home is never touched.
     */
    private fun editSavedMix(mixId: String, change: (Mix) -> Mix?) {
        val changed = synchronized(this) {
            val current = _mixes.value
            val index = current.indexOfFirst { it.id == mixId && it.isSaved }
            if (index < 0) return
            val next = change(current[index]) ?: return
            if (next == current[index]) return
            _mixes.value = current.toMutableList().also { it[index] = next }
            true
        }
        if (changed) {
            persistMixes()
            Log.d(TAG, "Saved mix edited: $mixId")
        }
    }

    private fun persistMixes() {
        val snapshot = _mixes.value
        repositoryScope.launch {
            mixesMutex.withLock {
                saveToFile(FILE_MIXES, snapshot)
            }
        }
    }

    private suspend fun loadMixes() = withContext(Dispatchers.IO) {
        val dir = baseFilesDir ?: return@withContext
        mixesMutex.withLock {
            try {
                val file = File(dir, FILE_MIXES)
                if (file.exists() || DurableJsonFile.backupOf(file).exists()) {
                    val type = object : TypeToken<List<Mix>>() {}.type
                    val list: List<Mix>? = readDurable(file, type)
                    if (list != null) {
                        synchronized(this@MusicRepository) { _mixes.value = list }
                    }
                    Log.i(TAG, "Loaded ${_mixes.value.size} mixes")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error loading mixes", e)
            }
        }
    }

    /** Moves the legacy On Repeat playlist into the mix store and drops it from Playlists. */
    private suspend fun migrateOnRepeatPlaylist() {
        val (newPlaylists, newMixes) = migrateOnRepeatPlaylistToMix(_playlists.value, _mixes.value)
        val playlistsChanged = newPlaylists != _playlists.value
        val mixesChanged = newMixes != _mixes.value
        if (!playlistsChanged && !mixesChanged) return

        _playlists.value = newPlaylists
        _mixes.value = newMixes
        if (playlistsChanged) {
            playlistsMutex.withLock { saveToFile(FILE_PLAYLISTS, newPlaylists) }
        }
        if (mixesChanged) {
            mixesMutex.withLock { saveToFile(FILE_MIXES, newMixes) }
        }
        // Force a fresh mix build so the new genre mixes appear immediately.
        putPrefLong(PREF_KEY_MIXES_LAST_BUILD, 0L)
        Log.i(TAG, "Migrated legacy On Repeat playlist to the mix store")
    }

    private fun getPrefLong(key: String): Long =
        runCatching { prefs.getLong(key, 0L) }.getOrDefault(0L)

    private fun putPrefLong(key: String, value: Long) {
        runCatching { prefs.edit().putLong(key, value).apply() }
    }

    private suspend fun loadPlaylistPlayStats() = withContext(Dispatchers.IO) {
        val dir = baseFilesDir ?: return@withContext
        playlistPlayStatsMutex.withLock {
            try {
                val file = File(dir, FILE_PLAYLIST_STATS)
                if (file.exists() || DurableJsonFile.backupOf(file).exists()) {
                    val type = object : TypeToken<List<PlaylistPlayStat>>() {}.type
                    val list: List<PlaylistPlayStat>? = readDurable(file, type)
                    if (list != null) {
                        synchronized(this@MusicRepository) { _playlistPlayStats.value = list }
                    }
                    Log.i(TAG, "Loaded ${_playlistPlayStats.value.size} playlist stats")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error loading playlist stats", e)
            }
        }
    }

    private fun normalizeArtist(artist: String): String {
        val credits = ArtistCredits.fromText(artist)
        val primary = ArtistCredits.primaryName(credits).ifBlank { artist }
        return ArtistCredits.normalize(primary)
    }

    // ==========================================
    // Additional Reordering Helpers
    // ==========================================

    fun reorderTracksInPlaylist(playlistId: String, from: Int, to: Int) {
        reorderPlaylist(playlistId, from, to)
    }

    fun reorderPlaylists(from: Int, to: Int): Boolean {
        var playlistModified = false
        synchronized(this) {
            val current = _playlists.value.toMutableList()
            if (from in current.indices && to in current.indices && from != to) {
                val item = current.removeAt(from)
                current.add(to, item)
                _playlists.value = current
                playlistModified = true
                Log.d(TAG, "Reordered playlists from $from to $to")
            }
        }
        if (playlistModified) {
            val snapshot = _playlists.value
            repositoryScope.launch {
                playlistsMutex.withLock {
                    saveToFile(FILE_PLAYLISTS, snapshot)
                }
            }
        }
        return playlistModified
    }

    // ==========================================
    // Local Music & yt-dlp Storage Management
    // ==========================================

    fun syncLocalMusic() {
        repositoryScope.launch(Dispatchers.IO) {
            val audioExtensions = setOf("mp3", "m4a", "opus", "flac", "wav", "aac", "ogg")
            val targetDirs = mutableListOf<File>()

            // 1. App-specific external storage (Android/data/org.sonora.android/files/music)
            val externalMusicDir = context.getExternalFilesDir("music")
            if (externalMusicDir != null) {
                if (!externalMusicDir.exists()) externalMusicDir.mkdirs()
                targetDirs.add(externalMusicDir)
            }

            // 2. App internal files/music fallback
            val internalMusicDir = File(context.filesDir, "music")
            if (!internalMusicDir.exists()) internalMusicDir.mkdirs()
            targetDirs.add(internalMusicDir)

            val foundTracks = mutableListOf<Track>()

            for (dir in targetDirs) {
                val files = dir.listFiles() ?: continue
                for (file in files) {
                    if (file.isFile && file.extension.lowercase() in audioExtensions) {
                        val track = parseLocalTrackFile(file)
                        if (track != null) {
                            foundTracks.add(track)
                        }
                    }
                }
            }

            Log.i(TAG, "Scanned local music directory: found ${foundTracks.size} tracks")
            _localTracks.value = foundTracks

            // Synchronize with persistent playlists
            if (foundTracks.isNotEmpty()) {
                synchronized(this@MusicRepository) {
                    val currentPlaylists = _playlists.value.toMutableList()
                    val downloadedIndex = currentPlaylists.indexOfFirst { it.id == PLAYLIST_DOWNLOADED_ID }
                    val downloadedPlaylist = Playlist(
                        id = PLAYLIST_DOWNLOADED_ID,
                        name = PLAYLIST_DOWNLOADED_NAME,
                        description = "Brani scaricati localmente via yt-dlp",
                        tracks = foundTracks,
                        updatedAt = System.currentTimeMillis()
                    )
                    if (downloadedIndex != -1) {
                        currentPlaylists[downloadedIndex] = downloadedPlaylist
                    } else {
                        currentPlaylists.add(0, downloadedPlaylist)
                    }
                    _playlists.value = currentPlaylists
                }
            }
        }
    }

    private fun parseLocalTrackFile(file: File): Track? {
        val retriever = MediaMetadataRetriever()
        var metaTitle: String? = null
        var metaArtist: String? = null
        var metaAlbum: String? = null
        var metaYear: String? = null
        var durationMs = 0L
        var embeddedCover: ByteArray? = null

        try {
            retriever.setDataSource(file.absolutePath)
            metaTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            metaArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            metaAlbum = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            metaYear = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)
            val durStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            durationMs = durStr?.toLongOrNull() ?: 0L
            embeddedCover = retriever.embeddedPicture
        } catch (e: Exception) {
            Log.w(TAG, "Metadata extraction failed for ${file.name}: ${e.message}")
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }

        val cleanBaseName = file.nameWithoutExtension
            .replace(Regex("\\.(wav|mp3|m4a|opus|flac)$", RegexOption.IGNORE_CASE), "")
            // DownloadManager appends " [hash]" to the audio file name.
            .replace(Regex("\\s*\\[[0-9a-fA-F]{8}]$"), "")
            // TikTok imports end with " [tt<video id>]".
            .replace(TIKTOK_MARKER, "")
            .trim()
        val fromTikTok = TIKTOK_MARKER.containsMatchIn(file.nameWithoutExtension)

        val parts = cleanBaseName.split(" - ")
        val parsedArtist: String
        val parsedTitle: String
        when {
            parts.size >= 3 -> {
                parsedArtist = parts[1].trim()
                parsedTitle = parts.subList(2, parts.size).joinToString(" - ").trim()
            }
            parts.size == 2 -> {
                parsedArtist = parts[0].trim()
                parsedTitle = parts[1].trim()
            }
            else -> {
                parsedArtist = "Scaricato (yt-dlp)"
                parsedTitle = cleanBaseName
            }
        }

        val finalTitle = metaTitle?.takeIf { it.isNotBlank() } ?: parsedTitle
        val finalArtist = metaArtist?.takeIf { it.isNotBlank() } ?: parsedArtist
        val finalAlbum = metaAlbum?.takeIf { it.isNotBlank() } ?: if (fromTikTok) "TikTok" else "Download yt-dlp"

        val localId = "local_${file.name.hashCode()}"
        // yt-dlp often writes the thumbnail next to the audio with the same base name.
        val coverExtensions = listOf("jpg", "jpeg", "png", "webp")
        val sidecarCover = coverExtensions
            .asSequence()
            .map { File(file.parentFile, "${file.nameWithoutExtension}.$it") }
            .firstOrNull { it.isFile && it.length() > 0L }
            // In-app downloads store the cover as "<hash>.jpg" while the audio file ends with
            // " [hash]", so look for that sibling too.
            ?: Regex("\\[([0-9a-fA-F]{8})]").find(file.nameWithoutExtension)
                ?.groupValues?.get(1)
                ?.let { hash ->
                    coverExtensions.asSequence()
                        .map { File(file.parentFile, "$hash.$it") }
                        .firstOrNull { it.isFile && it.length() > 0L }
                }
        return Track(
            id = localId,
            title = finalTitle,
            artist = finalArtist,
            album = finalAlbum,
            durationMs = durationMs,
            coverUrl = sidecarCover?.let { "file://${it.absolutePath}" }
                ?: embeddedCover?.let { saveLocalCover(localId, it) },
            streamUrl = file.absolutePath,
            provider = "Local",
            releaseYear = metaYear?.toIntOrNull(),
            artists = ArtistCredits.fromText(finalArtist).takeIf { it.isNotEmpty() }
        )
    }

    /** Persists embedded artwork next to the app data so local/yt-dlp tracks keep a cover offline. */
    private fun saveLocalCover(trackId: String, bytes: ByteArray): String? = try {
        val dir = File(context.filesDir, "local_covers").apply { if (!exists()) mkdirs() }
        val file = File(dir, "${trackId.hashCode()}.jpg")
        if (!file.exists() || file.length() == 0L) file.writeBytes(bytes)
        "file://${file.absolutePath}"
    } catch (e: Exception) {
        Log.w(TAG, "Unable to save embedded cover for $trackId: ${e.message}")
        null
    }

    fun findLocalTrack(queryTitle: String, queryArtist: String): Track? {
        val cleanQTitle = cleanForMatch(queryTitle)
        val cleanQArtist = cleanForMatch(queryArtist)
        if (cleanQTitle.isBlank()) return null

        return _localTracks.value.firstOrNull { local ->
            val localCleanTitle = cleanForMatch(local.title)
            val localCleanArtist = cleanForMatch(local.artist)
            val localCleanFile = cleanForMatch(File(local.streamUrl ?: "").nameWithoutExtension)

            // 1. Title match
            val titleMatches = localCleanTitle == cleanQTitle ||
                    (cleanQTitle.length >= 4 && localCleanTitle.contains(cleanQTitle)) ||
                    (localCleanTitle.length >= 4 && cleanQTitle.contains(localCleanTitle)) ||
                    (cleanQTitle.length >= 4 && localCleanFile.contains(cleanQTitle))

            if (!titleMatches) return@firstOrNull false

            // 2. Artist match (if artist query specified)
            if (cleanQArtist.isBlank() || localCleanArtist.isBlank()) return@firstOrNull true

            localCleanArtist == cleanQArtist ||
                    localCleanArtist.contains(cleanQArtist) ||
                    cleanQArtist.contains(localCleanArtist) ||
                    localCleanFile.contains(cleanQArtist)
        }
    }

    // ==========================================
    // Followed Artists (local follow only, YouTube)
    // ==========================================

    /** Alias-aware match: same key, same stable id, or same name when either side lacks an id. */
    internal fun sameFollowedArtist(a: FollowedArtist, b: FollowedArtist): Boolean {
        if (a.artistKey == b.artistKey) return true
        if (!b.browseId.isNullOrBlank() && a.browseId == b.browseId) return true
        if (!b.channelId.isNullOrBlank() && a.channelId == b.channelId) return true
        val aStable = !a.browseId.isNullOrBlank() || !a.channelId.isNullOrBlank()
        val bStable = !b.browseId.isNullOrBlank() || !b.channelId.isNullOrBlank()
        if (!aStable || !bStable) {
            val an = normalizeArtist(a.name)
            val bn = normalizeArtist(b.name)
            return an.isNotBlank() && an == bn
        }
        return false
    }

    fun isFollowing(artist: FollowedArtist): Boolean =
        _followedArtists.value.any { sameFollowedArtist(it, artist) }

    fun isFollowingKey(artistKey: String): Boolean =
        _followedArtists.value.any { it.artistKey == artistKey }

    /**
     * Optimistic follow/unfollow. Updates the StateFlow immediately and rolls back
     * if the JSON persistence fails. Returns true when the artist ends up followed.
     */
    fun toggleFollowArtist(artist: FollowedArtist): Boolean {
        synchronized(this) {
            val previous = _followedArtists.value
            val existing = previous.firstOrNull { sameFollowedArtist(it, artist) }
            val updated = ArrayList<FollowedArtist>(previous.size + 1)
            val nowFollowing: Boolean
            when {
                existing == null -> {
                    updated.add(artist)
                    updated.addAll(previous)
                    nowFollowing = true
                }
                existing.artistKey == artist.artistKey -> {
                    // Same identity tapped again -> unfollow (removes every alias).
                    updated.addAll(previous.filterNot { sameFollowedArtist(it, artist) })
                    nowFollowing = false
                }
                else -> {
                    // Same artist arrived earlier by name and now with a stable id:
                    // upgrade in place, keeping it followed and avoiding a duplicate.
                    updated.add(artist)
                    updated.addAll(previous.filterNot { sameFollowedArtist(it, artist) })
                    nowFollowing = true
                }
            }
            _followedArtists.value = updated
            repositoryScope.launch {
                followedArtistsMutex.withLock {
                    val ok = persistFollowedArtists(updated)
                    if (!ok) {
                        synchronized(this@MusicRepository) { _followedArtists.value = previous }
                        Log.w(TAG, "Follow persistence failed; rolled back (key=${artist.artistKey})")
                    }
                }
            }
            return nowFollowing
        }
    }

    // ==========================================
    // Playlist Mix (transitions between the songs of a playlist)
    // ==========================================

    private val _playlistMixes = MutableStateFlow<Map<String, PlaylistMix>>(emptyMap())

    /** Mix settings by playlist id; a playlist without an entry is not mixed. */
    val playlistMixes: StateFlow<Map<String, PlaylistMix>> = _playlistMixes.asStateFlow()

    fun playlistMix(playlistId: String): PlaylistMix = _playlistMixes.value[playlistId] ?: PlaylistMix()

    fun setPlaylistMixEnabled(playlistId: String, enabled: Boolean) {
        updatePlaylistMix(playlistId) { it.copy(enabled = enabled) }
    }

    /** Saves the listener's choice for one transition; [transition] null (or plain AUTO) goes back to automatic. */
    fun setMixTransition(playlistId: String, fromId: String, toId: String, transition: MixTransition?) {
        val key = PlaylistMix.pairKey(fromId, toId)
        updatePlaylistMix(playlistId) { mix ->
            val transitions = if (transition == null || transition == MixTransition.AUTO) {
                mix.transitions - key
            } else {
                mix.transitions + (key to transition)
            }
            mix.copy(transitions = transitions)
        }
    }

    /**
     * The transition from [fromId] to [toId] when a mixed playlist has the two songs one after the
     * other, else null. A transition belongs to the pair, so it plays wherever the pair is queued.
     */
    fun mixedTransition(fromId: String, toId: String): MixTransition? {
        val mixes = _playlistMixes.value
        if (mixes.isEmpty()) return null
        val saved = _mixes.value.mapNotNull { it.asSavedPlaylist() }
        for (playlist in _playlists.value + saved) {
            val mix = mixes[playlist.id] ?: continue
            if (!mix.enabled) continue
            val tracks = playlist.tracks
            for (index in 0 until tracks.size - 1) {
                if (tracks[index].id == fromId && tracks[index + 1].id == toId) return mix.transition(fromId, toId)
            }
        }
        return null
    }

    private fun updatePlaylistMix(playlistId: String, change: (PlaylistMix) -> PlaylistMix) {
        val updated = synchronized(this) {
            val current = _playlistMixes.value
            val next = change(current[playlistId] ?: PlaylistMix())
            val map = if (!next.enabled && next.transitions.isEmpty()) current - playlistId else current + (playlistId to next)
            _playlistMixes.value = map
            map
        }
        repositoryScope.launch { saveToFile(FILE_PLAYLIST_MIXES, updated) }
    }

    private suspend fun loadPlaylistMixes() = withContext(Dispatchers.IO) {
        val dir = baseFilesDir ?: return@withContext
        try {
            val file = File(dir, FILE_PLAYLIST_MIXES)
            if (file.exists() || DurableJsonFile.backupOf(file).exists()) {
                val type = object : TypeToken<Map<String, PlaylistMix>>() {}.type
                val map: Map<String, PlaylistMix>? = readDurable(file, type)
                // Gson leaves fields it did not find null even when Kotlin says they cannot be: repair them.
                val clean = map.orEmpty().mapValues { (_, mix) ->
                    @Suppress("SENSELESS_COMPARISON", "UNNECESSARY_SAFE_CALL")
                    PlaylistMix(
                        enabled = mix.enabled,
                        transitions = (mix.transitions ?: emptyMap())
                            .filterValues { it != null && it.preset != null }
                            .mapValues { (_, t) -> t.copy(custom = t.custom?.repaired()) }
                    )
                }
                synchronized(this@MusicRepository) { _playlistMixes.value = clean }
                Log.i(TAG, "Loaded Mix settings for ${clean.size} playlists")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error loading playlist mixes", e)
        }
    }

    private suspend fun loadFollowedArtists() = withContext(Dispatchers.IO) {
        val dir = baseFilesDir ?: return@withContext
        followedArtistsMutex.withLock {
            try {
                val file = File(dir, FILE_FOLLOWED_ARTISTS)
                if (file.exists() || DurableJsonFile.backupOf(file).exists()) {
                    val type = object : TypeToken<List<FollowedArtist>>() {}.type
                    val list: List<FollowedArtist>? = readDurable(file, type)
                    if (list != null) {
                        synchronized(this@MusicRepository) { _followedArtists.value = list }
                    }
                    Log.i(TAG, "Loaded ${_followedArtists.value.size} followed artists")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error loading followed artists", e)
            }
        }
    }

    private fun persistFollowedArtists(list: List<FollowedArtist>): Boolean = try {
        val dir = baseFilesDir ?: return false
        if (!dir.exists()) dir.mkdirs()
        DurableJsonFile.write(File(dir, FILE_FOLLOWED_ARTISTS), gson.toJson(list))
        true
    } catch (e: Exception) {
        Log.e(TAG, "Failed writing $FILE_FOLLOWED_ARTISTS", e)
        false
    }

    // ==========================================
    // File I/O Helpers
    // ==========================================

    private fun cleanForMatch(s: String): String =
        s.lowercase()
            .replace(Regex("[^a-z0-9 ]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()


    private suspend fun <T> saveToFile(fileName: String, data: T) = withContext(Dispatchers.IO) {
        val dir = baseFilesDir ?: return@withContext
        try {
            if (!dir.exists()) dir.mkdirs()
            DurableJsonFile.write(File(dir, fileName), gson.toJson(data))
        } catch (e: Exception) {
            Log.e(TAG, "Failed writing $fileName to internal storage", e)
        }
    }

    private fun <T> readDurable(file: File, type: Type): T? =
        DurableJsonFile.read(file) { json -> gson.fromJson<T>(json, type) }
}
