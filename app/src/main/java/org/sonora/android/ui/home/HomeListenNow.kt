package org.sonora.android.ui.home

import org.sonora.android.ui.theme.motionItem
import org.sonora.android.ui.theme.LocalMotionPreferences
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.api.YouTubeItem
import org.sonora.android.data.Mix
import org.sonora.android.ui.components.ArtistLinks
import org.sonora.android.ui.components.LocalTrackContextMenu
import org.sonora.android.ui.components.TrackAnchor
import org.sonora.android.ui.player.v2.rememberArtworkGradient
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.pressScale

/** One card of "Scelte per te": one of the listener's mixes, or a playlist/album from YouTube Music. */
internal sealed interface TopPick {
    val key: String
    data class MixPick(val mix: Mix) : TopPick {
        override val key: String get() = "mix_${mix.id}"
    }
    data class YtPick(val item: YouTubeItem) : TopPick {
        override val key: String get() = when (item) {
            is YouTubeItem.AlbumItem -> "yt_album_${item.album.detailId ?: item.album.title}"
            is YouTubeItem.PlaylistItem -> "yt_pl_${item.playlist.detailId ?: item.playlist.title}"
            is YouTubeItem.ArtistItem -> "yt_artist_${item.artist.artistKey}"
            is YouTubeItem.Song -> "yt_song_${item.track.id}"
        }
    }
}

/**
 * Apple Music's large title: "Home" at 34sp, the account on the right. It fades and lifts as the
 * list scrolls, like the large title collapsing into the navigation bar.
 */
@Composable
internal fun HomeLargeTitle(
    collapse: Float,
    avatarUrl: String?,
    onAccountClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = LocalBackgroundScheme.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = HomeDimens.Gutter, end = HomeDimens.Gutter, top = 12.dp)
            .graphicsLayer {
                alpha = (1f - collapse * 1.15f).coerceIn(0f, 1f)
                translationY = -collapse * 16f
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.home_title),
            style = MaterialTheme.typography.headlineLarge.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 34.sp,
                lineHeight = 41.sp,
                letterSpacing = (-0.4).sp
            ),
            color = scheme.onBackground,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() }
        )
        Box(
            modifier = Modifier
                .size(HomeDimens.Target)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onAccountClick),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(scheme.glassTint),
                contentAlignment = Alignment.Center
            ) {
                if (!avatarUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = avatarUrl,
                        contentDescription = stringResource(R.string.home_account_content_description),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = stringResource(R.string.home_account_content_description),
                        tint = scheme.onBackgroundSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

/**
 * The large title's small form: once the list has scrolled, "Home" sits centred at the top over a
 * fading scrim, so content never slides bare under the status bar.
 */
@Composable
internal fun HomeCompactTitle(collapse: Float, modifier: Modifier = Modifier) {
    if (collapse <= 0f) return
    val scheme = LocalBackgroundScheme.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = collapse }
            .background(
                Brush.verticalGradient(
                    0f to scheme.gradient.first(),
                    0.7f to scheme.gradient.first().copy(alpha = 0.92f),
                    1f to Color.Transparent
                )
            )
            .statusBarsPadding()
            .padding(top = 6.dp, bottom = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = stringResource(R.string.home_title),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 17.sp),
            color = scheme.onBackground
        )
    }
}

