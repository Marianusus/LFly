package org.sonora.android.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.core.tween
import org.sonora.android.ui.components.SongMenuItems
import org.sonora.android.ui.components.LFlyMenuItem
import org.sonora.android.ui.components.LFlyDropdownMenu
import org.sonora.android.ui.haptics.rememberLFlyHaptics
import org.sonora.android.ui.haptics.Haptic
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.api.YouTubeAlbum
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.components.LocalTrackContextMenu
import org.sonora.android.ui.components.TrackAnchor
import org.sonora.android.ui.components.TrackSourceActions
import org.sonora.android.ui.components.asImageUrlOrNull
import org.sonora.android.ui.player.v2.rememberArtworkGradient
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.SonoraOpaqueSurfaceCard
import org.sonora.android.ui.theme.pressScale

/*
 * Artist page modelled on Apple Music (iOS 26/27):
 *  - the photo fills a square hero and melts into a page colour taken from the photo itself,
 *    so every artist gets their own page instead of the app accent;
 *  - name, audience, then two equal capsules (Play prominent, Shuffle quiet) and a star;
 *  - a "latest release" box, Top Songs as a paged grid of 4-row columns, plain cover rows.
 * Per the HIG, nothing in the content layer is glass: surfaces are flat tints of the page colour.
 */

private val Gutter = 20.dp
private val TextPrimary = Color.White
private val TextSecondary = Color.White.copy(alpha = 0.72f)
private val TextTertiary = Color.White.copy(alpha = 0.50f)
private val QuietFill = Color.White.copy(alpha = 0.14f)
private val CardFill = Color.White.copy(alpha = 0.08f)
private val Hairline = Color.White.copy(alpha = 0.10f)
private const val SONGS_PER_COLUMN = 4

/**
 * Page colour: the photo's own hue, kept saturated (greys stay grey) and lowered in brightness
 * until white body text keeps at least 8:1 contrast (relative luminance <= 0.08). Darkening
 * toward black instead would turn every artist into the same muddy brown.
 */
private fun artistPageColor(sample: Color): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(sample.toArgb(), hsv)
    val saturation = if (hsv[1] < 0.08f) hsv[1] else hsv[1].coerceIn(0.45f, 0.85f)
    var value = hsv[2].coerceAtMost(0.60f)
    var color: Color
    do {
        color = Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], saturation, value)))
        value -= 0.03f
    } while (color.luminance() > 0.08f && value > 0.04f)
    return color
}

/** Newest entry among singles and albums (singles win ties: they are usually the fresher one). */
private fun latestRelease(singlesOrEps: List<YouTubeAlbum>, albums: List<YouTubeAlbum>): YouTubeAlbum? {
    val all = singlesOrEps + albums
    if (all.isEmpty()) return null
    val dated = all.filter { (it.releaseYear ?: it.year?.toIntOrNull()) != null }
    return dated.maxByOrNull { it.releaseYear ?: it.year!!.toInt() } ?: all.first()
}

