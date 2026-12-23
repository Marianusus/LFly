package org.sonora.android.ui

import org.sonora.android.ui.collection.PlaylistPageDialogs
import org.sonora.android.ui.collection.PlaylistMenuItems
import org.sonora.android.ui.collection.rememberPlaylistPageState
import org.sonora.android.ui.components.SongMenuItems
import org.sonora.android.ui.components.LFlyDropdownMenu
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.data.Playlist
import org.sonora.android.playback.DownloadProgress
import org.sonora.android.ui.collection.CollectionEmptyState
import org.sonora.android.ui.collection.CollectionMetrics
import org.sonora.android.ui.collection.CollectionNowPlayingThread
import org.sonora.android.ui.collection.CollectionTopBar
import org.sonora.android.ui.collection.CollectionTrackRow
import org.sonora.android.ui.collection.formatCollectionDuration
import org.sonora.android.ui.collection.formatCollectionUpdated
import org.sonora.android.ui.collection.joinCollectionMeta
import org.sonora.android.ui.components.HeldTrackAction
import org.sonora.android.ui.components.HeldTrackMenuGroup
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.components.TrackSourceActions
import org.sonora.android.ui.mix.MixTransitionRow
import org.sonora.android.ui.mix.PlaylistMixButton
import org.sonora.android.ui.mix.PlaylistMixStatus
import org.sonora.android.ui.mix.PlaylistMixUiState
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.LocalMotionPreferences
import org.sonora.android.ui.theme.SonoraBackground
import org.sonora.android.ui.theme.SonoraOpaqueSurfaceCard
import org.sonora.android.ui.theme.SonoraStatusOffline
import org.sonora.android.ui.theme.Spacing
import org.sonora.android.ui.theme.onColorFor
import sh.calvin.reorderable.ReorderableItem

private const val PLAYLIST_TRACKS_BASE_INDEX = 0

