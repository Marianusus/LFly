package org.sonora.android.ui

import org.sonora.android.ui.theme.Durations
import org.sonora.android.ui.theme.MotionSpecs
import androidx.compose.animation.core.snap
import androidx.compose.animation.animateColorAsState
import org.sonora.android.ui.theme.rememberInstantImage
import androidx.compose.ui.unit.Constraints
import org.sonora.android.ui.theme.rememberHeartPulse
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.collectIsPressedAsState
import org.sonora.android.ui.haptics.rememberLFlyHaptics
import org.sonora.android.ui.haptics.Haptic
import org.sonora.android.ui.theme.Springs
import org.sonora.android.ui.components.playerHeroMorph
import androidx.compose.runtime.collectAsState
import androidx.compose.material.icons.filled.Speaker
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbDownOffAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import org.sonora.android.R
import org.sonora.android.api.ArtistCredit
import org.sonora.android.api.HighlightMode
import org.sonora.android.api.Lyrics
import org.sonora.android.api.LyricsTiming
import org.sonora.android.api.lyrics.sources.LyricsProviderState
import org.sonora.android.api.lyrics.sources.LyricsSource
import org.sonora.android.api.Track
import org.sonora.android.api.TrackMetadata
import org.sonora.android.api.TranslationStatus
import org.sonora.android.api.activeLineIndex
import org.sonora.android.playback.DownloadProgress
import org.sonora.android.playback.DownloadStatus
import org.sonora.android.playback.PlaybackState
import org.sonora.android.playback.RepeatMode
import org.sonora.android.ui.components.AudioOutputSheet
import org.sonora.android.ui.components.rememberAudioOutputLauncher
import org.sonora.android.ui.components.BitchordQueueList
import org.sonora.android.ui.components.ArtistLinks
import org.sonora.android.ui.components.LocalTrackContextMenu
import org.sonora.android.ui.components.TrackAnchor
import org.sonora.android.ui.components.TrackActionsSheet
import org.sonora.android.ui.components.MarqueeText
import org.sonora.android.ui.components.PlayerSharedKeys
import org.sonora.android.ui.components.PlayerPlaybackOptions
import org.sonora.android.ui.components.SourceSwitchMenuItems
import org.sonora.android.ui.components.TrackSourceActions
import org.sonora.android.ui.player.v2.ArtworkGradient
import org.sonora.android.ui.player.v2.playerRoom
import org.sonora.android.ui.player.v2.rememberArtworkGradient
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.playback.automix.MixPoint
import org.sonora.android.ui.theme.LocalMotionPreferences
import org.sonora.android.ui.theme.artworkBottomFade
import org.sonora.android.ui.theme.artworkEndFade
import org.sonora.android.ui.theme.pressScale