@Composable
internal fun YouTubeArtistContent(
    headerTitle: String,
    headerSubtitle: String?,
    coverUrl: String?,
    tracks: List<Track>,
    albums: List<YouTubeAlbum>,
    singlesOrEps: List<YouTubeAlbum>,
    videos: List<Track>,
    currentTrackId: String?,
    isPlaying: Boolean,
    isFavorite: (String) -> Boolean,
    onBackClick: () -> Unit,
    onAlbumClick: (YouTubeAlbum) -> Unit,
    onTrackClick: (Track, Int) -> Unit,
    onVideoClick: (Track) -> Unit,
    onFavoriteToggle: (Track) -> Unit,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    isFollowing: Boolean?,
    onToggleFollow: (() -> Unit)?,
    onShowAllTracks: (() -> Unit)?,
    onAddToQueue: (Track) -> Unit,
    onPlayNextTrack: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    sourceActions: TrackSourceActions?,
) {
    val image = coverUrl.asImageUrlOrNull()
    val sampled = rememberArtworkGradient(image, LocalBackgroundScheme.current.accent)
    val pageColor by animateColorAsState(
        targetValue = remember(sampled) { artistPageColor(sampled.bottom) },
        animationSpec = tween(400),
        label = "artistPageColor"
    )
    val listState = rememberLazyListState()
    val collapsed by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 600 }
    }
    val latest = remember(singlesOrEps, albums) { latestRelease(singlesOrEps, albums) }
    org.sonora.android.ui.theme.WhiteSystemBars()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageColor)
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = LocalBottomChromeInset.current + 16.dp)
        ) {
            item(key = "hero", contentType = "hero") {
                ArtistHero(
                    title = headerTitle,
                    subtitle = headerSubtitle,
                    imageUrl = image,
                    pageColor = pageColor
                )
            }
            item(key = "actions", contentType = "actions") {
                ArtistActions(
                    hasTracks = tracks.isNotEmpty(),
                    isFollowing = isFollowing,
                    onToggleFollow = onToggleFollow,
                    onPlayAll = onPlayAll,
                    onShuffle = onShuffle
                )
            }

            if (latest != null) {
                item(key = "latest", contentType = "latest") {
                    LatestReleaseBox(album = latest, onClick = { onAlbumClick(latest) })
                }
            }

            if (tracks.isEmpty()) {
                item(key = "empty", contentType = "empty") {
                    Column(modifier = Modifier.padding(horizontal = Gutter, vertical = 32.dp)) {
                        Text(
                            text = stringResource(R.string.yt_detail_no_tracks),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.yt_detail_no_tracks_body),
                            fontSize = 15.sp,
                            color = TextSecondary
                        )
                    }
                }
            } else {
                item(key = "top-songs-title", contentType = "title") {
                    ArtistSectionTitle(
                        title = stringResource(R.string.yt_detail_popular_tracks),
                        onClick = onShowAllTracks
                    )
                }
                item(key = "top-songs", contentType = "songs") {
                    TopSongsGrid(
                        tracks = tracks,
                        artistName = headerTitle,
                        fallbackCoverUrl = image,
                        currentTrackId = currentTrackId,
                        isPlaying = isPlaying,
                        isFavorite = isFavorite,
                        onTrackClick = onTrackClick,
                        onFavoriteToggle = onFavoriteToggle,
                        onAddToQueue = onAddToQueue,
                        onPlayNextTrack = onPlayNextTrack,
                        onAddToPlaylist = onAddToPlaylist,
                        sourceActions = sourceActions
                    )
                }
            }

            if (albums.isNotEmpty()) {
                item(key = "albums-title", contentType = "title") {
                    ArtistSectionTitle(title = stringResource(R.string.yt_detail_albums))
                }
                item(key = "albums", contentType = "covers") {
                    CoverRow(albums = albums, onAlbumClick = onAlbumClick)
                }
            }

            if (singlesOrEps.isNotEmpty()) {
                item(key = "singles-title", contentType = "title") {
                    ArtistSectionTitle(title = stringResource(R.string.yt_detail_singles_eps))
                }
                item(key = "singles", contentType = "covers") {
                    CoverRow(albums = singlesOrEps, onAlbumClick = onAlbumClick)
                }
            }

            if (videos.isNotEmpty()) {
                item(key = "videos-title", contentType = "title") {
                    ArtistSectionTitle(title = stringResource(R.string.yt_detail_videos))
                }
                item(key = "videos", contentType = "videos") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = Gutter),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        itemsIndexed(videos, key = { index, t -> "${t.id}_$index" }) { _, video ->
                            MediaTile(
                                title = video.title,
                                subtitle = video.artist.takeIf {
                                    it.isNotBlank() && !it.trim().equals(headerTitle.trim(), ignoreCase = true)
                                },
                                imageUrl = video.coverUrl,
                                width = 264.dp,
                                aspect = 16f / 9f,
                                onClick = { onVideoClick(video) }
                            )
                        }
                    }
                }
            }
        }

        ArtistTopBar(
            title = headerTitle,
            collapsed = collapsed,
            barColor = pageColor,
            onBack = onBackClick,
            modifier = Modifier.align(Alignment.TopCenter)
        )
    }
}

