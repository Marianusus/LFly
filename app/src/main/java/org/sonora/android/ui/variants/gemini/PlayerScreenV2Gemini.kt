package org.sonora.android.ui.variants.gemini

import org.sonora.android.ui.player.v2.isSideways
import org.sonora.android.ui.theme.rememberInstantImage
import org.sonora.android.playback.writeMusicVolume
import org.sonora.android.playback.readMusicVolume
import org.sonora.android.playback.musicMaxVolume
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Favorite
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeMute
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.rounded.Airplay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import org.sonora.android.R
import org.sonora.android.api.ArtistCredit
import org.sonora.android.api.HighlightMode
import org.sonora.android.api.Lyrics
import org.sonora.android.api.Track
import org.sonora.android.api.TrackMetadata
import org.sonora.android.api.TranslationStatus
import org.sonora.android.api.lyrics.sources.LyricsProviderState
import org.sonora.android.api.lyrics.sources.LyricsSource
import org.sonora.android.connect.ConnectManager
import org.sonora.android.playback.AudioRouting
import org.sonora.android.playback.DownloadProgress
import org.sonora.android.playback.PlaybackState
import org.sonora.android.playback.audioVolumeFraction
import org.sonora.android.playback.audioVolumeIndex
import org.sonora.android.playback.automix.MixPoint
import org.sonora.android.ui.components.ArtistLinks
import org.sonora.android.ui.components.AudioOutputSheet
import org.sonora.android.ui.components.ConnectGreen
import org.sonora.android.ui.components.LocalTrackContextMenu
import org.sonora.android.ui.components.MarqueeText
import org.sonora.android.ui.components.PlayerPlaybackOptions
import org.sonora.android.ui.components.PlayerSharedKeys
import org.sonora.android.ui.components.PlayingOnBar
import org.sonora.android.ui.components.TrackActionsSheet
import org.sonora.android.ui.components.TrackAnchor
import org.sonora.android.ui.components.TrackSourceActions
import org.sonora.android.ui.components.playerHeroMorph
import org.sonora.android.ui.components.rememberAudioOutputLauncher
import org.sonora.android.ui.components.rememberListeningIcon
import org.sonora.android.ui.components.rememberPlayingElsewhere
import org.sonora.android.ui.haptics.Haptic
import org.sonora.android.ui.haptics.rememberLFlyHaptics
import org.sonora.android.ui.theme.LFlyFont
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.LocalMotionPreferences
import org.sonora.android.ui.theme.interTracking
import org.sonora.android.ui.theme.pressScale
import org.sonora.android.ui.theme.rememberHeartPulse
import java.util.Locale
import kotlin.math.abs

private enum class GeminiPlayerViewMode { NOW_PLAYING, LYRICS, QUEUE }

/** Below this height the cover, the full-size controls and the volume do not fit one above the other. */
private val GeminiTightHeight = 560.dp

