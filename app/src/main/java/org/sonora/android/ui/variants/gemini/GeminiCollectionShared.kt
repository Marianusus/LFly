package org.sonora.android.ui.variants.gemini

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.outlined.ArrowCircleDown
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.playback.DownloadProgress
import org.sonora.android.playback.DownloadStatus
import org.sonora.android.ui.collection.isCollectionDescriptionExpandable
import org.sonora.android.ui.components.AnimatedPlayingBars
import org.sonora.android.ui.components.HeldTrackMenuGroup
import org.sonora.android.ui.components.LFlyDropdownMenu
import org.sonora.android.ui.components.LocalTrackContextMenu
import org.sonora.android.ui.components.TrackAnchor
import org.sonora.android.ui.components.TrackThumb
import org.sonora.android.ui.components.shimmer
import org.sonora.android.ui.haptics.Haptic
import org.sonora.android.ui.haptics.rememberLFlyHaptics
import org.sonora.android.ui.player.v2.rememberArtworkGradient
import org.sonora.android.ui.theme.LFlyFont
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.LocalMotionPreferences
import org.sonora.android.ui.theme.interTracking
import org.sonora.android.ui.theme.pressScale

internal val GeminiPageGutter = 20.dp
internal val GeminiMinTouchTarget = 44.dp

@Composable
internal fun geminiHairlineColor(): Color {
    val scheme = LocalBackgroundScheme.current
    return if (scheme.isLight) Color.Black.copy(alpha = 0.11f) else Color.White.copy(alpha = 0.11f)
}

@Composable
internal fun geminiCapsuleFillColor(): Color {
    val scheme = LocalBackgroundScheme.current
    return if (scheme.isLight) Color.Black.copy(alpha = 0.065f) else Color.White.copy(alpha = 0.12f)
}

/**
 * Transparent Apple Music navigation bar.
 * Shows only a borderless back arrow and trailing bare icons; on scroll, tints cleanly
 * and reveals the centred compact title.
 */
@Composable
internal fun GeminiCollectionTopBar(
    title: String,
    collapsed: Boolean,
    coverUrl: String?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailingActions: @Composable RowScope.() -> Unit = {},
) {
    val scheme = LocalBackgroundScheme.current
    val motion = LocalMotionPreferences.current
    val artworkGradient = rememberArtworkGradient(coverUrl, scheme.accent)
    val collapsedBg = remember(scheme, artworkGradient) {
        collectionCollapsedBarColor(scheme, artworkGradient.top)
    }

    val barBg by animateColorAsState(
        targetValue = if (collapsed) collapsedBg else Color.Transparent,
        animationSpec = tween(motion.microMs),
        label = "geminiTopBarBg",
    )
    val titleAlpha by animateFloatAsState(
        targetValue = if (collapsed) 1f else 0f,
        animationSpec = tween(motion.microMs),
        label = "geminiTopBarTitleAlpha",
    )
    val hairlineColor = geminiHairlineColor()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(barBg)
            .statusBarsPadding()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            GeminiTopBarIconButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.common_back),
                tint = scheme.accent,
                onClick = onBack,
                modifier = Modifier.align(Alignment.CenterStart),
            )

            if (titleAlpha > 0.01f) {
                Text(
                    text = title,
                    style = TextStyle(
                        fontFamily = LFlyFont,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                        lineHeight = 20.sp,
                        letterSpacing = interTracking(16f),
                    ),
                    color = scheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .padding(horizontal = 96.dp)
                        .graphicsLayer { alpha = titleAlpha },
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.align(Alignment.CenterEnd),
                content = trailingActions,
            )
        }

        if (titleAlpha > 0.01f) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = hairlineColor.copy(alpha = hairlineColor.alpha * titleAlpha),
            )
        }
    }
}

/** Bare top-bar icon button (no circle, no border), with 44dp touch target. */
@Composable
internal fun GeminiTopBarIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    iconSize: Dp = 24.dp,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(GeminiMinTouchTarget)
            .clip(CircleShape)
            .pressScale(interaction, pressedScale = 0.88f)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else tint.copy(alpha = 0.35f),
            modifier = Modifier.size(iconSize),
        )
    }
}

