package org.sonora.android.ui

import org.sonora.android.ui.components.SongMenuItems
import org.sonora.android.ui.components.LFlyMenuItem
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import org.sonora.android.R
import org.sonora.android.api.Album
import org.sonora.android.api.Artist
import org.sonora.android.api.Track
import org.sonora.android.playback.PlaybackState
import org.sonora.android.ui.collection.CollectionHero
import org.sonora.android.ui.collection.CollectionSectionHeader
import org.sonora.android.ui.collection.CollectionTopBar
import org.sonora.android.ui.collection.CollectionTrackRow
import org.sonora.android.ui.collection.SleeveArtwork
import org.sonora.android.ui.components.DownloadMenuEntry
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.components.SourceSwitchMenuItems
import org.sonora.android.ui.components.TrackSourceActions
import org.sonora.android.ui.components.shimmer
import org.sonora.android.ui.home.homeLiquidGlass
import org.sonora.android.ui.theme.GlassPlaceholder
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.Radius
import org.sonora.android.ui.theme.SonoraBackground
import org.sonora.android.ui.theme.Spacing
import org.sonora.android.ui.theme.pressScale
import java.text.NumberFormat
import java.util.Locale

/** How many popular tracks the artist page shows before the "Mostra tutti" toggle. */
private const val TOP_TRACKS_PREVIEW = 5

/**
 * Artist page, laid out like the library collection pages (sleeve hero, collapsing top bar,
 * numbered track rows) and drawn with the same real Liquid Glass surfaces as the library.
 */
@Composable
fun ArtistDetailScreen(
    artist: Artist?,
    topTracks: List<Track>,
    albums: List<Album>,
    isLoading: Boolean,
    errorMessage: String?,
    playbackState: PlaybackState,
    isFavorite: (String) -> Boolean,
    onBackClick: () -> Unit,
    onTrackClick: (Track) -> Unit,
    onFavoriteToggle: (Track) -> Unit,
    onPlayAllTracks: () -> Unit,
    onShuffleTracks: () -> Unit,
    onAlbumClick: (String) -> Unit,
    onRetry: () -> Unit,
    onAddToQueue: ((Track) -> Unit)? = null,
    onPlayNextTrack: ((Track) -> Unit)? = null,
    onAddToPlaylist: ((Track) -> Unit)? = null,
    sourceActions: TrackSourceActions? = null,
    modifier: Modifier = Modifier
) {
    SonoraBackground(
        modifier = modifier.fillMaxSize(),
        coverUrl = artist?.pictureUrl
    ) {
        when {
            isLoading && artist == null -> {
                ArtistLoadingSkeleton()
            }

            errorMessage != null && artist == null -> {
                ArtistMessageState(
                    icon = Icons.Default.Person,
                    title = stringResource(R.string.artist_failed_to_load_title),
                    message = errorMessage,
                    onRetry = onRetry
                )
            }

            artist != null -> {
                ArtistPage(
                    artist = artist,
                    topTracks = topTracks,
                    albums = albums,
                    playbackState = playbackState,
                    isFavorite = isFavorite,
                    onBackClick = onBackClick,
                    onTrackClick = onTrackClick,
                    onFavoriteToggle = onFavoriteToggle,
                    onPlayAllTracks = onPlayAllTracks,
                    onShuffleTracks = onShuffleTracks,
                    onAlbumClick = onAlbumClick,
                    onAddToQueue = onAddToQueue,
                    onPlayNextTrack = onPlayNextTrack,
                    onAddToPlaylist = onAddToPlaylist,
                    sourceActions = sourceActions,
                )
            }

            else -> {
                ArtistMessageState(
                    icon = Icons.Default.Person,
                    title = stringResource(R.string.artist_not_available_title),
                    message = stringResource(R.string.artist_not_available_message),
                    onRetry = onRetry
                )
            }
        }
    }
}

