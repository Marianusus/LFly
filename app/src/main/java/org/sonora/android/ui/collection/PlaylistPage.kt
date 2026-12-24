package org.sonora.android.ui.collection

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMerge
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import org.sonora.android.R
import org.sonora.android.data.Playlist
import org.sonora.android.ui.components.LFlyMenuItem
import org.sonora.android.ui.components.LFlyMenuSeparator
import org.sonora.android.ui.components.MergePlaylistsDialog
import org.sonora.android.ui.components.mapQueueReorderByKey
import org.sonora.android.ui.components.stableTrackKeys
import sh.calvin.reorderable.ReorderableLazyListState
import sh.calvin.reorderable.rememberReorderableLazyListState

/*
 * What a playlist page does, shared by every look of it (Classic, Full cover, Sound light): the
 * list and its drag-to-reorder, the "…" menu and the edit / merge / delete dialogs. A page variant
 * only draws; a change to how a playlist page behaves is made here once.
 */

/** The state of one playlist page. */
@Stable
class PlaylistPageState internal constructor(
    val listState: LazyListState,
    val reorderState: ReorderableLazyListState,
    keys: List<String>,
    editing: MutableState<Boolean>,
) {
    /** Stable row keys for the tracks, in order. */
    var trackKeys by mutableStateOf(keys)
        internal set
    var isReorderMode by mutableStateOf(false)
    var menuExpanded by mutableStateOf(false)
    var descriptionExpanded by mutableStateOf(false)
    /** Outlives a turned phone, with what is being typed in the dialog. */
    var showEditDialog by editing
    var showMergeDialog by mutableStateOf(false)
    var showDeleteDialog by mutableStateOf(false)

    /** The row key of the track at [index]. */
    fun keyAt(index: Int): String = trackKeys.getOrElse(index) { "track_$index" }
}

/**
 * The page state for [playlist]. [tracksBaseIndex] is the number of list items above the first
 * track; a drag between two tracks becomes [onMoveTrack] with their playlist positions. Opening
 * another playlist leaves reorder mode, folds the description and scrolls back to the top.
 */
@Composable
fun rememberPlaylistPageState(
    playlist: Playlist,
    tracksBaseIndex: Int,
    onMoveTrack: ((from: Int, to: Int) -> Unit)?,
): PlaylistPageState {
    val keys = remember(playlist.tracks) { stableTrackKeys(playlist.tracks) }
    val currentKeys by rememberUpdatedState(keys)
    val move by rememberUpdatedState(onMoveTrack)
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        val mapped = mapQueueReorderByKey(currentKeys, from.key, to.key, tracksBaseIndex)
        if (mapped != null) move?.invoke(mapped.first, mapped.second)
    }
    val editing = rememberSaveable(playlist.id) { mutableStateOf(false) }
    val state = remember(listState, reorderState, editing) { PlaylistPageState(listState, reorderState, keys, editing) }
    state.trackKeys = keys
    val shown = remember { arrayOf(playlist.id) }
    LaunchedEffect(playlist.id) {
        // The same playlist, back from an artist or after the phone turned: it stays where it was.
        if (shown[0] == playlist.id) return@LaunchedEffect
        shown[0] = playlist.id
        state.isReorderMode = false
        state.descriptionExpanded = false
        listState.scrollToItem(0)
    }
    return state
}

/**
 * The playlist's "…" menu items, to place inside a variant's own dropdown. An action left null is
 * not offered. [extra] (download, Mix…) goes between the sharing items and the editing ones;
 * [grouped] puts separators between the groups.
 */
@Composable
fun PlaylistMenuItems(
    state: PlaylistPageState,
    playlist: Playlist,
    readOnly: Boolean,
    isMix: Boolean,
    canReorder: Boolean,
    canEdit: Boolean,
    onSendToChat: (() -> Unit)?,
    onAddToQueue: (() -> Unit)?,
    onDeletePlaylist: (() -> Unit)?,
    grouped: Boolean = false,
    extra: @Composable () -> Unit = {},
) {
    val hasTracks = playlist.tracks.isNotEmpty()
    fun close() {
        state.menuExpanded = false
    }
    if (onSendToChat != null && hasTracks) {
        LFlyMenuItem(
            text = { Text(stringResource(R.string.playlist_send_chat)) },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, tint = LocalContentColor.current) },
            onClick = { close(); onSendToChat() },
        )
    }
    if (onAddToQueue != null && hasTracks) {
        LFlyMenuItem(
            text = { Text(stringResource(R.string.collection_add_to_queue)) },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null, tint = LocalContentColor.current) },
            onClick = { close(); onAddToQueue() },
        )
    }
    extra()

    val showReorder = !readOnly && canReorder && playlist.tracks.size > 1
    val showEdit = !readOnly && canEdit
    val showMerge = !readOnly && !isMix
    if (grouped && (showReorder || showEdit || showMerge)) LFlyMenuSeparator()
    if (showReorder) {
        LFlyMenuItem(
            text = { Text(stringResource(R.string.playlist_reorder_title)) },
            leadingIcon = { Icon(Icons.Default.SwapVert, contentDescription = null, tint = LocalContentColor.current) },
            onClick = { close(); state.isReorderMode = true },
        )
    }
    if (showEdit) {
        LFlyMenuItem(
            text = { Text(stringResource(R.string.playlist_edit_action)) },
            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, tint = LocalContentColor.current) },
            onClick = { close(); state.showEditDialog = true },
        )
    }
    if (showMerge) {
        LFlyMenuItem(
            text = { Text(stringResource(R.string.playlist_merge_menu)) },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.CallMerge, contentDescription = null, tint = LocalContentColor.current) },
            onClick = { close(); state.showMergeDialog = true },
        )
    }
    if (!readOnly && onDeletePlaylist != null) {
        if (grouped) LFlyMenuSeparator()
        LFlyMenuItem(
            text = { Text(stringResource(R.string.playlist_delete_action)) },
            leadingIcon = { Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = LocalContentColor.current) },
            destructive = true,
            onClick = { close(); state.showDeleteDialog = true },
        )
    }
}

/** The edit, merge and delete dialogs the menu opens. */
@Composable
fun PlaylistPageDialogs(
    state: PlaylistPageState,
    playlist: Playlist,
    onUpdatePlaylist: ((name: String, description: String?, coverUrl: String?) -> Unit)?,
    onRenamePlaylist: ((name: String, description: String?) -> Unit)?,
    onDeletePlaylist: (() -> Unit)?,
) {
    if (state.showEditDialog) {
        PlaylistEditDialog(
            playlist = playlist,
            onDismiss = { state.showEditDialog = false },
            onSave = { name, description, coverUrl ->
                if (onUpdatePlaylist != null) {
                    onUpdatePlaylist(name, description, coverUrl)
                } else {
                    onRenamePlaylist?.invoke(name, description)
                }
            },
        )
    }
    if (state.showMergeDialog) {
        MergePlaylistsDialog(target = playlist, onDismiss = { state.showMergeDialog = false })
    }
    if (state.showDeleteDialog) {
        PlaylistDeleteDialog(
            playlistName = playlist.name,
            onDismiss = { state.showDeleteDialog = false },
            onConfirm = { onDeletePlaylist?.invoke() },
        )
    }
}