/** Simple borderless download icon for the top bar, matching Apple Music iOS 26. */
@Composable
internal fun GeminiTopBarDownloadAction(
    progress: DownloadProgress,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    val description = when (progress.status) {
        DownloadStatus.DOWNLOADED -> stringResource(R.string.download_remove)
        DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> stringResource(R.string.download_cancel)
        DownloadStatus.FAILED -> stringResource(R.string.download_retry)
        DownloadStatus.NONE -> stringResource(R.string.download_action)
    }
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(GeminiMinTouchTarget)
            .clip(CircleShape)
            .pressScale(interaction, pressedScale = 0.88f)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        when (progress.status) {
            DownloadStatus.DOWNLOADING -> {
                if (progress.progress > 0f) {
                    CircularProgressIndicator(
                        progress = { progress.progress },
                        modifier = Modifier.size(20.dp),
                        color = scheme.accent,
                        strokeWidth = 2.dp,
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = scheme.accent,
                        strokeWidth = 2.dp,
                    )
                }
            }

            DownloadStatus.QUEUED -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = scheme.accent.copy(alpha = 0.7f),
                    strokeWidth = 2.dp,
                )
            }

            DownloadStatus.DOWNLOADED -> {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = description,
                    tint = scheme.accent,
                    modifier = Modifier.size(22.dp),
                )
            }

            DownloadStatus.FAILED -> {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = description,
                    tint = Color(0xFFFF453A),
                    modifier = Modifier.size(22.dp),
                )
            }

            DownloadStatus.NONE -> {
                Icon(
                    imageVector = Icons.Outlined.ArrowCircleDown,
                    contentDescription = description,
                    tint = if (enabled) scheme.accent else scheme.accent.copy(alpha = 0.35f),
                    modifier = Modifier.size(23.dp),
                )
            }
        }
    }
}

/**
 * Classic iOS 26 Apple Music collection header:
 * centred 66%-width square artwork (10dp radius, soft shadow), centred title/artist/meta,
 * two equal 48dp translucent capsule buttons (Play / Shuffle), optional 2-line description with "MORE".
 */