/**
 * Convx-inspired immersive player.
 *
 * The artwork owns the top of the screen and fades into a gradient sampled from its own
 * edges; controls float over that gradient instead of sitting in a scrollable card.
 * The outgoing classic player is intentionally replaced: this is the only Now Playing UI.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
fun PlayerScreenV2(
    playbackState: PlaybackState,
    mixPoint: MixPoint? = null,
    isFavorite: Boolean,
    isDisliked: Boolean = false,
    lyrics: Lyrics?,
    isLoadingLyrics: Boolean,
    isLyricsOpen: Boolean,
    onPlayPause: () -> Unit,
    onPlayNext: () -> Unit,
    onPlayPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onToggleDislike: (Track) -> Unit = {},
    downloadProgress: DownloadProgress = DownloadProgress(),
    onToggleDownload: (Track) -> Unit = {},
    onAddToPlaylist: (Track) -> Unit = {},
    onAddToQueue: (Track) -> Unit = {},
    onPlayNextTrack: (Track) -> Unit = {},
    onShareTrack: (Track) -> Unit = {},
    sourceActions: TrackSourceActions? = null,
    onToggleLyrics: () -> Unit,
    onOpenEqualizer: () -> Unit = {},
    onOpenAmbient: () -> Unit = {},
    onOpenParty: () -> Unit = {},
    onOpenAlbum: (String) -> Unit = {},
    onRequestTrackMetadata: (Track) -> Unit = {},
    isPartyActive: Boolean = false,
    playbackOptions: PlayerPlaybackOptions? = null,
    onArtistClick: (ArtistCredit) -> Unit = {},
    trackMetadata: TrackMetadata? = null,
    metadataLoading: Boolean = false,
    translateLyrics: Boolean = false,
    targetLang: String = "it",
    lyricsTranslationStatus: TranslationStatus = TranslationStatus.IDLE,
    highlightMode: HighlightMode = HighlightMode.AUTO,
    onToggleTranslate: (Boolean) -> Unit = {},
    onTargetLangChange: (String) -> Unit = {},
    onHighlightModeChange: (HighlightMode) -> Unit = {},
    musixmatchEnabled: Boolean = true,
    onToggleMusixmatch: (Boolean) -> Unit = {},
    lrclibEnabled: Boolean = true,
    onToggleLrclib: (Boolean) -> Unit = {},
    activeLyricsSource: LyricsSource? = null,
    lyricsSourceOrder: List<LyricsSource> = LyricsSource.offered,
    lyricsProviderStates: Map<LyricsSource, LyricsProviderState> = emptyMap(),
    onSelectLyricsSource: (LyricsSource?) -> Unit = {},
    lyricsOffsetMs: Long = 0L,
    onAdjustLyricsOffset: (Long) -> Unit = {},
    onResetLyricsOffset: () -> Unit = {},
    onQueueTrackClick: (Int) -> Unit = {},
    onQueueRemove: (Int) -> Unit = {},
    onQueueClear: () -> Unit = {},
    onQueueMove: ((Int, Int) -> Unit)? = null,
    autoplayEnabled: Boolean = false,
    onToggleAutoplay: () -> Unit = {},
    sharedTransitionScope: androidx.compose.animation.SharedTransitionScope? = null,
    animatedVisibilityScope: androidx.compose.animation.AnimatedVisibilityScope? = null,
    modifier: Modifier = Modifier
) {
    if (org.sonora.android.ui.theme.LocalInterfaceChoices.current.playerStyle == org.sonora.android.ui.theme.PlayerStyle.GEMINI) {
        org.sonora.android.ui.variants.gemini.PlayerScreenV2Gemini(
            playbackState = playbackState,
            mixPoint = mixPoint,
            isFavorite = isFavorite,
            isDisliked = isDisliked,
            lyrics = lyrics,
            isLoadingLyrics = isLoadingLyrics,
            isLyricsOpen = isLyricsOpen,
            onPlayPause = onPlayPause,
            onPlayNext = onPlayNext,
            onPlayPrevious = onPlayPrevious,
            onSeekTo = onSeekTo,
            onToggleShuffle = onToggleShuffle,
            onToggleRepeat = onToggleRepeat,
            onToggleFavorite = onToggleFavorite,
            onToggleDislike = onToggleDislike,
            downloadProgress = downloadProgress,
            onToggleDownload = onToggleDownload,
            onAddToPlaylist = onAddToPlaylist,
            onAddToQueue = onAddToQueue,
            onPlayNextTrack = onPlayNextTrack,
            onShareTrack = onShareTrack,
            sourceActions = sourceActions,
            onToggleLyrics = onToggleLyrics,
            onOpenEqualizer = onOpenEqualizer,
            onOpenAmbient = onOpenAmbient,
            onOpenParty = onOpenParty,
            onOpenAlbum = onOpenAlbum,
            onRequestTrackMetadata = onRequestTrackMetadata,
            isPartyActive = isPartyActive,
            playbackOptions = playbackOptions,
            onArtistClick = onArtistClick,
            trackMetadata = trackMetadata,
            metadataLoading = metadataLoading,
            translateLyrics = translateLyrics,
            targetLang = targetLang,
            lyricsTranslationStatus = lyricsTranslationStatus,
            highlightMode = highlightMode,
            onToggleTranslate = onToggleTranslate,
            onTargetLangChange = onTargetLangChange,
            onHighlightModeChange = onHighlightModeChange,
            musixmatchEnabled = musixmatchEnabled,
            onToggleMusixmatch = onToggleMusixmatch,
            lrclibEnabled = lrclibEnabled,
            onToggleLrclib = onToggleLrclib,
            activeLyricsSource = activeLyricsSource,
            lyricsSourceOrder = lyricsSourceOrder,
            lyricsProviderStates = lyricsProviderStates,
            onSelectLyricsSource = onSelectLyricsSource,
            lyricsOffsetMs = lyricsOffsetMs,
            onAdjustLyricsOffset = onAdjustLyricsOffset,
            onResetLyricsOffset = onResetLyricsOffset,
            onQueueTrackClick = onQueueTrackClick,
            onQueueRemove = onQueueRemove,
            onQueueClear = onQueueClear,
            onQueueMove = onQueueMove,
            autoplayEnabled = autoplayEnabled,
            onToggleAutoplay = onToggleAutoplay,
            sharedTransitionScope = sharedTransitionScope,
            animatedVisibilityScope = animatedVisibilityScope,
            modifier = modifier
        )
        return
    }
    val currentTrack = playbackState.currentTrack ?: return
    // Every transport and toggle in the player answers with its own haptic.
    val feel = rememberLFlyHaptics()
    @Suppress("NAME_SHADOWING")
    val onPlayPause = { feel.play(if (playbackState.isPlaying) Haptic.Pause else Haptic.Play); onPlayPause() }
    @Suppress("NAME_SHADOWING")
    val onPlayNext = { feel.play(Haptic.SkipNext); onPlayNext() }
    @Suppress("NAME_SHADOWING")
    val onPlayPrevious = { feel.play(Haptic.SkipPrevious); onPlayPrevious() }
    @Suppress("NAME_SHADOWING")
    val onToggleShuffle = { feel.play(Haptic.Select); onToggleShuffle() }
    @Suppress("NAME_SHADOWING")
    val onToggleRepeat = { feel.play(Haptic.Select); onToggleRepeat() }
    @Suppress("NAME_SHADOWING")
    val onToggleFavorite = { t: Track -> feel.play(if (isFavorite) Haptic.ToggleOff else Haptic.ToggleOn); onToggleFavorite(t) }
    @Suppress("NAME_SHADOWING")
    val onToggleDislike = { t: Track -> feel.play(Haptic.Tap); onToggleDislike(t) }
    val scheme = LocalBackgroundScheme.current
    val gradient = rememberArtworkGradient(currentTrack.artworkUrl, scheme.accent)

    var queueOpen by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var audioOutputOpen by remember { mutableStateOf(false) }
    val openAudioOutput = rememberAudioOutputLauncher { audioOutputOpen = true }
    val openTrackMenu: () -> Unit = {
        onRequestTrackMetadata(currentTrack)
        menuOpen = true
    }

    BackHandler(enabled = menuOpen) { menuOpen = false }
    BackHandler(enabled = queueOpen) { queueOpen = false }

    val motion = LocalMotionPreferences.current
    val density = LocalDensity.current
    val queueProgress = remember { Animatable(0f) }
    LaunchedEffect(queueOpen, motion.reduceMotion) {
        val target = if (queueOpen) 1f else 0f
        if (motion.reduceMotion) {
            queueProgress.snapTo(target)
        } else {
            queueProgress.animateTo(
                targetValue = target,
                animationSpec = tween(400, easing = FastOutSlowInEasing)
            )
        }
    }
    val queueSlide = queueProgress.value
    var deckHeightPx by remember { mutableFloatStateOf(0f) }
    val playerChromeAlpha by animateFloatAsState(
        targetValue = if (isLyricsOpen) 0f else 1f,
        animationSpec = tween(if (motion.reduceMotion) 0 else 220),
        label = "playerChromeAlpha",
    )

    val ink = if (gradient.bottom.luminance() > 0.55f) Color(0xFF101012) else Color.White
    val inkSecondary = lerp(Color.White, gradient.top, 0.32f).copy(alpha = 0.80f)
    val inkTertiary = inkSecondary.copy(alpha = 0.52f)
    val accent = if (scheme.accent.luminance() < 0.12f) ink else scheme.accent

    val sharedSurfaceModifier = if (sharedTransitionScope != null && animatedVisibilityScope != null) {
        with(sharedTransitionScope) {
            Modifier.sharedBounds(
                sharedContentState = rememberSharedContentState(PlayerSharedKeys.SURFACE),
                animatedVisibilityScope = animatedVisibilityScope,
                enter = fadeIn(),
                exit = fadeOut(),
                resizeMode = androidx.compose.animation.SharedTransitionScope.ResizeMode.RemeasureToBounds
            )
        }
    } else {
        Modifier
    }

    val coverFraction = 0.56f
    val immersive = org.sonora.android.ui.theme.LocalInterfaceChoices.current.playerStyle ==
        org.sonora.android.ui.theme.PlayerStyle.IMMERSIVE
    // Immersive: the sleeve is a card that settles back a little while the song is paused.
    val pausedScale by animateFloatAsState(
        targetValue = if (!immersive || playbackState.isPlaying) 1f else 0.84f,
        animationSpec = if (motion.reduceMotion) tween(0) else spring(dampingRatio = 0.72f, stiffness = 300f),
        label = "immersiveCoverPause"
    )
    val breathing = if (immersive && !motion.reduceMotion) {
        rememberInfiniteTransition(label = "immersiveBackdrop").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(14_000, easing = LinearEasing), androidx.compose.animation.core.RepeatMode.Reverse),
            label = "immersiveBackdropDrift"
        )
    } else null

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .then(sharedSurfaceModifier)
            .clipToBounds()
            // The player is an overlay: a tap on an empty spot must not reach the screen below.
            .pointerInput(Unit) {}
            .background(
                Brush.verticalGradient(
                    0f to gradient.top,
                    coverFraction to gradient.bottom,
                    1f to gradient.bottom
                )
            )
    ) {
        val thumbSize = 48.dp
        val thumbStart = 56.dp
        val thumbTop = 8.dp
        val headerHeight = 64.dp
        val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
        val statusBarTop = with(density) { statusBarTopPx.toDp() }
        val navigationBar = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
        // Playing on another device: Spotify's green "Playing on …" with the controls.
        val elsewhere = org.sonora.android.ui.components.rememberPlayingElsewhere()
        val room = with(density) {
            playerRoom(
                width = maxWidth,
                height = maxHeight,
                controls = CONTROLS + CONTROLS_TEXT.toDp() + (if (elsewhere != null) ELSEWHERE + ELSEWHERE_TEXT.toDp() else 0.dp) + navigationBar,
                close = TIGHT_CONTROLS + TIGHT_CONTROLS_TEXT.toDp() + navigationBar,
                top = statusBarTop,
            )
        }
        val sideways = room.sideways
        val coverHeight = room.coverHeight
        val thumbStartPx = with(density) { thumbStart.toPx() }
        val thumbTopPx = statusBarTopPx + with(density) { thumbTop.toPx() }
        val heroScale = with(density) { thumbSize.toPx() } /
            with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val deckHeight = with(density) { deckHeightPx.toDp() }

        // One title, two positions. Scaling around the row's top-left lets the
        // same composable travel from under the artwork into the compact header
        // without a second copy or a fade-out/fade-in hand-off.
        val compactTitleStart = thumbStart + thumbSize + 12.dp
        val compactTitleTop = statusBarTop + thumbTop
        val compactTitleScale = (
            (maxWidth - compactTitleStart - 12.dp) / (maxWidth - 44.dp)
        ).coerceIn(0.70f, 0.85f)
        val titleTargetX = compactTitleStart - 22.dp * compactTitleScale
        val titleTop = if (room.tight) 4.dp else 18.dp
        val titleTargetY = compactTitleTop - coverHeight - titleTop * compactTitleScale

            // The song stays as a full-screen blur; the sharp sleeve dissolves into
            // that same image so there is no seam at the bottom of the cover.
            Box(modifier = Modifier.fillMaxSize()) {
                Crossfade(
                    targetState = currentTrack.artworkUrl,
                    animationSpec = tween(if (motion.reduceMotion) 0 else TRACK_CHANGE_MS),
                    label = "playerBackdrop"
                ) { artworkUrl ->
                    if (!artworkUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = rememberInstantImage(artworkUrl),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (immersive) {
                                        Modifier.graphicsLayer {
                                            // A slow drift: the blurred cover breathes behind the card.
                                            val t = breathing?.value ?: 0.5f
                                            val scale = 1.12f + 0.10f * t
                                            scaleX = scale
                                            scaleY = scale
                                            translationX = (t - 0.5f) * 36.dp.toPx()
                                            rotationZ = (t - 0.5f) * 4f
                                        }
                                    } else Modifier
                                )
                                .blur(if (immersive) 40.dp else 64.dp)
                        )
                    }
                }
            }

            HeroCover(
                track = currentTrack,
                previousTrack = playbackState.queue.getOrNull(playbackState.currentIndex - 1),
                nextTrack = playbackState.queue.getOrNull(playbackState.currentIndex + 1),
                canGoPrevious = playbackState.hasPrevious,
                canGoNext = playbackState.hasNext,
                gradient = gradient,
                fade = when {
                    immersive -> CoverFade.NONE
                    sideways -> CoverFade.END
                    else -> CoverFade.BOTTOM
                },
                modifier = Modifier
                    .width(room.coverWidth)
                    .height(coverHeight)
                    .playerHeroMorph()
                    .graphicsLayer {
                        val p = queueSlide
                        if (room.tight) {
                            // Beside the controls, or low above them, the cover gives its place to the queue.
                            alpha = 1f - p
                            return@graphicsLayer
                        }
                        val scale = 1f + (heroScale - 1f) * p
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = TransformOrigin(0f, 0f)
                        translationX = thumbStartPx * p
                        translationY = thumbTopPx * p
                    }
                    .then(
                        if (immersive) {
                            Modifier
                                .immersiveCardInset(
                                    top = statusBarTop + if (room.tight) 8.dp else 60.dp,
                                    side = 28.dp,
                                    bottom = if (sideways) navigationBar + 16.dp else 10.dp,
                                    collapse = { if (room.tight) 0f else queueSlide }
                                )
                                .graphicsLayer {
                                    // The thumbnail in the queue header stays full size while paused.
                                    val scale = 1f - (1f - pausedScale) * (1f - if (room.tight) 0f else queueSlide)
                                    scaleX = scale
                                    scaleY = scale
                                }
                                .shadow(28.dp, RoundedCornerShape(14.dp), ambientColor = Color.Black, spotColor = Color.Black)
                                .clip(RoundedCornerShape(14.dp))
                        } else Modifier
                    )
                    // Immersive: the card sits above the scrim that darkens the backdrop.
                    .zIndex(if (immersive) 1f else 0f)
                    .align(if (sideways) Alignment.TopStart else Alignment.TopCenter),
                onPrevious = onPlayPrevious,
                onNext = onPlayNext
            )

            // One continuous scrim darkens sleeve and blur together, keeping the
            // lower text legible without introducing a colour band.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        if (sideways) {
                            // The controls are beside the sleeve: the dark is on their side.
                            Brush.horizontalGradient(
                                0f to Color.Black.copy(alpha = if (immersive) 0.40f else 0.10f),
                                0.34f to Color.Black.copy(alpha = if (immersive) 0.46f else 0.16f),
                                0.52f to Color.Black.copy(alpha = 0.60f),
                                1f to Color.Black.copy(alpha = 0.72f)
                            )
                        } else if (immersive) {
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.30f),
                                coverFraction to Color.Black.copy(alpha = 0.46f),
                                0.80f to Color.Black.copy(alpha = 0.72f),
                                1f to Color.Black.copy(alpha = 0.88f)
                            )
                        } else {
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                (coverFraction - 0.18f).coerceAtLeast(0f) to Color.Transparent,
                                coverFraction to Color.Black.copy(alpha = 0.36f),
                                0.66f to Color.Black.copy(alpha = 0.64f),
                                0.86f to Color.Black.copy(alpha = 0.84f),
                                1f to Color.Black.copy(alpha = 0.94f)
                            )
                        }
                    )
            )

            // Keeps the status-bar glyphs legible over bright artwork.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.38f),
                            0.55f to Color.Black.copy(alpha = 0.12f),
                            1f to Color.Transparent
                        )
                    )
            )

            // The parts of the controls, the same in every window; only their places change.
            val title: @Composable () -> Unit = {
                TrackMetaRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            if (sideways) return@graphicsLayer
                            val p = queueSlide
                            translationX = titleTargetX.toPx() * p
                            translationY = titleTargetY.toPx() * p
                            scaleX = 1f + (compactTitleScale - 1f) * p
                            scaleY = 1f + (compactTitleScale - 1f) * p
                            transformOrigin = TransformOrigin(0f, 0f)
                        }
                        .padding(start = 22.dp, end = 22.dp, top = titleTop, bottom = if (room.tight) 4.dp else 8.dp),
                    track = currentTrack,
                    isFavorite = isFavorite,
                    downloadProgress = downloadProgress,
                    ink = ink,
                    inkSecondary = inkSecondary,
                    accent = accent,
                    controlsAlpha = if (sideways) 1f else (1f - queueSlide * 1.35f).coerceIn(0f, 1f),
                    onArtistClick = onArtistClick,
                    onToggleFavorite = { onToggleFavorite(currentTrack) },
                    onOpenMenu = openTrackMenu
                )
            }
            val lyricLine: @Composable () -> Unit = {
                CurrentLyricStrip(
                    lyrics = lyrics,
                    positionMs = playbackState.positionMs,
                    isLoading = isLoadingLyrics,
                    highlightMode = highlightMode,
                    ink = ink,
                    inkSecondary = inkSecondary,
                    accent = accent,
                    onClick = onToggleLyrics
                )
            }
            val seekBar: @Composable () -> Unit = {
                SeekSection(
                    playbackState = playbackState,
                    mixPoint = mixPoint,
                    ink = ink,
                    inkSecondary = inkSecondary,
                    accent = accent,
                    onSeekTo = { onSeekTo(it) }
                )
            }
            val transport: @Composable () -> Unit = {
                TransportRow(
                    playbackState = playbackState,
                    ink = ink,
                    accent = accent,
                    onPlayPause = onPlayPause,
                    onPrevious = onPlayPrevious,
                    onNext = onPlayNext
                )
            }
            val actions: @Composable () -> Unit = {
                PlayerActionRow(
                    lyricsOpen = isLyricsOpen,
                    queueOpen = queueOpen,
                    shuffleEnabled = playbackState.isShuffle,
                    repeatMode = playbackState.repeatMode,
                    autoplayEnabled = autoplayEnabled,
                    ink = ink,
                    inkSecondary = inkSecondary,
                    accent = accent,
                    onToggleLyrics = onToggleLyrics,
                    onToggleQueue = { queueOpen = !queueOpen },
                    onToggleShuffle = onToggleShuffle,
                    onToggleRepeat = onToggleRepeat,
                    onToggleAutoplay = onToggleAutoplay,
                    onOpenOutput = openAudioOutput,
                    onOpenParty = onOpenParty,
                    isPartyActive = isPartyActive
                )
            }
            if (room.tight) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (sideways) {
                                Modifier
                                    .padding(start = room.coverWidth)
                                    .windowInsetsPadding(besides(WindowInsetsSides.Top + WindowInsetsSides.End + WindowInsetsSides.Bottom))
                            } else {
                                Modifier
                                    .padding(top = coverHeight)
                                    .navigationBarsPadding()
                            }
                        )
                        .graphicsLayer { alpha = playerChromeAlpha }
                ) {
                    title()
                    // What is left goes to the line being sung, when it fits.
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .graphicsLayer { alpha = if (sideways) 1f else (1f - queueSlide * 1.35f).coerceIn(0f, 1f) }
                            .padding(horizontal = 22.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (maxHeight >= TIGHT_LINE) {
                            if (elsewhere != null) {
                                org.sonora.android.ui.components.PlayingOnBar(
                                    elsewhere = elsewhere,
                                    playing = playbackState.isPlaying,
                                    onClick = openAudioOutput,
                                )
                            } else {
                                lyricLine()
                            }
                        }
                    }
                    // The queue opened above the controls comes down over the seek bar: it needs the room more.
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer { alpha = if (sideways) 1f else (1f - queueSlide * 1.35f).coerceIn(0f, 1f) }
                            .padding(horizontal = 22.dp)
                    ) { seekBar() }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { deckHeightPx = it.height.toFloat() }
                            .padding(horizontal = 22.dp)
                    ) {
                        Spacer(modifier = Modifier.height(2.dp))
                        transport()
                        Spacer(modifier = Modifier.height(6.dp))
                        actions()
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = playerChromeAlpha }
                ) {
                    Spacer(modifier = Modifier.height(coverHeight))
                    title()
                    Spacer(modifier = Modifier.weight(1f))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .onSizeChanged { deckHeightPx = it.height.toFloat() }
                            .background(
                                Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    1f to gradient.bottom.copy(alpha = 0.20f)
                                )
                            )
                            .padding(horizontal = 22.dp, vertical = 8.dp)
                    ) {
                        lyricLine()
                        Spacer(modifier = Modifier.height(12.dp))
                        seekBar()
                        Spacer(modifier = Modifier.height(14.dp))
                        transport()
                        Spacer(modifier = Modifier.height(20.dp))
                        actions()
                        if (elsewhere != null) {
                            Spacer(modifier = Modifier.height(14.dp))
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                org.sonora.android.ui.components.PlayingOnBar(
                                    elsewhere = elsewhere,
                                    playing = playbackState.isPlaying,
                                    onClick = openAudioOutput,
                                )
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                        } else {
                            Spacer(modifier = Modifier.height(44.dp))
                        }
                    }
                }
            }

        if (menuOpen) {
            TrackActionsSheet(
                track = currentTrack,
                metadata = trackMetadata,
                metadataLoading = metadataLoading,
                isFavorite = isFavorite,
                isDisliked = isDisliked,
                sourceActions = sourceActions,
                onDismissRequest = { menuOpen = false },
                onToggleFavorite = { onToggleFavorite(currentTrack) },
                onToggleDislike = { onToggleDislike(currentTrack) },
                onPlayNext = { onPlayNextTrack(currentTrack) },
                onAddToQueue = { onAddToQueue(currentTrack) },
                onAddToPlaylist = { onAddToPlaylist(currentTrack) },
                onShare = { onShareTrack(currentTrack) },
                onOpenEqualizer = onOpenEqualizer,
                onOpenAmbient = onOpenAmbient,
                onOpenAlbum = onOpenAlbum,
                onOpenArtist = onArtistClick,
                playbackOptions = playbackOptions,
            )
        }

        if (audioOutputOpen) {
            AudioOutputSheet(
                onDismiss = { audioOutputOpen = false },
                onOpenEqualizer = {
                    audioOutputOpen = false
                    onOpenEqualizer()
                },
            )
        }

        // Beside the cover the title stays where it is, with its own menu: no header is needed.
        if (!sideways) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .height(headerHeight)
                    .zIndex(4f)
                    .graphicsLayer {
                        alpha = ((queueSlide - 0.48f) / 0.52f).coerceIn(0f, 1f)
                    }
            ) {
                if (room.tight) {
                    // Shrunk like the tall one, the low cover would be a sliver: the header has its own.
                    AsyncImage(
                        model = rememberInstantImage(currentTrack.artworkUrl),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .padding(start = thumbStart, top = thumbTop)
                            .size(thumbSize)
                            .clip(RoundedCornerShape(6.dp))
                    )
                }
                QueueHeaderControls(
                    enabled = queueOpen,
                    onClose = { queueOpen = false },
                    onOpenMenu = openTrackMenu
                )
            }
        }

        if (queueOpen || queueSlide > 0.001f) {
            Column(
                modifier = Modifier
                    .then(
                        if (sideways) {
                            Modifier
                                .width(room.coverWidth)
                                .fillMaxHeight()
                                .windowInsetsPadding(besides(WindowInsetsSides.Top + WindowInsetsSides.Start + WindowInsetsSides.Bottom))
                        } else {
                            Modifier
                                .fillMaxSize()
                                .navigationBarsPadding()
                                .padding(bottom = deckHeight)
                        }
                    )
                    .zIndex(3f)
                    .graphicsLayer {
                        alpha = ((queueSlide - 0.56f) / 0.44f).coerceIn(0f, 1f)
                        translationY = (1f - queueSlide) * 14.dp.toPx()
                    }
            ) {
                if (!sideways) {
                    Spacer(
                        Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .height(headerHeight)
                    )
                }
                BitchordQueueList(
                    playbackState = playbackState,
                    onTrackClick = onQueueTrackClick,
                    onRemoveTrack = onQueueRemove,
                    onClearUpcoming = onQueueClear,
                    onToggleAutoplay = onToggleAutoplay,
                    onMoveQueueItem = onQueueMove,
                    sourceActions = sourceActions,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        AnimatedVisibility(
            visible = isLyricsOpen,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(6f),
            // Reduce Motion: the lyrics only fade.
            enter = if (motion.reduceMotion) fadeIn(MotionSpecs.enter(Durations.MICRO))
            else fadeIn(tween(240)) + slideInVertically(tween(400)) { it / 4 },
            exit = if (motion.reduceMotion) fadeOut(MotionSpecs.exit(Durations.MICRO))
            else fadeOut(tween(240)) + slideOutVertically(tween(240)) { it / 4 }
        ) {
            LyricsView(
                track = currentTrack,
                lyrics = lyrics,
                isLoading = isLoadingLyrics,
                playbackState = playbackState,
                translateLyrics = translateLyrics,
                targetLang = targetLang,
                translationStatus = lyricsTranslationStatus,
                highlightMode = highlightMode,
                onToggleTranslate = onToggleTranslate,
                onTargetLangChange = onTargetLangChange,
                onHighlightModeChange = onHighlightModeChange,
                musixmatchEnabled = musixmatchEnabled,
                onToggleMusixmatch = onToggleMusixmatch,
                lrclibEnabled = lrclibEnabled,
                onToggleLrclib = onToggleLrclib,
                activeSource = activeLyricsSource,
                sourceOrder = lyricsSourceOrder,
                providerStates = lyricsProviderStates,
                onSelectLyricsSource = onSelectLyricsSource,
                lyricsOffsetMs = lyricsOffsetMs,
                onAdjustLyricsOffset = onAdjustLyricsOffset,
                onResetLyricsOffset = onResetLyricsOffset,
                onSeekTo = onSeekTo,
                onPlayPause = onPlayPause,
                onPlayPrevious = onPlayPrevious,
                onPlayNext = onPlayNext,
                onToggleShuffle = onToggleShuffle,
                onClose = onToggleLyrics
            )
        }
    }
}

/** The edge where the sleeve dissolves into its own blur: the one the controls are on. */
private enum class CoverFade { BOTTOM, END, NONE }

