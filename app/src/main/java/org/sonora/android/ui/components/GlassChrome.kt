package org.sonora.android.ui.components

import org.sonora.android.ui.haptics.rememberLFlyHaptics
import org.sonora.android.ui.haptics.Haptic
import org.sonora.android.ui.theme.Springs
import org.sonora.android.ui.theme.LFlyFont
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Spring
import coil.compose.AsyncImage
import kotlin.math.abs
import kotlin.math.roundToInt
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.chat.ChatJamManager
import org.sonora.android.playback.PlaybackState
import org.sonora.android.ui.chat.MiniPlayerJamBadge
import org.sonora.android.ui.chat.MiniPlayerJamCornerDot
import org.sonora.android.ui.chat.MiniPlayerJamGradient
import org.sonora.android.ui.chat.MiniPlayerJamIdlePill
import org.sonora.android.ui.chat.MiniPlayerJamLine
import org.sonora.android.ui.chat.MinimizedCallBottomPill
import org.sonora.android.ui.NavItem
import org.sonora.android.ui.NavigationTab
import org.sonora.android.ui.navDragOffsetPx
import org.sonora.android.ui.navDragTargetIndex
import org.sonora.android.ui.navTabStepPx
import org.sonora.android.ui.navTabWidthPx
import org.sonora.android.ui.components.backdrop.backdrops.layerBackdrop
import org.sonora.android.ui.components.backdrop.backdrops.rememberLayerBackdrop
import org.sonora.android.ui.components.backdrop.chromeLiquidGlass
import org.sonora.android.ui.components.backdrop.glassContentColor
import org.sonora.android.ui.components.backdrop.glassIndicatorColor
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.LocalMotionPreferences

private const val GlassAccessorySharedKey = "sonora.glass.accessory"
private const val GlassTabGroupSharedKey = "sonora.glass.tabGroup"
private const val GlassSearchSharedKey = "sonora.glass.search"
private val GlassPillShape = RoundedCornerShape(percent = 50)
private val GlassBarHeight = 64.dp
private val GlassNowPlayingHeight = 48.dp
private val GlassSearchSize = 64.dp
private val GlassTabGap = 6.dp
private val GlassInset = 6.dp
private val GlassSpring = spring<Float>(dampingRatio = 0.72f, stiffness = 320f)

internal class GlassChromeScrollState(private val thresholdPx: Float) {
    var isInline by androidx.compose.runtime.mutableStateOf(false)
        private set
    private var accumulated = 0f

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: NestedScrollSource): androidx.compose.ui.geometry.Offset {
            val delta = available.y
            if ((accumulated > 0f && delta < 0f) || (accumulated < 0f && delta > 0f)) {
                accumulated = 0f
            }
            accumulated += delta
            if (accumulated <= -thresholdPx && !isInline) {
                isInline = true
                accumulated = 0f
            } else if (accumulated >= thresholdPx && isInline) {
                isInline = false
                accumulated = 0f
            }
            return androidx.compose.ui.geometry.Offset.Zero
        }
    }

    fun expand() {
        isInline = false
        accumulated = 0f
    }
}