@Composable
fun PlaylistDetailScreen(
    playlist: Playlist?,
    currentTrackId: String?,
    isPlaying: Boolean,
    isFavorite: (String) -> Boolean,
    onBackClick: () -> Unit,
    onTrackClick: (Track, Int) -> Unit,
    onPlayPlaylist: () -> Unit,
    onShufflePlaylist: () -> Unit,
    onFavoriteToggle: (Track) -> Unit,
    onRemoveTrack: (String) -> Unit,
    onTogglePlaylistDownload: (() -> Unit)? = null,
    playlistDownloadProgress: DownloadProgress = DownloadProgress(),
    onDeletePlaylist: (() -> Unit)? = null,
    onRenamePlaylist: ((String, String?) -> Unit)? = null,
    onUpdatePlaylist: ((String, String?, String?) -> Unit)? = null,
    onMoveTrack: ((from: Int, to: Int) -> Unit)? = null,
    onAddToPlaylist: ((Track) -> Unit)? = null,
    onAddToQueue: ((Track) -> Unit)? = null,
    onPlayNextTrack: ((Track) -> Unit)? = null,
    onAddCollectionToQueue: (() -> Unit)? = null,
    onDiscoverTracks: (() -> Unit)? = null,
    sourceActions: TrackSourceActions? = null,
    readOnly: Boolean = false,
    isMix: Boolean = false,
    mixSaved: Boolean = false,
    mixFromLibrary: Boolean = false,
    mixSavedAt: Long? = null,
    onSaveMix: (() -> Unit)? = null,
    onRemoveMix: (() -> Unit)? = null,
    /** Spotify-style Mix for the listener's own playlists; null where it does not apply. */
    mixUi: PlaylistMixUiState? = null,
    /** Sends the playlist to friends in the chat. */
    onSendToChat: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (org.sonora.android.ui.theme.LocalInterfaceChoices.current.pageStyle == org.sonora.android.ui.theme.PageStyle.GEMINI) {
        org.sonora.android.ui.variants.gemini.PlaylistDetailScreenGemini(
            playlist = playlist,
            currentTrackId = currentTrackId,
            isPlaying = isPlaying,
            isFavorite = isFavorite,
            onBackClick = onBackClick,
            onTrackClick = onTrackClick,
            onPlayPlaylist = onPlayPlaylist,
            onShufflePlaylist = onShufflePlaylist,
            onFavoriteToggle = onFavoriteToggle,
            onRemoveTrack = onRemoveTrack,
            onTogglePlaylistDownload = onTogglePlaylistDownload,
            playlistDownloadProgress = playlistDownloadProgress,
            onDeletePlaylist = onDeletePlaylist,
            onRenamePlaylist = onRenamePlaylist,
            onUpdatePlaylist = onUpdatePlaylist,
            onMoveTrack = onMoveTrack,
            onAddToPlaylist = onAddToPlaylist,
            onAddToQueue = onAddToQueue,
            onPlayNextTrack = onPlayNextTrack,
            onAddCollectionToQueue = onAddCollectionToQueue,
            onDiscoverTracks = onDiscoverTracks,
            sourceActions = sourceActions,
            readOnly = readOnly,
            isMix = isMix,
            mixSaved = mixSaved,
            mixFromLibrary = mixFromLibrary,
            mixSavedAt = mixSavedAt,
            onSaveMix = onSaveMix,
            onRemoveMix = onRemoveMix,
            mixUi = mixUi,
            onSendToChat = onSendToChat,
            modifier = modifier
        )
        return
    }
    if (playlist == null) {
        SonoraBackground(modifier = modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                CollectionTopBar(
                    title = "",
                    collapsed = true,
                    onBack = onBackClick,
                )
                CollectionEmptyState(
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    title = stringResource(R.string.playlist_not_found_title),
                    message = stringResource(R.string.playlist_not_found_body),
                    actionLabel = stringResource(R.string.playlist_back_action),
                    onAction = onBackClick,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        return
    }

    val page = rememberPlaylistPageState(playlist, PLAYLIST_TRACKS_BASE_INDEX, onMoveTrack)
    var isReorderMode by page::isReorderMode
    var topMenuExpanded by page::menuExpanded
    var descriptionExpanded by page::descriptionExpanded

    val trackKeys = page.trackKeys
    val listState = page.listState
    val scheme = LocalBackgroundScheme.current
    val motion = LocalMotionPreferences.current
    val scope = rememberCoroutineScope()
    val reorderState = page.reorderState

    val collapsed by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 120
        }
    }
    val currentIndex = remember(playlist.tracks, currentTrackId) {
        playlist.tracks.indexOfFirst { it.id == currentTrackId }
    }
    val hasCurrent = currentIndex >= 0
    val firstTrackItem = 2 + if (hasCurrent) 1 else 0
    val removeLabel = stringResource(R.string.playlist_remove_from_playlist_action)

    SonoraBackground(
        modifier = modifier.fillMaxSize(),
        coverUrl = playlist.coverUrl,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            CollectionTopBar(
                title = if (isReorderMode) stringResource(R.string.playlist_reorder_title) else playlist.name,
                collapsed = collapsed || isReorderMode,
                onBack = onBackClick,
                overlay = !isReorderMode && org.sonora.android.ui.theme.LocalInterfaceChoices.current.pageStyle == org.sonora.android.ui.theme.PageStyle.FULL_COVER,
            ) {
                if (isReorderMode) {
                    IconButton(
                        onClick = { isReorderMode = false },
                        modifier = Modifier.size(CollectionMetrics.ActionSize),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = stringResource(R.string.playlist_reorder_finish_content_description),
                            tint = scheme.accent,
                        )
                    }
                } else {
                    Box {
                        IconButton(
                            onClick = { topMenuExpanded = true },
                            modifier = Modifier.size(CollectionMetrics.ActionSize),
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = stringResource(R.string.playlist_options_content_description),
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
                            PlaylistMenuItems(
                                state = page,
                                playlist = playlist,
                                readOnly = readOnly,
                                isMix = isMix,
                                canReorder = onMoveTrack != null,
                                canEdit = onUpdatePlaylist != null || onRenamePlaylist != null,
                                onSendToChat = onSendToChat,
                                onAddToQueue = onAddCollectionToQueue,
                                onDeletePlaylist = onDeletePlaylist,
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
                    val status: (@Composable () -> Unit)? = when {
                        isMix -> {
                            {
                                MixStatusContent(
                                    mixSaved = mixSaved,
                                    mixFromLibrary = mixFromLibrary,
                                    mixSavedAt = mixSavedAt,
                                    onSaveMix = onSaveMix,
                                    onRemoveMix = onRemoveMix,
                                )
                            }
                        }
                        readOnly -> {
                            { AutoUpdatedStatus() }
                        }
                        mixUi != null -> {
                            { PlaylistMixStatus(mixUi.mixed, playlist.tracks.size >= 2, mixUi.progress) }
                        }
                        else -> null
                    }
                    PlaylistHero(
                        title = playlist.name,
                        description = playlist.description,
                        owner = if (!readOnly) stringResource(R.string.playlist_creator_label) else null,
                        metadata = playlistMetadata(playlist),
                        descriptionExpanded = descriptionExpanded,
                        onToggleDescription = { descriptionExpanded = !descriptionExpanded },
                        hasTracks = playlist.tracks.isNotEmpty(),
                        onPlay = onPlayPlaylist,
                        onShuffle = onShufflePlaylist,
                        downloadProgress = playlistDownloadProgress,
                        onToggleDownload = onTogglePlaylistDownload,
                        actions = mixUi?.let { ui ->
                            {
                                PlaylistMixButton(
                                    mixed = ui.mixed,
                                    canMix = playlist.tracks.size >= 2,
                                    onToggle = ui.onToggle,
                                    onSmartReorder = ui.onSmartReorder,
                                )
                            }
                        },
                        status = status,
                        modifier = Modifier.padding(horizontal = Spacing.gutter, vertical = Spacing.sm),
                        artwork = {
                            PlaylistCoverMosaic(
                                playlist = playlist,
                                modifier = Modifier.fillMaxSize(),
                            )
                        },
                    )
                }

                if (playlist.tracks.isEmpty()) {
                    item(key = "empty", contentType = "empty") {
                        CollectionEmptyState(
                            icon = Icons.AutoMirrored.Filled.QueueMusic,
                            title = stringResource(R.string.playlist_empty_title),
                            message = stringResource(R.string.playlist_empty_body),
                            actionLabel = if (!readOnly && onDiscoverTracks != null) {
                                stringResource(R.string.collection_discover_tracks)
                            } else null,
                            onAction = if (!readOnly) onDiscoverTracks else null,
                        )
                    }
                } else {
                    item(key = "tracklist-gap", contentType = "gap") {
                        Spacer(Modifier.height(Spacing.md))
                    }

                    if (hasCurrent) {
                        item(key = "now-playing", contentType = "now-playing") {
                            val currentTrack = playlist.tracks.getOrNull(currentIndex)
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
                        items = playlist.tracks,
                        key = { index, _ -> trackKeys.getOrElse(index) { "track_$index" } },
                        contentType = { _, _ -> "track" },
                    ) { index, track ->
                        val rowKey = trackKeys.getOrElse(index) { "track_$index" }
                        val reorderEnabled = isReorderMode && onMoveTrack != null
                        val isCurrent = track.id == currentTrackId
                        val extras = if (!readOnly) {
                            listOf(
                                HeldTrackMenuGroup(
                                    listOf(
                                        HeldTrackAction(
                                            icon = Icons.Default.DeleteOutline,
                                            label = removeLabel,
                                            tint = SonoraStatusOffline,
                                            onClick = { onRemoveTrack(track.id) },
                                        )
                                    )
                                )
                            )
                        } else {
                            emptyList()
                        }

                        ReorderableItem(
                            state = reorderState,
                            key = rowKey,
                            enabled = reorderEnabled,
                        ) { isDragging ->
                            CollectionTrackRow(
                                track = track,
                                trackNumber = null,
                                showArtwork = true,
                                showArtist = true,
                                isCurrent = isCurrent,
                                isPlaying = isCurrent && isPlaying,
                                isFavorite = isFavorite(track.id),
                                onPlay = {
                                    if (!isReorderMode) onTrackClick(track, index)
                                },
                                onFavoriteClick = { onFavoriteToggle(track) },
                                fallbackCoverUrl = playlist.coverUrl,
                                contextMenuExtras = extras,
                                reorderMode = reorderEnabled,
                                isDragging = isDragging,
                                compact = true,
                                dragHandleModifier = if (reorderEnabled) {
                                    Modifier.longPressDraggableHandle()
                                } else {
                                    Modifier
                                },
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
                                        removeLabel = if (!readOnly) removeLabel else null,
                                        onRemove = { onRemoveTrack(track.id) },
                                    )
                                },
                            )
                        }
                        // In a mixed playlist, the transition into the next song sits right under each song.
                        if (mixUi != null && mixUi.mixed && !isReorderMode && index < playlist.tracks.lastIndex) {
                            val next = playlist.tracks[index + 1]
                            MixTransitionRow(
                                transition = mixUi.transitionFor(track, next),
                                from = mixUi.info[track.id],
                                to = mixUi.info[next.id],
                                onClick = { mixUi.onEditTransition(index) },
                            )
                        }
                        if (index == playlist.tracks.lastIndex) {
                            PlaylistFooter(
                                joinCollectionMeta(
                                    pluralStringResource(R.plurals.collection_track_count, playlist.tracks.size, playlist.tracks.size),
                                    formatCollectionDuration(playlist.totalDurationMs),
                                ).orEmpty()
                            )
                        }
                    }
                }
            }
        }
    }

    PlaylistPageDialogs(
        state = page,
        playlist = playlist,
        onUpdatePlaylist = onUpdatePlaylist,
        onRenamePlaylist = onRenamePlaylist,
        onDeletePlaylist = onDeletePlaylist,
    )
}