/** What the full-size controls need, texts apart, and the height of those texts. */
private val CONTROLS = 270.dp
private val CONTROLS_TEXT = 68.sp

/** The same for the bar that names the device the music plays on. */
private val ELSEWHERE = 28.dp
private val ELSEWHERE_TEXT = 20.sp

/** What the closely set controls need, texts apart, and the height of those texts. */
private val TIGHT_CONTROLS = 210.dp
private val TIGHT_CONTROLS_TEXT = 66.sp

/** The least height at which the line being sung is shown between the closely set controls. */
private val TIGHT_LINE = 30.dp

/** The system's bars and the camera's cutout, on the [sides] a pane reaches. */
@Composable
private fun besides(sides: WindowInsetsSides): WindowInsets =
    WindowInsets.systemBars.union(WindowInsets.displayCutout).only(sides)

@Composable
private fun HeroCover(
    track: Track,
    previousTrack: Track?,
    nextTrack: Track?,
    canGoPrevious: Boolean,
    canGoNext: Boolean,
    gradient: ArtworkGradient,
    modifier: Modifier = Modifier,
    fade: CoverFade = CoverFade.BOTTOM,
    onPrevious: () -> Unit,
    onNext: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    var widthPx by remember { mutableFloatStateOf(1f) }
    val haptics = rememberLFlyHaptics()
    val peek = when {
        offset.value > 0f -> previousTrack
        offset.value < 0f -> nextTrack
        else -> null
    }

    Box(
        modifier = modifier
            .then(
                when (fade) {
                    CoverFade.BOTTOM -> Modifier.artworkBottomFade()
                    CoverFade.END -> Modifier.artworkEndFade()
                    CoverFade.NONE -> Modifier
                }
            )
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(canGoPrevious, canGoNext) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        val threshold = widthPx * 0.24f
                        val current = offset.value
                        scope.launch {
                            if (kotlin.math.abs(current) > threshold) {
                                val forward = current < 0f
                                offset.animateTo(
                                    targetValue = if (forward) -widthPx else widthPx,
                                    animationSpec = tween(160)
                                )
                                if (forward) {
                                    if (canGoNext) onNext()
                                } else if (canGoPrevious) {
                                    onPrevious()
                                }
                                offset.snapTo(0f)
                            } else {
                                offset.animateTo(0f, tween(160))
                            }
                        }
                    },
                    onDragCancel = {
                        scope.launch { offset.animateTo(0f, tween(160)) }
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        val enabled = if (dragAmount < 0f) canGoNext else canGoPrevious
                        if (enabled) {
                            scope.launch {
                                offset.snapTo((offset.value + dragAmount).coerceIn(-widthPx, widthPx))
                            }
                        }
                    }
                )
            }
    ) {
        val progress = (kotlin.math.abs(offset.value) / widthPx).coerceIn(0f, 1f)
        if (peek != null && progress > 0f) {
            AsyncImage(
                model = rememberInstantImage(peek.artworkUrl),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = progress }
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = offset.value
                    scaleX = 1f + 0.02f * progress
                    scaleY = 1f + 0.02f * progress
                }
                .background(gradient.top),
            contentAlignment = Alignment.Center
        ) {
            // A new song (an Automix hand-off above all) dissolves in instead of cutting.
            Crossfade(
                targetState = track.artworkUrl to track.title,
                animationSpec = tween(if (LocalMotionPreferences.current.reduceMotion) 0 else TRACK_CHANGE_MS),
                label = "playerCover"
            ) { (artworkUrl, title) ->
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (artworkUrl.isNullOrBlank()) {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.35f),
                            modifier = Modifier.size(96.dp)
                        )
                    } else {
                        AsyncImage(
                            model = rememberInstantImage(artworkUrl),
                            contentDescription = title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueHeaderControls(
    enabled: Boolean,
    onClose: () -> Unit,
    onOpenMenu: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 8.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onClose, enabled = enabled) {
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = stringResource(R.string.queue_close_content_description),
                tint = Color.White.copy(alpha = 0.9f)
            )
        }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onOpenMenu, enabled = enabled) {
            Icon(
                painter = painterResource(R.drawable.convx_more),
                contentDescription = stringResource(R.string.queue_track_options_content_description),
                tint = Color.White.copy(alpha = 0.75f)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TrackMetaRow(
    track: Track,
    isFavorite: Boolean,
    downloadProgress: DownloadProgress,
    ink: Color,
    inkSecondary: Color,
    accent: Color,
    onArtistClick: (ArtistCredit) -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenMenu: () -> Unit,
    modifier: Modifier = Modifier,
    controlsAlpha: Float = 1f,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Crossfade(
            targetState = track,
            animationSpec = tween(if (LocalMotionPreferences.current.reduceMotion) 0 else TRACK_CHANGE_MS / 2),
            modifier = Modifier.weight(1f),
            label = "playerTitle"
        ) { track ->
        Column(modifier = Modifier.fillMaxWidth()) {
            val titleAnchor = remember { TrackAnchor() }
            val contextMenu = LocalTrackContextMenu.current
            MarqueeText(
                text = track.title,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 20.sp,
                    lineHeight = 25.sp,
                    letterSpacing = (-0.45).sp
                ),
                color = ink,
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { coordinates ->
                        if (coordinates.isAttached) titleAnchor.rect = coordinates.boundsInWindow()
                    }
                    .combinedClickable(
                        onClick = {},
                        onLongClick = {
                            if (contextMenu != null && titleAnchor.rect != Rect.Zero) {
                                contextMenu.open(track, titleAnchor.rect)
                            }
                        }
                    )
            )
            Spacer(modifier = Modifier.height(2.dp))
            ArtistLinks(
                track = track,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = FontWeight.Normal,
                    fontSize = 20.sp,
                    lineHeight = 24.sp,
                    letterSpacing = (-0.38).sp
                ),
                color = inkSecondary,
                modifier = Modifier.fillMaxWidth(),
                linksEnabled = true,
                onArtistClick = onArtistClick
            )
        }
        }

        val heartPulse = rememberHeartPulse(isFavorite)
        BareIconButton(
            onClick = onToggleFavorite,
            enabled = controlsAlpha > 0.2f,
            modifier = Modifier.graphicsLayer { alpha = controlsAlpha },
        ) {
            Icon(
                painter = painterResource(
                    if (isFavorite) R.drawable.ic_heart_filled else R.drawable.ic_heart_outline
                ),
                contentDescription = stringResource(R.string.player_favorite_desc),
                tint = if (isFavorite) accent else inkSecondary,
                modifier = Modifier
                    .size(26.dp)
                    .graphicsLayer {
                        val beat = heartPulse()
                        scaleX = beat
                        scaleY = beat
                    }
            )
        }

        BareIconButton(
            onClick = onOpenMenu,
            enabled = controlsAlpha > 0.2f,
            modifier = Modifier.graphicsLayer { alpha = controlsAlpha },
        ) {
            Icon(
                painter = painterResource(R.drawable.convx_more),
                contentDescription = stringResource(R.string.player_more_desc),
                tint = inkSecondary,
                modifier = Modifier.size(28.dp)
            )
        }
    }
}