@Composable
internal fun rememberGlassChromeScrollState(threshold: Dp = 50.dp): GlassChromeScrollState {
    val density = LocalDensity.current
    return remember(density, threshold) {
        GlassChromeScrollState(with(density) { threshold.toPx() })
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun LiquidGlassChrome(
    navItems: List<NavItem>,
    currentTab: NavigationTab,
    isTabActive: Boolean,
    onSelect: (NavigationTab) -> Unit,
    playbackState: PlaybackState,
    isFavorite: Boolean,
    isInline: Boolean,
    onExpandChrome: () -> Unit,
    onPlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onFavoriteToggle: () -> Unit,
    onOpenPlayer: () -> Unit,
    onPullStart: () -> Unit,
    onPull: (Float) -> Unit,
    onPullRelease: (Float) -> Unit,
    sharedTransitionScope: SharedTransitionScope? = null,
    modifier: Modifier = Modifier
) {
    val track = playbackState.currentTrack
    val scheme = LocalBackgroundScheme.current
    val fallback = scheme.gradient.first().copy(alpha = 0.94f)

    LaunchedEffect(track?.id) {
        if (track == null) onExpandChrome()
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        MinimizedCallBottomPill()
        AnimatedContent(
            targetState = isInline && track != null,
            transitionSpec = { fadeIn(tween(240, delayMillis = 40)) togetherWith fadeOut(tween(160)) },
            contentAlignment = Alignment.BottomCenter,
            label = "glassChromeMode"
        ) { inline ->
            val visibilityScope = this
            val accessoryModifier = sharedTransitionScope?.sharedElementModifier(
                key = GlassAccessorySharedKey,
                animatedVisibilityScope = visibilityScope
            ) ?: Modifier
            val tabGroupModifier = sharedTransitionScope?.sharedElementModifier(
                key = GlassTabGroupSharedKey,
                animatedVisibilityScope = visibilityScope
            ) ?: Modifier
            val searchModifier = sharedTransitionScope?.sharedElementModifier(
                key = GlassSearchSharedKey,
                animatedVisibilityScope = visibilityScope
            ) ?: Modifier

            if (inline && track != null) {
                InlineChrome(
                    track = track,
                    playbackState = playbackState,
                    isFavorite = isFavorite,
                    currentTab = currentTab,
                    navItems = navItems,
                    onExpandChrome = onExpandChrome,
                    onSelect = onSelect,
                    onPlayPause = onPlayPause,
                    onSkipNext = onSkipNext,
                    onSkipPrevious = onSkipPrevious,
                    onFavoriteToggle = onFavoriteToggle,
                    onOpenPlayer = onOpenPlayer,
                    onPullStart = onPullStart,
                    onPull = onPull,
                    onPullRelease = onPullRelease,
                    fallback = fallback,
                    accessoryModifier = accessoryModifier,
                    tabGroupModifier = tabGroupModifier,
                    searchModifier = searchModifier
                )
            } else {
                ExpandedChrome(
                    track = track,
                    playbackState = playbackState,
                    isFavorite = isFavorite,
                    currentTab = currentTab,
                    isTabActive = isTabActive,
                    navItems = navItems,
                    onSelect = onSelect,
                    onPlayPause = onPlayPause,
                    onSkipNext = onSkipNext,
                    onSkipPrevious = onSkipPrevious,
                    onFavoriteToggle = onFavoriteToggle,
                    onOpenPlayer = onOpenPlayer,
                    onPullStart = onPullStart,
                    onPull = onPull,
                    onPullRelease = onPullRelease,
                    fallback = fallback,
                    accessoryModifier = accessoryModifier,
                    tabGroupModifier = tabGroupModifier,
                    searchModifier = searchModifier
                )
            }
        }
    }
}

@Composable
private fun ExpandedChrome(
    track: Track?,
    playbackState: PlaybackState,
    isFavorite: Boolean,
    currentTab: NavigationTab,
    isTabActive: Boolean,
    navItems: List<NavItem>,
    onSelect: (NavigationTab) -> Unit,
    onPlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onFavoriteToggle: () -> Unit,
    onOpenPlayer: () -> Unit,
    onPullStart: () -> Unit,
    onPull: (Float) -> Unit,
    onPullRelease: (Float) -> Unit,
    fallback: Color,
    accessoryModifier: Modifier,
    tabGroupModifier: Modifier,
    searchModifier: Modifier
) {
    val jamSession by ChatJamManager.session.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (track != null) {
            GlassNowPlaying(
                track = track,
                isPlaying = playbackState.isPlaying,
                isLoading = playbackState.isLoading,
                positionMs = playbackState.positionMs,
                durationMs = playbackState.durationMs,
                isFavorite = isFavorite,
                onPlayPause = onPlayPause,
                onSkipNext = onSkipNext,
                onSkipPrevious = onSkipPrevious,
                onFavoriteToggle = onFavoriteToggle,
                onOpenPlayer = onOpenPlayer,
                onPullStart = onPullStart,
                onPull = onPull,
                onPullRelease = onPullRelease,
                fallback = fallback,
                modifier = accessoryModifier
            )
        } else if (jamSession.isActive) {
            MiniPlayerJamIdlePill(
                session = jamSession,
                onClick = { ChatJamManager.openSheet() },
                modifier = accessoryModifier
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val pillItems = navItems.filter { it.tab != NavigationTab.SEARCH }
            GlassTabPill(
                items = pillItems,
                currentTab = currentTab,
                isTabActive = isTabActive,
                onSelect = onSelect,
                fallback = fallback,
                modifier = Modifier.weight(1f).then(tabGroupModifier)
            )
            GlassSearchCircle(
                selected = currentTab == NavigationTab.SEARCH && isTabActive,
                onClick = { onSelect(NavigationTab.SEARCH) },
                fallback = fallback,
                modifier = searchModifier
            )
        }
    }
}

@Composable
private fun InlineChrome(
    track: Track,
    playbackState: PlaybackState,
    isFavorite: Boolean,
    currentTab: NavigationTab,
    navItems: List<NavItem>,
    onExpandChrome: () -> Unit,
    onSelect: (NavigationTab) -> Unit,
    onPlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onFavoriteToggle: () -> Unit,
    onOpenPlayer: () -> Unit,
    onPullStart: () -> Unit,
    onPull: (Float) -> Unit,
    onPullRelease: (Float) -> Unit,
    fallback: Color,
    accessoryModifier: Modifier,
    tabGroupModifier: Modifier,
    searchModifier: Modifier
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val selectedTab = navItems.firstOrNull { it.tab == currentTab } ?: NavItem.Home
        GlassIconButton(
            icon = selectedTab.icon,
            contentDescription = stringResource(selectedTab.titleRes),
            selected = true,
            onClick = onExpandChrome,
            fallback = fallback,
            modifier = tabGroupModifier
        )
        GlassInlineNowPlaying(
            track = track,
            isPlaying = playbackState.isPlaying,
            isLoading = playbackState.isLoading,
            positionMs = playbackState.positionMs,
            durationMs = playbackState.durationMs,
            onPlayPause = onPlayPause,
            onSkipNext = onSkipNext,
            onSkipPrevious = onSkipPrevious,
            onOpenPlayer = onOpenPlayer,
            onPullStart = onPullStart,
            onPull = onPull,
            onPullRelease = onPullRelease,
            fallback = fallback,
            modifier = Modifier.weight(1f).then(accessoryModifier)
        )
        GlassSearchCircle(
            selected = currentTab == NavigationTab.SEARCH,
            onClick = { onSelect(NavigationTab.SEARCH) },
            fallback = fallback,
            modifier = searchModifier
        )
    }
}

@Composable
private fun GlassNowPlaying(
    track: Track,
    isPlaying: Boolean,
    isLoading: Boolean,
    positionMs: Long,
    durationMs: Long,
    isFavorite: Boolean,
    onPlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onFavoriteToggle: () -> Unit,
    onOpenPlayer: () -> Unit,
    onPullStart: () -> Unit,
    onPull: (Float) -> Unit,
    onPullRelease: (Float) -> Unit,
    fallback: Color,
    modifier: Modifier = Modifier
) {
    val content = glassContentColor()
    val jamSession by ChatJamManager.session.collectAsState()
    val haptics = rememberLFlyHaptics()
    val pressSource = remember { MutableInteractionSource() }
    val pressScale = rememberGlassPressScale(pressSource)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(GlassNowPlayingHeight)
            .reportMiniPlayerSurface()
            .miniPlayerGestures(
                onNext = {
                    haptics.play(Haptic.SkipNext)
                    onSkipNext()
                },
                onPrevious = {
                    haptics.play(Haptic.SkipPrevious)
                    onSkipPrevious()
                },
                onPullStart = onPullStart,
                onPull = onPull,
                onPullRelease = onPullRelease,
                reduceMotion = LocalMotionPreferences.current.reduceMotion
            )
            // The glass swells a little under the finger: a surface you can push on.
            .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
            .chromeLiquidGlass(GlassPillShape, fallback)
            .then(
                if (jamSession.isActive) Modifier.border(1.2.dp, MiniPlayerJamGradient, GlassPillShape)
                else Modifier
            )
            // Silent on purpose: the sheet rising is its own confirmation; the glyphs still buzz.
            .clickable(interactionSource = pressSource, indication = null, onClick = onOpenPlayer)
    ) {
        AnimatedContent(
            targetState = track,
            transitionSpec = {
                (slideInVertically(animationSpec = tween(240)) { height -> -height / 3 } +
                    fadeIn(tween(160))) togetherWith
                    (slideOutVertically(animationSpec = tween(240)) { height -> height / 3 } +
                        fadeOut(tween(160))) using SizeTransform(clip = false)
            },
            label = "glassTrackChange",
            modifier = Modifier.fillMaxSize()
        ) { currentTrack ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    // The artwork sits in the end of a capsule that curves away from it.
                    .padding(start = 16.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MiniPlayerArtwork(currentTrack, size = AccessoryArtSize, jam = jamSession.isActive, content = content)
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    FadingLine(
                        text = currentTrack.title,
                        style = AccessoryTitleStyle,
                        color = content
                    )
                    // Active Jam or remote playback takes the subtitle line, just like Spotify Jam.
                    val elsewhere = rememberPlayingElsewhere()
                    when {
                        jamSession.isActive -> MiniPlayerJamLine(
                            session = jamSession,
                            onClick = { ChatJamManager.openSheet() }
                        )
                        elsewhere != null -> PlayingOnLine(elsewhere, isPlaying)
                        else -> FadingLine(
                            text = currentTrack.artist,
                            style = AccessoryArtistStyle,
                            color = content.copy(alpha = 0.70f)
                        )
                    }
                }
                if (jamSession.isActive) {
                    MiniPlayerJamBadge(
                        session = jamSession,
                        onClick = { ChatJamManager.openSheet() },
                        modifier = Modifier.padding(end = 4.dp)
                    )
                }
                MiniPlayPauseGlyph(isPlaying = isPlaying, isLoading = isLoading, tint = content, onClick = onPlayPause, slot = 40.dp, glyph = 29.dp)
                // Glyph centres 44dp apart, as Apple's are.
                Spacer(Modifier.width(4.dp))
                MiniSkipGlyph(tint = content, onClick = onSkipNext)
            }
        }
    }
}

