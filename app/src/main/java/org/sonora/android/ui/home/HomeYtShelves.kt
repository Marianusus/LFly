package org.sonora.android.ui.home

import org.sonora.android.ui.theme.MotionTokens
import org.sonora.android.ui.theme.MotionSpecs
import org.sonora.android.ui.theme.Durations
import org.sonora.android.ui.haptics.rememberLFlyHaptics
import org.sonora.android.ui.haptics.Haptic
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.getValue
import androidx.compose.foundation.LocalIndication
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.sonora.android.R
import org.sonora.android.api.HomeMood
import org.sonora.android.api.HomeShelfYt
import org.sonora.android.api.Track
import org.sonora.android.api.YouTubeAlbum
import org.sonora.android.api.YouTubeArtist
import org.sonora.android.api.YouTubeItem
import org.sonora.android.api.YouTubePlaylist
import org.sonora.android.ui.components.ArtistLinks
import org.sonora.android.ui.components.LocalTrackContextMenu
import org.sonora.android.ui.components.TrackAnchor
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.pressScale

/** What a YouTube Music card opens. */
internal class HomeYtActions(
    val onTrackClick: (Track) -> Unit,
    val onArtistClick: (YouTubeArtist) -> Unit,
    val onAlbumClick: (YouTubeAlbum) -> Unit,
    val onPlaylistClick: (YouTubePlaylist) -> Unit,
)

/** YouTube Music's mood chips, as on its home: "Tutto" first, a second tap goes back to it. */
@Composable
internal fun HomeMoodChips(
    moods: List<HomeMood>,
    selected: HomeMood?,
    onSelect: (HomeMood?) -> Unit,
    modifier: Modifier = Modifier
) {
    if (moods.isEmpty()) return
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = HomeDimens.Gutter),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "mood_all") {
            MoodChip(stringResource(R.string.home_mood_all), selected == null) { onSelect(null) }
        }
        items(moods, key = { "mood_${it.title}" }) { mood ->
            MoodChip(mood.title, selected == mood) { onSelect(mood) }
        }
    }
}

@Composable
private fun MoodChip(title: String, isSelected: Boolean, onClick: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    // The glass stays put; the selected fill fades over it (never re-render the glass per frame).
    val fill = animateFloatAsState(
        targetValue = if (isSelected) 1f else 0f,
        animationSpec = MotionSpecs.enter(Durations.MICRO),
        label = "moodChipFill"
    )
    val textColor by animateColorAsState(
        targetValue = if (isSelected) homeOnColor(scheme.onBackground) else scheme.onBackground,
        animationSpec = MotionSpecs.enter(Durations.MICRO),
        label = "moodChipText"
    )
    val fillColor = scheme.onBackground
    val interaction = remember { MutableInteractionSource() }
    val haptics = rememberLFlyHaptics()
    Box(
        modifier = Modifier
            .heightIn(min = 36.dp)
            .pressScale(interaction, MotionTokens.CONTROL_PRESS_SCALE)
            .homeLiquidGlass(RoundedCornerShape(50), scheme.glassTint)
            .drawBehind {
                val a = fill.value
                if (a > 0f) drawRoundRect(fillColor.copy(alpha = a), cornerRadius = CornerRadius(size.height / 2f))
            }
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Tab,
                onClick = {
                    haptics.play(Haptic.Select)
                    onClick()
                }
            )
            .semantics { selected = isSelected }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
            color = textColor,
            maxLines = 1
        )
    }
}

/** One shelf of YouTube Music's home: song rows in pages of four, or a rail of cards. */
@Composable
internal fun HomeYtShelf(
    shelf: HomeShelfYt,
    currentTrackId: String?,
    isPlaying: Boolean,
    actions: HomeYtActions,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        HomeSectionHeader(title = shelf.title, subtitle = shelf.strapline)
        Spacer(modifier = Modifier.height(HomeDimens.HeaderGap))
        if (shelf.isSongList) {
            SongPages(shelf, currentTrackId, isPlaying, actions)
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = HomeDimens.Gutter),
                horizontalArrangement = Arrangement.spacedBy(HomeDimens.GridGap)
            ) {
                items(shelf.items, key = { itemKey(it) }) { item ->
                    when (item) {
                        is YouTubeItem.Song -> HomeTrackCard(
                            track = item.track,
                            isCurrent = currentTrackId == item.track.id,
                            isPlaying = isPlaying,
                            onClick = { actions.onTrackClick(item.track) }
                        )
                        else -> HomeYtCard(item, actions)
                    }
                }
            }
        }
    }
}