/** "Scelte per te": tall cards tinted by their artwork, the next one peeking in. */
@Composable
internal fun HomeTopPicks(
    picks: List<TopPick>,
    moodLabel: String?,
    onOpen: (TopPick) -> Unit,
    modifier: Modifier = Modifier
) {
    if (picks.isEmpty()) return
    val state = rememberLazyListState()
    val reduceMotion = LocalMotionPreferences.current.reduceMotion
    // A new mood's picks slide in from the start instead of keeping the old offset.
    val lastMood = remember { arrayOf(moodLabel) }
    LaunchedEffect(moodLabel) {
        if (lastMood[0] == moodLabel) return@LaunchedEffect
        lastMood[0] = moodLabel
        if (reduceMotion) state.scrollToItem(0) else state.animateScrollToItem(0)
    }
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val cardWidth = (maxWidth - HomeDimens.Gutter * 2) * 0.86f
        LazyRow(
            state = state,
            flingBehavior = rememberSnapFlingBehavior(state),
            contentPadding = PaddingValues(horizontal = HomeDimens.Gutter),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            items(picks, key = { it.key }) { pick ->
                TopPickCard(pick, moodLabel, onClick = { onOpen(pick) }, modifier = motionItem(reduceMotion).width(cardWidth))
            }
        }
    }
}

@Composable
private fun TopPickCard(pick: TopPick, moodLabel: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = LocalBackgroundScheme.current
    val interaction = remember { MutableInteractionSource() }
    val (eyebrow, title, subtitle, art) = when (pick) {
        is TopPick.MixPick -> Quad(
            stringResource(R.string.home_pick_your_mix),
            pick.mix.name,
            pick.mix.tracks.take(3).joinToString(", ") { it.artist }.ifBlank { null },
            pick.mix.displayCoverUrl
        )
        is TopPick.YtPick -> {
            // The kind, and the mood when one is picked: "PLAYLIST", "ALBUM · RELAX".
            fun label(kind: String) = listOfNotNull(kind, moodLabel).joinToString(" · ").uppercase()
            when (val item = pick.item) {
                is YouTubeItem.AlbumItem -> Quad(label(stringResource(R.string.search_top_kind_album)), item.album.title, item.album.artist, item.album.thumbnailUrl)
                is YouTubeItem.PlaylistItem -> Quad(label(stringResource(R.string.search_top_kind_playlist)), item.playlist.title, item.playlist.author, item.playlist.thumbnailUrl)
                is YouTubeItem.ArtistItem -> Quad(label(stringResource(R.string.search_top_kind_artist)), item.artist.name, null, item.artist.thumbnailUrl)
                is YouTubeItem.Song -> Quad(label(stringResource(R.string.home_pick_for_you)), item.track.title, item.track.artist, item.track.artworkUrl)
            }
        }
    }
    val gradient = rememberArtworkGradient(art, scheme.accent)
    val shape = RoundedCornerShape(28.dp)
    Column(
        modifier = modifier
            .pressScale(interaction)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(gradient.top, gradient.bottom)))
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(16.dp)
    ) {
        Text(
            text = eyebrow,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 0.8.sp),
            color = Color.White.copy(alpha = 0.78f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(10.dp))
        HomeArtwork(
            artworkUrl = art,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
            shape = RoundedCornerShape(16.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 23.sp),
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = subtitle.orEmpty(),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 18.sp),
            color = Color.White.copy(alpha = 0.72f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private data class Quad(val a: String, val b: String, val c: String?, val d: String?)

/** "Ascoltati di recente": the listening history as squares; the first resumes when nothing plays. */
@Composable
internal fun HomeRecent(
    tracks: List<Track>,
    showResume: Boolean,
    currentTrackId: String?,
    isPlaying: Boolean,
    onTrackClick: (Track) -> Unit,
    modifier: Modifier = Modifier
) {
    if (tracks.isEmpty()) return
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = HomeDimens.Gutter),
        horizontalArrangement = Arrangement.spacedBy(HomeDimens.GridGap)
    ) {
        items(tracks.size, key = { "recent_${tracks[it].id}" }) { index ->
            val track = tracks[index]
            RecentTile(
                track = track,
                resume = showResume && index == 0,
                isCurrent = track.id == currentTrackId,
                isPlaying = isPlaying,
                onClick = { onTrackClick(track) }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentTile(track: Track, resume: Boolean, isCurrent: Boolean, isPlaying: Boolean, onClick: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    val interaction = remember { MutableInteractionSource() }
    val anchor = remember { TrackAnchor() }
    val contextMenu = LocalTrackContextMenu.current
    Column(
        modifier = Modifier
            .width(RECENT_SIDE)
            .pressScale(interaction)
            .onGloballyPositioned { if (it.isAttached) anchor.rect = it.boundsInWindow() }
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
                onLongClick = { if (contextMenu != null && anchor.rect != Rect.Zero) contextMenu.open(track, anchor.rect) }
            )
    ) {
        Box {
            HomeArtwork(
                artworkUrl = track.artworkUrl,
                modifier = Modifier.size(RECENT_SIDE),
                shape = RoundedCornerShape(16.dp)
            )
            when {
                isCurrent -> {
                    val playingDescription = stringResource(
                        if (isPlaying) R.string.home_playing_content_description else R.string.home_paused_label
                    )
                    org.sonora.android.ui.components.AnimatedPlayingBars(
                        isPlaying = isPlaying,
                        barColor = scheme.accent,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(5.dp)
                            .size(16.dp)
                            .semantics { contentDescription = playingDescription }
                    )
                }
                resume -> Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(start = 6.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(2.dp))
                    Text(
                        text = stringResource(R.string.home_resume_label),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 11.sp),
                        color = Color.White,
                        maxLines = 1
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = track.title,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp),
            color = scheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        ArtistLinks(
            track = track,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 17.sp),
            color = scheme.onBackgroundSecondary
        )
    }
}

private val RECENT_SIDE = 148.dp

/** "Fatti per te": every mix as a large square, two per row, no sideways scrolling. */
@Composable
internal fun HomeMadeForYou(
    mixes: List<Mix>,
    onMixClick: (Mix) -> Unit,
    modifier: Modifier = Modifier
) {
    if (mixes.isEmpty()) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = HomeDimens.Gutter),
        verticalArrangement = Arrangement.spacedBy(HomeDimens.GridGap)
    ) {
        mixes.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(HomeDimens.GridGap)) {
                row.forEach { mix -> MixTile(mix, onClick = { onMixClick(mix) }, modifier = Modifier.weight(1f)) }
                if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MixTile(mix: Mix, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .pressScale(interaction)
            .clip(shape)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
    ) {
        HomeArtwork(artworkUrl = mix.displayCoverUrl, modifier = Modifier.fillMaxSize(), shape = shape)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.72f)))
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(12.dp)
        ) {
            Text(
                text = mix.name,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 20.sp),
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(R.string.home_mix_tracks, mix.displayTrackCount),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                color = Color.White.copy(alpha = 0.75f),
                maxLines = 1
            )
        }
    }
}