@Composable
private fun GlassInlineNowPlaying(
    track: Track,
    isPlaying: Boolean,
    isLoading: Boolean,
    positionMs: Long,
    durationMs: Long,
    onPlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onOpenPlayer: () -> Unit,
    onPullStart: () -> Unit,
    onPull: (Float) -> Unit,
    onPullRelease: (Float) -> Unit,
    fallback: Color,
    modifier: Modifier = Modifier
) {
    val content = glassContentColor()
    val haptics = rememberLFlyHaptics()
    val jamSession by ChatJamManager.session.collectAsState()
    val pressSource = remember { MutableInteractionSource() }
    val pressScale = rememberGlassPressScale(pressSource)
    Row(
        modifier = modifier
            .height(GlassBarHeight)
            .reportMiniPlayerSurface()
            .miniPlayerGestures(
                onNext = {
                    haptics.play(Haptic.SkipNext)
                    onSkipNext()
                },
                onPrevious = {
                    haptics.play(Haptic.SkipPrevious)
                    onSkipPrevious()
                },
                onPullStart = onPullStart,
                onPull = onPull,
                onPullRelease = onPullRelease,
                reduceMotion = LocalMotionPreferences.current.reduceMotion
            )
            .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
            .chromeLiquidGlass(GlassPillShape, fallback)
            .then(
                if (jamSession.isActive) Modifier.border(1.1.dp, MiniPlayerJamGradient, GlassPillShape)
                else Modifier
            )
            .clickable(interactionSource = pressSource, indication = null, onClick = onOpenPlayer)
            .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MiniPlayerArtwork(track, size = AccessoryArtSize, jam = false, content = content)
        Spacer(Modifier.width(8.dp))
        val elsewhere = rememberPlayingElsewhere()
        // Title and artist at both densities, as Apple's accessory has them; only the width changes.
        Column(Modifier.weight(1f)) {
            FadingLine(
                text = track.title,
                style = AccessoryTitleStyle,
                color = content
            )
            when {
                jamSession.isActive -> MiniPlayerJamLine(
                    session = jamSession,
                    onClick = { ChatJamManager.openSheet() }
                )
                elsewhere != null -> PlayingOnLine(elsewhere, isPlaying, fontSize = 11.sp)
                else -> FadingLine(
                    text = track.artist,
                    style = AccessoryArtistStyle,
                    color = content.copy(alpha = 0.70f)
                )
            }
        }
        // Inline drops the skip button: the title is what has to survive the shared width.
        MiniPlayPauseGlyph(isPlaying = isPlaying, isLoading = isLoading, tint = content, onClick = onPlayPause, slot = 36.dp, glyph = 24.dp)
    }
}

