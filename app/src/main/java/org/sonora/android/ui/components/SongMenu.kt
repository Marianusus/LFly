package org.sonora.android.ui.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.playback.DownloadStatus

/**
 * One menu for a song, wherever it is opened: the actions reached for most as tiles across the
 * top (favourite, play next, add to queue, download), then adding to a playlist, the source
 * override, and a destructive action last, in red, as iOS orders them.
 * Any action the screen doesn't offer is simply left out.
 */
@Composable
fun ColumnScope.SongMenuItems(
    track: Track,
    dismiss: () -> Unit,
    onPlayNext: ((Track) -> Unit)? = null,
    onAddToQueue: ((Track) -> Unit)? = null,
    onAddToPlaylist: ((Track) -> Unit)? = null,
    sourceActions: TrackSourceActions? = null,
    isFavorite: Boolean? = null,
    onFavoriteToggle: ((Track) -> Unit)? = null,
    removeLabel: String? = null,
    onRemove: (() -> Unit)? = null,
) {
    val isLocal = track.provider.equals("Local", ignoreCase = true)
    val downloads = LocalDownloadUi.current
    val download = downloads.progressFor(track.id).status

    LFlyMenuQuickActions {
        if (isFavorite != null && onFavoriteToggle != null) {
            LFlyMenuQuickAction(
                icon = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                label = stringResource(if (isFavorite) R.string.song_menu_loved else R.string.song_menu_love),
                tint = if (isFavorite) Color(0xFFFF375F) else null,
                onClick = { dismiss(); onFavoriteToggle(track) }
            )
        }
        if (onPlayNext != null) {
            LFlyMenuQuickAction(
                icon = Icons.Rounded.PlaylistPlay,
                label = stringResource(R.string.song_menu_play_next),
                onClick = { dismiss(); onPlayNext(track) }
            )
        }
        if (onAddToQueue != null) {
            LFlyMenuQuickAction(
                icon = Icons.AutoMirrored.Filled.QueueMusic,
                label = stringResource(R.string.song_menu_queue),
                onClick = { dismiss(); onAddToQueue(track) }
            )
        }
        // A downloaded song gets no tile: a tile reading "Saved" would delete the offline copy on
        // a tap meant to check it. Its removal is a named, destructive row further down instead.
        if (!isLocal && download != DownloadStatus.DOWNLOADED) {
            LFlyMenuQuickAction(
                icon = when (download) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> Icons.Rounded.Close
                    DownloadStatus.FAILED -> Icons.Default.Refresh
                    else -> Icons.Default.Download
                },
                label = stringResource(
                    when (download) {
                        DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> R.string.song_menu_downloading
                        DownloadStatus.FAILED -> R.string.song_menu_retry
                        else -> R.string.song_menu_download
                    }
                ),
                onClick = { dismiss(); downloads.onToggle(track) }
            )
        }
    }

    if (onAddToPlaylist != null) {
        LFlyMenuSeparator()
        LFlyMenuItem(
            text = { Text(stringResource(R.string.album_add_to_playlist_action)) },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null) },
            onClick = { dismiss(); onAddToPlaylist(track) },
        )
    }

    if (sourceActions != null &&
        (track.id.startsWith("yt_") || track.id.startsWith("spotify_")) &&
        !isLocal
    ) {
        LFlyMenuSeparator()
        SourceSwitchMenuItems(
            sourceOverride = sourceActions.overrideFor(track.id),
            onPlayViaSource = { src -> dismiss(); sourceActions.onSelect(track, src) },
            onUseGlobalSource = { dismiss(); sourceActions.onClear(track) },
        )
    }

    if (!isLocal && download == DownloadStatus.DOWNLOADED) {
        LFlyMenuSeparator()
        LFlyMenuItem(
            text = { Text(stringResource(R.string.download_remove)) },
            leadingIcon = { Icon(Icons.Default.DeleteOutline, contentDescription = null) },
            onClick = { dismiss(); downloads.onToggle(track) },
            destructive = true,
        )
    }

    if (removeLabel != null && onRemove != null) {
        LFlyMenuSeparator()
        LFlyMenuItem(
            text = { Text(removeLabel) },
            leadingIcon = { Icon(Icons.Default.DeleteOutline, contentDescription = null) },
            onClick = { dismiss(); onRemove() },
            destructive = true,
        )
    }
}