/** "Brani per te": plain rows with hairline separators, as Apple Music lists songs; five, or ten. */
@Composable
internal fun HomeSongList(
    tracks: List<Track>,
    currentTrackId: String?,
    isPlaying: Boolean,
    onTrackClick: (Track) -> Unit,
    modifier: Modifier = Modifier
) {
    if (tracks.isEmpty()) return
    val scheme = LocalBackgroundScheme.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    val shown = if (expanded) tracks.take(SONGS_MAX) else tracks.take(SONGS_FIRST)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = HomeDimens.Gutter)
    ) {
        shown.forEachIndexed { index, track ->
            SongRow(track, track.id == currentTrackId, isPlaying) { onTrackClick(track) }
            if (index < shown.lastIndex) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = scheme.onBackground.copy(alpha = 0.12f),
                    modifier = Modifier.padding(start = HomeDimens.ChartArt + 12.dp)
                )
            }
        }
        if (tracks.size > SONGS_FIRST) {
            Text(
                text = stringResource(if (expanded) R.string.home_show_less else R.string.home_show_more),
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
                color = scheme.accent,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .heightIn(min = HomeDimens.Target)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button
                    ) { expanded = !expanded }
                    .padding(vertical = 14.dp)
            )
        }
    }
}

private const val SONGS_FIRST = 5
private const val SONGS_MAX = 10