/** Square photo that dissolves into the page colour, with the name set on its lower edge. */
@Composable
private fun ArtistHero(
    title: String,
    subtitle: String?,
    imageUrl: String?,
    pageColor: Color
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
    ) {
        if (imageUrl != null) {
            AsyncImage(
                model = imageUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                tint = TextTertiary,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(96.dp)
            )
        }
        // Status bar legibility over bright photos.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.35f), Color.Transparent)))
        )
        // The photo melts into the page: no seam, no hard dark band.
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.45f to Color.Transparent,
                        0.78f to pageColor.copy(alpha = 0.70f),
                        1f to pageColor
                    )
                )
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = Gutter)
                .padding(bottom = 4.dp)
        ) {
            Text(
                text = title,
                fontSize = 34.sp,
                lineHeight = 38.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                color = TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    fontSize = 15.sp,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Play and Shuffle are the same size (a coherent pair, HIG › Buttons: style, not size, marks the
 * preferred one): Play is the single prominent button, Shuffle the quiet one. Follow is a star.
 */
@Composable
private fun ArtistActions(
    hasTracks: Boolean,
    isFollowing: Boolean?,
    onToggleFollow: (() -> Unit)?,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit
) {
    val feel = rememberLFlyHaptics()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Gutter, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ActionCapsule(
            label = stringResource(R.string.yt_detail_play),
            icon = Icons.Default.PlayArrow,
            prominent = true,
            enabled = hasTracks,
            onClick = { feel.play(Haptic.Play); onPlayAll() },
            modifier = Modifier.weight(1f)
        )
        ActionCapsule(
            label = stringResource(R.string.yt_detail_shuffle),
            icon = Icons.Default.Shuffle,
            prominent = false,
            enabled = hasTracks,
            onClick = { feel.play(Haptic.Play); onShuffle() },
            modifier = Modifier.weight(1f)
        )
        if (isFollowing != null && onToggleFollow != null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(50.dp)
                    .clip(CircleShape)
                    .background(QuietFill)
                    .clickable(role = Role.Button) {
                        feel.play(if (isFollowing) Haptic.ToggleOff else Haptic.ToggleOn)
                        onToggleFollow()
                    }
            ) {
                Icon(
                    imageVector = if (isFollowing) Icons.Default.Star else Icons.Default.StarBorder,
                    contentDescription = stringResource(
                        if (isFollowing) R.string.yt_detail_following else R.string.yt_detail_follow
                    ),
                    tint = TextPrimary,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

@Composable
private fun ActionCapsule(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    prominent: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val content = if (prominent) Color.Black else TextPrimary
    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .height(50.dp)
            .pressScale(interaction)
            .clip(RoundedCornerShape(50))
            .background(if (prominent) Color.White else QuietFill)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = content, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(6.dp))
        Text(text = label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = content, maxLines = 1)
    }
}

/** The release the artist would pin: its own box, ahead of the songs. */
@Composable
private fun LatestReleaseBox(album: YouTubeAlbum, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Gutter)
            .padding(bottom = 8.dp)
            .pressScale(interaction)
            .clip(RoundedCornerShape(16.dp))
            .background(CardFill)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(12.dp)
    ) {
        Cover(url = album.thumbnailUrl, size = 84.dp, corner = 8.dp)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.yt_detail_latest_release).uppercase(),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp,
                color = TextTertiary
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = album.title,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            albumSubtitle(album)?.let {
                Spacer(Modifier.height(2.dp))
                Text(text = it, fontSize = 13.sp, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = TextTertiary,
            modifier = Modifier.size(22.dp)
        )
    }
}

/** Section title; with [onClick] it reads "Title ›" and opens the full list, like Apple Music. */
@Composable
private fun ArtistSectionTitle(title: String, onClick: (() -> Unit)? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(start = Gutter, end = Gutter, top = 24.dp, bottom = 10.dp)
            .then(
                if (onClick != null) Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = onClick)
                else Modifier
            )
    ) {
        Text(
            text = title,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.2).sp,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (onClick != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = TextTertiary,
                modifier = Modifier.size(26.dp)
            )
        }
    }
}