@Composable
internal fun GeminiClassicCollectionHeader(
    title: String,
    subtitle: String?,
    metadata: String?,
    hasTracks: Boolean,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    modifier: Modifier = Modifier,
    onSubtitleClick: (() -> Unit)? = null,
    description: String? = null,
    descriptionExpanded: Boolean = false,
    onToggleDescription: (() -> Unit)? = null,
    statusNote: (@Composable () -> Unit)? = null,
    artwork: @Composable BoxScope.() -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    val feel = rememberLFlyHaptics()
    val descriptionCanExpand = remember(description) { isCollectionDescriptionExpandable(description) }
    var descriptionOverflow by remember(description) { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = GeminiPageGutter),
    ) {
        val coverSize = (maxWidth * 0.66f).coerceIn(196.dp, 290.dp)
        val coverShape = RoundedCornerShape(10.dp)

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(6.dp))

            // Centred square artwork (~66% screen width, 10dp corners, soft shadow)
            Box(
                modifier = Modifier
                    .size(coverSize)
                    .shadow(
                        elevation = 20.dp,
                        shape = coverShape,
                        ambientColor = Color.Black.copy(alpha = if (scheme.isLight) 0.22f else 0.45f),
                        spotColor = Color.Black.copy(alpha = if (scheme.isLight) 0.28f else 0.55f),
                    )
                    .clip(coverShape)
                    .background(if (scheme.isLight) Color(0xFFEAEAEF) else Color(0xFF1C1C1E)),
                contentAlignment = Alignment.Center,
                content = artwork,
            )

            Spacer(Modifier.height(20.dp))

            // Title: 22sp SemiBold centred
            Text(
                text = title,
                style = TextStyle(
                    fontFamily = LFlyFont,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 22.sp,
                    lineHeight = 27.sp,
                    letterSpacing = interTracking(22f),
                ),
                color = scheme.onBackground,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp),
            )

            // Artist / author: 22sp in accent colour, clickable when an artist is available
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                val subtitleModifier = if (onSubtitleClick != null) {
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClick = onSubtitleClick)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                } else {
                    Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                }
                Text(
                    text = subtitle,
                    style = TextStyle(
                        fontFamily = LFlyFont,
                        fontWeight = FontWeight.Normal,
                        fontSize = 22.sp,
                        lineHeight = 27.sp,
                        letterSpacing = interTracking(22f),
                    ),
                    color = scheme.accent,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = subtitleModifier,
                )
            }

            // Small grey metadata line ("Genre · Year" or "N songs")
            if (!metadata.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = metadata,
                    style = TextStyle(
                        fontFamily = LFlyFont,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        letterSpacing = interTracking(13f),
                    ),
                    color = scheme.onBackgroundSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Optional 2-line grey description with "MORE" / "LESS", between the title and the buttons as Apple Music does
            if (!description.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (onToggleDescription != null && (descriptionExpanded || descriptionCanExpand || descriptionOverflow)) {
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(role = Role.Button, onClick = onToggleDescription)
                                    .padding(vertical = 2.dp)
                            } else {
                                Modifier
                            }
                        ),
                ) {
                    Text(
                        text = description,
                        style = TextStyle(
                            fontFamily = LFlyFont,
                            fontWeight = FontWeight.Normal,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            letterSpacing = interTracking(14f),
                        ),
                        color = scheme.onBackgroundSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = if (descriptionExpanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { result ->
                            if (!descriptionExpanded) {
                                descriptionOverflow = result.hasVisualOverflow
                            }
                        },
                    )
                    if (onToggleDescription != null && (descriptionExpanded || descriptionCanExpand || descriptionOverflow)) {
                        Text(
                            text = stringResource(
                                if (descriptionExpanded) R.string.gemini_less_caps
                                else R.string.gemini_more_caps
                            ),
                            style = TextStyle(
                                fontFamily = LFlyFont,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                letterSpacing = 0.4.sp,
                            ),
                            color = scheme.onBackground,
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .padding(top = 4.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            // Two equal-width 48dp capsule buttons: Play & Shuffle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GeminiActionCapsuleButton(
                    icon = Icons.Default.PlayArrow,
                    label = stringResource(R.string.collection_play_action),
                    enabled = hasTracks,
                    onClick = {
                        feel.play(Haptic.Play)
                        onPlay()
                    },
                    modifier = Modifier.weight(1f),
                )
                GeminiActionCapsuleButton(
                    icon = Icons.Default.Shuffle,
                    label = stringResource(R.string.gemini_shuffle_label),
                    enabled = hasTracks,
                    onClick = {
                        feel.play(Haptic.Play)
                        onShuffle()
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            if (statusNote != null) {
                Spacer(Modifier.height(12.dp))
                statusNote()
            }

            Spacer(Modifier.height(18.dp))
        }
    }
}

@Composable
private fun GeminiActionCapsuleButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = LocalBackgroundScheme.current
    val fill = geminiCapsuleFillColor()
    val interaction = remember { MutableInteractionSource() }
    val contentAlpha = if (enabled) 1f else 0.38f

    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .pressScale(interaction, pressedScale = 0.96f)
            .clip(RoundedCornerShape(50))
            .background(fill)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = scheme.accent.copy(alpha = contentAlpha),
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = label,
            style = TextStyle(
                fontFamily = LFlyFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                lineHeight = 20.sp,
                letterSpacing = interTracking(16f),
            ),
            color = scheme.accent.copy(alpha = contentAlpha),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Flat Apple Music track row: no card, no border, hairline starting at the text.
 * Album mode shows the track number (replaced by animated playing bars when current);
 * playlist mode shows a 48dp thumbnail with rounded 6dp corners.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun GeminiTrackRow(
    track: Track,
    trackNumber: Int?,
    showArtwork: Boolean,
    showArtist: Boolean,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    menuContent: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    fallbackCoverUrl: String? = null,
    contextMenuExtras: List<HeldTrackMenuGroup> = emptyList(),
    showDivider: Boolean = true,
    reorderMode: Boolean = false,
    isDragging: Boolean = false,
    dragHandleModifier: Modifier = Modifier,
) {
    val scheme = LocalBackgroundScheme.current
    val contextMenu = LocalTrackContextMenu.current
    val anchor = remember { TrackAnchor() }
    val interaction = remember { MutableInteractionSource() }
    var menuExpanded by remember { mutableStateOf(false) }

    val leadingWidth = when {
        showArtwork -> 44.dp
        trackNumber != null -> 28.dp
        else -> 0.dp
    }
    val leadingGap = if (leadingWidth > 0.dp) 12.dp else 0.dp
    val dividerStart = GeminiPageGutter + leadingWidth + leadingGap
    val minRowHeight = if (showArtwork) 58.dp else 50.dp

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                if (isDragging) scheme.onBackground.copy(alpha = 0.07f) else Color.Transparent
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minRowHeight)
                .onGloballyPositioned { coords ->
                    if (coords.isAttached) anchor.rect = coords.boundsInWindow()
                }
                .combinedClickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = onPlay,
                    onLongClick = {
                        if (!reorderMode && contextMenu != null && anchor.rect != Rect.Zero) {
                            contextMenu.open(track, anchor.rect, extraGroups = contextMenuExtras)
                        } else if (!reorderMode) {
                            menuExpanded = true
                        }
                    },
                )
                .padding(start = GeminiPageGutter, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showArtwork) {
                Box(
                    modifier = Modifier.size(44.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    TrackThumb(
                        url = track.artworkUrl,
                        fallbackUrl = fallbackCoverUrl,
                        size = 44.dp,
                        shape = RoundedCornerShape(6.dp),
                        contentDescription = track.title,
                    )
                    if (isCurrent) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.Black.copy(alpha = 0.46f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            GeminiPlayingGlyph(
                                isPlaying = isPlaying,
                                color = Color.White,
                            )
                        }
                    }
                }
                Spacer(Modifier.width(leadingGap))
            } else if (trackNumber != null) {
                Box(
                    modifier = Modifier.width(28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isCurrent) {
                        GeminiPlayingGlyph(
                            isPlaying = isPlaying,
                            color = scheme.accent,
                        )
                    } else {
                        Text(
                            text = trackNumber.toString(),
                            style = TextStyle(
                                fontFamily = LFlyFont,
                                fontWeight = FontWeight.Normal,
                                fontSize = 15.sp,
                                lineHeight = 20.sp,
                                fontFeatureSettings = "tnum",
                            ),
                            color = scheme.onBackgroundSecondary,
                            maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.width(leadingGap))
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = TextStyle(
                        fontFamily = LFlyFont,
                        fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal,
                        fontSize = 16.sp,
                        lineHeight = 21.sp,
                        letterSpacing = interTracking(16f),
                    ),
                    color = if (isCurrent) scheme.accent else scheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (showArtist && track.artist.isNotBlank()) {
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = track.artist,
                        style = TextStyle(
                            fontFamily = LFlyFont,
                            fontWeight = FontWeight.Normal,
                            fontSize = 13.sp,
                            lineHeight = 17.sp,
                            letterSpacing = interTracking(13f),
                        ),
                        color = scheme.onBackgroundSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (reorderMode) {
                Box(
                    modifier = Modifier
                        .size(GeminiMinTouchTarget)
                        .then(dragHandleModifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.DragHandle,
                        contentDescription = stringResource(R.string.gemini_queue_reorder_desc),
                        tint = scheme.onBackgroundSecondary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            } else {
                Box {
                    Box(
                        modifier = Modifier
                            .size(GeminiMinTouchTarget)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { menuExpanded = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreHoriz,
                            contentDescription = stringResource(R.string.collection_more_options),
                            tint = scheme.onBackgroundSecondary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    LFlyDropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        content = { menuContent { menuExpanded = false } },
                    )
                }
            }
        }

        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = dividerStart),
                thickness = 0.5.dp,
                color = geminiHairlineColor(),
            )
        }
    }
}

@Composable
internal fun GeminiPlayingGlyph(
    isPlaying: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val motion = LocalMotionPreferences.current
    if (isPlaying && motion.allowContinuousMotion) {
        AnimatedPlayingBars(
            isPlaying = true,
            barColor = color,
            modifier = modifier.size(width = 16.dp, height = 14.dp),
        )
    } else {
        Icon(
            imageVector = Icons.Default.Equalizer,
            contentDescription = stringResource(R.string.collection_now_playing),
            tint = color,
            modifier = modifier.size(18.dp),
        )
    }
}

/**
 * Quiet Apple Music footer at the end of an album or playlist:
 * release date, "N songs, X minutes", and optional label/copyright.
 */
@Composable
internal fun GeminiCollectionFooter(
    summary: String?,
    modifier: Modifier = Modifier,
    releaseDate: String? = null,
    copyright: String? = null,
) {
    val scheme = LocalBackgroundScheme.current
    if (releaseDate.isNullOrBlank() && summary.isNullOrBlank() && copyright.isNullOrBlank()) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = GeminiPageGutter, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (!releaseDate.isNullOrBlank()) {
            Text(
                text = releaseDate,
                style = TextStyle(
                    fontFamily = LFlyFont,
                    fontWeight = FontWeight.Normal,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    letterSpacing = interTracking(13f),
                ),
                color = scheme.onBackgroundSecondary,
            )
        }
        if (!summary.isNullOrBlank()) {
            Text(
                text = summary,
                style = TextStyle(
                    fontFamily = LFlyFont,
                    fontWeight = FontWeight.Normal,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    letterSpacing = interTracking(13f),
                ),
                color = scheme.onBackgroundSecondary,
            )
        }
        if (!copyright.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = copyright,
                style = TextStyle(
                    fontFamily = LFlyFont,
                    fontWeight = FontWeight.Normal,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    letterSpacing = interTracking(12f),
                ),
                color = scheme.onBackgroundTertiary,
            )
        }
    }
}

@Composable
internal fun GeminiCollectionEmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val scheme = LocalBackgroundScheme.current
    val fill = geminiCapsuleFillColor()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = scheme.onBackgroundTertiary,
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = title,
            style = TextStyle(
                fontFamily = LFlyFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = 18.sp,
                lineHeight = 23.sp,
                letterSpacing = interTracking(18f),
            ),
            color = scheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = message,
            style = TextStyle(
                fontFamily = LFlyFont,
                fontWeight = FontWeight.Normal,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            ),
            color = scheme.onBackgroundSecondary,
            textAlign = TextAlign.Center,
        )
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            Spacer(Modifier.height(20.dp))
            Box(
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(50))
                    .background(fill)
                    .clickable(role = Role.Button, onClick = onAction)
                    .padding(horizontal = 24.dp, vertical = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = actionLabel,
                    style = TextStyle(
                        fontFamily = LFlyFont,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    ),
                    color = scheme.accent,
                )
            }
        }
    }
}

@Composable
internal fun GeminiCollectionSkeleton(modifier: Modifier = Modifier) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = GeminiPageGutter, vertical = 12.dp),
    ) {
        val coverSize = (maxWidth * 0.66f).coerceIn(196.dp, 290.dp)
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(coverSize)
                    .shimmer(RoundedCornerShape(10.dp)),
            )
            Spacer(Modifier.height(20.dp))
            Box(
                modifier = Modifier
                    .width(200.dp)
                    .height(24.dp)
                    .shimmer(RoundedCornerShape(6.dp)),
            )
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .width(140.dp)
                    .height(20.dp)
                    .shimmer(RoundedCornerShape(6.dp)),
            )
            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .shimmer(RoundedCornerShape(50)),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .shimmer(RoundedCornerShape(50)),
                )
            }
            Spacer(Modifier.height(24.dp))
            repeat(6) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .shimmer(RoundedCornerShape(6.dp)),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.68f)
                                .height(15.dp)
                                .shimmer(RoundedCornerShape(4.dp)),
                        )
                        Spacer(Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.42f)
                                .height(12.dp)
                                .shimmer(RoundedCornerShape(4.dp)),
                        )
                    }
                }
            }
        }
    }
}
