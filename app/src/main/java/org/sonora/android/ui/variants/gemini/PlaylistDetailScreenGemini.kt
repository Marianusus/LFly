package org.sonora.android.ui.variants.gemini

import org.sonora.android.ui.collection.PlaylistPageDialogs
import org.sonora.android.ui.collection.PlaylistMenuItems
import org.sonora.android.ui.collection.rememberPlaylistPageState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.data.Playlist
import org.sonora.android.playback.DownloadProgress
import org.sonora.android.playback.DownloadStatus
import org.sonora.android.playback.automix.AutomixPlanner
import org.sonora.android.playback.automix.MixTrackInfo
import org.sonora.android.playback.automix.MixTransition
import org.sonora.android.ui.PlaylistCoverMosaic
import org.sonora.android.ui.collection.formatCollectionDuration
import org.sonora.android.ui.collection.formatCollectionUpdated
import org.sonora.android.ui.collection.joinCollectionMeta
import org.sonora.android.ui.components.HeldTrackAction
import org.sonora.android.ui.components.HeldTrackMenuGroup
import org.sonora.android.ui.components.LFlyDropdownMenu
import org.sonora.android.ui.components.LFlyMenuItem
import org.sonora.android.ui.components.LFlyMenuSeparator
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.components.SongMenuItems
import org.sonora.android.ui.components.TrackSourceActions
import org.sonora.android.ui.mix.PlaylistMixStatus
import org.sonora.android.ui.mix.PlaylistMixUiState
import org.sonora.android.ui.mix.transitionLabel
import org.sonora.android.ui.theme.LFlyFont
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.SonoraStatusOffline
import sh.calvin.reorderable.ReorderableItem
import kotlin.math.abs
import kotlin.math.roundToInt

private const val GEMINI_PLAYLIST_TRACKS_BASE_INDEX = 0