@Composable
private fun BareIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center,
        content = { content() }
    )
}

/** How long the cover, backdrop and title take to dissolve into the next song. */
private const val TRACK_CHANGE_MS = 900

/** The bubble on the seek bar where the next transition starts. */
private val MIX_BUBBLE_SIZE = 12.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekSection(
    playbackState: PlaybackState,
    mixPoint: MixPoint?,
    ink: Color,
    inkSecondary: Color,
    accent: Color,
    onSeekTo: (Long) -> Unit
) {
    var isUserSeeking by remember { mutableStateOf(false) }
    var seekProgress by remember { mutableFloatStateOf(0f) }
    // After a release the bar holds where the finger left it until playback gets there (or a
    // short timeout), instead of snapping back to the old position for a moment.
    // Tied to the track: a seek near the end must not hold the bar on the next song.
    var pendingSeekMs by remember(playbackState.currentTrack?.id) { mutableStateOf<Long?>(null) }
    LaunchedEffect(pendingSeekMs) {
        if (pendingSeekMs != null) {
            kotlinx.coroutines.delay(SEEK_HOLD_TIMEOUT_MS)
            pendingSeekMs = null
        }
    }
    val holdingSeek = pendingSeekMs?.let { kotlin.math.abs(playbackState.positionMs - it) >= SEEK_SETTLE_MS } == true
    // Once playback got there the hold is over: at 2x it would move past the margin before the
    // timeout and pull the bar back.
    LaunchedEffect(holdingSeek, pendingSeekMs) {
        if (!holdingSeek) pendingSeekMs = null
    }
    val showSeek = isUserSeeking || holdingSeek
    val durationMs = playbackState.durationMs.coerceAtLeast(1L)
    val progress = if (showSeek) {
        seekProgress
    } else {
        (playbackState.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }
    val shownPositionMs = if (showSeek) (seekProgress * durationMs).toLong() else playbackState.positionMs
    // The scrubber answers the finger: the track thickens and the time brightens while seeking.
    val seekSpec = if (LocalMotionPreferences.current.reduceMotion) snap<Float>() else Springs.snappy()
    val trackScale by animateFloatAsState(if (isUserSeeking) SEEK_ACTIVE_TRACK_SCALE else 1f, seekSpec, label = "seekTrack")
    val timeScale by animateFloatAsState(if (isUserSeeking) SEEK_ACTIVE_TIME_SCALE else 1f, seekSpec, label = "seekTime")
    val timeColor by animateColorAsState(
        if (isUserSeeking) ink else inkSecondary,
        MotionSpecs.enter(Durations.MICRO),
        label = "seekTimeColor"
    )
    val seekHaptics = rememberLFlyHaptics()
    // The planned transition, as fractions of the song: a bubble where it starts, a tint while it lasts.
    val mix = mixPoint
        ?.takeIf { it.trackId == playbackState.currentTrack?.id && playbackState.durationMs > 0 }
        ?.let {
            (it.startMs.toFloat() / durationMs).coerceIn(0f, 1f) to (it.endMs.toFloat() / durationMs).coerceIn(0f, 1f)
        }

    Column(modifier = Modifier.fillMaxWidth()) {
        Slider(
            value = progress,
            onValueChange = {
                // A tick as the finger crosses the start of the planned mix.
                val bubble = mix?.first
                if (isUserSeeking && bubble != null && (seekProgress - bubble) * (it - bubble) < 0f) {
                    seekHaptics.play(Haptic.Tick)
                }
                isUserSeeking = true
                seekProgress = it
            },
            onValueChangeFinished = {
                isUserSeeking = false
                val target = (seekProgress * durationMs).toLong()
                pendingSeekMs = target
                onSeekTo(target)
            },
            colors = SliderDefaults.colors(
                thumbColor = Color.Transparent,
                activeTrackColor = ink,
                inactiveTrackColor = ink.copy(alpha = 0.18f)
            ),
            thumb = { Spacer(modifier = Modifier.size(0.dp)) },
            track = { sliderState ->
                val start = sliderState.valueRange.start
                val end = sliderState.valueRange.endInclusive
                val fraction = if (end > start) {
                    ((sliderState.value - start) / (end - start)).coerceIn(0f, 1f)
                } else 0f
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(MIX_BUBBLE_SIZE),
                    contentAlignment = Alignment.CenterStart
                ) {
                    val trackWidth = maxWidth
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .graphicsLayer {
                                scaleY = trackScale
                            }
                            .clip(RoundedCornerShape(50))
                            .background(ink.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        mix?.let { (start, end) ->
                            Box(
                                modifier = Modifier
                                    .offset(x = trackWidth * start)
                                    .width(trackWidth * (end - start))
                                    .fillMaxHeight()
                                    .background(accent.copy(alpha = 0.55f))
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .fillMaxHeight()
                                .background(ink)
                        )
                    }
                    mix?.let { (start, _) ->
                        Box(
                            modifier = Modifier
                                .offset(x = trackWidth * start - MIX_BUBBLE_SIZE / 2)
                                .size(MIX_BUBBLE_SIZE)
                                .clip(CircleShape)
                                .background(accent)
                                .border(2.dp, ink, CircleShape)
                        )
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatPlayerTime(shownPositionMs),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                color = timeColor,
                modifier = Modifier.graphicsLayer {
                    scaleX = timeScale
                    scaleY = timeScale
                    transformOrigin = TransformOrigin(0f, 0.5f)
                }
            )
            playbackState.streamProvider?.takeIf { it.isNotBlank() }?.let { provider ->
                Text(
                    text = provider,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = accent.copy(alpha = 0.90f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
            Text(
                text = formatPlayerTime(playbackState.durationMs),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                color = timeColor,
                modifier = Modifier.graphicsLayer {
                    scaleX = timeScale
                    scaleY = timeScale
                    transformOrigin = TransformOrigin(1f, 0.5f)
                }
            )
        }
    }
}

/** The seek track thickens to this while the finger is on it (6 dp -> 10 dp). */
private const val SEEK_ACTIVE_TRACK_SCALE = 1.67f
private const val SEEK_ACTIVE_TIME_SCALE = 1.08f
/** After a seek, the bar holds the target until playback is this close to it... */
private const val SEEK_SETTLE_MS = 1500L
/** ...or this long has passed. */
private const val SEEK_HOLD_TIMEOUT_MS = 1500L

@Composable
private fun TransportRow(
    playbackState: PlaybackState,
    ink: Color,
    accent: Color,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit
) {
    val playLabel = stringResource(R.string.player_play)
    val pauseLabel = stringResource(R.string.player_pause)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TransportSkipButton(
            painter = painterResource(R.drawable.flamingo_rewind),
            contentDescription = stringResource(R.string.player_previous),
            ink = ink,
            direction = -1,
            onClick = onPrevious
        )

        Box(modifier = Modifier.size(76.dp), contentAlignment = Alignment.Center) {
            if (playbackState.isLoading) {
                CircularProgressIndicator(
                    color = accent,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(44.dp)
                )
            } else {
                val playSource = remember { MutableInteractionSource() }
                TransportBubble(source = playSource, ink = ink, size = 76.dp)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(76.dp)
                        .pressScale(playSource, pressedScale = 0.86f)
                        .clickable(
                            interactionSource = playSource,
                            indication = null,
                            role = Role.Button,
                            onClick = onPlayPause
                        )
                        .semantics {
                            contentDescription = if (playbackState.isPlaying) pauseLabel else playLabel
                        }
                ) {
                    // Pause and play trade places: the old glyph shrinks away as the new one
                    // grows in, so the button reads as one control changing state.
                    AnimatedContent(
                        targetState = playbackState.isPlaying,
                        transitionSpec = {
                            (fadeIn(tween(160)) + scaleIn(spring(dampingRatio = 0.6f, stiffness = 520f), initialScale = 0.5f)) togetherWith
                                (fadeOut(tween(110)) + scaleOut(tween(140), targetScale = 0.5f))
                        },
                        label = "transportPlayPause"
                    ) { playing ->
                        Icon(
                            painter = painterResource(if (playing) R.drawable.flamingo_pause else R.drawable.flamingo_play),
                            contentDescription = null,
                            tint = ink,
                            modifier = Modifier.size(46.dp)
                        )
                    }
                }
            }
        }

        TransportSkipButton(
            painter = painterResource(R.drawable.flamingo_fforward),
            contentDescription = stringResource(R.string.player_next),
            ink = ink,
            direction = 1,
            onClick = onNext
        )
    }
}

/** The soft disc that lights up behind a transport button while it is held, as on iOS. */
@Composable
private fun TransportBubble(source: MutableInteractionSource, ink: Color, size: Dp) {
    val pressed by source.collectIsPressedAsState()
    val alpha by animateFloatAsState(
        targetValue = if (pressed) 0.14f else 0f,
        animationSpec = if (pressed) tween(60) else tween(260),
        label = "transportBubble"
    )
    val scale by animateFloatAsState(
        targetValue = if (pressed) 1f else 0.8f,
        animationSpec = if (pressed) spring(dampingRatio = 1f, stiffness = 1200f) else tween(260),
        label = "transportBubbleScale"
    )
    Box(
        Modifier
            .size(size)
            .graphicsLayer {
                this.alpha = alpha
                scaleX = scale
                scaleY = scale
            }
            .background(ink, CircleShape)
    )
}

/**
 * Previous / next: the glyph sinks under the finger and, on a tap, darts a few dp the way the
 * song is going before springing home.
 */
@Composable
private fun TransportSkipButton(
    painter: androidx.compose.ui.graphics.painter.Painter,
    contentDescription: String,
    ink: Color,
    direction: Int,
    onClick: () -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val nudge = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val reduceMotion = LocalMotionPreferences.current.reduceMotion
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(66.dp)) {
        TransportBubble(source = source, ink = ink, size = 62.dp)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(62.dp)
                .pressScale(source, pressedScale = 0.84f)
                .clickable(
                    interactionSource = source,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = contentDescription
                ) {
                    onClick()
                    if (!reduceMotion) scope.launch {
                        nudge.snapTo(0f)
                        nudge.animateTo(1f, tween(90, easing = FastOutLinearInEasing))
                        nudge.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 380f))
                    }
                }
        ) {
            Icon(
                painter = painter,
                contentDescription = contentDescription,
                tint = ink,
                modifier = Modifier
                    .size(38.dp)
                    .graphicsLayer { translationX = nudge.value * direction * 7.dp.toPx() }
            )
        }
    }
}

