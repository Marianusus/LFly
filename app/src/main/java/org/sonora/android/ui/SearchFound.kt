package org.sonora.android.ui

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.sonora.android.api.Track
import org.sonora.android.api.YouTubeAlbum
import org.sonora.android.api.YouTubeArtist
import org.sonora.android.api.YouTubeItem
import org.sonora.android.api.YouTubeMusicClient
import org.sonora.android.api.YouTubePlaylist

/** What a search brought for one tab of the Search page. */
internal data class SearchFound(
    val top: YouTubeItem? = null,
    val tracks: List<Track> = emptyList(),
    val artists: List<YouTubeArtist> = emptyList(),
    val albums: List<YouTubeAlbum> = emptyList(),
    val playlists: List<YouTubePlaylist> = emptyList(),
    /** Something asked for did not answer. */
    val unanswered: Boolean = false,
) {
    private val isEmpty get() = top == null && tracks.isEmpty() && artists.isEmpty() && albums.isEmpty() && playlists.isEmpty()

    /** Nothing to show for want of an answer, which is not the same as no results. */
    val failed get() = unanswered && isEmpty
}

/** The search of one tab of the Search page. It ends with the coroutine that asked. */
internal suspend fun YouTubeMusicClient.searchPage(query: String, category: SearchCategory): SearchFound = when (category) {
    SearchCategory.ALL -> coroutineScope {
        // As on the desktop: YouTube Music only, in its own relevance order, with its top
        // result card on top (not re-sorted by plays, which put the most streamed song first).
        val topAsked = async { searchTopResult(query) }
        val tracksAsked = async { searchTracks(query, limit = 25) }
        val artistsAsked = async { searchArtists(query, limit = 25) }
        val albumsAsked = async { searchAlbums(query, limit = 10) }
        val playlistsAsked = async { searchPlaylists(query, limit = 20) }

        val top = topAsked.await()
        val tracks = tracksAsked.await()
        val artists = artistsAsked.await()
        val albums = albumsAsked.await()
        val playlists = playlistsAsked.await()
        val songs = tracks.getOrDefault(emptyList())
        SearchFound(
            top = top?.takeIf { it !is YouTubeItem.Song },
            tracks = if (top is YouTubeItem.Song) songFirst(top.track, songs) else songs,
            artists = artists.getOrDefault(emptyList()),
            albums = albums.getOrDefault(emptyList()),
            playlists = playlists.getOrDefault(emptyList()),
            unanswered = tracks.isFailure || artists.isFailure || albums.isFailure || playlists.isFailure,
        )
    }
    // YouTube Music's ranking, paginated in the client to keep the tab at 50+ songs.
    SearchCategory.TRACKS -> searchTracks(query, limit = 60).let { SearchFound(tracks = it.getOrDefault(emptyList()), unanswered = it.isFailure) }
    // Dedicated YouTube video search (InnerTube video filter) → many real videos.
    SearchCategory.VIDEOS -> searchVideos(query, limit = 30).let { SearchFound(tracks = it.getOrDefault(emptyList()), unanswered = it.isFailure) }
    SearchCategory.ARTISTS -> searchArtists(query, limit = 30).let { SearchFound(artists = it.getOrDefault(emptyList()), unanswered = it.isFailure) }
    SearchCategory.ALBUMS -> searchAlbums(query, limit = 30).let { SearchFound(albums = it.getOrDefault(emptyList()), unanswered = it.isFailure) }
    SearchCategory.PLAYLISTS -> searchPlaylists(query, limit = 20).let { SearchFound(playlists = it.getOrDefault(emptyList()), unanswered = it.isFailure) }
}