private const val GEMINI_VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
private const val GEMINI_EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
fun PlayerScreenV2Gemini(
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
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    modifier: Modifier = Modifier,
) {
    // Keep compatibility references clean
    @Suppress("UNUSED_VARIABLE")
    val keepParams = arrayOf(downloadProgress, onToggleDownload, musixmatchEnabled, onToggleMusixmatch, lrclibEnabled, onToggleLrclib)

    val currentTrack = playbackState.currentTrack ?: return
    val feel = rememberLFlyHaptics()
    val scheme = LocalBackgroundScheme.current
    val motion = LocalMotionPreferences.current
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val scope = rememberCoroutineScope()

    val hapticPlayPause = {
        feel.play(if (playbackState.isPlaying) Haptic.Pause else Haptic.Play)
        onPlayPause()
    }
    val hapticNext = {
        feel.play(Haptic.SkipNext)
        onPlayNext()
    }
    val hapticPrevious = {
        feel.play(Haptic.SkipPrevious)
        onPlayPrevious()
    }
    val hapticShuffle = {
        feel.play(Haptic.Select)
        onToggleShuffle()
    }
    val hapticRepeat = {
        feel.play(Haptic.Select)
        onToggleRepeat()
    }
    val hapticAutoplay = {
        feel.play(Haptic.Select)
        onToggleAutoplay()
    }
    val hapticFavorite = {
        feel.play(if (isFavorite) Haptic.ToggleOff else Haptic.ToggleOn)
        onToggleFavorite(currentTrack)
    }

    var queueOpen by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var audioOutputOpen by remember { mutableStateOf(false) }
    val openAudioOutput = rememberAudioOutputLauncher { audioOutputOpen = true }
    val openTrackMenu: () -> Unit = {
        onRequestTrackMetadata(currentTrack)
        menuOpen = true
    }

    // Opening lyrics closes queue so the two never overlap.
    LaunchedEffect(isLyricsOpen) {
        if (isLyricsOpen && queueOpen) queueOpen = false
    }

    BackHandler(enabled = menuOpen) { menuOpen = false }
    BackHandler(enabled = queueOpen) { queueOpen = false }

    val viewMode = when {
        isLyricsOpen -> GeminiPlayerViewMode.LYRICS
        queueOpen -> GeminiPlayerViewMode.QUEUE
        else -> GeminiPlayerViewMode.NOW_PLAYING
    }

    // Grabber pull-to-dismiss feedback
    val dismissDragY = remember { Animatable(0f) }

    val sharedSurfaceModifier = if (sharedTransitionScope != null && animatedVisibilityScope != null) {
        with(sharedTransitionScope) {
            Modifier.sharedBounds(
                sharedContentState = rememberSharedContentState(PlayerSharedKeys.SURFACE),
                animatedVisibilityScope = animatedVisibilityScope,
                enter = fadeIn(),
                exit = fadeOut(),
                resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
            )
        }
    } else {
        Modifier
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .then(sharedSurfaceModifier)
            .clipToBounds()
            .graphicsLayer {
                translationY = dismissDragY.value
            }
            // Intercept background taps so they never leak to screens underneath.
            .pointerInput(Unit) {}
    ) {
        val screenWidth = maxWidth
        val screenHeight = maxHeight
        val sideways = isSideways(maxWidth, maxHeight)
        val tight = sideways || maxHeight < GeminiTightHeight

        // Animated 4-colour artwork mesh background (no blurred cover image).
        GeminiMeshBackground(
            artworkUrl = currentTrack.artworkUrl,
            fallbackAccent = scheme.accent,
            reduceMotion = motion.reduceMotion,
        )

        val grabber: @Composable () -> Unit = {
            // Top centred grabber handle to dismiss the player
            GeminiPlayerGrabber(
                height = if (tight) 28.dp else 44.dp,
                onDismiss = {
                    when {
                        queueOpen -> queueOpen = false
                        isLyricsOpen -> onToggleLyrics()
                        else -> backDispatcher?.onBackPressed()
                    }
                },
                onDragDelta = { delta ->
                    scope.launch {
                        dismissDragY.snapTo((dismissDragY.value + delta).coerceAtLeast(0f))
                    }
                },
                onDragEnd = {
                    scope.launch {
                        if (dismissDragY.value > 180f) {
                            dismissDragY.snapTo(0f)
                            when {
                                queueOpen -> queueOpen = false
                                isLyricsOpen -> onToggleLyrics()
                                else -> backDispatcher?.onBackPressed()
                            }
                        } else {
                            dismissDragY.animateTo(
                                0f,
                                if (motion.reduceMotion) snap() else spring(dampingRatio = 0.85f, stiffness = 420f),
                            )
                        }
                    }
                },
            )
        }

        val views: @Composable (Modifier) -> Unit = { place ->
            // Main content area switching seamlessly between Now Playing, Lyrics, and Queue
            AnimatedContent(
                targetState = viewMode,
                transitionSpec = {
                    val ms = if (motion.reduceMotion) 0 else 260
                    ContentTransform(
                        targetContentEnter = fadeIn(tween(ms, easing = FastOutSlowInEasing)),
                        initialContentExit = fadeOut(tween((ms * 0.7f).toInt().coerceAtLeast(0))),
                    )
                },
                label = "geminiPlayerMode",
                modifier = place,
            ) { mode ->
                when (mode) {
                    GeminiPlayerViewMode.NOW_PLAYING -> if (sideways) {
                        GeminiArtworkStage(
                            track = currentTrack,
                            playbackState = playbackState,
                            onPlayPrevious = hapticPrevious,
                            onPlayNext = hapticNext,
                            modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 14.dp),
                        )
                    } else {
                        GeminiNowPlayingBody(
                            tight = tight,
                            track = currentTrack,
                            playbackState = playbackState,
                            mixPoint = mixPoint,
                            isFavorite = isFavorite,
                            availableWidth = screenWidth,
                            availableHeight = screenHeight,
                            onPlayPause = hapticPlayPause,
                            onPlayNext = hapticNext,
                            onPlayPrevious = hapticPrevious,
                            onSeekTo = onSeekTo,
                            onArtistClick = onArtistClick,
                            onToggleFavorite = hapticFavorite,
                            onOpenMenu = openTrackMenu,
                            onOpenOutput = openAudioOutput,
                        )
                    }

                    GeminiPlayerViewMode.LYRICS -> {
                        Column(modifier = Modifier.fillMaxSize()) {
                            LyricsViewGemini(
                                track = currentTrack,
                                lyrics = lyrics,
                                isLoading = isLoadingLyrics,
                                playbackState = playbackState,
                                isFavorite = isFavorite,
                                translateLyrics = translateLyrics,
                                targetLang = targetLang,
                                translationStatus = lyricsTranslationStatus,
                                highlightMode = highlightMode,
                                onToggleTranslate = onToggleTranslate,
                                onTargetLangChange = onTargetLangChange,
                                onHighlightModeChange = onHighlightModeChange,
                                activeSource = activeLyricsSource,
                                sourceOrder = lyricsSourceOrder,
                                providerStates = lyricsProviderStates,
                                onSelectLyricsSource = onSelectLyricsSource,
                                lyricsOffsetMs = lyricsOffsetMs,
                                onAdjustLyricsOffset = onAdjustLyricsOffset,
                                onResetLyricsOffset = onResetLyricsOffset,
                                onToggleFavorite = hapticFavorite,
                                onOpenTrackMenu = openTrackMenu,
                                onSeekTo = onSeekTo,
                                onCloseToPlayer = onToggleLyrics,
                                titled = !tight,
                                modifier = Modifier.weight(1f),
                            )
                            if (!sideways) GeminiCompactPlaybackDeck(
                                seekBar = !tight,
                                playbackState = playbackState,
                                mixPoint = mixPoint,
                                onSeekTo = onSeekTo,
                                onPlayPause = hapticPlayPause,
                                onPlayPrevious = hapticPrevious,
                                onPlayNext = hapticNext,
                            )
                        }
                    }

                    GeminiPlayerViewMode.QUEUE -> {
                        Column(modifier = Modifier.fillMaxSize()) {
                            QueueViewGemini(
                                track = currentTrack,
                                playbackState = playbackState,
                                isFavorite = isFavorite,
                                autoplayEnabled = autoplayEnabled,
                                isPartyActive = isPartyActive,
                                onToggleFavorite = hapticFavorite,
                                onOpenTrackMenu = openTrackMenu,
                                onToggleShuffle = hapticShuffle,
                                onToggleRepeat = hapticRepeat,
                                onToggleAutoplay = hapticAutoplay,
                                onOpenParty = onOpenParty,
                                onTrackClick = onQueueTrackClick,
                                onRemoveTrack = onQueueRemove,
                                onClearUpcoming = onQueueClear,
                                onMoveQueueItem = onQueueMove,
                                sourceActions = sourceActions,
                                onCloseToPlayer = { queueOpen = false },
                                titled = !tight,
                                modifier = Modifier.weight(1f),
                            )
                            if (!sideways) GeminiCompactPlaybackDeck(
                                seekBar = !tight,
                                playbackState = playbackState,
                                mixPoint = mixPoint,
                                onSeekTo = onSeekTo,
                                onPlayPause = hapticPlayPause,
                                onPlayPrevious = hapticPrevious,
                                onPlayNext = hapticNext,
                            )
                        }
                    }
                }
            }
        }

        val bottomBar: @Composable () -> Unit = {
            // Three simple Apple Music bottom icons: Lyrics (bubble), AirPlay / Audio output, Queue
            GeminiPlayerBottomBar(
                margin = if (tight) 2.dp else 10.dp,
                lyricsActive = isLyricsOpen,
                queueActive = queueOpen,
                isPartyActive = isPartyActive,
                onToggleLyrics = {
                    feel.play(Haptic.Tick)
                    if (queueOpen) queueOpen = false
                    onToggleLyrics()
                },
                onOpenAudioOutput = {
                    feel.play(Haptic.Tick)
                    openAudioOutput()
                },
                onToggleQueue = {
                    feel.play(Haptic.Tick)
                    if (isLyricsOpen) {
                        onToggleLyrics()
                        queueOpen = true
                    } else {
                        queueOpen = !queueOpen
                    }
                },
            )
        }

        if (sideways) {
            // A phone on its side: cover, lyrics or queue on the left, the controls always on the right.
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)),
            ) {
                views(Modifier.weight(0.46f).fillMaxHeight())
                Column(modifier = Modifier.weight(0.54f).fillMaxHeight()) {
                    grabber()
                    GeminiTightControls(
                        track = currentTrack,
                        playbackState = playbackState,
                        mixPoint = mixPoint,
                        isFavorite = isFavorite,
                        onPlayPause = hapticPlayPause,
                        onPlayNext = hapticNext,
                        onPlayPrevious = hapticPrevious,
                        onSeekTo = onSeekTo,
                        onArtistClick = onArtistClick,
                        onToggleFavorite = hapticFavorite,
                        onOpenMenu = openTrackMenu,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                    // What is left goes to the volume, or to where the music plays, when it fits.
                    BoxWithConstraints(
                        modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        val elsewhere = rememberPlayingElsewhere()
                        if (maxHeight >= GeminiMinTouchTarget) {
                            if (elsewhere != null) {
                                PlayingOnBar(elsewhere = elsewhere, playing = playbackState.isPlaying, onClick = openAudioOutput)
                            } else {
                                GeminiVolumeBar()
                            }
                        }
                    }
                    bottomBar()
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                grabber()
                views(Modifier.fillMaxWidth().weight(1f))
                bottomBar()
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
                onToggleFavorite = hapticFavorite,
                onToggleDislike = {
                    feel.play(Haptic.Tap)
                    onToggleDislike(currentTrack)
                },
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
    }
}

@Composable
private fun GeminiPlayerGrabber(
    height: Dp,
    onDismiss: () -> Unit,
    onDragDelta: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val desc = stringResource(R.string.gemini_player_grabber_desc)
    // The detector outlives the page it was made for: a pull must close what is open now.
    val latestDelta by rememberUpdatedState(onDragDelta)
    val latestEnd by rememberUpdatedState(onDragEnd)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = { latestEnd() },
                    onDragCancel = { latestEnd() },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        latestDelta(dragAmount)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = 120.dp, height = height)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClickLabel = desc,
                    onClick = onDismiss,
                )
                .semantics { contentDescription = desc },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(width = 38.dp, height = 5.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.36f)),
            )
        }
    }
}

