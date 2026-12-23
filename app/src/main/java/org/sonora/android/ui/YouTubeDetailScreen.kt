package org.sonora.android.ui

import androidx.compose.material3.LocalContentColor
import org.sonora.android.ui.components.SongMenuItems
import org.sonora.android.ui.components.LFlyMenuItem
import org.sonora.android.ui.components.LFlyDropdownMenu
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.interaction.MutableInteractionSource
import org.sonora.android.ui.theme.pressScale
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.border
import org.sonora.android.ui.collection.SleeveArtwork
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import org.sonora.android.api.YouTubeAlbum
import org.sonora.android.api.YouTubePlaylist
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import coil.compose.AsyncImage
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.playback.DownloadProgress
import org.sonora.android.ui.collection.CollectionEmptyState
import org.sonora.android.ui.collection.CollectionHero
import org.sonora.android.ui.collection.CollectionLoadingSkeleton
import org.sonora.android.ui.collection.CollectionMetrics
import org.sonora.android.ui.collection.CollectionNowPlayingThread
import org.sonora.android.ui.collection.CollectionSectionHeader
import org.sonora.android.ui.collection.CollectionTopBar
import org.sonora.android.ui.collection.CollectionTrackRow
import org.sonora.android.ui.collection.formatCollectionDuration
import org.sonora.android.ui.collection.joinCollectionMeta
import org.sonora.android.ui.components.DownloadMenuEntry
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.components.SourceSwitchMenuItems
import org.sonora.android.ui.components.TrackSourceActions
import org.sonora.android.ui.components.stableTrackKeys
import org.sonora.android.ui.components.asImageUrlOrNull
import org.sonora.android.ui.components.shimmer
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.artworkBottomFade
import org.sonora.android.ui.theme.LocalMotionPreferences
import org.sonora.android.ui.theme.Radius
import org.sonora.android.ui.theme.SonoraBackground
import org.sonora.android.ui.theme.SonoraOpaqueSurfaceCard
import org.sonora.android.ui.theme.SonoraStatusOffline
import org.sonora.android.ui.theme.SonoraTextSecondary
import org.sonora.android.ui.theme.Spacing

/**
 * Minimal lazy detail screen shared by YouTube Music artists, albums and playlists.
 * Metadata and tracks are only fetched when opened (see SonoraViewModel). Playback uses
 * the existing queue mechanism; nothing here touches the audio resolver.
 */
