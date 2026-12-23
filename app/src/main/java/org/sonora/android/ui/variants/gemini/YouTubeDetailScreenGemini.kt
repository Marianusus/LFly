package org.sonora.android.ui.variants.gemini

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import org.sonora.android.R
import org.sonora.android.api.ArtistCredit
import org.sonora.android.api.Track
import org.sonora.android.api.YouTubeAlbum
import org.sonora.android.playback.DownloadProgress
import org.sonora.android.playback.DownloadStatus
import org.sonora.android.ui.YouTubeArtistContent
import org.sonora.android.ui.collection.formatCollectionDuration
import org.sonora.android.ui.components.LFlyDropdownMenu
import org.sonora.android.ui.components.LFlyMenuItem
import org.sonora.android.ui.components.LocalArtistClick
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.components.SongMenuItems
import org.sonora.android.ui.components.TrackSourceActions
import org.sonora.android.ui.components.stableTrackKeys
import org.sonora.android.ui.theme.LocalBackgroundScheme

@Composable
fun YouTubeDetailScreenGemini(
    headerTitle: String,
    headerSubtitle: String?,
    coverUrl: String?,
    tracks: List<Track>,
    albums: List<YouTubeAlbum> = emptyList(),
    singlesOrEps: List<YouTubeAlbum> = emptyList(),
    videos: List<Track> = emptyList(),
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
    collectionArtist: String? = null,
    showTrackArtwork: Boolean = true,
    showTrackNumbers: Boolean = false,
    downloadProgress: DownloadProgress? = null,
    onToggleCollectionDownload: (() -> Unit)? = null,
    onAddCollectionToQueue: (() -> Unit)? = null,
    onSaveToLibrary: (() -> Unit)? = null,
    isSavingToLibrary: Boolean = false,
    sourceActions: TrackSourceActions? = null,
    modifier: Modifier = Modifier,
) {
    val resolvedCover = coverUrl ?: tracks.firstOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl

    when {
        isLoading && tracks.isEmpty() -> {
            GeminiCollectionCanvas(coverUrl = resolvedCover, modifier = modifier) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(top = 56.dp),
                ) {
                    GeminiCollectionSkeleton()
                }
                GeminiCollectionTopBar(
                    title = headerTitle,
                    collapsed = true,
                    coverUrl = resolvedCover,
                    onBack = onBackClick,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }
        }

        errorMessage != null && tracks.isEmpty() -> {
            GeminiCollectionCanvas(coverUrl = resolvedCover, modifier = modifier) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(top = 56.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    GeminiCollectionEmptyState(
                        icon = Icons.Default.Album,
                        title = stringResource(R.string.collection_error_title),
                        message = errorMessage,
                        actionLabel = stringResource(R.string.yt_detail_retry),
                        onAction = onRetry,
                    )
                }
                GeminiCollectionTopBar(
                    title = headerTitle,
                    collapsed = true,
                    coverUrl = resolvedCover,
                    onBack = onBackClick,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }
        }

        immersiveHero -> {
            // Artist pages already follow the iOS 26 Apple Music artist layout.
            Box(modifier = modifier.fillMaxSize()) {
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
            }
        }

        else -> {
            YouTubeCollectionGeminiContent(
                title = headerTitle,
                rawMetadata = headerSubtitle,
                coverUrl = resolvedCover,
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
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun YouTubeCollectionGeminiContent(
    title: String,
    rawMetadata: String?,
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
    modifier: Modifier = Modifier,
) {
    val scheme = rememberGeminiPageScheme()
    val artistClick = LocalArtistClick.current
    val listState = rememberLazyListState()
    var topMenuExpanded by remember { mutableStateOf(false) }

    val collapsed by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 320
        }
    }
    val keys = remember(tracks) { stableTrackKeys(tracks) }

    val artistName = collectionArtist?.takeIf { it.isNotBlank() }
    val primaryArtistCredit = remember(artistName, tracks) {
        artistName?.let { name ->
            val matchedTrack = tracks.firstOrNull {
                it.artist.trim().equals(name.trim(), ignoreCase = true)
            }
            matchedTrack?.artists?.firstOrNull {
                it.displayName.equals(name.trim(), ignoreCase = true)
            } ?: ArtistCredit(
                name = name,
                browseId = matchedTrack?.artistId ?: tracks.firstOrNull()?.artistId,
            )
        }
    }

    // Avoid repeating the artist name in the metadata line when shown above in accent colour.
    val cleanedMetadata = remember(rawMetadata, artistName) {
        val raw = rawMetadata?.takeIf { it.isNotBlank() } ?: return@remember null
        val parts = raw.split("•", "·")
            .map { it.trim() }
            .filter { part ->
                part.isNotBlank() &&
                    (artistName == null || !part.equals(artistName.trim(), ignoreCase = true))
            }
        parts.joinToString(" · ").ifBlank { null }
    }

    val effectiveMeta = cleanedMetadata ?: if (tracks.isNotEmpty()) {
        pluralStringResource(R.plurals.collection_track_count, tracks.size, tracks.size)
    } else {
        null
    }

    val footerSummary = if (tracks.isNotEmpty()) {
        stringResource(
            R.string.gemini_footer_count_duration,
            pluralStringResource(R.plurals.collection_track_count, tracks.size, tracks.size),
            formatCollectionDuration(tracks.sumOf { it.durationMs }),
        )
    } else {
        null
    }

    // Classic Apple Music rule: album pages show track numbers; playlist pages show 48dp artwork.
    val useAlbumNumbering = showTrackNumbers
    val useRowArtwork = !useAlbumNumbering && showTrackArtwork

    GeminiCollectionCanvas(
        coverUrl = coverUrl,
        modifier = modifier,
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = LocalBottomChromeInset.current + 28.dp),
        ) {
            item(key = "top-spacer", contentType = "spacer") {
                Spacer(
                    Modifier
                        .statusBarsPadding()
                        .height(54.dp)
                )
            }

            item(key = "hero", contentType = "hero") {
                GeminiClassicCollectionHeader(
                    title = title,
                    subtitle = artistName,
                    onSubtitleClick = if (primaryArtistCredit != null && artistClick != null) {
                        { artistClick(primaryArtistCredit) }
                    } else {
                        null
                    },
                    metadata = effectiveMeta,
                    hasTracks = tracks.isNotEmpty(),
                    onPlay = onPlayAll,
                    onShuffle = onShuffle,
                    artwork = {
                        if (!coverUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = coverUrl,
                                contentDescription = title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Album,
                                contentDescription = null,
                                tint = scheme.onBackgroundTertiary,
                                modifier = Modifier.size(64.dp),
                            )
                        }
                    },
                )
            }

            if (tracks.isEmpty()) {
                item(key = "empty", contentType = "empty") {
                    GeminiCollectionEmptyState(
                        icon = Icons.Default.MusicNote,
                        title = stringResource(R.string.yt_detail_no_tracks),
                        message = stringResource(R.string.yt_detail_no_tracks_body),
                        actionLabel = stringResource(R.string.yt_detail_retry),
                        onAction = onRetry,
                    )
                }
            } else {
                item(key = "top-hairline", contentType = "divider") {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = GeminiPageGutter),
                        thickness = 0.5.dp,
                        color = geminiHairlineColor(),
                    )
                }

                itemsIndexed(
                    items = tracks,
                    key = { index, _ -> keys.getOrElse(index) { "track_$index" } },
                    contentType = { _, _ -> "track" },
                ) { index, track ->
                    val isCurrent = track.id == currentTrackId
                    val showArtistRow = artistName.isNullOrBlank() ||
                        !track.artist.trim().equals(artistName.trim(), ignoreCase = true)
                    GeminiTrackRow(
                        track = track,
                        trackNumber = if (useAlbumNumbering) index + 1 else null,
                        showArtwork = useRowArtwork,
                        showArtist = showArtistRow,
                        isCurrent = isCurrent,
                        isPlaying = isCurrent && isPlaying,
                        onPlay = { onTrackClick(track, index) },
                        fallbackCoverUrl = coverUrl,
                        showDivider = true,
                        menuContent = { dismiss ->
                            SongMenuItems(
                                track = track,
                                dismiss = dismiss,
                                onPlayNext = onPlayNextTrack,
                                onAddToQueue = onAddToQueue,
                                onAddToPlaylist = onAddToPlaylist,
                                sourceActions = sourceActions,
                                isFavorite = isFavorite(track.id),
                                onFavoriteToggle = onFavoriteToggle,
                            )
                        },
                    )
                }

                item(key = "footer", contentType = "footer") {
                    GeminiCollectionFooter(summary = footerSummary)
                }
            }
        }

        val hasOverflowMenu =
            onAddCollectionToQueue != null || onToggleCollectionDownload != null || onSaveToLibrary != null
        GeminiCollectionTopBar(
            title = title,
            collapsed = collapsed,
            coverUrl = coverUrl,
            onBack = onBackClick,
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            if (onSaveToLibrary != null) {
                if (isSavingToLibrary) {
                    Box(
                        modifier = Modifier.size(GeminiMinTouchTarget),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = scheme.accent,
                        )
                    }
                } else {
                    GeminiTopBarIconButton(
                        icon = Icons.Default.Add,
                        contentDescription = stringResource(R.string.yt_detail_save_to_library),
                        tint = scheme.accent,
                        onClick = onSaveToLibrary,
                    )
                }
            }

            if (onToggleCollectionDownload != null && tracks.isNotEmpty()) {
                GeminiTopBarDownloadAction(
                    progress = downloadProgress ?: DownloadProgress(),
                    enabled = tracks.isNotEmpty(),
                    onClick = onToggleCollectionDownload,
                )
            }

            if (hasOverflowMenu) {
                Box {
                    GeminiTopBarIconButton(
                        icon = Icons.Default.MoreHoriz,
                        contentDescription = stringResource(R.string.collection_more_options),
                        tint = scheme.accent,
                        onClick = { topMenuExpanded = true },
                    )
                    LFlyDropdownMenu(
                        expanded = topMenuExpanded,
                        onDismissRequest = { topMenuExpanded = false },
                    ) {
                        if (onSaveToLibrary != null) {
                            LFlyMenuItem(
                                text = { Text(stringResource(R.string.yt_detail_save_to_library)) },
                                leadingIcon = {
                                    Icon(Icons.Default.LibraryAdd, contentDescription = null, tint = LocalContentColor.current)
                                },
                                enabled = !isSavingToLibrary,
                                onClick = {
                                    topMenuExpanded = false
                                    onSaveToLibrary()
                                },
                            )
                        }
                        if (onAddCollectionToQueue != null && tracks.isNotEmpty()) {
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
                        if (onToggleCollectionDownload != null && tracks.isNotEmpty()) {
                            val status = (downloadProgress ?: DownloadProgress()).status
                            val downloadLabel = when (status) {
                                DownloadStatus.DOWNLOADED -> stringResource(R.string.download_remove)
                                DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> stringResource(R.string.download_cancel)
                                DownloadStatus.FAILED -> stringResource(R.string.download_retry)
                                DownloadStatus.NONE -> stringResource(R.string.download_action)
                            }
                            LFlyMenuItem(
                                text = { Text(downloadLabel) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (status == DownloadStatus.DOWNLOADED) {
                                            Icons.Default.DownloadDone
                                        } else {
                                            Icons.Default.Download
                                        },
                                        contentDescription = null,
                                        tint = LocalContentColor.current,
                                    )
                                },
                                onClick = {
                                    topMenuExpanded = false
                                    onToggleCollectionDownload()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