@Composable
private fun GeminiNowPlayingBody(
    tight: Boolean,
    track: Track,
    playbackState: PlaybackState,
    mixPoint: MixPoint?,
    isFavorite: Boolean,
    availableWidth: Dp,
    availableHeight: Dp,
    onPlayPause: () -> Unit,
    onPlayNext: () -> Unit,
    onPlayPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onArtistClick: (ArtistCredit) -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenMenu: () -> Unit,
    onOpenOutput: () -> Unit,
) {
    val elsewhere = rememberPlayingElsewhere()

    // Full width minus 32dp each side, safely capped on short screens so controls always fit cleanly.
    val coverSide = (availableWidth - 64.dp)
        .coerceAtMost((availableHeight - 390.dp).coerceAtLeast(180.dp))
        .coerceAtLeast(180.dp)

    if (tight) {
        // A window split in two: a smaller cover and the controls close together, all of them in view.
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 28.dp)) {
            GeminiArtworkStage(
                track = track,
                playbackState = playbackState,
                onPlayPrevious = onPlayPrevious,
                onPlayNext = onPlayNext,
                modifier = Modifier.fillMaxWidth().weight(1f).padding(vertical = 4.dp),
            )
            GeminiTightControls(
                track = track,
                playbackState = playbackState,
                mixPoint = mixPoint,
                isFavorite = isFavorite,
                onPlayPause = onPlayPause,
                onPlayNext = onPlayNext,
                onPlayPrevious = onPlayPrevious,
                onSeekTo = onSeekTo,
                onArtistClick = onArtistClick,
                onToggleFavorite = onToggleFavorite,
                onOpenMenu = onOpenMenu,
            )
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Centred square artwork stage
        GeminiArtworkStage(
            track = track,
            playbackState = playbackState,
            onPlayPrevious = onPlayPrevious,
            onPlayNext = onPlayNext,
            largest = coverSide,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )

        Spacer(Modifier.height(14.dp))

        // Left-aligned 20sp SemiBold title + 20sp 60% artist; right star & "…" translucent borderless circles
        GeminiTrackMetaRow(
            track = track,
            isFavorite = isFavorite,
            onArtistClick = onArtistClick,
            onToggleFavorite = onToggleFavorite,
            onOpenMenu = onOpenMenu,
        )

        Spacer(Modifier.height(16.dp))

        // Thin 4dp progress bar (grows when dragged) + timestamps beneath
        GeminiSeekBarSection(
            playbackState = playbackState,
            mixPoint = mixPoint,
            onSeekTo = onSeekTo,
        )

        Spacer(Modifier.height(20.dp))

        // Large filled white transport glyphs (44–56dp), zero circles, zero boxes
        GeminiTransportControls(
            isPlaying = playbackState.isPlaying,
            isLoading = playbackState.isLoading,
            playIconSize = 54.dp,
            skipIconSize = 44.dp,
            onPlayPause = onPlayPause,
            onPrevious = onPlayPrevious,
            onNext = onPlayNext,
        )

        Spacer(Modifier.height(22.dp))

        // Thin volume slider with speaker icons on both ends
        GeminiVolumeBar()

        if (elsewhere != null) {
            Spacer(Modifier.height(10.dp))
            PlayingOnBar(
                elsewhere = elsewhere,
                playing = playbackState.isPlaying,
                onClick = onOpenOutput,
            )
        }

        Spacer(Modifier.height(10.dp))
    }
}