/** Top Songs as Apple Music lays them out: columns of four rows that page horizontally. */
@Composable
private fun TopSongsGrid(
    tracks: List<Track>,
    artistName: String,
    fallbackCoverUrl: String?,
    currentTrackId: String?,
    isPlaying: Boolean,
    isFavorite: (String) -> Boolean,
    onTrackClick: (Track, Int) -> Unit,
    onFavoriteToggle: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onPlayNextTrack: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    sourceActions: TrackSourceActions?,
) {
    val columns = remember(tracks) { tracks.withIndex().toList().chunked(SONGS_PER_COLUMN) }
    val rowState = rememberLazyListState()
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // With more than one column the next one peeks in, so the paging is discoverable.
        val columnWidth: Dp = if (columns.size > 1) maxWidth - Gutter * 2 - 24.dp else maxWidth - Gutter * 2
        LazyRow(
            state = rowState,
            flingBehavior = rememberSnapFlingBehavior(lazyListState = rowState),
            contentPadding = PaddingValues(horizontal = Gutter),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            itemsIndexed(columns, key = { index, _ -> "col_$index" }) { _, column ->
                Column(modifier = Modifier.width(columnWidth)) {
                    column.forEachIndexed { rowIndex, (index, track) ->
                        val isCurrent = track.id == currentTrackId
                        TopSongRow(
                            track = track,
                            artistName = artistName,
                            fallbackCoverUrl = fallbackCoverUrl,
                            isCurrent = isCurrent,
                            isPlaying = isCurrent && isPlaying,
                            isFavorite = isFavorite(track.id),
                            showDivider = rowIndex < column.lastIndex,
                            onClick = { onTrackClick(track, index) },
                            onFavoriteToggle = { onFavoriteToggle(track) },
                            onAddToQueue = onAddToQueue,
                            onPlayNextTrack = onPlayNextTrack,
                            onAddToPlaylist = onAddToPlaylist,
                            sourceActions = sourceActions
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TopSongRow(
    track: Track,
    artistName: String,
    fallbackCoverUrl: String?,
    isCurrent: Boolean,
    isPlaying: Boolean,
    isFavorite: Boolean,
    showDivider: Boolean,
    onClick: () -> Unit,
    onFavoriteToggle: () -> Unit,
    onAddToQueue: (Track) -> Unit,
    onPlayNextTrack: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    sourceActions: TrackSourceActions?,
) {
    val scheme = LocalBackgroundScheme.current
    val contextMenu = LocalTrackContextMenu.current
    val anchor = remember { TrackAnchor() }
    var menuOpen by remember { mutableStateOf(false) }
    // The artist's own name on every row is noise: show the album, or a featured artist.
    val subtitle = remember(track, artistName) {
        val artist = track.artist.trim()
        when {
            artist.isNotBlank() && !artist.equals(artistName.trim(), ignoreCase = true) -> artist
            !track.album.isNullOrBlank() -> track.album
            else -> null
        }
    }

    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .onGloballyPositioned { if (it.isAttached) anchor.rect = it.boundsInWindow() }
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = {
                        if (contextMenu != null && anchor.rect != Rect.Zero) contextMenu.open(track, anchor.rect)
                        else menuOpen = true
                    }
                )
        ) {
            Box(contentAlignment = Alignment.Center) {
                Cover(url = track.coverUrl ?: fallbackCoverUrl, size = 48.dp, corner = 6.dp)
                if (isCurrent) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.45f))
                    )
                    val playingDescription = stringResource(R.string.artist_content_description_playing)
                    org.sonora.android.ui.components.AnimatedPlayingBars(
                        isPlaying = isPlaying,
                        barColor = if (isPlaying) Color.White else TextSecondary,
                        modifier = Modifier.semantics { contentDescription = playingDescription }
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    fontSize = 16.sp,
                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        fontSize = 13.sp,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Box {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { menuOpen = true }
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreHoriz,
                        contentDescription = stringResource(R.string.artist_content_description_more_options),
                        tint = TextSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                }
                LFlyDropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    shape = RoundedCornerShape(16.dp),
                    containerColor = SonoraOpaqueSurfaceCard,
                    border = androidx.compose.foundation.BorderStroke(1.dp, scheme.glassBorder)
                ) {
                    SongMenuItems(
                        track = track,
                        dismiss = { menuOpen = false },
                        onPlayNext = onPlayNextTrack,
                        onAddToQueue = onAddToQueue,
                        onAddToPlaylist = onAddToPlaylist,
                        sourceActions = sourceActions,
                        isFavorite = isFavorite,
                        onFavoriteToggle = { onFavoriteToggle() },
                    )
                }
            }
        }
        if (showDivider) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = Hairline,
                modifier = Modifier.padding(start = 60.dp)
            )
        }
    }
}