@Composable
fun YouTubeDetailScreen(
    headerTitle: String,
    headerSubtitle: String?,
    coverUrl: String?,
    tracks: List<Track>,
    albums: List<YouTubeAlbum> = emptyList(),
    singlesOrEps: List<YouTubeAlbum> = emptyList(),
    videos: List<Track> = emptyList(),
    /** Full-width immersive banner (artist pages) instead of the collection sleeve. */
    immersiveHero: Boolean = false,
    onAlbumClick: (YouTubeAlbum) -> Unit = {},
    isLoading: Boolean,
    errorMessage: String?,
    currentTrackId: String?,
    isPlaying: Boolean,
    isFavorite: (String) -> Boolean,
    onBackClick: () -> Unit,
    onTrackClick: (Track, Int) -> Unit,
    onVideoClick: (Track) -> Unit = {},
    onFavoriteToggle: (Track) -> Unit,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    onRetry: () -> Unit,
    isFollowing: Boolean? = null,
    onToggleFollow: (() -> Unit)? = null,
    onShowAllTracks: (() -> Unit)? = null,
    onAddToQueue: (Track) -> Unit = {},
    onPlayNextTrack: (Track) -> Unit = {},
    onAddToPlaylist: (Track) -> Unit = {},
    /** Album pages: used to hide a repeated artist on every row. */
    collectionArtist: String? = null,
    /** Album pages hide per-track artwork; playlists keep it. */
    showTrackArtwork: Boolean = true,
    /** Album pages keep the track order visible next to the cover. */
    showTrackNumbers: Boolean = false,
    downloadProgress: DownloadProgress? = null,
    onToggleCollectionDownload: (() -> Unit)? = null,
    onAddCollectionToQueue: (() -> Unit)? = null,
    /** Playlist pages only: saves the full playlist into the local library. */
    onSaveToLibrary: (() -> Unit)? = null,
    isSavingToLibrary: Boolean = false,
    sourceActions: TrackSourceActions? = null,
    modifier: Modifier = Modifier
) {
    if (org.sonora.android.ui.theme.LocalInterfaceChoices.current.pageStyle == org.sonora.android.ui.theme.PageStyle.GEMINI) {
        org.sonora.android.ui.variants.gemini.YouTubeDetailScreenGemini(
            headerTitle = headerTitle,
            headerSubtitle = headerSubtitle,
            coverUrl = coverUrl,
            tracks = tracks,
            albums = albums,
            singlesOrEps = singlesOrEps,
            videos = videos,
            immersiveHero = immersiveHero,
            onAlbumClick = onAlbumClick,
            isLoading = isLoading,
            errorMessage = errorMessage,
            currentTrackId = currentTrackId,
            isPlaying = isPlaying,
            isFavorite = isFavorite,
            onBackClick = onBackClick,
            onTrackClick = onTrackClick,
            onVideoClick = onVideoClick,
            onFavoriteToggle = onFavoriteToggle,
            onPlayAll = onPlayAll,
            onShuffle = onShuffle,
            onRetry = onRetry,
            isFollowing = isFollowing,
            onToggleFollow = onToggleFollow,
            onShowAllTracks = onShowAllTracks,
            onAddToQueue = onAddToQueue,
            onPlayNextTrack = onPlayNextTrack,
            onAddToPlaylist = onAddToPlaylist,
            collectionArtist = collectionArtist,
            showTrackArtwork = showTrackArtwork,
            showTrackNumbers = showTrackNumbers,
            downloadProgress = downloadProgress,
            onToggleCollectionDownload = onToggleCollectionDownload,
            onAddCollectionToQueue = onAddCollectionToQueue,
            onSaveToLibrary = onSaveToLibrary,
            isSavingToLibrary = isSavingToLibrary,
            sourceActions = sourceActions,
            modifier = modifier
        )
        return
    }
    SonoraBackground(
        modifier = modifier.fillMaxSize(),
        coverUrl = coverUrl
    ) {
        when {
            isLoading && tracks.isEmpty() -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    CollectionTopBar(
                        title = headerTitle,
                        collapsed = true,
                        onBack = onBackClick,
                    )
                    if (immersiveHero) {
                        YouTubeDetailLoadingSkeleton(modifier = Modifier.weight(1f))
                    } else {
                        CollectionLoadingSkeleton(modifier = Modifier.weight(1f))
                    }
                }
            }

            errorMessage != null && tracks.isEmpty() -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    CollectionTopBar(
                        title = headerTitle,
                        collapsed = true,
                        onBack = onBackClick,
                    )
                    CollectionEmptyState(
                        icon = Icons.Default.Album,
                        title = stringResource(R.string.collection_error_title),
                        message = errorMessage,
                        retryLabel = stringResource(R.string.yt_detail_retry),
                        onRetry = onRetry,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            else -> {
                if (immersiveHero) {
                    YouTubeArtistContent(
                        headerTitle = headerTitle,
                        headerSubtitle = headerSubtitle,
                        coverUrl = coverUrl,
                        tracks = tracks,
                        albums = albums,
                        singlesOrEps = singlesOrEps,
                        videos = videos,
                        currentTrackId = currentTrackId,
                        isPlaying = isPlaying,
                        isFavorite = isFavorite,
                        onBackClick = onBackClick,
                        onAlbumClick = onAlbumClick,
                        onTrackClick = onTrackClick,
                        onVideoClick = onVideoClick,
                        onFavoriteToggle = onFavoriteToggle,
                        onPlayAll = onPlayAll,
                        onShuffle = onShuffle,
                        isFollowing = isFollowing,
                        onToggleFollow = onToggleFollow,
                        onShowAllTracks = onShowAllTracks,
                        onAddToQueue = onAddToQueue,
                        onPlayNextTrack = onPlayNextTrack,
                        onAddToPlaylist = onAddToPlaylist,
                        sourceActions = sourceActions,
                    )
                } else {
                    YouTubeCollectionContent(
                        title = headerTitle,
                        metadata = headerSubtitle,
                        coverUrl = coverUrl,
                        tracks = tracks,
                        currentTrackId = currentTrackId,
                        isPlaying = isPlaying,
                        isFavorite = isFavorite,
                        onBackClick = onBackClick,
                        onTrackClick = onTrackClick,
                        onFavoriteToggle = onFavoriteToggle,
                        onPlayAll = onPlayAll,
                        onShuffle = onShuffle,
                        onRetry = onRetry,
                        onAddToQueue = onAddToQueue,
                        onPlayNextTrack = onPlayNextTrack,
                        onAddToPlaylist = onAddToPlaylist,
                        collectionArtist = collectionArtist,
                        showTrackArtwork = showTrackArtwork,
                        showTrackNumbers = showTrackNumbers,
                        downloadProgress = downloadProgress,
                        onToggleCollectionDownload = onToggleCollectionDownload,
                        onAddCollectionToQueue = onAddCollectionToQueue,
                        onSaveToLibrary = onSaveToLibrary,
                        isSavingToLibrary = isSavingToLibrary,
                        sourceActions = sourceActions,
                    )
                }
            }
        }
    }
}