@Composable
private fun AmbientGlow(
    gradient: ArtworkGradient,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "playerAmbient")
    val drift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(16000, easing = FastOutSlowInEasing),
            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
        ),
        label = "playerAmbientDrift"
    )
    Canvas(modifier = modifier) {
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(gradient.top.copy(alpha = 0.26f), Color.Transparent),
                center = Offset(size.width * (0.18f + 0.18f * drift), size.height * 0.34f),
                radius = size.width * 0.95f
            )
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(gradient.bottom.copy(alpha = 0.34f), Color.Transparent),
                center = Offset(size.width * (0.82f - 0.14f * drift), size.height * 0.72f),
                radius = size.width * 0.85f
            )
        )
    }
}

@Composable
private fun CurrentLyricStrip(
    lyrics: Lyrics?,
    positionMs: Long,
    isLoading: Boolean,
    highlightMode: HighlightMode,
    ink: Color,
    inkSecondary: Color,
    accent: Color,
    onClick: () -> Unit
) {
    val lines = lyrics?.lines.orEmpty()
    val index = if (lines.isEmpty()) -1 else activeLineIndex(lines, positionMs)
    val activeLine = lines.getOrNull(index)
    val activeText = activeLine?.text?.takeIf { it.isNotBlank() }
        ?: lyrics?.plainLyrics?.lineSequence()?.firstOrNull { it.isNotBlank() }
    val shown = when {
        isLoading -> stringResource(R.string.lyrics_loading)
        activeText != null -> activeText
        // Lyrics are there, the voice just hasn't started (or is in a break): a note, not "not found".
        lines.isNotEmpty() -> "♪"
        else -> stringResource(if (lyrics?.unreachable == true) R.string.lyrics_unreachable else R.string.lyrics_not_found)
    }
    val timed = activeLine != null && activeLine.text.isNotBlank()
    val nextLineStart = lines.getOrNull(index + 1)?.timeMs
    val words = if (timed && highlightMode != HighlightMode.LINE) {
        LyricsTiming.wordTimingsForLine(activeLine, nextLineStart)
    } else {
        emptyList()
    }
    val sweepTarget = when {
        !timed -> 0f
        highlightMode == HighlightMode.LINE || words.size < 2 -> 1f
        else -> LyricsTiming.wordProgress(words, positionMs)
    }
    val motion = LocalMotionPreferences.current
    val sweep = remember(activeLine?.timeMs) {
        Animatable(if (sweepTarget >= 1f) 1f else 0f)
    }
    LaunchedEffect(activeLine?.timeMs, sweepTarget, motion.reduceMotion) {
        if (motion.reduceMotion) {
            sweep.snapTo(sweepTarget)
        } else {
            sweep.animateTo(sweepTarget, tween(160, easing = LinearEasing))
        }
    }
    val reveal = if (motion.reduceMotion) sweepTarget else sweep.value
    val textStyle = MaterialTheme.typography.bodyLarge.copy(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        textDirection = TextDirection.Content
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 30.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        AnimatedContent(
            targetState = shown,
            transitionSpec = {
                val ms = if (motion.reduceMotion) 0 else 300
                val enter = slideInVertically(tween(ms, easing = FastOutSlowInEasing)) { it / 2 } +
                    fadeIn(tween(if (motion.reduceMotion) 0 else 180)) +
                    scaleIn(tween(ms), initialScale = 0.97f)
                val exit = slideOutVertically(tween(if (motion.reduceMotion) 0 else 240)) { -it / 3 } +
                    fadeOut(tween(if (motion.reduceMotion) 0 else 140)) +
                    scaleOut(tween(if (motion.reduceMotion) 0 else 240), targetScale = 1.01f)
                ContentTransform(enter, exit, sizeTransform = SizeTransform(clip = false))
            },
            contentAlignment = Alignment.CenterStart,
            label = "currentLyric"
        ) { line ->
            val fromRight = remember(line) { readFromRight(line) == true }
            // Where the words stand in the row: the light goes along them, not along the whole row.
            var from by remember(line) { mutableFloatStateOf(0f) }
            var to by remember(line) { mutableFloatStateOf(0f) }
            Box(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = line,
                    style = textStyle,
                    color = when {
                        isLoading || activeText == null -> inkSecondary
                        timed -> ink.copy(alpha = 0.64f)
                        else -> ink
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = {
                        from = it.getLineLeft(0)
                        to = it.getLineRight(0)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                if (timed && !isLoading) {
                    Text(
                        text = line,
                        style = textStyle.copy(
                            shadow = Shadow(
                                color = accent.copy(alpha = 0.55f),
                                offset = Offset.Zero,
                                blurRadius = 14f
                            )
                        ),
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .matchParentSize()
                            .drawWithContent {
                                val lit = (to - from) * reveal
                                when {
                                    reveal >= 1f -> drawContent()
                                    fromRight -> clipRect(left = to - lit) { this@drawWithContent.drawContent() }
                                    else -> clipRect(right = from + lit) { this@drawWithContent.drawContent() }
                                }
                            }
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerActionRow(
    lyricsOpen: Boolean,
    queueOpen: Boolean,
    shuffleEnabled: Boolean,
    repeatMode: RepeatMode,
    autoplayEnabled: Boolean,
    ink: Color,
    inkSecondary: Color,
    accent: Color,
    onToggleLyrics: () -> Unit,
    onToggleQueue: () -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onOpenOutput: () -> Unit,
    onOpenParty: () -> Unit,
    isPartyActive: Boolean
) {
    val repeatIcon = if (repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat
    val motion = LocalMotionPreferences.current
    val slideMs = if (motion.reduceMotion) 0 else 240
    val contentMs = if (motion.reduceMotion) 0 else 180

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Both capsules share the wider, three-segment footprint so the glyphs
        // either side never move when the content changes width.
        val widest = 44.dp * 2 + 56.dp * 3 + 2.dp
        val edgeInset = ((maxWidth - widest) / 4).coerceAtLeast(0.dp)
        val toStart by animateFloatAsState(
            targetValue = if (queueOpen) 1f else 0f,
            animationSpec = tween(slideMs, easing = FastOutSlowInEasing),
            label = "playerBottomPillSlide",
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = edgeInset),
            contentAlignment = Alignment.CenterStart,
        ) {
            AnimatedVisibility(
                visible = !queueOpen,
                enter = fadeIn(tween(contentMs, delayMillis = if (motion.reduceMotion) 0 else 120)),
                exit = fadeOut(tween(if (motion.reduceMotion) 0 else 120)),
                modifier = Modifier.align(Alignment.CenterStart),
            ) {
                ActionGlyph(
                    icon = Icons.Default.Lyrics,
                    description = stringResource(R.string.player_lyrics),
                    tint = if (lyricsOpen) accent else inkSecondary,
                    background = ink,
                    onClick = onToggleLyrics,
                )
            }

            AnimatedContent(
                // Laid out across the row and placed by hand: centred at 0,
                // flush with the lyrics glyph at 1. Read only during placement,
                // so the slide does not recompose the player.
                modifier = Modifier.layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minWidth = 0))
                    layout(constraints.maxWidth, placeable.height) {
                        val centred = (constraints.maxWidth - placeable.width) / 2f
                        placeable.place((centred * (1f - toStart)).roundToInt(), 0)
                    }
                },
                targetState = queueOpen,
                transitionSpec = {
                    ContentTransform(
                        fadeIn(tween(contentMs, delayMillis = if (motion.reduceMotion) 0 else 140)),
                        fadeOut(tween(if (motion.reduceMotion) 0 else 140)),
                        sizeTransform = SizeTransform(clip = false) { _, _ ->
                            tween(if (motion.reduceMotion) 0 else 220)
                        },
                    )
                },
                label = "playerBottomPill",
            ) { showQueueModes ->
                if (showQueueModes) {
                    Pill {
                        PillSegment(
                            icon = Icons.Default.Shuffle,
                            description = stringResource(R.string.player_shuffle),
                            tint = if (shuffleEnabled) accent else inkSecondary,
                            highlighted = shuffleEnabled,
                            onClick = onToggleShuffle,
                        )
                        PillDivider(ink)
                        PillSegment(
                            icon = repeatIcon,
                            description = stringResource(R.string.player_repeat),
                            tint = if (repeatMode != RepeatMode.OFF) accent else inkSecondary,
                            highlighted = repeatMode != RepeatMode.OFF,
                            onClick = onToggleRepeat,
                        )
                        PillDivider(ink)
                        PillSegment(
                            icon = Icons.Default.AllInclusive,
                            description = stringResource(R.string.queue_autoplay_compact),
                            tint = if (autoplayEnabled) accent else inkSecondary,
                            highlighted = autoplayEnabled,
                            onClick = onToggleAutoplay,
                        )
                    }
                } else {
                    Pill {
                        // Where the music is heard: earbuds, headphones, car, speaker, Cast, another LFly.
                        val (listeningIcon, elsewhere) = org.sonora.android.ui.components.rememberListeningIcon()
                        PillSegment(
                            icon = listeningIcon,
                            description = stringResource(R.string.audio_output_title),
                            tint = if (elsewhere) org.sonora.android.ui.components.ConnectGreen else inkSecondary,
                            highlighted = elsewhere,
                            onClick = onOpenOutput,
                        )
                        PillDivider(ink)
                        PillSegment(
                            icon = Icons.Default.Groups,
                            description = stringResource(R.string.player_party),
                            tint = if (isPartyActive) accent else inkSecondary,
                            highlighted = isPartyActive,
                            onClick = onOpenParty,
                        )
                    }
                }
            }

            Box(Modifier.align(Alignment.CenterEnd)) {
                ActionGlyph(
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    description = stringResource(R.string.player_queue),
                    tint = if (queueOpen) accent else inkSecondary,
                    background = ink,
                    onClick = onToggleQueue,
                )
            }
        }
    }
}

@Composable
private fun ActionGlyph(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    tint: Color,
    background: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(background.copy(alpha = 0.14f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = tint,
            modifier = Modifier.size(23.dp)
        )
    }
}

@Composable
private fun Pill(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        modifier = Modifier
            .height(44.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.12f)),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
private fun PillDivider(ink: Color) {
    Box(
        modifier = Modifier
            .width(1.dp)
            .fillMaxHeight()
            .background(ink.copy(alpha = 0.18f))
    )
}

@Composable
private fun PillSegment(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    tint: Color,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .width(56.dp)
            .fillMaxHeight()
            .background(if (highlighted) Color.White.copy(alpha = 0.08f) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    }
}

@Composable
private fun MicroControls(
    playbackState: PlaybackState,
    inkSecondary: Color,
    accent: Color,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit
) {
    val repeatIcon = when (playbackState.repeatMode) {
        RepeatMode.OFF -> Icons.Default.Repeat
        RepeatMode.ALL -> Icons.Default.Repeat
        RepeatMode.ONE -> Icons.Default.RepeatOne
    }
    val repeatActive = playbackState.repeatMode != RepeatMode.OFF

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onToggleShuffle, modifier = Modifier.size(42.dp)) {
            Icon(
                imageVector = Icons.Default.Shuffle,
                contentDescription = stringResource(R.string.player_shuffle),
                tint = if (playbackState.isShuffle) accent else inkSecondary,
                modifier = Modifier.size(21.dp)
            )
        }
        Spacer(modifier = Modifier.width(18.dp))
        IconButton(onClick = onToggleRepeat, modifier = Modifier.size(42.dp)) {
            Icon(
                imageVector = repeatIcon,
                contentDescription = stringResource(R.string.player_repeat),
                tint = if (repeatActive) accent else inkSecondary,
                modifier = Modifier.size(21.dp)
            )
        }
    }
}

@Composable
private fun UtilityBar(
    ink: Color,
    inkSecondary: Color,
    accent: Color,
    isLyricsOpen: Boolean,
    isPartyActive: Boolean,
    onOpenLyrics: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenParty: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        UtilityItem(
            icon = Icons.Default.Lyrics,
            label = stringResource(R.string.player_lyrics),
            tint = if (isLyricsOpen) accent else inkSecondary,
            onClick = onOpenLyrics
        )
        UtilityItem(
            icon = Icons.AutoMirrored.Filled.QueueMusic,
            label = stringResource(R.string.player_queue),
            tint = inkSecondary,
            onClick = onOpenQueue
        )
        UtilityItem(
            icon = Icons.Default.Groups,
            label = stringResource(R.string.player_party),
            tint = if (isPartyActive) accent else inkSecondary,
            onClick = onOpenParty
        )
    }
}

@Composable
private fun UtilityItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = tint,
            maxLines = 1,
            textAlign = TextAlign.Center
        )
    }
}

