package org.sonora.android.ui.variants.gemini

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.playback.PlaybackState
import org.sonora.android.playback.RepeatMode
import org.sonora.android.ui.components.DownloadMenuEntry
import org.sonora.android.ui.components.HeldTrackAction
import org.sonora.android.ui.components.HeldTrackMenuGroup
import org.sonora.android.ui.components.LFlyDropdownMenu
import org.sonora.android.ui.components.LFlyMenuItem
import org.sonora.android.ui.components.LFlyMenuSeparator
import org.sonora.android.ui.components.LocalTrackContextMenu
import org.sonora.android.ui.components.QueuePanelEntry
import org.sonora.android.ui.components.SourceSwitchMenuItems
import org.sonora.android.ui.components.TrackAnchor
import org.sonora.android.ui.components.TrackSourceActions
import org.sonora.android.ui.components.buildQueuePanelSections
import org.sonora.android.ui.components.mapQueueReorderByKey
import org.sonora.android.ui.components.rememberHoldToMove
import org.sonora.android.ui.theme.LFlyFont
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.interTracking
import org.sonora.android.ui.theme.pressScale
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/**
 * Full-screen iOS 26 Apple Music queue layer rendered on the shared mesh backdrop.
 * Compact thumbnail header, four mode capsules (Shuffle / Repeat / Autoplay / Party),
 * then flat "Playing Next" and "Autoplay" lists with hairlines and drag handles. Zero cards.
 */