@Composable
fun PlaylistDetailScreenGemini(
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
    mixUi: PlaylistMixUiState? = null,
    onSendToChat: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = rememberGeminiPageScheme()

    if (playlist == null) {
        GeminiCollectionCanvas(coverUrl = null, modifier = modifier) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(top = 56.dp),
                contentAlignment = Alignment.Center,
            ) {
                GeminiCollectionEmptyState(
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    title = stringResource(R.string.playlist_not_found_title),
                    message = stringResource(R.string.playlist_not_found_body),
                    actionLabel = stringResource(R.string.playlist_back_action),
                    onAction = onBackClick,
                )
            }
            GeminiCollectionTopBar(
                title = "",
                collapsed = true,
                coverUrl = null,
                onBack = onBackClick,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
        return
    }

    val page = rememberPlaylistPageState(playlist, GEMINI_PLAYLIST_TRACKS_BASE_INDEX, onMoveTrack)
    var isReorderMode by page::isReorderMode
    var topMenuExpanded by page::menuExpanded
    var descriptionExpanded by page::descriptionExpanded

    val trackKeys = page.trackKeys
    val listState = page.listState
    val reorderState = page.reorderState

    val collapsed by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 320
        }
    }

    val removeLabel = stringResource(R.string.playlist_remove_from_playlist_action)
    val coverForBackdrop = playlist.displayCoverUrl

    val metadataLine = playlistHeaderMetadata(
        playlist = playlist,
        readOnly = readOnly,
        isMix = isMix,
        mixSaved = mixSaved,
        mixFromLibrary = mixFromLibrary,
        mixSavedAt = mixSavedAt,
    )
    val footerSummary = if (playlist.tracks.isNotEmpty()) {
        stringResource(
            R.string.gemini_footer_count_duration,
            pluralStringResource(R.plurals.collection_track_count, playlist.tracks.size, playlist.tracks.size),
            formatCollectionDuration(playlist.totalDurationMs),
        )
    } else {
        null
    }

    GeminiCollectionCanvas(
        coverUrl = coverForBackdrop,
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
                    title = playlist.name,
                    subtitle = if (!readOnly) stringResource(R.string.playlist_creator_label) else null,
                    metadata = metadataLine,
                    hasTracks = playlist.tracks.isNotEmpty(),
                    onPlay = onPlayPlaylist,
                    onShuffle = onShufflePlaylist,
                    description = playlist.description,
                    descriptionExpanded = descriptionExpanded,
                    onToggleDescription = { descriptionExpanded = !descriptionExpanded },
                    statusNote = if (mixUi?.progress != null) {
                        { PlaylistMixStatus(mixUi.mixed, playlist.tracks.size >= 2, mixUi.progress) }
                    } else {
                        null
                    },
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
                    GeminiCollectionEmptyState(
                        icon = Icons.AutoMirrored.Filled.QueueMusic,
                        title = stringResource(R.string.playlist_empty_title),
                        message = stringResource(R.string.playlist_empty_body),
                        actionLabel = if (!readOnly && onDiscoverTracks != null) {
                            stringResource(R.string.collection_discover_tracks)
                        } else {
                            null
                        },
                        onAction = if (!readOnly) onDiscoverTracks else null,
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
                    val showMixTransition =
                        mixUi != null && mixUi.mixed && !isReorderMode && index < playlist.tracks.lastIndex

                    ReorderableItem(
                        state = reorderState,
                        key = rowKey,
                        enabled = reorderEnabled,
                    ) { isDragging ->
                        GeminiTrackRow(
                            track = track,
                            trackNumber = null,
                            showArtwork = true,
                            showArtist = true,
                            isCurrent = isCurrent,
                            isPlaying = isCurrent && isPlaying,
                            onPlay = {
                                if (!isReorderMode) onTrackClick(track, index)
                            },
                            fallbackCoverUrl = playlist.coverUrl,
                            contextMenuExtras = extras,
                            showDivider = !showMixTransition,
                            reorderMode = reorderEnabled,
                            isDragging = isDragging,
                            dragHandleModifier = if (reorderEnabled) {
                                Modifier.draggableHandle()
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

                    if (showMixTransition) {
                        val next = playlist.tracks[index + 1]
                        GeminiMixTransitionLine(
                            transition = mixUi!!.transitionFor(track, next),
                            from = mixUi.info[track.id],
                            to = mixUi.info[next.id],
                            onClick = { mixUi.onEditTransition(index) },
                        )
                    }
                }

                item(key = "footer", contentType = "footer") {
                    GeminiCollectionFooter(summary = footerSummary)
                }
            }
        }

        GeminiCollectionTopBar(
            title = if (isReorderMode) stringResource(R.string.playlist_reorder_title) else playlist.name,
            collapsed = collapsed || isReorderMode,
            coverUrl = coverForBackdrop,
            onBack = onBackClick,
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            if (isReorderMode) {
                GeminiTopBarIconButton(
                    icon = Icons.Default.Check,
                    contentDescription = stringResource(R.string.playlist_reorder_finish_content_description),
                    tint = scheme.accent,
                    onClick = { isReorderMode = false },
                )
            } else {
                if (isMix && !mixFromLibrary && !mixSaved && onSaveMix != null) {
                    GeminiTopBarIconButton(
                        icon = Icons.Default.Add,
                        contentDescription = stringResource(R.string.gemini_playlist_save_mix_desc),
                        tint = scheme.accent,
                        onClick = onSaveMix,
                    )
                }
                // Mix on/off at a glance: lit in the accent while the playlist is mixed.
                if (mixUi != null && (playlist.tracks.size >= 2 || mixUi.mixed)) {
                    GeminiTopBarIconButton(
                        icon = Icons.Default.GraphicEq,
                        contentDescription = stringResource(
                            if (mixUi.mixed) R.string.playlist_mixing_turn_off else R.string.gemini_playlist_mix_turn_on,
                        ),
                        tint = if (mixUi.mixed) scheme.accent else scheme.onBackgroundSecondary,
                        onClick = { mixUi.onToggle() },
                    )
                }
                if (onTogglePlaylistDownload != null && playlist.tracks.isNotEmpty()) {
                    GeminiTopBarDownloadAction(
                        progress = playlistDownloadProgress,
                        enabled = playlist.tracks.isNotEmpty(),
                        onClick = onTogglePlaylistDownload,
                    )
                }
                Box {
                    GeminiTopBarIconButton(
                        icon = Icons.Default.MoreHoriz,
                        contentDescription = stringResource(R.string.playlist_options_content_description),
                        tint = scheme.accent,
                        onClick = { topMenuExpanded = true },
                    )
                    LFlyDropdownMenu(
                        expanded = topMenuExpanded,
                        onDismissRequest = { topMenuExpanded = false },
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
                            grouped = true,
                            extra = {
                                if (onTogglePlaylistDownload != null && playlist.tracks.isNotEmpty()) {
                                    val downloadLabel = when (playlistDownloadProgress.status) {
                                        DownloadStatus.DOWNLOADED -> stringResource(R.string.download_remove)
                                        DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> stringResource(R.string.download_cancel)
                                        DownloadStatus.FAILED -> stringResource(R.string.download_retry)
                                        DownloadStatus.NONE -> stringResource(R.string.download_action)
                                    }
                                    LFlyMenuItem(
                                        text = { Text(downloadLabel) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (playlistDownloadProgress.status == DownloadStatus.DOWNLOADED) {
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
                                            onTogglePlaylistDownload()
                                        },
                                    )
                                }
                                if (mixUi != null && (playlist.tracks.size >= 2 || mixUi.mixed)) {
                                    LFlyMenuSeparator()
                                    if (mixUi.mixed) {
                                        LFlyMenuItem(
                                            text = { Text(stringResource(R.string.playlist_mixing_smart_reorder)) },
                                            leadingIcon = {
                                                Icon(Icons.Default.SwapVert, contentDescription = null, tint = LocalContentColor.current)
                                            },
                                            onClick = {
                                                topMenuExpanded = false
                                                mixUi.onSmartReorder()
                                            },
                                        )
                                        LFlyMenuItem(
                                            text = { Text(stringResource(R.string.playlist_mixing_turn_off)) },
                                            leadingIcon = {
                                                Icon(Icons.Default.GraphicEq, contentDescription = null, tint = LocalContentColor.current)
                                            },
                                            onClick = {
                                                topMenuExpanded = false
                                                mixUi.onToggle()
                                            },
                                        )
                                    } else {
                                        LFlyMenuItem(
                                            text = { Text(stringResource(R.string.gemini_playlist_mix_turn_on)) },
                                            leadingIcon = {
                                                Icon(Icons.Default.GraphicEq, contentDescription = null, tint = LocalContentColor.current)
                                            },
                                            onClick = {
                                                topMenuExpanded = false
                                                mixUi.onToggle()
                                            },
                                        )
                                    }
                                }
                                if (isMix) {
                                    if (!mixFromLibrary && !mixSaved && onSaveMix != null) {
                                        LFlyMenuItem(
                                            text = { Text(stringResource(R.string.mix_save_action)) },
                                            leadingIcon = {
                                                Icon(Icons.Default.Add, contentDescription = null, tint = LocalContentColor.current)
                                            },
                                            onClick = {
                                                topMenuExpanded = false
                                                onSaveMix()
                                            },
                                        )
                                    } else if ((mixFromLibrary || mixSaved) && onRemoveMix != null) {
                                        LFlyMenuItem(
                                            text = { Text(stringResource(R.string.mix_remove_action)) },
                                            leadingIcon = {
                                                Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = LocalContentColor.current)
                                            },
                                            destructive = true,
                                            onClick = {
                                                topMenuExpanded = false
                                                onRemoveMix()
                                            },
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    // The dialogs sit outside the page canvas: give them its readable accent too.
    androidx.compose.runtime.CompositionLocalProvider(LocalBackgroundScheme provides scheme) {
        PlaylistPageDialogs(
            state = page,
            playlist = playlist,
            onUpdatePlaylist = onUpdatePlaylist,
            onRenamePlaylist = onRenamePlaylist,
            onDeletePlaylist = onDeletePlaylist,
        )
    }
}

/** Flat, borderless inline transition row between two tracks when Mix is enabled. */
@Composable
private fun GeminiMixTransitionLine(
    transition: MixTransition,
    from: MixTrackInfo?,
    to: MixTrackInfo?,
    onClick: () -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    val fromBpm = from?.tailBpm ?: from?.bpm
    val toBpm = to?.headBpm ?: to?.bpm
    val matchable = fromBpm == null || toBpm == null || abs(toBpm / fromBpm - 1.0) <= AutomixPlanner.MAX_STRETCH
    val active = !transition.isNone
    val tint = if (active) scheme.accent else scheme.onBackgroundTertiary

    val detail = when {
        !matchable -> stringResource(R.string.playlist_mixing_no_beatmatch)
        fromBpm != null && toBpm != null -> "${fromBpm.roundToInt()} → ${toBpm.roundToInt()} BPM" +
            (if (from?.key != null && to?.key != null) " · ${from.key.camelot} → ${to.key.camelot}" else "")
        else -> null
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 38.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(start = GeminiPageGutter + 60.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = if (matchable) Icons.Default.GraphicEq else Icons.Default.WarningAmber,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = transitionLabel(transition),
                style = TextStyle(
                    fontFamily = LFlyFont,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                ),
                color = tint,
                maxLines = 1,
            )
            if (detail != null) {
                Text(
                    text = "· $detail",
                    style = TextStyle(
                        fontFamily = LFlyFont,
                        fontWeight = FontWeight.Normal,
                        fontSize = 12.sp,
                    ),
                    color = scheme.onBackgroundSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = scheme.onBackgroundTertiary,
                modifier = Modifier.size(16.dp),
            )
        }
        HorizontalDivider(
            modifier = Modifier.padding(start = GeminiPageGutter + 60.dp),
            thickness = 0.5.dp,
            color = geminiHairlineColor(),
        )
    }
}

@Composable
private fun playlistHeaderMetadata(
    playlist: Playlist,
    readOnly: Boolean,
    isMix: Boolean,
    mixSaved: Boolean,
    mixFromLibrary: Boolean,
    mixSavedAt: Long?,
): String? {
    val count = pluralStringResource(R.plurals.collection_track_count, playlist.tracks.size, playlist.tracks.size)
    val extra = when {
        isMix && (mixFromLibrary || mixSaved) && mixSavedAt != null -> {
            val savedDate = remember(mixSavedAt) {
                java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
                    .format(java.util.Date(mixSavedAt))
            }
            stringResource(R.string.mix_saved_copy_on, savedDate)
        }
        isMix -> stringResource(R.string.mix_updated_chip)
        readOnly -> stringResource(R.string.playlist_auto_updated_chip)
        else -> formatCollectionUpdated(playlist.updatedAt)
    }
    return joinCollectionMeta(count, extra)
}