/** The cover, square and centred in the room it is given; it settles back while the song is paused. */
@Composable
private fun GeminiArtworkStage(
    track: Track,
    playbackState: PlaybackState,
    onPlayPrevious: () -> Unit,
    onPlayNext: () -> Unit,
    modifier: Modifier = Modifier,
    largest: Dp = Dp.Infinity,
) {
    val motion = LocalMotionPreferences.current
    val coverScale by animateFloatAsState(
        targetValue = if (playbackState.isPlaying) 1f else 0.85f,
        animationSpec = if (motion.reduceMotion) snap() else spring(dampingRatio = 0.72f, stiffness = 320f),
        label = "geminiPausedCoverScale",
    )
    val coverElevation by animateDpAsState(
        targetValue = if (playbackState.isPlaying) 28.dp else 12.dp,
        animationSpec = if (motion.reduceMotion) snap() else spring(dampingRatio = 0.80f, stiffness = 320f),
        label = "geminiCoverShadow",
    )

    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        GeminiSwipeableArtwork(
            track = track,
            previousTrack = playbackState.queue.getOrNull(playbackState.currentIndex - 1),
            nextTrack = playbackState.queue.getOrNull(playbackState.currentIndex + 1),
            canGoPrevious = playbackState.hasPrevious,
            canGoNext = playbackState.hasNext,
            coverSide = minOf(largest, maxWidth, maxHeight),
            scale = coverScale,
            shadowElevation = coverElevation,
            onPrevious = onPlayPrevious,
            onNext = onPlayNext,
        )
    }
}

/** Title, progress and transport set close together, for a window too short for the full-size ones. */
@Composable
private fun GeminiTightControls(
    track: Track,
    playbackState: PlaybackState,
    mixPoint: MixPoint?,
    isFavorite: Boolean,
    onPlayPause: () -> Unit,
    onPlayNext: () -> Unit,
    onPlayPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onArtistClick: (ArtistCredit) -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        GeminiTrackMetaRow(
            track = track,
            isFavorite = isFavorite,
            onArtistClick = onArtistClick,
            onToggleFavorite = onToggleFavorite,
            onOpenMenu = onOpenMenu,
        )
        Spacer(Modifier.height(6.dp))
        GeminiSeekBarSection(
            playbackState = playbackState,
            mixPoint = mixPoint,
            onSeekTo = onSeekTo,
        )
        Spacer(Modifier.height(2.dp))
        GeminiTransportControls(
            isPlaying = playbackState.isPlaying,
            isLoading = playbackState.isLoading,
            playIconSize = 54.dp,
            skipIconSize = 44.dp,
            onPlayPause = onPlayPause,
            onPrevious = onPlayPrevious,
            onNext = onPlayNext,
        )
    }
}