@Composable
private fun YouTubeCollectionContent(
    title: String,
    metadata: String?,
    coverUrl: String?,
    tracks: List<Track>,
    currentTrackId: String?,
    isPlaying: Boolean,
    isFavorite: (String) -> Boolean,
    onBackClick: () -> Unit,
    onTrackClick: (Track, Int) -> Unit,
    onFavoriteToggle: (Track) -> Unit,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    onRetry: () -> Unit,
    onAddToQueue: (Track) -> Unit,
    onPlayNextTrack: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    collectionArtist: String?,
    showTrackArtwork: Boolean,
    showTrackNumbers: Boolean,
    downloadProgress: DownloadProgress?,
    onToggleCollectionDownload: (() -> Unit)?,
    onAddCollectionToQueue: (() -> Unit)?,
    onSaveToLibrary: (() -> Unit)?,
    isSavingToLibrary: Boolean,
    sourceActions: TrackSourceActions?,
) {
    val scheme = LocalBackgroundScheme.current
    val motion = LocalMotionPreferences.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var topMenuExpanded by remember { mutableStateOf(false) }
    val collapsed by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 120
        }
    }
    val keys = remember(tracks) { stableTrackKeys(tracks) }
    val currentIndex = remember(tracks, currentTrackId) {
        tracks.indexOfFirst { it.id == currentTrackId }
    }
    val hasCurrent = currentIndex >= 0
    val firstTrackItem = 2 + if (hasCurrent) 1 else 0

    Column(modifier = Modifier.fillMaxSize()) {
        CollectionTopBar(
            title = title,
            collapsed = collapsed,
            onBack = onBackClick,
            overlay = org.sonora.android.ui.theme.LocalInterfaceChoices.current.pageStyle == org.sonora.android.ui.theme.PageStyle.FULL_COVER,
        ) {
            if (onSaveToLibrary != null) {
                IconButton(
                    onClick = onSaveToLibrary,
                    enabled = !isSavingToLibrary,
                    modifier = Modifier.size(CollectionMetrics.ActionSize),
                ) {
                    if (isSavingToLibrary) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = scheme.accent,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.LibraryAdd,
                            contentDescription = stringResource(R.string.yt_detail_save_to_library),
                            tint = scheme.onBackground,
                        )
                    }
                }
            }
            if (onAddCollectionToQueue != null) {
                Box {
                    IconButton(
                        onClick = { topMenuExpanded = true },
                        modifier = Modifier.size(CollectionMetrics.ActionSize),
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = stringResource(R.string.collection_more_options),
                            tint = scheme.onBackground,
                        )
                    }
                    LFlyDropdownMenu(
                        expanded = topMenuExpanded,
                        onDismissRequest = { topMenuExpanded = false },
                        shape = RoundedCornerShape(16.dp),
                        containerColor = SonoraOpaqueSurfaceCard,
                        border = BorderStroke(1.dp, scheme.glassBorder),
                    ) {
                        LFlyMenuItem(
                            text = { Text(stringResource(R.string.collection_add_to_queue)) },
                            leadingIcon = {
                                Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null, tint = LocalContentColor.current)
                            },
                            onClick = {
                                topMenuExpanded = false
                                onAddCollectionToQueue()
                            },
                        )
                    }
                }
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = LocalBottomChromeInset.current + Spacing.xl),
        ) {
            item(key = "hero", contentType = "hero") {
                CollectionHero(
                    title = title,
                    subtitle = null,
                    metadata = metadata,
                    hasTracks = tracks.isNotEmpty(),
                    onPlay = onPlayAll,
                    onShuffle = onShuffle,
                    downloadProgress = downloadProgress,
                    onToggleDownload = onToggleCollectionDownload,
                    modifier = Modifier.padding(horizontal = Spacing.gutter, vertical = Spacing.sm),
                    artwork = {
                        if (!coverUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = coverUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Album,
                                    contentDescription = null,
                                    tint = scheme.onBackgroundTertiary,
                                    modifier = Modifier.size(64.dp),
                                )
                            }
                        }
                    },
                )
            }

            if (tracks.isEmpty()) {
                item(key = "empty", contentType = "empty") {
                    CollectionEmptyState(
                        icon = Icons.Default.MusicNote,
                        title = stringResource(R.string.yt_detail_no_tracks),
                        message = stringResource(R.string.yt_detail_no_tracks_body),
                        retryLabel = stringResource(R.string.yt_detail_retry),
                        onRetry = onRetry,
                    )
                }
            } else {
                item(key = "tracklist-header", contentType = "header") {
                    CollectionSectionHeader(
                        title = stringResource(R.string.album_section_tracklist),
                        detail = joinCollectionMeta(
                            pluralStringResource(R.plurals.collection_track_count, tracks.size, tracks.size),
                            formatCollectionDuration(tracks.sumOf { it.durationMs }),
                        ),
                    )
                }

                if (hasCurrent) {
                    item(key = "now-playing", contentType = "now-playing") {
                        val currentTrack = tracks.getOrNull(currentIndex)
                        if (currentTrack != null) {
                            CollectionNowPlayingThread(
                                title = currentTrack.title,
                                isPlaying = isPlaying,
                                onClick = {
                                    scope.launch {
                                        val target = firstTrackItem + currentIndex
                                        if (motion.reduceMotion) listState.scrollToItem(target)
                                        else listState.animateScrollToItem(target)
                                    }
                                },
                            )
                        }
                    }
                }

                itemsIndexed(
                    items = tracks,
                    key = { index, _ -> keys.getOrElse(index) { "track_$index" } },
                    contentType = { _, _ -> "track" },
                ) { index, track ->
                    val isCurrent = track.id == currentTrackId
                    CollectionTrackRow(
                        track = track,
                        trackNumber = if (showTrackNumbers) index + 1 else null,
                        showArtwork = showTrackArtwork,
                        showArtist = collectionArtist.isNullOrBlank() ||
                            !track.artist.trim().equals(collectionArtist.trim(), ignoreCase = true),
                        isCurrent = isCurrent,
                        isPlaying = isCurrent && isPlaying,
                        isFavorite = isFavorite(track.id),
                        onPlay = { onTrackClick(track, index) },
                        onFavoriteClick = { onFavoriteToggle(track) },
                        fallbackCoverUrl = coverUrl,
                        menuContent = { dismiss ->
                            YouTubeTrackMenuItems(
                                track = track,
                                dismiss = dismiss,
                                onPlayNextTrack = onPlayNextTrack,
                                onAddToQueue = onAddToQueue,
                                onAddToPlaylist = onAddToPlaylist,
                                sourceActions = sourceActions,
                                isFavorite = isFavorite(track.id),
                                onFavoriteToggle = onFavoriteToggle,
                            )
                        },
                    )
                }
            }
        }
    }
}

