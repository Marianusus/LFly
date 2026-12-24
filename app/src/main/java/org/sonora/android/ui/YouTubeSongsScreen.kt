package org.sonora.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.playback.PlaybackState
import org.sonora.android.ui.collection.CollectionEmptyState
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.components.TrackItem
import org.sonora.android.ui.components.TrackSourceActions
import org.sonora.android.ui.theme.GlassTopBar
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.SonoraBackground
import org.sonora.android.ui.theme.Spacing

/**
 * Full artist song list ("Cele mai populare melodii"), opened from the artist page chevron.
 * Lazy-loads additional pages through the real continuation token; never invents data.
 */
@Composable
fun YouTubeSongsScreen(
    title: String,
    tracks: List<Track>,
    isLoading: Boolean,
    errorMessage: String?,
    onRetry: () -> Unit,
    hasMore: Boolean,
    playbackState: PlaybackState,
    isFavorite: (String) -> Boolean,
    onBackClick: () -> Unit,
    onTrackClick: (Track, Int) -> Unit,
    onFavoriteToggle: (Track) -> Unit,
    onLoadMore: () -> Unit,
    onAddToQueue: (Track) -> Unit,
    onPlayNextTrack: (Track) -> Unit = {},
    onAddToPlaylist: (Track) -> Unit,
    sourceActions: TrackSourceActions? = null,
    modifier: Modifier = Modifier
) {
    val scheme = LocalBackgroundScheme.current

    SonoraBackground(modifier = modifier.fillMaxSize(), coverUrl = tracks.firstOrNull()?.coverUrl) {
        when {
            isLoading && tracks.isEmpty() -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    GlassTopBar(title = title, onBack = onBackClick, glass = false)
                    Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = scheme.accent)
                    }
                }
            }

            errorMessage != null && tracks.isEmpty() -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    GlassTopBar(title = title, onBack = onBackClick, glass = false)
                    CollectionEmptyState(
                        icon = Icons.Default.MusicNote,
                        title = stringResource(R.string.collection_error_title),
                        message = errorMessage,
                        retryLabel = stringResource(R.string.yt_detail_retry),
                        onRetry = onRetry,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = LocalBottomChromeInset.current + 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    item {
                        GlassTopBar(
                            title = title,
                            onBack = onBackClick,
                            glass = false,
                            showTitle = true
                        )
                    }

                    itemsIndexed(tracks, key = { index, track -> "${track.id}_$index" }) { index, track ->
                        val isCurrent = playbackState.currentTrack?.id == track.id
                        TrackItem(
                            track = track,
                            isPlaying = isCurrent && playbackState.isPlaying,
                            isCurrentTrack = isCurrent,
                            isFavorite = isFavorite(track.id),
                            onTrackClick = { onTrackClick(track, index) },
                            onFavoriteClick = { onFavoriteToggle(track) },
                            onAddToQueue = { onAddToQueue(track) },
                            onPlayNextTrack = { onPlayNextTrack(track) },
                            onAddToPlaylist = { onAddToPlaylist(track) },
                            sourceActions = sourceActions,
                            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs)
                        )
                    }

                    if (hasMore) {
                        item {
                            if (errorMessage != null) {
                                CollectionEmptyState(
                                    icon = Icons.Default.MusicNote,
                                    title = stringResource(R.string.collection_error_title),
                                    message = errorMessage,
                                    retryLabel = stringResource(R.string.yt_detail_retry),
                                    onRetry = onLoadMore,
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(64.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(color = scheme.accent)
                                }
                                LaunchedEffect(tracks.size) { onLoadMore() }
                            }
                        }
                    }
                }
            }
        }
    }
}