@Composable
private fun CoverRow(albums: List<YouTubeAlbum>, onAlbumClick: (YouTubeAlbum) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = Gutter),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        itemsIndexed(albums, key = { index, album -> "${album.detailId ?: album.title}_$index" }) { _, album ->
            MediaTile(
                title = album.title,
                subtitle = album.releaseYear?.toString() ?: album.year ?: album.type,
                imageUrl = album.thumbnailUrl,
                width = 152.dp,
                aspect = 1f,
                onClick = { onAlbumClick(album) }
            )
        }
    }
}

/** Plain cover + two lines: covers are content, so no card or glass behind them. */
@Composable
private fun MediaTile(
    title: String,
    subtitle: String?,
    imageUrl: String?,
    width: Dp,
    aspect: Float,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .width(width)
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspect)
                .clip(RoundedCornerShape(8.dp))
                .background(CardFill)
                .border(0.5.dp, Hairline, RoundedCornerShape(8.dp))
        ) {
            val url = imageUrl.asImageUrlOrNull()
            if (url != null) {
                AsyncImage(
                    model = url,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(Icons.Default.Album, contentDescription = null, tint = TextTertiary, modifier = Modifier.size(40.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = title,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                fontSize = 13.sp,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun Cover(url: String?, size: Dp, corner: Dp) {
    val image = url.asImageUrlOrNull()
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(CardFill)
    ) {
        if (image != null) {
            AsyncImage(
                model = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(Icons.Default.MusicNote, contentDescription = null, tint = TextTertiary, modifier = Modifier.size(size / 2))
        }
    }
}

/** Transparent over the photo; once the hero is gone it turns into a bar of the page colour. */
@Composable
private fun ArtistTopBar(
    title: String,
    collapsed: Boolean,
    barColor: Color,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val background by animateColorAsState(
        targetValue = if (collapsed) barColor else barColor.copy(alpha = 0f),
        animationSpec = tween(160),
        label = "artistTopBar"
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(background)
            .statusBarsPadding()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(if (collapsed) Color.Transparent else Color.Black.copy(alpha = 0.28f))
                .clickable(role = Role.Button, onClick = onBack)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.yt_detail_back),
                tint = Color.White,
                modifier = Modifier.size(22.dp)
            )
        }
        if (collapsed) {
            Text(
                text = title,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp)
            )
        }
    }
}