/** Apple's tab-bar accessory, measured: ~30pt cover, 13pt semibold title over 12pt artist, set slightly loose. */
private val AccessoryArtSize = 30.dp
private val AccessoryTitleStyle = TextStyle(fontFamily = LFlyFont, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.15.sp)
private val AccessoryArtistStyle = TextStyle(fontFamily = LFlyFont, fontSize = 12.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.35.sp)

/** 1 → 1.04 while pressed, on a soft spring, so the glass gives under the finger. */
@Composable
private fun rememberGlassPressScale(source: MutableInteractionSource): Float {
    val pressed by source.collectIsPressedAsState()
    val reduceMotion = LocalMotionPreferences.current.reduceMotion
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) 1.04f else 1f,
        animationSpec = Springs.smooth(),
        label = "accessoryPressScale"
    )
    return scale
}

@Composable
private fun MiniPlayerArtwork(track: Track, size: Dp, jam: Boolean, content: Color) {
    val shape = RoundedCornerShape(size * 0.19f)
    Box(
        modifier = Modifier
            .size(size)
            .reportMiniPlayerArt()
            .clip(shape)
            .background(content.copy(alpha = 0.10f))
            .border(0.5.dp, content.copy(alpha = 0.10f), shape),
        contentAlignment = Alignment.Center
    ) {
        if (!track.artworkUrl.isNullOrBlank()) {
            AsyncImage(
                model = track.artworkUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size)
            )
        } else {
            Icon(Icons.Default.MusicNote, null, tint = content.copy(alpha = 0.6f), modifier = Modifier.size(size * 0.5f))
        }
        if (jam) {
            MiniPlayerJamCornerDot(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(2.dp)
            )
        }
    }
}