/** Track menu shared by the artist page and the album/playlist page. */
@Composable
internal fun ColumnScope.YouTubeTrackMenuItems(
    track: Track,
    dismiss: () -> Unit,
    onPlayNextTrack: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    sourceActions: TrackSourceActions?,
    isFavorite: Boolean? = null,
    onFavoriteToggle: ((Track) -> Unit)? = null,
) {
    SongMenuItems(
        track = track,
        dismiss = dismiss,
        onPlayNext = onPlayNextTrack,
        onAddToQueue = onAddToQueue,
        onAddToPlaylist = onAddToPlaylist,
        sourceActions = sourceActions,
        isFavorite = isFavorite,
        onFavoriteToggle = onFavoriteToggle,
    )
}

/** "Album • 2024 • 12 brani" (only real fields; null when nothing is available). */
@Composable
internal fun albumSubtitle(album: YouTubeAlbum): String? =
    listOfNotNull(
        album.type?.takeIf { it.isNotBlank() },
        album.year?.takeIf { it.isNotBlank() },
        album.trackCount?.let { pluralStringResource(R.plurals.yt_detail_track_count, it, it) }
    ).joinToString(" • ").ifBlank { null }

@Composable
private fun YouTubeDetailLoadingSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = Spacing.gutter)
            .padding(top = Spacing.lg, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(300.dp)
                .shimmer(RoundedCornerShape(Radius.Large))
        )
        repeat(6) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .shimmer(RoundedCornerShape(Radius.Small))
            )
        }
    }
}
