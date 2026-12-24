package org.sonora.android.account

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.sonora.android.api.Track
import org.sonora.android.api.YouTubeMusicClient
import org.sonora.android.auth.YouTubeAuth
import org.sonora.android.data.MusicRepository
import org.sonora.android.data.Playlist
import java.io.File

/** Where the library import is, for the account section. */
data class LibrarySyncState(
    val running: Boolean = false,
    /** What the import is doing, as "playlist 3 of 12"; null while it reads the liked songs. */
    val playlistIndex: Int = 0,
    val playlistCount: Int = 0,
    val lastSyncAt: Long? = null,
    val lastPlaylists: Int = 0,
    val lastLiked: Int = 0,
    /** Some playlists could not be read, or not to the end: they were not made shorter. */
    val incomplete: Boolean = false,
    val failed: Boolean = false
)

/**
 * Brings the listener's YouTube Music library into LFly, as BitChord does: every playlist in the
 * library becomes a native playlist, and Liked Music joins the favourites. Playlists keep the id
 * `ytm_<playlist id>`, so a second import updates them instead of making copies. YouTube Music is
 * the source of truth for their songs; the favourites only grow (a song liked only in LFly stays).
 *
 * The other way round: a heart on a YouTube song likes it on YouTube Music ([onFavoriteChanged]),
 * and a song added to an imported playlist is added there too ([onAddedToPlaylist]). What YouTube
 * Music cannot have, or could not take then, stays in the playlist here.
 */
class YouTubeLibrarySync private constructor(context: Context) {
    companion object {
        private const val TAG = "YouTubeLibrarySync"
        private const val PREFS = "youtube_library_sync"
        private const val KEY_LAST_SYNC = "last_sync_at"
        private const val KEY_LAST_PLAYLISTS = "last_playlists"
        private const val KEY_LAST_LIKED = "last_liked"
        private const val KEY_INCOMPLETE = "last_incomplete"
        const val PLAYLIST_PREFIX = "ytm_"
        private const val VIDEO_PREFIX = "yt_"

        @Volatile
        private var instance: YouTubeLibrarySync? = null

        fun getInstance(context: Context): YouTubeLibrarySync =
            instance ?: synchronized(this) {
                instance ?: YouTubeLibrarySync(context.applicationContext).also { instance = it }
            }

        /** The YouTube Music id of an imported playlist, or null for a playlist made in LFly. */
        fun youTubePlaylistId(playlistId: String): String? =
            playlistId.takeIf { it.startsWith(PLAYLIST_PREFIX) }?.removePrefix(PLAYLIST_PREFIX)

        /** The YouTube Music id of a song, or null for one that is not from there. */
        private fun videoId(trackId: String): String? =
            trackId.takeIf { it.startsWith(VIDEO_PREFIX) }?.removePrefix(VIDEO_PREFIX)

        /** The YouTube Music playlist [remoteId], with its [tracks], as LFly keeps it: see [importedPlaylist]. */
        internal fun merged(
            existing: Playlist?,
            remoteId: String,
            title: String,
            author: String?,
            cover: String?,
            tracks: List<Track>,
            now: Long,
            whole: Boolean = true,
            seen: Set<String>? = null
        ): Playlist = importedPlaylist(
            existing = existing,
            id = PLAYLIST_PREFIX + remoteId,
            name = title,
            // The first version kept "Author • N tracks"; such a stale count is replaced.
            description = existing?.description?.takeUnless { it.contains(" • ") } ?: author,
            cover = cover,
            songs = tracks,
            whole = whole,
            seen = seen,
            trackPrefix = VIDEO_PREFIX,
            now = now
        )
    }

    private val repository = MusicRepository.getInstance(context)
    private val client = YouTubeMusicClient()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val songsSeen = SongsSeen(File(context.filesDir, "imported_youtube.json"))
    private var job: Job? = null

    private val _state = MutableStateFlow(
        LibrarySyncState(
            lastSyncAt = prefs.getLong(KEY_LAST_SYNC, 0L).takeIf { it > 0 },
            lastPlaylists = prefs.getInt(KEY_LAST_PLAYLISTS, 0),
            lastLiked = prefs.getInt(KEY_LAST_LIKED, 0),
            incomplete = prefs.getBoolean(KEY_INCOMPLETE, false)
        )
    )
    val state: StateFlow<LibrarySyncState> = _state.asStateFlow()