private fun formatPlayerTime(millis: Long): String {
    val totalSeconds = (millis / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format("%d:%02d", minutes, seconds)
}

/**
 * Immersive player: shrinks the full-width cover slot to a centred square card, [top] below the
 * slot's top edge and [side] in from its sides. [collapse] (0..1, the queue opening) eases the
 * inset back to nothing so the card lands exactly on the queue's thumbnail.
 */
private fun Modifier.immersiveCardInset(
    top: Dp,
    side: Dp,
    bottom: Dp,
    collapse: () -> Float
): Modifier = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val keep = 1f - collapse().coerceIn(0f, 1f)
    val topPx = top.toPx() * keep
    val squareSide = minOf(width - side.toPx() * 2f, height - top.toPx() - bottom.toPx()).coerceAtLeast(1f)
    val cardW = (width - (width - squareSide) * keep).toInt().coerceAtLeast(1)
    val cardH = (height - (height - squareSide) * keep).toInt().coerceAtLeast(1)
    val placeable = measurable.measure(Constraints.fixed(cardW, cardH))
    layout(width, height) {
        // Centred in the room left between the header and the title.
        val room = (height - top.toPx() - bottom.toPx() - squareSide).coerceAtLeast(0f)
        val y = (topPx + room / 2f * keep).toInt().coerceAtMost(height - cardH)
        placeable.place(((width - cardW) / 2f * keep).toInt(), y)
    }
}