@Composable
private fun GeminiSwipeableArtwork(
    track: Track,
    previousTrack: Track?,
    nextTrack: Track?,
    canGoPrevious: Boolean,
    canGoNext: Boolean,
    coverSide: Dp,
    scale: Float,
    shadowElevation: Dp,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val motion = LocalMotionPreferences.current
    val dragX = remember { Animatable(0f) }
    var widthPx by remember { mutableFloatStateOf(1f) }
    val shape = RoundedCornerShape(12.dp)

    val peekTrack = when {
        dragX.value > 0f -> previousTrack
        dragX.value < 0f -> nextTrack
        else -> null
    }

    Box(
        modifier = Modifier
            .size(coverSide)
            .playerHeroMorph()
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = dragX.value
            }
            .shadow(
                elevation = shadowElevation,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.50f),
                spotColor = Color.Black.copy(alpha = 0.65f),
            )
            .clip(shape)
            .background(Color.White.copy(alpha = 0.08f))
            .pointerInput(canGoPrevious, canGoNext) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        val threshold = widthPx * 0.25f
                        val current = dragX.value
                        scope.launch {
                            if (abs(current) > threshold) {
                                val forward = current < 0f
                                if (forward && canGoNext) onNext()
                                else if (!forward && canGoPrevious) onPrevious()
                                dragX.animateTo(0f, if (motion.reduceMotion) snap() else spring(dampingRatio = 0.85f, stiffness = 420f))
                            } else {
                                dragX.animateTo(0f, if (motion.reduceMotion) snap() else spring(dampingRatio = 0.85f, stiffness = 420f))
                            }
                        }
                    },
                    onDragCancel = {
                        scope.launch { dragX.animateTo(0f, tween(160)) }
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        val allowed = if (dragAmount < 0f) canGoNext else canGoPrevious
                        if (allowed) {
                            scope.launch {
                                dragX.snapTo((dragX.value + dragAmount * 0.65f).coerceIn(-widthPx * 0.45f, widthPx * 0.45f))
                            }
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val peekProgress = (abs(dragX.value) / (widthPx * 0.45f)).coerceIn(0f, 1f)
        if (peekTrack != null && !peekTrack.artworkUrl.isNullOrBlank() && peekProgress > 0.05f) {
            AsyncImage(
                model = rememberInstantImage(peekTrack.artworkUrl),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = peekProgress * 0.55f },
            )
        }

        Crossfade(
            targetState = track.artworkUrl to track.title,
            animationSpec = tween(if (motion.reduceMotion) 0 else 480),
            label = "geminiPlayerArtwork",
        ) { (url, title) ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (!url.isNullOrBlank()) {
                    AsyncImage(
                        model = rememberInstantImage(url),
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.35f),
                        modifier = Modifier.size(84.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GeminiTrackMetaRow(
    track: Track,
    isFavorite: Boolean,
    onArtistClick: (ArtistCredit) -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenMenu: () -> Unit,
) {
    val motion = LocalMotionPreferences.current
    val contextMenu = LocalTrackContextMenu.current
    val titleAnchor = remember { TrackAnchor() }
    val heartPulse = rememberHeartPulse(isFavorite)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Crossfade(
            targetState = track,
            animationSpec = tween(if (motion.reduceMotion) 0 else 320),
            modifier = Modifier.weight(1f),
            label = "geminiMetaCrossfade",
        ) { t ->
            Column(modifier = Modifier.fillMaxWidth()) {
                var titleScrolls by remember(t.title) { mutableStateOf(false) }
                MarqueeText(
                    text = t.title,
                    onOverflowChange = { titleScrolls = it },
                    style = TextStyle(
                        fontFamily = LFlyFont,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 20.sp,
                        lineHeight = 25.sp,
                        letterSpacing = interTracking(20f),
                    ),
                    color = Color.White,
                    modifier = Modifier
                        // Only a title that scrolls fades at its ends; a short one stays whole.
                        .then(if (titleScrolls) Modifier.geminiFadeEdges() else Modifier)
                        .fillMaxWidth()
                        .onGloballyPositioned { coords ->
                            if (coords.isAttached) titleAnchor.rect = coords.boundsInWindow()
                        }
                        .combinedClickable(
                            onClick = {},
                            onLongClick = {
                                if (contextMenu != null && titleAnchor.rect != Rect.Zero) {
                                    contextMenu.open(t, titleAnchor.rect)
                                }
                            },
                        ),
                )
                Spacer(Modifier.height(2.dp))
                ArtistLinks(
                    track = t,
                    style = TextStyle(
                        fontFamily = LFlyFont,
                        fontWeight = FontWeight.Normal,
                        fontSize = 20.sp,
                        lineHeight = 24.sp,
                        letterSpacing = interTracking(20f),
                    ),
                    color = Color.White.copy(alpha = 0.60f),
                    linksEnabled = true,
                    onArtistClick = onArtistClick,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Spacer(Modifier.width(8.dp))

        GeminiTranslucentCircleButton(
            contentDescription = stringResource(
                if (isFavorite) R.string.gemini_player_favorite_remove_desc
                else R.string.gemini_player_favorite_add_desc
            ),
            onClick = onToggleFavorite,
        ) {
            Icon(
                imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = null,
                // The heart LFly uses for favourites everywhere else.
                tint = if (isFavorite) Color(0xFFFF375F) else Color.White,
                modifier = Modifier
                    .size(19.dp)
                    .graphicsLayer {
                        val beat = heartPulse()
                        scaleX = beat
                        scaleY = beat
                    },
            )
        }

        GeminiTranslucentCircleButton(
            contentDescription = stringResource(R.string.player_more_desc),
            onClick = onOpenMenu,
        ) {
            Icon(
                imageVector = Icons.Default.MoreHoriz,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * Shared compact header for Lyrics and Queue views:
 * 48dp square artwork thumbnail on the left + title & artist + right translucent borderless circles.
 */
@Composable
internal fun GeminiPlayerCompactHeader(
    track: Track,
    isFavorite: Boolean,
    onArtworkTap: () -> Unit,
    onToggleFavorite: () -> Unit,
    trailingAction: @Composable () -> Unit,
    titled: Boolean = true,
) {
    if (!titled) {
        // A short window: only the button is left, over the faded top edge of what is below it.
        Box(
            modifier = Modifier
                .zIndex(1f)
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, 0) { placeable.place(0, 0) }
                }
                .fillMaxWidth()
                .padding(end = 16.dp),
            contentAlignment = Alignment.TopEnd,
        ) { trailingAction() }
        return
    }
    val heartPulse = rememberHeartPulse(isFavorite)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .shadow(8.dp, RoundedCornerShape(8.dp), ambientColor = Color.Black.copy(alpha = 0.4f))
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White.copy(alpha = 0.10f))
                .clickable(role = Role.Button, onClick = onArtworkTap),
            contentAlignment = Alignment.Center,
        ) {
            if (!track.artworkUrl.isNullOrBlank()) {
                AsyncImage(
                    model = rememberInstantImage(track.artworkUrl),
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = Icons.Default.MusicNote,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.45f),
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onArtworkTap,
                ),
        ) {
            Text(
                text = track.title,
                style = TextStyle(
                    fontFamily = LFlyFont,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    letterSpacing = interTracking(16f),
                ),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (track.artist.isNotBlank()) {
                Spacer(Modifier.height(1.dp))
                Text(
                    text = track.artist,
                    style = TextStyle(
                        fontFamily = LFlyFont,
                        fontWeight = FontWeight.Normal,
                        fontSize = 15.sp,
                        lineHeight = 19.sp,
                        letterSpacing = interTracking(15f),
                    ),
                    color = Color.White.copy(alpha = 0.62f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.width(4.dp))

        GeminiTranslucentCircleButton(
            contentDescription = stringResource(
                if (isFavorite) R.string.gemini_player_favorite_remove_desc
                else R.string.gemini_player_favorite_add_desc
            ),
            onClick = onToggleFavorite,
        ) {
            Icon(
                imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = null,
                // The heart LFly uses for favourites everywhere else.
                tint = if (isFavorite) Color(0xFFFF375F) else Color.White,
                modifier = Modifier
                    .size(18.dp)
                    .graphicsLayer {
                        val beat = heartPulse()
                        scaleX = beat
                        scaleY = beat
                    },
            )
        }

        trailingAction()
    }
}

/** Translucent borderless 32dp circular glyph inside a 44dp accessible hit target. */
@Composable
internal fun GeminiTranslucentCircleButton(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(GeminiMinTouchTarget)
            .pressScale(interaction, pressedScale = 0.88f)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
            content = content,
        )
    }
}

@Composable
private fun GeminiSeekBarSection(
    playbackState: PlaybackState,
    mixPoint: MixPoint?,
    onSeekTo: (Long) -> Unit,
    showProvider: Boolean = true,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val durationMs = playbackState.durationMs.coerceAtLeast(1L)
    val liveFraction = if (playbackState.durationMs > 0L) {
        (playbackState.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val shownFraction = if (dragging) dragFraction else liveFraction
    val shownPosMs = if (dragging) (dragFraction * durationMs).toLong() else playbackState.positionMs
    val remainingMs = (playbackState.durationMs - shownPosMs).coerceAtLeast(0L)

    val mixRange = mixPoint
        ?.takeIf { it.trackId == playbackState.currentTrack?.id && playbackState.durationMs > 0L }
        ?.let {
            (it.startMs.toFloat() / durationMs).coerceIn(0f, 1f) to
                (it.endMs.toFloat() / durationMs).coerceIn(0f, 1f)
        }

    Column(modifier = Modifier.fillMaxWidth()) {
        GeminiElasticSlider(
            fraction = shownFraction,
            isDragging = dragging,
            restHeight = 4.dp,
            activeHeight = 9.dp,
            contentDescription = stringResource(R.string.gemini_player_seek_slider_desc),
            highlightRange = mixRange,
            onDragStart = { f ->
                dragging = true
                dragFraction = f
            },
            onDrag = { f ->
                dragFraction = f
            },
            onDragEnd = { f ->
                dragging = false
                onSeekTo((f * durationMs).toLong())
            },
            onTap = { f ->
                onSeekTo((f * durationMs).toLong())
            },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = formatGeminiTime(shownPosMs),
                style = TextStyle(
                    fontFamily = LFlyFont,
                    fontWeight = FontWeight.Medium,
                    fontSize = 11.sp,
                    fontFeatureSettings = "tnum",
                ),
                color = Color.White.copy(alpha = if (dragging) 0.90f else 0.56f),
            )
            if (showProvider) {
                playbackState.streamProvider?.takeIf { it.isNotBlank() }?.let { provider ->
                    Text(
                        text = provider,
                        style = TextStyle(
                            fontFamily = LFlyFont,
                            fontWeight = FontWeight.Medium,
                            fontSize = 10.sp,
                        ),
                        color = Color.White.copy(alpha = 0.45f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
            Text(
                text = "-${formatGeminiTime(remainingMs)}",
                style = TextStyle(
                    fontFamily = LFlyFont,
                    fontWeight = FontWeight.Medium,
                    fontSize = 11.sp,
                    fontFeatureSettings = "tnum",
                ),
                color = Color.White.copy(alpha = if (dragging) 0.90f else 0.56f),
            )
        }
    }
}

/**
 * Apple Music elastic scrub bar: thin 4dp pill at rest, expands smoothly while dragged, no protruding thumb.
 */
@Composable
private fun GeminiElasticSlider(
    fraction: Float,
    isDragging: Boolean,
    restHeight: Dp,
    activeHeight: Dp,
    contentDescription: String,
    modifier: Modifier = Modifier,
    highlightRange: Pair<Float, Float>? = null,
    onDragStart: (Float) -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: (Float) -> Unit,
    onTap: (Float) -> Unit,
) {
    val motion = LocalMotionPreferences.current
    val barHeight by animateDpAsState(
        targetValue = if (isDragging) activeHeight else restHeight,
        animationSpec = if (motion.reduceMotion) snap() else spring(dampingRatio = 0.72f, stiffness = 460f),
        label = "geminiBarHeight",
    )

    val latestStart by rememberUpdatedState(onDragStart)
    val latestDrag by rememberUpdatedState(onDrag)
    val latestEnd by rememberUpdatedState(onDragEnd)
    val latestTap by rememberUpdatedState(onTap)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp)
            .semantics { this.contentDescription = contentDescription }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (size.width <= 0) return@detectTapGestures
                    latestTap((offset.x / size.width.toFloat()).coerceIn(0f, 1f))
                }
            }
            .pointerInput(Unit) {
                var current = 0f
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        if (size.width <= 0) return@detectHorizontalDragGestures
                        current = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        latestStart(current)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        if (size.width <= 0) return@detectHorizontalDragGestures
                        current = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        latestDrag(current)
                    },
                    onDragEnd = {
                        latestEnd(current)
                    },
                    onDragCancel = {
                        latestEnd(current)
                    },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val fullWidth = maxWidth
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(barHeight)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.22f)),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (highlightRange != null) {
                val (s, e) = highlightRange
                Box(
                    modifier = Modifier
                        .offset(x = fullWidth * s)
                        .width(fullWidth * (e - s).coerceAtLeast(0.01f))
                        .fillMaxHeight()
                        .background(Color.White.copy(alpha = 0.36f)),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .background(Color.White.copy(alpha = if (isDragging) 1f else 0.82f)),
            )
        }
    }
}

/** Large borderless white transport controls: no circles, no boxes. */
@Composable
private fun GeminiTransportControls(
    isPlaying: Boolean,
    isLoading: Boolean,
    playIconSize: Dp,
    skipIconSize: Dp,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    val motion = LocalMotionPreferences.current
    val playLabel = stringResource(R.string.player_play)
    val pauseLabel = stringResource(R.string.player_pause)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GeminiSkipGlyph(
            painter = painterResource(R.drawable.flamingo_rewind),
            contentDescription = stringResource(R.string.player_previous),
            iconSize = skipIconSize,
            direction = -1,
            onClick = onPrevious,
        )

        Box(
            modifier = Modifier.size(playIconSize + 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(playIconSize * 0.72f),
                )
            } else {
                val source = remember { MutableInteractionSource() }
                GeminiPressHalo(source = source, size = playIconSize + 20.dp)
                Box(
                    modifier = Modifier
                        .size(playIconSize + 20.dp)
                        .pressScale(source, pressedScale = 0.84f)
                        .clickable(
                            interactionSource = source,
                            indication = null,
                            role = Role.Button,
                            onClick = onPlayPause,
                        )
                        .semantics {
                            contentDescription = if (isPlaying) pauseLabel else playLabel
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(
                        targetState = isPlaying,
                        transitionSpec = {
                            if (motion.reduceMotion) {
                                fadeIn(snap()) togetherWith fadeOut(snap())
                            } else {
                                (fadeIn(tween(150)) + scaleIn(spring(dampingRatio = 0.65f, stiffness = 520f), initialScale = 0.55f)) togetherWith
                                    (fadeOut(tween(110)) + scaleOut(tween(130), targetScale = 0.55f))
                            }
                        },
                        label = "geminiPlayPause",
                    ) { playing ->
                        Icon(
                            painter = painterResource(
                                if (playing) R.drawable.flamingo_pause else R.drawable.flamingo_play
                            ),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(playIconSize),
                        )
                    }
                }
            }
        }

        GeminiSkipGlyph(
            painter = painterResource(R.drawable.flamingo_fforward),
            contentDescription = stringResource(R.string.player_next),
            iconSize = skipIconSize,
            direction = 1,
            onClick = onNext,
        )
    }
}

@Composable
private fun GeminiSkipGlyph(
    painter: Painter,
    contentDescription: String,
    iconSize: Dp,
    direction: Int,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val nudge = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val reduceMotion = LocalMotionPreferences.current.reduceMotion

    Box(
        modifier = Modifier.size(iconSize + 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        GeminiPressHalo(source = source, size = iconSize + 18.dp)
        Box(
            modifier = Modifier
                .size(iconSize + 20.dp)
                .pressScale(source, pressedScale = 0.84f)
                .clickable(
                    interactionSource = source,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = contentDescription,
                ) {
                    onClick()
                    if (!reduceMotion) {
                        scope.launch {
                            nudge.snapTo(0f)
                            nudge.animateTo(1f, tween(85, easing = FastOutLinearInEasing))
                            nudge.animateTo(0f, spring(dampingRatio = 0.52f, stiffness = 380f))
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painter,
                contentDescription = contentDescription,
                tint = Color.White,
                modifier = Modifier
                    .size(iconSize)
                    .graphicsLayer { translationX = nudge.value * direction * 6.dp.toPx() },
            )
        }
    }
}

/** Subtle glow visible only while a transport glyph is actively pressed, invisible at rest. */
@Composable
private fun GeminiPressHalo(source: MutableInteractionSource, size: Dp) {
    val pressed by source.collectIsPressedAsState()
    val alpha by animateFloatAsState(
        targetValue = if (pressed) 0.14f else 0f,
        animationSpec = if (pressed) tween(55) else tween(220),
        label = "geminiHaloAlpha",
    )
    if (alpha > 0.005f) {
        Box(
            modifier = Modifier
                .size(size)
                .graphicsLayer { this.alpha = alpha }
                .background(Color.White, CircleShape),
        )
    }
}

/**
 * Thin Apple Music volume slider flanked by quiet speaker glyphs,
 * synced live with Android STREAM_MUSIC (or remote Connect device volume).
 */
@Composable
private fun GeminiVolumeBar() {
    val context = LocalContext.current
    val feel = rememberLFlyHaptics()
    val manager = remember(context) { AudioRouting.manager(context) }
    val following by ConnectManager.following.collectAsStateWithLifecycle()
    val remoteVol by ConnectManager.remoteVolume.collectAsStateWithLifecycle()
    val useRemote = following != null && remoteVol >= 0

    var localLevel by remember { mutableFloatStateOf(readMusicVolume(manager)) }
    var maxVolume by remember { mutableIntStateOf(musicMaxVolume(manager)) }
    var dragging by remember { mutableStateOf(false) }
    var dragLevel by remember { mutableFloatStateOf(0f) }

    DisposableEffect(manager) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val stream = intent.getIntExtra(GEMINI_EXTRA_VOLUME_STREAM_TYPE, -1)
                if (stream == AudioManager.STREAM_MUSIC && !dragging) {
                    maxVolume = musicMaxVolume(manager)
                    localLevel = readMusicVolume(manager)
                }
            }
        }
        val filter = IntentFilter(GEMINI_VOLUME_CHANGED_ACTION)
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    val liveLevel = if (useRemote) (remoteVol / 100f).coerceIn(0f, 1f) else localLevel
    val shownLevel = if (dragging) dragLevel else liveLevel

    fun applyLevel(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        if (useRemote) {
            ConnectManager.setRemoteVolume((clamped * 100f).toInt())
        } else {
            localLevel = clamped
            writeMusicVolume(manager, clamped, maxVolume)
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(GeminiMinTouchTarget)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                ) {
                    feel.play(Haptic.Tick)
                    applyLevel(shownLevel - 0.10f)
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (shownLevel <= 0.01f) {
                    Icons.AutoMirrored.Filled.VolumeMute
                } else {
                    Icons.AutoMirrored.Filled.VolumeDown
                },
                contentDescription = stringResource(R.string.gemini_player_volume_down_desc),
                tint = Color.White.copy(alpha = 0.56f),
                modifier = Modifier.size(18.dp),
            )
        }

        GeminiElasticSlider(
            fraction = shownLevel,
            isDragging = dragging,
            restHeight = 4.dp,
            activeHeight = 8.dp,
            contentDescription = stringResource(R.string.gemini_player_volume_slider_desc),
            modifier = Modifier.weight(1f),
            onDragStart = { f ->
                dragging = true
                dragLevel = f
                applyLevel(f)
            },
            onDrag = { f ->
                dragLevel = f
                applyLevel(f)
            },
            onDragEnd = { f ->
                dragging = false
                applyLevel(f)
            },
            onTap = { f ->
                applyLevel(f)
            },
        )

        Box(
            modifier = Modifier
                .size(GeminiMinTouchTarget)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                ) {
                    feel.play(Haptic.Tick)
                    applyLevel(shownLevel + 0.10f)
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                contentDescription = stringResource(R.string.gemini_player_volume_up_desc),
                tint = Color.White.copy(alpha = 0.56f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** Compact transport deck shown under Lyrics and Queue so playback stays effortless; a short window does without its [seekBar]. */
@Composable
private fun GeminiCompactPlaybackDeck(
    seekBar: Boolean,
    playbackState: PlaybackState,
    mixPoint: MixPoint?,
    onSeekTo: (Long) -> Unit,
    onPlayPause: () -> Unit,
    onPlayPrevious: () -> Unit,
    onPlayNext: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 4.dp),
    ) {
        if (seekBar) {
            GeminiSeekBarSection(
                playbackState = playbackState,
                mixPoint = mixPoint,
                onSeekTo = onSeekTo,
                showProvider = false,
            )
            Spacer(Modifier.height(6.dp))
        }
        GeminiTransportControls(
            isPlaying = playbackState.isPlaying,
            isLoading = playbackState.isLoading,
            playIconSize = 42.dp,
            skipIconSize = 34.dp,
            onPlayPause = onPlayPause,
            onPrevious = onPlayPrevious,
            onNext = onPlayNext,
        )
    }
}

/**
 * Three bare iOS 26 Apple Music bottom controls:
 * Lyrics speech bubble · AirPlay / audio output · Queue list.
 */
@Composable
private fun GeminiPlayerBottomBar(
    margin: Dp,
    lyricsActive: Boolean,
    queueActive: Boolean,
    isPartyActive: Boolean,
    onToggleLyrics: () -> Unit,
    onOpenAudioOutput: () -> Unit,
    onToggleQueue: () -> Unit,
) {
    val (listeningIcon, elsewhere) = rememberListeningIcon()
    val outputIcon = if (elsewhere) listeningIcon else Icons.Rounded.Airplay
    val outputTint = when {
        elsewhere -> ConnectGreen
        isPartyActive -> Color.White
        else -> Color.White.copy(alpha = 0.65f)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = margin),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GeminiBottomIconToggle(
            active = lyricsActive,
            contentDescription = stringResource(R.string.gemini_player_lyrics_tab_desc),
            onClick = onToggleLyrics,
        ) { tint ->
            GeminiLyricsBubbleIcon(
                filled = lyricsActive,
                tint = tint,
                modifier = Modifier.size(22.dp),
            )
        }

        GeminiBottomIconToggle(
            active = false,
            contentDescription = stringResource(R.string.gemini_player_airplay_desc),
            onClick = onOpenAudioOutput,
        ) { _ ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = outputIcon,
                    contentDescription = null,
                    tint = outputTint,
                    modifier = Modifier.size(23.dp),
                )
                if (isPartyActive) {
                    Spacer(Modifier.height(2.dp))
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .clip(CircleShape)
                            .background(Color.White),
                    )
                }
            }
        }

        GeminiBottomIconToggle(
            active = queueActive,
            contentDescription = stringResource(R.string.gemini_player_queue_tab_desc),
            onClick = onToggleQueue,
        ) { tint ->
            Icon(
                imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@Composable
private fun GeminiBottomIconToggle(
    active: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    icon: @Composable (tint: Color) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val bg = if (active) Color.White.copy(alpha = 0.22f) else Color.Transparent
    val tint = if (active) Color.White else Color.White.copy(alpha = 0.65f)

    Box(
        modifier = Modifier
            .size(GeminiMinTouchTarget)
            .pressScale(interaction, pressedScale = 0.88f)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        icon(tint)
    }
}

/** Crisp Apple Music lyrics speech-bubble glyph with continuous outline and quotation marks. */
@Composable
private fun GeminiLyricsBubbleIcon(
    filled: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = (w * 0.085f).coerceAtLeast(1.8f)
        val half = stroke / 2f
        val left = half
        val top = half
        val right = w - half
        val bottom = h * 0.77f
        val r = w * 0.22f

        // Single continuous rounded speech bubble path with bottom-left tail
        val bubblePath = Path().apply {
            moveTo(left + r, top)
            lineTo(right - r, top)
            quadraticTo(right, top, right, top + r)
            lineTo(right, bottom - r)
            quadraticTo(right, bottom, right - r, bottom)
            lineTo(w * 0.44f, bottom)
            lineTo(w * 0.21f, h - half)
            lineTo(w * 0.27f, bottom)
            lineTo(left + r, bottom)
            quadraticTo(left, bottom, left, bottom - r)
            lineTo(left, top + r)
            quadraticTo(left, top, left + r, top)
            close()
        }

        if (filled) {
            drawPath(bubblePath, color = tint)
        } else {
            drawPath(
                bubblePath,
                color = tint,
                style = Stroke(
                    width = stroke,
                    join = androidx.compose.ui.graphics.StrokeJoin.Round,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                ),
            )
        }

        // Quotation marks inside bubble
        val quoteColor = if (filled) Color(0xFF18181D) else tint
        val dotRadius = w * 0.09f
        val quoteY = (top + bottom) * 0.45f
        val leftX = w * 0.37f
        val rightX = w * 0.63f

        listOf(leftX, rightX).forEach { qx ->
            drawCircle(
                color = quoteColor,
                radius = dotRadius,
                center = Offset(qx, quoteY),
            )
            drawLine(
                color = quoteColor,
                start = Offset(qx + dotRadius * 0.45f, quoteY + dotRadius * 0.35f),
                end = Offset(qx - dotRadius * 0.35f, quoteY + dotRadius * 1.95f),
                strokeWidth = stroke * 0.9f,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
            )
        }
    }
}

internal fun formatGeminiTime(millis: Long): String {
    val totalSeconds = (millis / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}

/** Fades a scrolling title out at both ends instead of cutting it, as Apple Music does. */
private fun Modifier.geminiFadeEdges(fraction: Float = 0.06f): Modifier = this
    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            brush = androidx.compose.ui.graphics.Brush.horizontalGradient(
                0f to Color.Transparent,
                fraction to Color.Black,
                1f - fraction to Color.Black,
                1f to Color.Transparent,
            ),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
        )
    }