@Composable
private fun playlistMetadata(playlist: Playlist): String? = joinCollectionMeta(
    pluralStringResource(R.plurals.collection_track_count, playlist.tracks.size, playlist.tracks.size),
    formatCollectionDuration(playlist.totalDurationMs),
    formatCollectionUpdated(playlist.updatedAt),
)

@Composable
private fun AutoUpdatedStatus() {
    val scheme = LocalBackgroundScheme.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = Icons.Default.AutoAwesome,
            contentDescription = null,
            tint = scheme.accent,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(Spacing.xs))
        Text(
            text = stringResource(R.string.playlist_auto_updated_chip),
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onBackgroundSecondary,
        )
    }
}

@Composable
private fun MixStatusContent(
    mixSaved: Boolean,
    mixFromLibrary: Boolean,
    mixSavedAt: Long?,
    onSaveMix: (() -> Unit)?,
    onRemoveMix: (() -> Unit)?,
) {
    val scheme = LocalBackgroundScheme.current
    val savedDate = mixSavedAt?.let {
        java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
            .format(java.util.Date(it))
    }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = null,
                tint = scheme.accent,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(Spacing.xs))
            Text(
                text = when {
                    (mixFromLibrary || mixSaved) && savedDate != null ->
                        stringResource(R.string.mix_saved_copy_on, savedDate)
                    else -> stringResource(R.string.mix_updated_chip)
                },
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onBackgroundSecondary,
            )
        }
        if (mixFromLibrary) {
            OutlinedButton(
                onClick = { onRemoveMix?.invoke() },
                enabled = onRemoveMix != null,
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, scheme.accent.copy(alpha = 0.55f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = scheme.accent),
                modifier = Modifier.heightIn(min = CollectionMetrics.ActionSize),
            ) {
                Text(stringResource(R.string.mix_remove_action), fontWeight = FontWeight.SemiBold)
            }
        } else if (!mixSaved && onSaveMix != null) {
            Button(
                onClick = onSaveMix,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = scheme.accent,
                    contentColor = onColorFor(scheme.accent),
                ),
                modifier = Modifier.heightIn(min = CollectionMetrics.ActionSize),
            ) {
                Text(stringResource(R.string.mix_save_action), fontWeight = FontWeight.Bold)
            }
        } else if (mixSaved) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.mix_saved),
                    color = scheme.accent,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                )
                if (onRemoveMix != null) {
                    TextButton(onClick = onRemoveMix) {
                        Text(stringResource(R.string.mix_remove_action), color = scheme.onBackgroundSecondary)
                    }
                }
            }
        }
    }
}