/** One line that fades out at its end instead of an ellipsis, so a long title reads as cut by the edge. */
@Composable
private fun FadingLine(text: String, style: TextStyle, color: Color) {
    var overflows by remember(text) { mutableStateOf(false) }
    Text(
        text = text,
        style = style,
        color = color,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Clip,
        onTextLayout = { overflows = it.hasVisualOverflow },
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                if (overflows) {
                    val fade = 28.dp.toPx().coerceAtMost(size.width)
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Black, Color.Transparent),
                            startX = size.width - fade,
                            endX = size.width
                        ),
                        topLeft = Offset(size.width - fade, 0f),
                        size = Size(fade, size.height),
                        blendMode = BlendMode.DstIn
                    )
                }
            }
    )
}

/** Plain rounded play/pause glyph; it dips on tap and the two shapes cross-fade. */
@Composable
private fun MiniPlayPauseGlyph(
    isPlaying: Boolean,
    isLoading: Boolean,
    tint: Color,
    onClick: () -> Unit,
    slot: Dp,
    glyph: Dp
) {
    val haptics = rememberLFlyHaptics()
    val reduceMotion = LocalMotionPreferences.current.reduceMotion
    val scope = rememberCoroutineScope()
    val press = remember { Animatable(1f) }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(slot)
            .clip(CircleShape)
            .clickable(enabled = !isLoading) {
                haptics.play((if (isPlaying) Haptic.Pause else Haptic.Play))
                if (!reduceMotion) scope.launch {
                    press.snapTo(0.82f)
                    press.animateTo(1f, Springs.bouncy())
                }
                onClick()
            }
    ) {
        if (isLoading) {
            CircularProgressIndicator(color = tint, strokeWidth = 2.dp, modifier = Modifier.size(glyph * 0.7f))
        } else {
            Crossfade(targetState = isPlaying, animationSpec = tween(if (reduceMotion) 0 else 140), label = "miniPlayPause") { playing ->
                Icon(
                    imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(if (playing) R.string.mini_player_pause else R.string.mini_player_play),
                    tint = tint,
                    modifier = Modifier
                        .size(glyph)
                        .graphicsLayer { scaleX = press.value; scaleY = press.value }
                )
            }
        }
    }
}

/** Apple-style forward glyph (two triangles, squashed a little); it nudges right on tap. */
@Composable
private fun MiniSkipGlyph(tint: Color, onClick: () -> Unit) {
    val haptics = rememberLFlyHaptics()
    val reduceMotion = LocalMotionPreferences.current.reduceMotion
    val scope = rememberCoroutineScope()
    val nudge = remember { Animatable(0f) }
    val density = LocalDensity.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable {
                haptics.play(Haptic.SkipNext)
                if (!reduceMotion) scope.launch {
                    nudge.snapTo(0f)
                    nudge.animateTo(1f, tween(90))
                    nudge.animateTo(0f, Springs.bouncy())
                }
                onClick()
            }
    ) {
        Icon(
            imageVector = Icons.Rounded.FastForward,
            contentDescription = stringResource(R.string.mini_player_next),
            tint = tint,
            modifier = Modifier
                .size(25.dp)
                .graphicsLayer {
                    scaleY = 0.85f
                    translationX = nudge.value * with(density) { 5.dp.toPx() }
                }
        )
    }
}

