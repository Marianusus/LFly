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
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.MoreHoriz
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
import org.sonora.android.api.Album
import org.sonora.android.api.ArtistCredit
import org.sonora.android.api.Track
import org.sonora.android.playback.DownloadProgress
import org.sonora.android.playback.DownloadStatus
import org.sonora.android.ui.collection.formatCollectionDuration
import org.sonora.android.ui.collection.joinCollectionMeta
import org.sonora.android.ui.components.LFlyDropdownMenu
import org.sonora.android.ui.components.LFlyMenuItem
import org.sonora.android.ui.components.LocalArtistClick
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.components.SongMenuItems
import org.sonora.android.ui.components.TrackSourceActions
import org.sonora.android.ui.components.stableTrackKeys
import org.sonora.android.ui.theme.LocalBackgroundScheme

@Composable
fun AlbumDetailScreenGemini(
    album: Album?,
    tracks: List<Track>,
    isLoading: Boolean,
    errorMessage: String?,
    currentTrackId: String?,
    isPlaying: Boolean,
    isFavorite: (String) -> Boolean,
    onBackClick: () -> Unit,
    onTrackClick: (Track, Int) -> Unit,
    onPlayAlbum: () -> Unit,
    onShuffleAlbum: () -> Unit,
    onFavoriteToggle: (Track) -> Unit,
    onRetry: () -> Unit,
    onAddToQueue: ((Track) -> Unit)? = null,
    onPlayNextTrack: ((Track) -> Unit)? = null,
    onAddToPlaylist: ((Track) -> Unit)? = null,
    onAddCollectionToQueue: (() -> Unit)? = null,
    downloadProgress: DownloadProgress = DownloadProgress(),
    onToggleCollectionDownload: (() -> Unit)? = null,
    sourceActions: TrackSourceActions? = null,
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

    val coverUrl = album?.coverUrl ?: tracks.firstOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl

    GeminiCollectionCanvas(
        coverUrl = coverUrl,
        modifier = modifier,
    ) {
        when {
            isLoading && album == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(top = 56.dp),
                ) {
                    GeminiCollectionSkeleton()
                }
            }

            errorMessage != null && album == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(top = 56.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    GeminiCollectionEmptyState(
                        icon = Icons.Default.Album,
                        title = stringResource(R.string.album_error_load_title),
                        message = errorMessage,
                        actionLabel = stringResource(R.string.album_retry_action),
                        onAction = onRetry,
                    )
                }
            }

            album != null -> {
                val keys = remember(tracks) { stableTrackKeys(tracks) }
                val primaryArtistCredit = remember(album.artist, tracks) {
                    val matchedTrack = tracks.firstOrNull {
                        it.artist.trim().equals(album.artist.trim(), ignoreCase = true)
                    }
                    matchedTrack?.artists?.firstOrNull {
                        it.displayName.equals(album.artist.trim(), ignoreCase = true)
                    } ?: ArtistCredit(
                        name = album.artist,
                        browseId = matchedTrack?.artistId ?: tracks.firstOrNull()?.artistId,
                    )
                }
                val albumSubtitleMeta = albumHeaderMeta(album, tracks)
                val footerSummary = if (tracks.isNotEmpty()) {
                    stringResource(
                        R.string.gemini_footer_count_duration,
                        pluralStringResource(R.plurals.collection_track_count, tracks.size, tracks.size),
                        formatCollectionDuration(tracks.sumOf { it.durationMs }),
                    )
                } else {
                    null
                }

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
                            title = album.title,
                            subtitle = album.artist.takeIf { it.isNotBlank() },
                            onSubtitleClick = if (album.artist.isNotBlank() && artistClick != null) {
                                { artistClick(primaryArtistCredit) }
                            } else {
                                null
                            },
                            metadata = albumSubtitleMeta,
                            hasTracks = tracks.isNotEmpty(),
                            onPlay = onPlayAlbum,
                            onShuffle = onShuffleAlbum,
                            artwork = {
                                if (!album.coverUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = album.coverUrl,
                                        contentDescription = album.title,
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
                                icon = Icons.Default.Album,
                                title = stringResource(R.string.collection_album_empty_title),
                                message = stringResource(R.string.collection_album_empty_body),
                                actionLabel = stringResource(R.string.album_retry_action),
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
                            GeminiTrackRow(
                                track = track,
                                trackNumber = index + 1,
                                showArtwork = false,
                                showArtist = !sameAlbumArtist(track.artist, album.artist),
                                isCurrent = isCurrent,
                                isPlaying = isCurrent && isPlaying,
                                onPlay = { onTrackClick(track, index) },
                                fallbackCoverUrl = album.coverUrl,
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
                            GeminiCollectionFooter(
                                releaseDate = album.releaseDate?.takeIf { it.isNotBlank() },
                                summary = footerSummary,
                                copyright = album.label?.takeIf { it.isNotBlank() }?.let {
                                    stringResource(R.string.album_copyright_format, it)
                                },
                            )
                        }
                    }
                }
            }

            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(top = 56.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    GeminiCollectionEmptyState(
                        icon = Icons.Default.Album,
                        title = stringResource(R.string.album_not_available_title),
                        message = stringResource(R.string.album_not_available_message),
                        actionLabel = stringResource(R.string.album_retry_action),
                        onAction = onRetry,
                    )
                }
            }
        }

        val hasTopMenu = onAddCollectionToQueue != null || onToggleCollectionDownload != null
        GeminiCollectionTopBar(
            title = album?.title ?: stringResource(R.string.album_top_bar_title),
            collapsed = album == null || collapsed,
            coverUrl = coverUrl,
            onBack = onBackClick,
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            if (onToggleCollectionDownload != null && album != null && tracks.isNotEmpty()) {
                GeminiTopBarDownloadAction(
                    progress = downloadProgress,
                    enabled = tracks.isNotEmpty(),
                    onClick = onToggleCollectionDownload,
                )
            }
            if (hasTopMenu && album != null) {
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
                        if (onAddCollectionToQueue != null && tracks.isNotEmpty()) {
                            LFlyMenuItem(
                                text = { Text(stringResource(R.string.collection_add_to_queue)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                                        contentDescription = null,
                                        tint = LocalContentColor.current,
                                    )
                                },
                                onClick = {
                                    topMenuExpanded = false
                                    onAddCollectionToQueue()
                                },
                            )
                        }
                        if (onToggleCollectionDownload != null && tracks.isNotEmpty()) {
                            val downloadLabel = when (downloadProgress.status) {
                                DownloadStatus.DOWNLOADED -> stringResource(R.string.download_remove)
                                DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> stringResource(R.string.download_cancel)
                                DownloadStatus.FAILED -> stringResource(R.string.download_retry)
                                DownloadStatus.NONE -> stringResource(R.string.download_action)
                            }
                            LFlyMenuItem(
                                text = { Text(downloadLabel) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (downloadProgress.status == DownloadStatus.DOWNLOADED) {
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

@Composable
private fun albumHeaderMeta(album: Album, tracks: List<Track>): String? {
    val genre = album.genres.firstOrNull()?.takeIf { it.isNotBlank() }?.uppercase()
    val year = album.releaseDate?.take(4)?.takeIf { it.isNotBlank() }
    val primary = joinCollectionMeta(genre, year)
    if (primary != null) return primary
    val count = if (tracks.isNotEmpty()) tracks.size else album.trackCount
    return if (count > 0) pluralStringResource(R.plurals.collection_track_count, count, count) else null
}

private fun sameAlbumArtist(trackArtist: String, albumArtist: String): Boolean =
    trackArtist.trim().equals(albumArtist.trim(), ignoreCase = true)