@Composable
fun PlaylistCoverMosaic(
    playlist: Playlist,
    modifier: Modifier = Modifier,
) {
    val scheme = LocalBackgroundScheme.current
    val customCover = playlist.coverUrl?.takeIf { it.isNotBlank() }
    if (customCover != null) {
        AsyncImage(
            model = customCover,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
        return
    }

    val distinctArtworks = remember(playlist.tracks) {
        playlist.tracks
            .mapNotNull { it.coverUrl?.takeIf { url -> url.isNotBlank() } }
            .distinct()
            .take(4)
    }

    when {
        distinctArtworks.size >= 4 -> {
            Column(modifier = modifier) {
                Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    AsyncImage(
                        model = distinctArtworks[0],
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                    AsyncImage(
                        model = distinctArtworks[1],
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
                Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    AsyncImage(
                        model = distinctArtworks[2],
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                    AsyncImage(
                        model = distinctArtworks[3],
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
        }
        distinctArtworks.isNotEmpty() -> {
            AsyncImage(
                model = distinctArtworks[0],
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = modifier,
            )
        }
        else -> {
            Box(
                modifier = modifier.background(
                    Brush.verticalGradient(
                        listOf(
                            scheme.accent.copy(alpha = 0.38f),
                            scheme.glassTint,
                        )
                    )
                ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                    contentDescription = null,
                    tint = scheme.accent,
                    modifier = Modifier.size(64.dp),
                )
            }
        }
    }
}