@Composable
private fun ArtistPage(
    artist: Artist,
    topTracks: List<Track>,
    albums: List<Album>,
    playbackState: PlaybackState,
    isFavorite: (String) -> Boolean,
    onBackClick: () -> Unit,
    onTrackClick: (Track) -> Unit,
    onFavoriteToggle: (Track) -> Unit,
    onPlayAllTracks: () -> Unit,
    onShuffleTracks: () -> Unit,
    onAlbumClick: (String) -> Unit,
    onAddToQueue: ((Track) -> Unit)?,
    onPlayNextTrack: ((Track) -> Unit)?,
    onAddToPlaylist: ((Track) -> Unit)?,
    sourceActions: TrackSourceActions?,
) {
    val scheme = LocalBackgroundScheme.current
    val listState = rememberLazyListState()
    var showAllTracks by rememberSaveable(artist.id) { mutableStateOf(false) }
    val collapsed by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 120
        }
    }
    val shownTracks = if (showAllTracks) topTracks else topTracks.take(TOP_TRACKS_PREVIEW)
    val currentTrackId = playbackState.currentTrack?.id
    val subtitle = artistSubtitle(artist).takeIf { it.isNotBlank() }

    Column(modifier = Modifier.fillMaxSize()) {
        CollectionTopBar(
            title = artist.name,
            collapsed = collapsed,
            onBack = onBackClick,
        )

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(bottom = LocalBottomChromeInset.current + Spacing.xl),
        ) {
            item(key = "hero", contentType = "hero") {
                CollectionHero(
                    title = artist.name,
                    subtitle = subtitle,
                    metadata = null,
                    hasTracks = topTracks.isNotEmpty(),
                    onPlay = onPlayAllTracks,
                    onShuffle = onShuffleTracks,
                    modifier = Modifier.padding(horizontal = Spacing.gutter, vertical = Spacing.sm),
                    artwork = { ArtistPortrait(artist = artist) },
                )
            }

            if (topTracks.isNotEmpty()) {
                item(key = "popular-header", contentType = "header") {
                    CollectionSectionHeader(
                        title = stringResource(R.string.artist_popular_tracks_count, topTracks.size),
                    )
                }

                itemsIndexed(
                    items = shownTracks,
                    key = { index, track -> "top_${index}_${track.id}" },
                    contentType = { _, _ -> "track" },
                ) { index, track ->
                    val isCurrent = track.id == currentTrackId
                    CollectionTrackRow(
                        track = track,
                        trackNumber = index + 1,
                        showArtwork = true,
                        showArtist = true,
                        isCurrent = isCurrent,
                        isPlaying = isCurrent && playbackState.isPlaying,
                        isFavorite = isFavorite(track.id),
                        onPlay = { onTrackClick(track) },
                        onFavoriteClick = { onFavoriteToggle(track) },
                        fallbackCoverUrl = artist.pictureUrl,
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
                        modifier = Modifier.padding(horizontal = Spacing.sm),
                    )
                }

                if (topTracks.size > TOP_TRACKS_PREVIEW) {
                    item(key = "popular-toggle", contentType = "toggle") {
                        ArtistTracksToggle(
                            expanded = showAllTracks,
                            total = topTracks.size,
                            onToggle = { showAllTracks = !showAllTracks },
                        )
                    }
                }
            }

            if (albums.isNotEmpty()) {
                item(key = "albums-header", contentType = "header") {
                    Spacer(modifier = Modifier.height(Spacing.md))
                    CollectionSectionHeader(title = stringResource(R.string.artist_albums_discography))
                }

                item(key = "albums-row", contentType = "albums") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = Spacing.gutter, vertical = Spacing.xs),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                    ) {
                        items(albums) { album ->
                            ArtistAlbumCard(
                                album = album,
                                onClick = { onAlbumClick(album.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Artist photo for the sleeve hero, with a person glyph when Deezer has no picture. */
@Composable
private fun BoxScope.ArtistPortrait(artist: Artist) {
    val scheme = LocalBackgroundScheme.current
    if (!artist.pictureUrl.isNullOrBlank()) {
        AsyncImage(
            model = artist.pictureUrl,
            contentDescription = artist.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        Icon(
            imageVector = Icons.Default.Person,
            contentDescription = null,
            tint = scheme.onBackgroundTertiary,
            modifier = Modifier
                .align(Alignment.Center)
                .size(84.dp),
        )
    }
}

/** Liquid Glass capsule that expands or collapses the popular tracks list. */
@Composable
private fun ArtistTracksToggle(
    expanded: Boolean,
    total: Int,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = LocalBackgroundScheme.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.gutter, vertical = Spacing.sm),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .homeLiquidGlass(RoundedCornerShape(50))
                .clickable(onClick = onToggle)
                .padding(horizontal = 16.dp, vertical = 9.dp),
        ) {
            Text(
                text = if (expanded) {
                    stringResource(R.string.artist_show_fewer_tracks)
                } else {
                    stringResource(R.string.artist_show_all_tracks, total)
                },
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = scheme.onBackground,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = scheme.onBackgroundSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun ArtistAlbumCard(
    album: Album,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = LocalBackgroundScheme.current
    val interaction = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .width(150.dp)
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    ) {
        SleeveArtwork(size = 150.dp, shape = RoundedCornerShape(Radius.Small)) {
            if (!album.coverUrl.isNullOrBlank()) {
                AsyncImage(
                    model = album.coverUrl,
                    contentDescription = album.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Album,
                    contentDescription = null,
                    tint = scheme.onBackgroundTertiary,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(44.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(Spacing.sm))

        Text(
            text = album.title,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp
            ),
            color = scheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        val year = album.releaseDate?.take(4)
        val tracksLabel = if (album.trackCount > 0) {
            pluralStringResource(R.plurals.artist_track_count, album.trackCount, album.trackCount)
        } else {
            ""
        }
        val subtitle = when {
            !year.isNullOrBlank() && tracksLabel.isNotEmpty() ->
                stringResource(R.string.artist_album_year_tracks_separator, year, tracksLabel)
            !year.isNullOrBlank() -> year
            else -> tracksLabel
        }

        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                color = scheme.onBackgroundSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ArtistLoadingSkeleton() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = Spacing.gutter)
            .padding(top = Spacing.lg, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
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

@Composable
private fun ArtistMessageState(
    icon: ImageVector,
    title: String,
    message: String,
    onRetry: () -> Unit
) {
    val scheme = LocalBackgroundScheme.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(Spacing.xl),
        contentAlignment = Alignment.Center
    ) {
        GlassPlaceholder {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = scheme.onBackgroundTertiary,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(44.dp)
            )
            Spacer(modifier = Modifier.height(Spacing.sm))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = scheme.onBackground,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(Spacing.xs))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onBackgroundSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(Spacing.lg))
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(
                    containerColor = scheme.accent,
                    contentColor = if (scheme.isLight) Color.White else Color.Black
                ),
                shape = RoundedCornerShape(Radius.Medium),
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(Spacing.xs))
                Text(text = stringResource(R.string.artist_action_retry), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun artistSubtitle(artist: Artist): String {
    val fanFormatted = formatFans(artist.nbFan)
    val fansLabel = if (artist.nbFan > 0) {
        stringResource(R.string.artist_monthly_listeners, fanFormatted)
    } else {
        ""
    }
    val albumsLabel = if (artist.nbAlbum > 0) {
        pluralStringResource(R.plurals.artist_albums_count, artist.nbAlbum, artist.nbAlbum)
    } else {
        ""
    }
    return when {
        fansLabel.isNotEmpty() && albumsLabel.isNotEmpty() ->
            stringResource(R.string.artist_subtitle_separator, fansLabel, albumsLabel)
        fansLabel.isNotEmpty() -> fansLabel
        else -> albumsLabel
    }
}

private fun formatFans(fans: Int): String {
    return when {
        fans >= 1_000_000 -> String.format(Locale.US, "%.1fM", fans / 1_000_000.0)
        fans >= 1_000 -> String.format(Locale.US, "%.1fK", fans / 1_000.0)
        fans > 0 -> NumberFormat.getNumberInstance(Locale.US).format(fans)
        else -> "0"
    }
}