@Composable
private fun GlassTabPill(
    items: List<NavItem>,
    currentTab: NavigationTab,
    isTabActive: Boolean,
    onSelect: (NavigationTab) -> Unit,
    fallback: Color,
    modifier: Modifier = Modifier
) {
    if (items.isEmpty()) return
    val content = glassContentColor()
    val motionPrefs = LocalMotionPreferences.current
    val haptics = rememberLFlyHaptics()
    val density = LocalDensity.current
    val layoutDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
    val isRtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val selectedIndex = items.indexOfFirst { it.tab == currentTab }
    val currentSelectedIndex by rememberUpdatedState(selectedIndex)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val gapPx = with(density) { GlassTabGap.toPx() }
    val insetPx = with(density) { GlassInset.toPx() }
    val pill = remember { GlassPillMotion(scope, selectedIndex.coerceAtLeast(0)) }
    pill.reduceMotion = motionPrefs.reduceMotion
    val barGlass = rememberLayerBackdrop()
    val tabRow = rememberLayerBackdrop()
    var rowSize by remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var lastHapticTab by remember { mutableIntStateOf(selectedIndex.coerceAtLeast(0)) }
    var lastSelectedTab by remember { mutableIntStateOf(selectedIndex) }

    val tabCount = items.size
    val rowWidthPx = rowSize.width.toFloat()
    val rowHeightPx = rowSize.height.toFloat()
    val tabWidthPx = navTabWidthPx(rowWidthPx, gapPx, tabCount)
    val stepPx = navTabStepPx(rowWidthPx, gapPx, tabCount)
    val restSize = androidx.compose.ui.geometry.Size(tabWidthPx, rowHeightPx)
    val liftedHeightPx = rowHeightPx + insetPx * 2f + with(density) { PILL_GROW_HEIGHT.toPx() }
    val liftedSize = if (rowHeightPx > 0f) {
        androidx.compose.ui.geometry.Size(liftedHeightPx * tabWidthPx / rowHeightPx, liftedHeightPx)
    } else {
        restSize
    }
    val pillCenterInRow: (Float) -> androidx.compose.ui.geometry.Offset = { position ->
        val x = position * stepPx + tabWidthPx / 2f
        androidx.compose.ui.geometry.Offset(if (isRtl) rowWidthPx - x else x, rowHeightPx / 2f)
    }
    val showPill = selectedIndex >= 0 && tabWidthPx > 0f
    val fillColor = glassIndicatorColor().copy(alpha = 0.5f)
    pill.stepDp = stepPx / density.density

    LaunchedEffect(selectedIndex) {
        if (selectedIndex >= 0) {
            if (lastSelectedTab < 0) pill.snapTo(selectedIndex) else pill.animateTo(selectedIndex)
        }
        lastSelectedTab = selectedIndex
        lastHapticTab = selectedIndex.coerceAtLeast(0)
    }

    Box(
        modifier = modifier.height(GlassBarHeight)
    ) {
        // Surface and content are siblings: the backdrop modifier clips its
        // own content to the bar shape, while the lifted selection pill must be
        // free to stand past the bar's edges, as in BitChord.
        Box(
            modifier = Modifier
                .matchParentSize()
                .chromeLiquidGlass(GlassPillShape, fallback, exportedBackdrop = barGlass)
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .padding(GlassInset)
        ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (showPill && pill.isFlat) {
                FlatSelectionPill(
                    color = fillColor,
                    modifier = Modifier
                        .matchParentSize()
                        .pillPlacement(
                            center = { pillCenterInRow(pill.position) },
                            size = { pill.liveSize(restSize, liftedSize) }
                        )
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { rowSize = it }
                    .layerBackdrop(tabRow)
                    .pointerInput(stepPx, gapPx, currentSelectedIndex) {
                        if (stepPx <= 0f || currentSelectedIndex < 0) return@pointerInput
                        val direction = if (isRtl) -1f else 1f
                        var total = 0f
                        var start = currentSelectedIndex
                        detectHorizontalDragGestures(
                            onDragStart = {
                                total = 0f
                                start = currentSelectedIndex
                                lastHapticTab = currentSelectedIndex.coerceAtLeast(0)
                                pill.startDrag()
                            },
                            onDragCancel = { pill.release(currentSelectedIndex.coerceAtLeast(0)) },
                            onDragEnd = {
                                val absolute = (start + total / stepPx)
                                    .coerceIn(0f, items.lastIndex.toFloat())
                                val index = absolute.roundToInt()
                                pill.release(index)
                                if (index != currentSelectedIndex) currentOnSelect(items[index].tab)
                            },
                            onHorizontalDrag = { change, delta ->
                                change.consume()
                                total += delta * direction
                                val absolute = (start + total / stepPx)
                                    .coerceIn(0f, items.lastIndex.toFloat())
                                pill.dragTo(absolute)
                                val tick = absolute.roundToInt()
                                if (tick != lastHapticTab) {
                                    lastHapticTab = tick
                                    haptics.play(Haptic.Tick)
                                }
                            }
                        )
                    },
                horizontalArrangement = Arrangement.spacedBy(GlassTabGap),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items.forEach { item ->
                    val selected = isTabActive && item.tab == currentTab
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(GlassPillShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                if (!selected) {
                                    haptics.play(Haptic.Select)
                                    val targetIndex = items.indexOfFirst { it.tab == item.tab }
                                    if (targetIndex >= 0) pill.animateTo(targetIndex)
                                }
                                currentOnSelect(item.tab)
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        val scale by animateFloatAsState(
                            targetValue = if (selected) 1.08f else 1f,
                            animationSpec = if (motionPrefs.reduceMotion) snap() else GlassSpring,
                            label = "glassTabScale"
                        )
                        Box {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = stringResource(item.titleRes),
                                tint = if (selected) content else content.copy(alpha = 0.65f),
                                modifier = Modifier
                                    .size(24.dp)
                                    .graphicsLayer { scaleX = scale; scaleY = scale }
                            )
                            org.sonora.android.ui.chat.ChatTabBadge(
                                tab = item.tab,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 8.dp, y = (-4).dp)
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(item.titleRes),
                            color = if (selected) content else content.copy(alpha = 0.65f),
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        }
        if (showPill && !pill.isFlat) {
            GlassSelectionPill(
                motion = pill,
                fillColor = fillColor,
                barGlass = barGlass,
                tabRow = tabRow,
                modifier = Modifier
                    .matchParentSize()
                    .pillPlacement(
                        center = {
                            pillCenterInRow(pill.position) +
                                androidx.compose.ui.geometry.Offset(insetPx, insetPx)
                        },
                        size = { pill.liveSize(restSize, liftedSize) }
                    )
            )
        }
    }
}

@Composable
private fun GlassSearchCircle(
    selected: Boolean,
    onClick: () -> Unit,
    fallback: Color,
    modifier: Modifier = Modifier
) {
    val content = glassContentColor()
    val scheme = LocalBackgroundScheme.current
    Box(
        modifier = modifier
            .size(GlassSearchSize)
            .chromeLiquidGlass(CircleShape, fallback)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = stringResource(R.string.nav_search),
            tint = if (selected) scheme.accent else content,
            modifier = Modifier.size(25.dp)
        )
    }
}

@Composable
private fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    selected: Boolean,
    onClick: () -> Unit,
    fallback: Color,
    modifier: Modifier = Modifier
) {
    val content = glassContentColor()
    val scheme = LocalBackgroundScheme.current
    Box(
        modifier = modifier
            .size(GlassSearchSize)
            .chromeLiquidGlass(CircleShape, fallback)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (selected) scheme.accent else content,
            modifier = Modifier.size(25.dp)
        )
    }
}


@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun SharedTransitionScope.sharedElementModifier(
    key: Any,
    animatedVisibilityScope: AnimatedVisibilityScope
): Modifier = Modifier.sharedBounds(
    sharedContentState = rememberSharedContentState(key),
    animatedVisibilityScope = animatedVisibilityScope,
    enter = fadeIn(tween(160)),
    exit = fadeOut(tween(160)),
    resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds
)