private fun itemKey(item: YouTubeItem): String = when (item) {
    is YouTubeItem.Song -> "s_${item.track.id}"
    is YouTubeItem.ArtistItem -> "a_${item.artist.artistKey}"
    is YouTubeItem.AlbumItem -> "l_${item.album.detailId ?: item.album.title}"
    is YouTubeItem.PlaylistItem -> "p_${item.playlist.detailId ?: item.playlist.title}"
}

/** Like YouTube Music's "Scelte rapide": columns of four rows, the next one peeking in. */
@Composable
private fun SongPages(shelf: HomeShelfYt, currentTrackId: String?, isPlaying: Boolean, actions: HomeYtActions) {
    val pages = remember(shelf) { shelf.items.filterIsInstance<YouTubeItem.Song>().map { it.track }.chunked(4) }
    val state = rememberLazyListState()
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val pageWidth = maxWidth - HomeDimens.Gutter * 2 - 28.dp
        LazyRow(
            state = state,
            flingBehavior = rememberSnapFlingBehavior(state),
            contentPadding = PaddingValues(horizontal = HomeDimens.Gutter),
            horizontalArrangement = Arrangement.spacedBy(HomeDimens.GridGap)
        ) {
            items(pages.size, key = { "page_$it" }) { index ->
                Column(
                    modifier = Modifier.width(pageWidth),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    pages[index].forEach { track ->
                        SongRow(track, currentTrackId == track.id, isPlaying) { actions.onTrackClick(track) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SongRow(track: Track, isCurrent: Boolean, isPlaying: Boolean, onClick: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    val interaction = remember { MutableInteractionSource() }
    val anchor = remember { TrackAnchor() }
    val contextMenu = LocalTrackContextMenu.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = HomeDimens.ChartArt + 8.dp)
            .pressScale(interaction)
            .onGloballyPositioned { if (it.isAttached) anchor.rect = it.boundsInWindow() }
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
                onLongClick = {
                    if (contextMenu != null && anchor.rect != Rect.Zero) contextMenu.open(track, anchor.rect)
                }
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            HomeArtwork(
                artworkUrl = track.artworkUrl,
                modifier = Modifier.size(HomeDimens.ChartArt),
                shape = RoundedCornerShape(12.dp)
            )
            if (isCurrent) {
                Box(
                    modifier = Modifier
                        .size(HomeDimens.ChartArt)
                        .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    val playingDescription = stringResource(
                        if (isPlaying) R.string.home_playing_content_description else R.string.home_paused_label
                    )
                    org.sonora.android.ui.components.AnimatedPlayingBars(
                        isPlaying = isPlaying,
                        barColor = scheme.accent,
                        modifier = Modifier.semantics { contentDescription = playingDescription }
                    )
                }
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
                color = if (isCurrent) scheme.accent else scheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            ArtistLinks(
                track = track,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                color = scheme.onBackgroundSecondary
            )
        }
    }
}

/** An album, a playlist or an artist (round) card that opens its page. */
@Composable
private fun HomeYtCard(item: YouTubeItem, actions: HomeYtActions) {
    val scheme = LocalBackgroundScheme.current
    val interaction = remember { MutableInteractionSource() }
    val round = item is YouTubeItem.ArtistItem
    val (title, subtitle, image) = when (item) {
        is YouTubeItem.ArtistItem -> Triple(item.artist.name, stringResource(R.string.search_top_kind_artist), item.artist.thumbnailUrl)
        is YouTubeItem.AlbumItem -> Triple(item.album.title, item.album.artist.orEmpty(), item.album.thumbnailUrl)
        is YouTubeItem.PlaylistItem -> Triple(item.playlist.title, item.playlist.author.orEmpty(), item.playlist.thumbnailUrl)
        is YouTubeItem.Song -> Triple(item.track.title, item.track.artist, item.track.artworkUrl)
    }
    val open = {
        when (item) {
            is YouTubeItem.ArtistItem -> actions.onArtistClick(item.artist)
            is YouTubeItem.AlbumItem -> actions.onAlbumClick(item.album)
            is YouTubeItem.PlaylistItem -> actions.onPlaylistClick(item.playlist)
            is YouTubeItem.Song -> actions.onTrackClick(item.track)
        }
    }
    Column(
        modifier = Modifier
            .width(HomeDimens.RailCardWidth)
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = open),
        horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start
    ) {
        HomeArtwork(
            artworkUrl = image,
            modifier = Modifier.size(HomeDimens.RailCardWidth),
            shape = if (round) CircleShape else RoundedCornerShape(HomeDimens.CardRadius)
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 19.sp),
            color = scheme.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (subtitle.isNotBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp),
                color = scheme.onBackgroundSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