    /** Imports the library of the account in use; one import at a time. */
    fun sync() {
        if (job?.isActive == true) return
        val account = YouTubeAuth.active ?: return
        job = scope.launch {
            _state.value = _state.value.copy(running = true, failed = false, playlistIndex = 0, playlistCount = 0)
            try {
                repository.awaitLibraryLoaded()
                var incomplete = false
                val likedMusic = client.likedSongs(account)
                    .onFailure { Log.w(TAG, "Liked Music could not be read: ${it.message}") }
                    .getOrNull()
                if (likedMusic == null || likedMusic.incomplete) incomplete = true
                val liked = likedMusic?.tracks.orEmpty()
                val addedLiked = repository.addFavorites(liked)
                val playlists = client.libraryPlaylists(account).getOrThrow()
                _state.value = _state.value.copy(playlistCount = playlists.size)
                var imported = 0
                playlists.forEachIndexed { index, remote ->
                    _state.value = _state.value.copy(playlistIndex = index + 1)
                    val id = remote.playlistId ?: return@forEachIndexed
                    val localId = PLAYLIST_PREFIX + id
                    val detail = client.getYouTubePlaylist(id, account = account).getOrElse {
                        Log.w(TAG, "Playlist '${remote.title}' could not be read: ${it.message}")
                        incomplete = true
                        return@forEachIndexed
                    }
                    if (detail.incomplete) incomplete = true
                    // A page without songs that does not say it has none was not understood.
                    val whole = !detail.incomplete && (detail.tracks.isNotEmpty() || detail.playlist.trackCount == 0)
                    val seen = songsSeen[localId]
                    val existing = repository.playlists.value.firstOrNull { it.id == localId }
                    val playlist = merged(
                        existing, id, remote.title, remote.author, remote.thumbnailUrl ?: detail.playlist.thumbnailUrl,
                        detail.tracks, System.currentTimeMillis(), whole, seen
                    )
                    if (playlist != existing) repository.savePlaylist(playlist)
                    imported++
                    if (!whole) return@forEachIndexed
                    val here = playlist.tracks.mapTo(HashSet()) { it.id }
                    val there = detail.tracks.mapTo(HashSet()) { it.id }
                    songsSeen.add(localId, there + existing?.tracks.orEmpty().map { it.id }.filter { it !in here })
                    // What was added here while YouTube Music could not be told.
                    for (song in here - there) {
                        if (client.addToPlaylist(account, id, videoId(song) ?: continue)) songsSeen.add(localId, listOf(song))
                    }
                }
                // Episodes for Later was imported as a playlist by the first version; it holds podcasts.
                repository.playlists.value.firstOrNull { it.id == PLAYLIST_PREFIX + "SE" }?.let { repository.deletePlaylist(it.id) }
                val now = System.currentTimeMillis()
                prefs.edit().putLong(KEY_LAST_SYNC, now).putInt(KEY_LAST_PLAYLISTS, imported).putInt(KEY_LAST_LIKED, liked.size)
                    .putBoolean(KEY_INCOMPLETE, incomplete).apply()
                Log.i(TAG, "Library imported: $imported playlists, ${liked.size} liked songs ($addedLiked new)")
                _state.value = LibrarySyncState(lastSyncAt = now, lastPlaylists = imported, lastLiked = liked.size, incomplete = incomplete)
            } catch (e: Exception) {
                Log.w(TAG, "Library import failed: ${e.message}")
                _state.value = _state.value.copy(running = false, failed = true)
            } finally {
                songsSeen.save()
            }
        }
    }

    /** A heart on a YouTube song likes it on YouTube Music too; off, it takes the like back. Best effort. */
    fun onFavoriteChanged(track: Track, favourite: Boolean) {
        val account = YouTubeAuth.active ?: return
        val videoId = videoId(track.id) ?: return
        scope.launch {
            val done = client.rate(account, videoId, if (favourite) true else null)
            if (done) Log.d(TAG, "${if (favourite) "Liked" else "Unliked"} '${track.title}' on YouTube Music")
            else Log.w(TAG, "Could not ${if (favourite) "like" else "unlike"} '${track.title}' on YouTube Music")
        }
    }

    /**
     * A YouTube song added to an imported playlist is added on YouTube Music too. When that cannot
     * be done now (no network, signed out, someone else's playlist) the next import tries again.
     */
    fun onAddedToPlaylist(playlistId: String, track: Track) {
        val remote = youTubePlaylistId(playlistId) ?: return
        val videoId = videoId(track.id) ?: return
        scope.launch {
            songsSeen.forget(playlistId, track.id)
            val account = YouTubeAuth.active ?: return@launch
            if (!client.addToPlaylist(account, remote, videoId)) {
                Log.w(TAG, "Could not add '${track.title}' to the YouTube Music playlist")
            } else if (songsSeen[playlistId] != null) {
                songsSeen.add(playlistId, listOf(track.id))
                songsSeen.save()
            }
        }
    }
}