@Composable
internal fun QueueViewGemini(
    track: Track,
    playbackState: PlaybackState,
    isFavorite: Boolean,
    autoplayEnabled: Boolean,
    isPartyActive: Boolean,
    onToggleFavorite: () -> Unit,
    onOpenTrackMenu: () -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onOpenParty: () -> Unit,
    onTrackClick: (Int) -> Unit,
    onRemoveTrack: (Int) -> Unit,
    onClearUpcoming: () -> Unit,
    onMoveQueueItem: ((from: Int, to: Int) -> Unit)?,
    sourceActions: TrackSourceActions?,
    onCloseToPlayer: () -> Unit,
    modifier: Modifier = Modifier,
    /** False in a short window: the song's title gives its room to the songs that follow. */
    titled: Boolean = true,
) {
    val sections = remember(playbackState.queue, playbackState.currentIndex, playbackState.userQueueSize) {
        buildQueuePanelSections(
            queue = playbackState.queue,
            currentIndex = playbackState.currentIndex,
            userQueueSize = playbackState.userQueueSize,
        )
    }

    val listState = rememberLazyListState()
    val canReorderUpcoming = onMoveQueueItem != null && sections.upcoming.size > 1
    val canReorderRadio = onMoveQueueItem != null && sections.radio.size > 1
    val userKeys = remember(sections.upcoming) { sections.upcoming.map { it.key } }
    val radioKeys = remember(sections.radio) { sections.radio.map { it.key } }

    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        val fromKey = from.key
        val toKey = to.key
        val mapped = when {
            userKeys.contains(fromKey) && userKeys.contains(toKey) ->
                mapQueueReorderByKey(
                    keys = userKeys,
                    fromKey = fromKey,
                    toKey = toKey,
                    upcomingBaseIndex = sections.upcoming.firstOrNull()?.index ?: 0,
                )
            radioKeys.contains(fromKey) && radioKeys.contains(toKey) ->
                mapQueueReorderByKey(
                    keys = radioKeys,
                    fromKey = fromKey,
                    toKey = toKey,
                    upcomingBaseIndex = sections.radio.firstOrNull()?.index ?: 0,
                )
            else -> null
        }
        if (mapped != null) onMoveQueueItem?.invoke(mapped.first, mapped.second)
    }

    val repeatIcon = if (playbackState.repeatMode == RepeatMode.ONE) {
        Icons.Default.RepeatOne
    } else {
        Icons.Default.Repeat
    }
    val repeatDesc = when (playbackState.repeatMode) {
        RepeatMode.OFF -> stringResource(R.string.gemini_repeat_off_desc)
        RepeatMode.ALL -> stringResource(R.string.gemini_repeat_all_desc)
        RepeatMode.ONE -> stringResource(R.string.gemini_repeat_one_desc)
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Same compact artwork + title/artist header as Lyrics
        if (titled) {
            GeminiPlayerCompactHeader(
                track = track,
                isFavorite = isFavorite,
                onArtworkTap = onCloseToPlayer,
                onToggleFavorite = onToggleFavorite,
                trailingAction = {
                    GeminiTranslucentCircleButton(
                        contentDescription = stringResource(R.string.player_more_desc),
                        onClick = onOpenTrackMenu,
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreHoriz,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                },
            )
        }

        Spacer(Modifier.height(10.dp))

        // Four capsule mode buttons: Shuffle / Repeat / Autoplay (∞) / Party
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GeminiQueueModeCapsule(
                icon = Icons.Default.Shuffle,
                contentDescription = stringResource(R.string.player_shuffle),
                active = playbackState.isShuffle,
                onClick = onToggleShuffle,
                modifier = Modifier.weight(1f),
            )
            GeminiQueueModeCapsule(
                icon = repeatIcon,
                contentDescription = repeatDesc,
                active = playbackState.repeatMode != RepeatMode.OFF,
                onClick = onToggleRepeat,
                modifier = Modifier.weight(1f),
            )
            GeminiQueueModeCapsule(
                icon = Icons.Default.AllInclusive,
                contentDescription = stringResource(R.string.gemini_autoplay_title),
                active = autoplayEnabled,
                onClick = onToggleAutoplay,
                modifier = Modifier.weight(1f),
            )
            GeminiQueueModeCapsule(
                icon = Icons.Default.Groups,
                contentDescription = stringResource(R.string.gemini_player_party_desc),
                active = isPartyActive,
                onClick = onOpenParty,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(12.dp))

        // Flat queue lists with fading top/bottom edges
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .geminiQueueFadeEdges(),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
            ) {
                // "Successivi" / "Playing Next"
                item(key = "gemini_queue_up_next_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 24.dp, end = 16.dp, top = 6.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.gemini_up_next_title),
                            style = TextStyle(
                                fontFamily = LFlyFont,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 17.sp,
                                lineHeight = 22.sp,
                                letterSpacing = interTracking(17f),
                            ),
                            color = Color.White,
                            modifier = Modifier.weight(1f),
                        )
                        if (sections.upcoming.isNotEmpty() || sections.radio.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .heightIn(min = GeminiMinTouchTarget)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(role = Role.Button, onClick = onClearUpcoming)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.queue_clear),
                                    style = TextStyle(
                                        fontFamily = LFlyFont,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 14.sp,
                                    ),
                                    color = Color.White.copy(alpha = 0.72f),
                                )
                            }
                        }
                    }
                }

                if (sections.upcoming.isEmpty()) {
                    item(key = "gemini_queue_up_next_empty") {
                        Text(
                            text = stringResource(R.string.queue_empty_subtitle),
                            style = TextStyle(
                                fontFamily = LFlyFont,
                                fontWeight = FontWeight.Normal,
                                fontSize = 14.sp,
                                lineHeight = 19.sp,
                            ),
                            color = Color.White.copy(alpha = 0.50f),
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
                        )
                    }
                } else {
                    itemsIndexed(
                        items = sections.upcoming,
                        key = { _, entry -> entry.key },
                    ) { index, entry ->
                        ReorderableItem(
                            state = reorderState,
                            key = entry.key,
                            modifier = Modifier.animateItem(),
                            enabled = canReorderUpcoming,
                        ) { isDragging ->
                            GeminiQueueFlatRow(
                                entry = entry,
                                canReorder = canReorderUpcoming,
                                isDragging = isDragging,
                                showDivider = index < sections.upcoming.lastIndex,
                                reorderScope = if (canReorderUpcoming) this else null,
                                onPlay = { onTrackClick(entry.index) },
                                onRemove = { onRemoveTrack(entry.index) },
                                sourceActions = sourceActions,
                            )
                        }
                    }
                }

                // "Riproduzione automatica" / "Autoplay"
                item(key = "gemini_queue_autoplay_header") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 24.dp, end = 24.dp, top = 22.dp, bottom = 8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.gemini_autoplay_title),
                            style = TextStyle(
                                fontFamily = LFlyFont,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 17.sp,
                                lineHeight = 22.sp,
                                letterSpacing = interTracking(17f),
                            ),
                            color = Color.White,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.queue_autoplay_subtitle),
                            style = TextStyle(
                                fontFamily = LFlyFont,
                                fontWeight = FontWeight.Normal,
                                fontSize = 13.sp,
                                lineHeight = 17.sp,
                            ),
                            color = Color.White.copy(alpha = 0.52f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (sections.radio.isEmpty()) {
                    item(key = "gemini_queue_radio_empty") {
                        Text(
                            text = stringResource(
                                if (autoplayEnabled) R.string.queue_radio_empty_title
                                else R.string.gemini_autoplay_off_body
                            ),
                            style = TextStyle(
                                fontFamily = LFlyFont,
                                fontWeight = FontWeight.Normal,
                                fontSize = 14.sp,
                                lineHeight = 19.sp,
                            ),
                            color = Color.White.copy(alpha = 0.50f),
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
                        )
                    }
                } else {
                    itemsIndexed(
                        items = sections.radio,
                        key = { _, entry -> entry.key },
                    ) { index, entry ->
                        ReorderableItem(
                            state = reorderState,
                            key = entry.key,
                            modifier = Modifier.animateItem(),
                            enabled = canReorderRadio,
                        ) { isDragging ->
                            GeminiQueueFlatRow(
                                entry = entry,
                                canReorder = canReorderRadio,
                                isDragging = isDragging,
                                showDivider = index < sections.radio.lastIndex,
                                reorderScope = if (canReorderRadio) this else null,
                                onPlay = { onTrackClick(entry.index) },
                                onRemove = { onRemoveTrack(entry.index) },
                                sourceActions = sourceActions,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GeminiQueueModeCapsule(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val bg = if (active) Color.White else Color.White.copy(alpha = 0.14f)
    val fg = if (active) Color(0xFF141418) else Color.White.copy(alpha = 0.88f)

    Box(
        modifier = modifier
            .height(44.dp)
            .pressScale(interaction, pressedScale = 0.94f)
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = fg,
            modifier = Modifier.size(21.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GeminiQueueFlatRow(
    entry: QueuePanelEntry,
    canReorder: Boolean,
    isDragging: Boolean,
    showDivider: Boolean,
    reorderScope: ReorderableCollectionItemScope?,
    onPlay: () -> Unit,
    onRemove: () -> Unit,
    sourceActions: TrackSourceActions?,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val anchor = remember { TrackAnchor() }
    val contextMenu = LocalTrackContextMenu.current
    val playNowLabel = stringResource(R.string.queue_play_now)
    val removeLabel = stringResource(R.string.queue_remove_from_queue)
    val removeTint = Color(0xFFFF453A)

    val openMenu = {
        if (contextMenu != null && anchor.rect != Rect.Zero) {
            contextMenu.open(
                track = entry.track,
                anchor = anchor.rect,
                extraGroups = listOf(
                    HeldTrackMenuGroup(
                        listOf(
                            HeldTrackAction(Icons.Default.PlayArrow, playNowLabel) { onPlay() },
                            HeldTrackAction(Icons.Default.DeleteOutline, removeLabel, removeTint) { onRemove() },
                        )
                    )
                ),
            )
        } else {
            menuExpanded = true
        }
    }

    val hold = reorderScope?.run { rememberHoldToMove(onTap = onPlay, onHeld = openMenu) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isDragging) Color.White.copy(alpha = 0.12f) else Color.Transparent)
    ) {
        Box {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp)
                    .onGloballyPositioned { coords ->
                        if (coords.isAttached) anchor.rect = coords.boundsInWindow()
                    }
                    .then(hold?.row ?: Modifier.combinedClickable(onClick = onPlay, onLongClick = openMenu))
                    .padding(start = 24.dp, end = 12.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.White.copy(alpha = 0.10f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!entry.track.artworkUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = entry.track.artworkUrl,
                            contentDescription = entry.track.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.45f),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                Spacer(Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.track.title,
                        style = TextStyle(
                            fontFamily = LFlyFont,
                            fontWeight = FontWeight.Medium,
                            fontSize = 15.sp,
                            lineHeight = 20.sp,
                            letterSpacing = interTracking(15f),
                        ),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (entry.track.artist.isNotBlank()) {
                        Spacer(Modifier.height(1.dp))
                        Text(
                            text = entry.track.artist,
                            style = TextStyle(
                                fontFamily = LFlyFont,
                                fontWeight = FontWeight.Normal,
                                fontSize = 13.sp,
                                lineHeight = 17.sp,
                                letterSpacing = interTracking(13f),
                            ),
                            color = Color.White.copy(alpha = 0.60f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (canReorder) {
                    Box(
                        modifier = (hold?.handle ?: Modifier)
                            .size(GeminiMinTouchTarget),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.DragHandle,
                            contentDescription = stringResource(R.string.gemini_queue_reorder_desc),
                            tint = Color.White.copy(alpha = 0.45f),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(GeminiMinTouchTarget)
                            .clickable(role = Role.Button) { menuExpanded = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreHoriz,
                            contentDescription = stringResource(R.string.queue_track_options_content_description),
                            tint = Color.White.copy(alpha = 0.58f),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            LFlyDropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                DownloadMenuEntry(
                    track = entry.track,
                    onDismiss = { menuExpanded = false },
                    accent = LocalBackgroundScheme.current.accent,
                    primary = Color.White,
                    secondary = Color.White.copy(alpha = 0.65f),
                )
                LFlyMenuItem(
                    text = { Text(stringResource(R.string.queue_play_now)) },
                    leadingIcon = {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = LocalContentColor.current)
                    },
                    onClick = {
                        menuExpanded = false
                        onPlay()
                    },
                )
                if (sourceActions != null &&
                    (entry.track.id.startsWith("yt_") || entry.track.id.startsWith("spotify_")) &&
                    !entry.track.provider.equals("Local", ignoreCase = true)
                ) {
                    LFlyMenuSeparator()
                    SourceSwitchMenuItems(
                        sourceOverride = sourceActions.overrideFor(entry.track.id),
                        onPlayViaSource = { source ->
                            menuExpanded = false
                            sourceActions.onSelect(entry.track, source)
                        },
                        onUseGlobalSource = {
                            menuExpanded = false
                            sourceActions.onClear(entry.track)
                        },
                    )
                }
                LFlyMenuSeparator()
                LFlyMenuItem(
                    text = { Text(stringResource(R.string.queue_remove_from_queue)) },
                    leadingIcon = {
                        Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = LocalContentColor.current)
                    },
                    destructive = true,
                    onClick = {
                        menuExpanded = false
                        onRemove()
                    },
                )
            }
        }

        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 24.dp + 46.dp + 12.dp),
                thickness = 0.5.dp,
                color = Color.White.copy(alpha = 0.12f),
            )
        }
    }
}

private fun Modifier.geminiQueueFadeEdges(): Modifier = this
    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    .drawWithContent {
        drawContent()
        val fade = 22.dp.toPx()
        if (size.height <= fade * 2) return@drawWithContent
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, Color.Black),
                startY = 0f,
                endY = fade,
            ),
            blendMode = BlendMode.DstIn,
        )
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Black, Color.Transparent),
                startY = size.height - fade,
                endY = size.height,
            ),
            blendMode = BlendMode.DstIn,
        )
    }
