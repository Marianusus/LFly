package org.sonora.android.ui.variants.gemini

import org.sonora.android.ui.theme.rememberMotionTransitions
import org.sonora.android.ui.LYRICS_NOTE_ROOM
import org.sonora.android.ui.LyricsBodyState
import androidx.compose.animation.AnimatedContent
import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.DragInteraction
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.sonora.android.R
import org.sonora.android.api.HighlightMode
import org.sonora.android.api.Lyrics
import org.sonora.android.api.LyricsTiming
import org.sonora.android.api.Track
import org.sonora.android.api.TranslationStatus
import org.sonora.android.api.activeLineIndex
import org.sonora.android.api.lyrics.sources.LyricsProviderState
import org.sonora.android.api.lyrics.sources.LyricsSource
import org.sonora.android.playback.PlaybackState
import org.sonora.android.ui.Spicy
import org.sonora.android.ui.SpicyInterlude
import org.sonora.android.ui.SpicyLine
import org.sonora.android.ui.readFromRight
import org.sonora.android.ui.SpicyState
import org.sonora.android.ui.TranslationLanguageDialog
import org.sonora.android.ui.components.LFlyDropdownMenu
import org.sonora.android.ui.components.LFlyMenuItem
import org.sonora.android.ui.components.LFlyMenuSeparator
import org.sonora.android.ui.components.LyricsProviderSheet
import org.sonora.android.ui.haptics.Haptic
import org.sonora.android.ui.haptics.rememberLFlyHaptics
import org.sonora.android.ui.rememberLivePosition
import org.sonora.android.ui.spicyFadeEdges
import org.sonora.android.ui.spicyWords
import org.sonora.android.ui.LYRICS_INTRO_MS
import org.sonora.android.ui.lyricsIdentity
import org.sonora.android.ui.lyricsListIndex
import org.sonora.android.ui.theme.LFlyFont
import org.sonora.android.ui.theme.LocalMotionPreferences
import org.sonora.android.ui.theme.interTracking
import org.sonora.android.ui.translationLanguageLabel
import kotlin.math.abs

private const val GEMINI_LYRICS_ANCHOR = 0.28f
private const val GEMINI_FOLLOW_PAUSE_MS = 3_000L

/**
 * Full-screen iOS 26 Apple Music lyrics layer rendered directly on the shared mesh backdrop.
 * Huge 33sp bold left-aligned lines: active line pure white, inactive lines 35% + soft blur,
 * tap any line to jump straight to that timestamp.
 */
@Composable
internal fun LyricsViewGemini(
    track: Track,
    lyrics: Lyrics?,
    isLoading: Boolean,
    playbackState: PlaybackState,
    isFavorite: Boolean,
    translateLyrics: Boolean,
    targetLang: String,
    translationStatus: TranslationStatus,
    highlightMode: HighlightMode,
    onToggleTranslate: (Boolean) -> Unit,
    onTargetLangChange: (String) -> Unit,
    onHighlightModeChange: (HighlightMode) -> Unit,
    activeSource: LyricsSource?,
    sourceOrder: List<LyricsSource>,
    providerStates: Map<LyricsSource, LyricsProviderState>,
    onSelectLyricsSource: (LyricsSource?) -> Unit,
    lyricsOffsetMs: Long,
    onAdjustLyricsOffset: (Long) -> Unit,
    onResetLyricsOffset: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenTrackMenu: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onCloseToPlayer: () -> Unit,
    modifier: Modifier = Modifier,
    /** False in a short window: the words get the room of the song's title. */
    titled: Boolean = true,
) {
    val livePosition = rememberLivePosition(playbackState.positionMs, playbackState.isPlaying, playbackState.speed)
    val effectivePosition = remember(livePosition, lyricsOffsetMs) {
        derivedStateOf { (livePosition.value + lyricsOffsetMs).coerceAtLeast(0L) }
    }

    var optionsMenuOpen by remember { mutableStateOf(false) }
    var languageDialogOpen by remember { mutableStateOf(false) }
    var sourceSheetOpen by remember { mutableStateOf(false) }
    var syncBarOpen by remember(track.id) { mutableStateOf(false) }

    if (sourceSheetOpen) {
        LyricsProviderSheet(
            states = providerStates,
            active = activeSource,
            order = sourceOrder,
            onSelect = { source ->
                sourceSheetOpen = false
                onSelectLyricsSource(source)
            },
            onDismiss = { sourceSheetOpen = false },
        )
    }

    if (languageDialogOpen) {
        TranslationLanguageDialog(
            current = targetLang,
            onDismiss = { languageDialogOpen = false },
            onSelect = { code ->
                languageDialogOpen = false
                onTargetLangChange(code)
            },
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Compact header: small artwork thumbnail + title/artist on left, favorite + lyrics menu on right
        GeminiPlayerCompactHeader(
            track = track,
            titled = titled,
            isFavorite = isFavorite,
            onArtworkTap = onCloseToPlayer,
            onToggleFavorite = onToggleFavorite,
            trailingAction = {
                Box {
                    GeminiTranslucentCircleButton(
                        contentDescription = stringResource(R.string.lyrics_options_desc),
                        onClick = { optionsMenuOpen = true },
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreHoriz,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    LFlyDropdownMenu(
                        expanded = optionsMenuOpen,
                        onDismissRequest = { optionsMenuOpen = false },
                    ) {
                        LFlyMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        if (translateLyrics) R.string.lyrics_translate_on
                                        else R.string.lyrics_translate_off
                                    )
                                )
                            },
                            leadingIcon = {
                                Icon(Icons.Default.Translate, contentDescription = null, tint = LocalContentColor.current)
                            },
                            trailingIcon = if (translateLyrics) {
                                { Icon(Icons.Default.Check, contentDescription = null) }
                            } else {
                                null
                            },
                            onClick = {
                                optionsMenuOpen = false
                                onToggleTranslate(!translateLyrics)
                            },
                        )
                        LFlyMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        R.string.lyrics_language_format,
                                        translationLanguageLabel(targetLang),
                                    )
                                )
                            },
                            leadingIcon = {
                                Icon(Icons.Default.Translate, contentDescription = null, tint = LocalContentColor.current)
                            },
                            onClick = {
                                optionsMenuOpen = false
                                languageDialogOpen = true
                            },
                        )
                        LFlyMenuSeparator()
                        LFlyMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        R.string.lyrics_source_format,
                                        activeSource?.label ?: stringResource(R.string.lyrics_source_automatic),
                                    )
                                )
                            },
                            leadingIcon = {
                                Icon(Icons.Default.Star, contentDescription = null, tint = LocalContentColor.current)
                            },
                            onClick = {
                                optionsMenuOpen = false
                                sourceSheetOpen = true
                            },
                        )
                        if (lyrics?.hasSynced == true) {
                            LFlyMenuItem(
                                text = {
                                    Text(
                                        stringResource(
                                            R.string.lyrics_sync_offset_format,
                                            formatGeminiLyricsOffset(lyricsOffsetMs),
                                        )
                                    )
                                },
                                leadingIcon = {
                                    Icon(Icons.Default.Tune, contentDescription = null, tint = LocalContentColor.current)
                                },
                                onClick = {
                                    optionsMenuOpen = false
                                    syncBarOpen = !syncBarOpen
                                },
                            )
                        }
                        LFlyMenuSeparator()
                        listOf(
                            HighlightMode.AUTO to stringResource(R.string.lyrics_highlight_auto),
                            HighlightMode.WORD to stringResource(R.string.lyrics_highlight_word),
                            HighlightMode.LINE to stringResource(R.string.lyrics_highlight_line),
                        ).forEach { (mode, label) ->
                            LFlyMenuItem(
                                text = { Text(label) },
                                leadingIcon = {
                                    Icon(Icons.Default.Star, contentDescription = null, tint = LocalContentColor.current)
                                },
                                trailingIcon = if (mode == highlightMode) {
                                    { Icon(Icons.Default.Check, contentDescription = null) }
                                } else {
                                    null
                                },
                                onClick = {
                                    optionsMenuOpen = false
                                    onHighlightModeChange(mode)
                                },
                            )
                        }
                        LFlyMenuSeparator()
                        LFlyMenuItem(
                            text = { Text(stringResource(R.string.queue_track_options_content_description)) },
                            leadingIcon = {
                                Icon(Icons.Default.MoreHoriz, contentDescription = null, tint = LocalContentColor.current)
                            },
                            onClick = {
                                optionsMenuOpen = false
                                onOpenTrackMenu()
                            },
                        )
                    }
                }
            },
        )

        val showTranslationStatus = translateLyrics && lyrics != null && !isLoading && (
            translationStatus == TranslationStatus.TRANSLATING ||
                translationStatus == TranslationStatus.FAILED ||
                translationStatus == TranslationStatus.SAME_LANGUAGE
            )
        AnimatedVisibility(
            visible = showTranslationStatus,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (translationStatus == TranslationStatus.TRANSLATING) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(13.dp),
                    )
                }
                val statusText = when (translationStatus) {
                    TranslationStatus.TRANSLATING -> stringResource(R.string.lyrics_translating)
                    TranslationStatus.FAILED -> stringResource(R.string.lyrics_translation_failed)
                    TranslationStatus.SAME_LANGUAGE -> stringResource(
                        R.string.lyrics_translation_same_lang,
                        translationLanguageLabel(targetLang),
                    )
                    else -> ""
                }
                Text(
                    text = statusText,
                    style = TextStyle(
                        fontFamily = LFlyFont,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                    ),
                    color = Color.White.copy(alpha = 0.72f),
                )
            }
        }

        // Full-bleed borderless lyrics body
        Box(modifier = Modifier.weight(1f)) {
            // Loading -> lyrics (or the empty note) cross-fade instead of cutting.
            val lyricsTx = rememberMotionTransitions()
            val bodyState = when {
                isLoading -> LyricsBodyState.LOADING
                lyrics == null || (lyrics.lines.isEmpty() && lyrics.plainLyrics.isNullOrBlank()) -> LyricsBodyState.EMPTY
                lyrics.hasSynced -> LyricsBodyState.SYNCED
                else -> LyricsBodyState.PLAIN
            }
            AnimatedContent(
                targetState = bodyState,
                transitionSpec = { lyricsTx.state() },
                modifier = Modifier.fillMaxSize(),
                label = "geminiLyricsBody",
            ) { state ->
            when (state) {
                LyricsBodyState.LOADING -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(36.dp),
                            )
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = stringResource(R.string.lyrics_loading),
                                style = TextStyle(
                                    fontFamily = LFlyFont,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = Color.White.copy(alpha = 0.65f),
                            )
                        }
                    }
                }

                LyricsBodyState.EMPTY -> {
                    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        val roomy = maxHeight >= LYRICS_NOTE_ROOM
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 36.dp),
                        ) {
                            if (roomy) {
                                Icon(
                                    imageVector = Icons.Default.MusicNote,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.42f),
                                    modifier = Modifier.size(48.dp),
                                )
                                Spacer(Modifier.height(14.dp))
                            }
                            Text(
                                text = stringResource(if (lyrics?.unreachable == true) R.string.lyrics_unreachable else R.string.lyrics_not_found),
                                style = TextStyle(
                                    fontFamily = LFlyFont,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 18.sp,
                                    lineHeight = 24.sp,
                                ),
                                color = Color.White.copy(alpha = 0.85f),
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = stringResource(if (lyrics?.unreachable == true) R.string.lyrics_unreachable_hint else R.string.lyrics_not_found_hint),
                                style = TextStyle(
                                    fontFamily = LFlyFont,
                                    fontSize = 14.sp,
                                    lineHeight = 19.sp,
                                ),
                                color = Color.White.copy(alpha = 0.50f),
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }

                LyricsBodyState.SYNCED -> {
                    if (lyrics == null) return@AnimatedContent
                    GeminiSyncedLyricsList(
                        lyrics = lyrics,
                        position = effectivePosition,
                        durationMs = playbackState.durationMs,
                        highlightMode = highlightMode,
                        onSeekTo = { lineTimeMs ->
                            onSeekTo((lineTimeMs - lyricsOffsetMs).coerceAtLeast(0L))
                        },
                    )
                }

                LyricsBodyState.PLAIN -> {
                    if (lyrics == null) return@AnimatedContent
                    GeminiPlainLyricsBody(lyrics = lyrics)
                }
            }
            }
        }

        // Optional live sync offset adjuster
        AnimatedVisibility(
            visible = syncBarOpen && lyrics?.hasSynced == true,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            GeminiSyncOffsetBar(
                offsetMs = lyricsOffsetMs,
                onAdjust = onAdjustLyricsOffset,
                onReset = onResetLyricsOffset,
                onClose = { syncBarOpen = false },
            )
        }
    }
}

@Composable
private fun GeminiSyncedLyricsList(
    lyrics: Lyrics,
    position: State<Long>,
    durationMs: Long,
    highlightMode: HighlightMode,
    onSeekTo: (Long) -> Unit,
) {
    val lines = lyrics.lines
    val activeIndex by remember(lines) { derivedStateOf { activeLineIndex(lines, position.value) } }
    val listState = rememberLazyListState()
    val motion = LocalMotionPreferences.current
    val feel = rememberLFlyHaptics()

    var followPausedUntil by remember { mutableLongStateOf(0L) }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> followPausedUntil = Long.MAX_VALUE
                is DragInteraction.Stop, is DragInteraction.Cancel ->
                    followPausedUntil = SystemClock.elapsedRealtime() + GEMINI_FOLLOW_PAUSE_MS
                else -> Unit
            }
        }
    }

    // Another song's words start from where that song is, wherever the finger had left the old ones.
    val song = remember(lines) { lyricsIdentity(lines) }
    LaunchedEffect(song) { followPausedUntil = 0L }

    LaunchedEffect(activeIndex, lines) {
        if (SystemClock.elapsedRealtime() < followPausedUntil) return@LaunchedEffect
        val targetListIndex = lyricsListIndex(lines, activeIndex)
        if (targetListIndex == null) {
            listState.scrollToItem(0)
            return@LaunchedEffect
        }

        val viewport = listState.layoutInfo.viewportSize.height
        if (viewport <= 0) {
            listState.scrollToItem(targetListIndex)
            return@LaunchedEffect
        }

        var item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == targetListIndex }
        if (item == null) {
            if (motion.reduceMotion) listState.scrollToItem(targetListIndex)
            else listState.animateScrollToItem(targetListIndex)
            item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == targetListIndex }
        }

        if (item != null) {
            val viewportStart = listState.layoutInfo.viewportStartOffset
            val desiredTop = viewportStart + viewport * GEMINI_LYRICS_ANCHOR - item.size / 2f
            val delta = item.offset - desiredTop
            if (abs(delta) > 2f) {
                if (motion.reduceMotion) {
                    listState.scrollToItem(targetListIndex)
                } else {
                    listState.animateScrollBy(delta, animationSpec = tween(720, easing = Spicy.Smooth))
                }
            }
        }
    }

    val introMs = lines.firstOrNull()?.timeMs ?: 0L
    val lineStyle = remember {
        TextStyle(
            fontFamily = LFlyFont,
            fontWeight = FontWeight.Bold,
            fontSize = 33.sp,
            lineHeight = 41.sp,
            letterSpacing = interTracking(33f),
        )
    }

    // The faded edges take their share of the height, not more: a short window keeps its lines.
    var heightPx by remember { mutableIntStateOf(0) }
    val edge = with(LocalDensity.current) { minOf(52.dp, heightPx.toDp() * 0.14f) }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { heightPx = it.height }
            .spicyFadeEdges(edge = edge),
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 56.dp, bottom = 160.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        if (introMs > LYRICS_INTRO_MS) {
            item(key = "intro") {
                val intro = activeIndex < 0
                SpicyInterlude(
                    startMs = 0L,
                    endMs = introMs,
                    positionMs = if (intro) position.value else 0L,
                    active = intro,
                    reduceMotion = motion.reduceMotion,
                )
            }
        }

        itemsIndexed(lines, key = { index, line -> "$index-${line.timeMs}" }) { index, line ->
            val isActive = index == activeIndex
            val isPast = index < activeIndex
            val nextLineStartMs = lines.getOrNull(index + 1)?.timeMs
            val follows = isActive || index == activeIndex - 1
            val positionOf: () -> Long = if (follows) ({ position.value }) else ({ Long.MAX_VALUE })
            val distance = if (activeIndex < 0) index + 1 else abs(index - activeIndex)

            val blurTarget = when {
                motion.reduceMotion || Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> 0.dp
                distance <= 0 -> 0.dp
                else -> (1.4f + 0.55f * (distance - 1)).coerceAtMost(3.2f).dp
            }
            val blurRadius = animateDpAsState(
                targetValue = blurTarget,
                animationSpec = if (motion.reduceMotion) snap() else tween(480, easing = Spicy.Smooth),
                label = "geminiLyricBlur",
            )
            val lineAlpha by animateFloatAsState(
                targetValue = if (isActive) 1f else 0.35f,
                animationSpec = if (motion.reduceMotion) snap() else tween(420, easing = Spicy.Smooth),
                label = "geminiLyricAlpha",
            )
            val lineScale by animateFloatAsState(
                targetValue = if (isActive && !motion.reduceMotion) 1.02f else 1f,
                animationSpec = if (motion.reduceMotion) snap() else tween(480, easing = Spicy.Smooth),
                label = "geminiLyricScale",
            )

            val timed = remember(line, nextLineStartMs) {
                LyricsTiming.wordTimingsForLine(line, nextLineStartMs)
            }
            val words = remember(timed, highlightMode) {
                spicyWords(line, timed, highlightMode)
            }
            val fromRight = remember(line) { readFromRight(line.text) == true }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        feel.play(Haptic.Tick)
                        val lastSafe = if (durationMs > 0L) (durationMs - 500L).coerceAtLeast(0L) else line.timeMs
                        onSeekTo(line.timeMs.coerceIn(0L, lastSafe))
                    }
                    .padding(vertical = 2.dp)
                    .graphicsLayer {
                        val radius = blurRadius.value.toPx()
                        renderEffect = if (radius >= 0.5f) {
                            BlurEffect(radius, radius, TileMode.Decal)
                        } else {
                            null
                        }
                        scaleX = lineScale
                        scaleY = lineScale
                        transformOrigin = TransformOrigin(if (fromRight) 1f else 0f, 0.5f)
                    },
            ) {
                if (line.text.isBlank()) {
                    GeminiLiveInterlude(
                        startMs = line.timeMs,
                        endMs = nextLineStartMs ?: (line.timeMs + 4_000L),
                        position = positionOf,
                        active = isActive,
                        reduceMotion = motion.reduceMotion,
                    )
                    return@Column
                }

                if (words.isNotEmpty() && isActive) {
                    SpicyLine(
                        text = line.text,
                        words = words,
                        lineStartMs = line.timeMs,
                        lineEndMs = timed.lastOrNull()?.endMs ?: (nextLineStartMs ?: (line.timeMs + 4_000L)),
                        position = positionOf,
                        state = SpicyState.Active,
                        style = lineStyle,
                        reduceMotion = motion.reduceMotion,
                    )
                } else {
                    Text(
                        text = line.text,
                        style = lineStyle.copy(textDirection = TextDirection.Content),
                        color = Color.White.copy(alpha = lineAlpha),
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                val background = line.background?.takeIf { it.isNotBlank() }
                if (background != null) {
                    Text(
                        text = background,
                        style = TextStyle(
                            fontFamily = LFlyFont,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 21.sp,
                            lineHeight = 27.sp,
                            letterSpacing = interTracking(21f),
                            textDirection = TextDirection.Content,
                        ),
                        color = Color.White.copy(alpha = if (isActive) 0.68f else 0.28f),
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    )
                }

                val translated = line.translation?.takeIf { it.isNotBlank() }
                if (translated != null) {
                    Text(
                        text = translated,
                        style = TextStyle(
                            fontFamily = LFlyFont,
                            fontWeight = FontWeight.Medium,
                            fontSize = 17.sp,
                            lineHeight = 23.sp,
                            letterSpacing = interTracking(17f),
                            textDirection = TextDirection.Content,
                        ),
                        color = Color.White.copy(alpha = if (isActive) 0.78f else if (isPast) 0.30f else 0.32f),
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun GeminiLiveInterlude(
    startMs: Long,
    endMs: Long,
    position: () -> Long,
    active: Boolean,
    reduceMotion: Boolean,
) {
    SpicyInterlude(startMs, endMs, position(), active, reduceMotion)
}

@Composable
private fun GeminiPlainLyricsBody(lyrics: Lyrics) {
    val plainTranslated = lyrics.translatedPlainLines
    val plainStyle = remember {
        TextStyle(
            fontFamily = LFlyFont,
            fontWeight = FontWeight.Bold,
            fontSize = 28.sp,
            lineHeight = 36.sp,
            letterSpacing = interTracking(28f),
            textDirection = TextDirection.Content,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .spicyFadeEdges(edge = 44.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (!plainTranslated.isNullOrEmpty()) {
            plainTranslated.forEach { line ->
                if (line.text.isBlank()) {
                    Spacer(Modifier.height(10.dp))
                } else {
                    Column {
                        Text(
                            text = line.text,
                            style = plainStyle,
                            color = Color.White,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        val tr = line.translation?.takeIf { it.isNotBlank() }
                        if (tr != null) {
                            Text(
                                text = tr,
                                style = TextStyle(
                                    fontFamily = LFlyFont,
                                    fontWeight = FontWeight.Normal,
                                    fontSize = 16.sp,
                                    lineHeight = 22.sp,
                                    textDirection = TextDirection.Content,
                                ),
                                color = Color.White.copy(alpha = 0.65f),
                                modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
                            )
                        }
                    }
                }
            }
        } else {
            Text(
                text = lyrics.plainLyrics.orEmpty(),
                style = plainStyle,
                color = Color.White,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(36.dp))
    }
}

@Composable
private fun GeminiSyncOffsetBar(
    offsetMs: Long,
    onAdjust: (Long) -> Unit,
    onReset: () -> Unit,
    onClose: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        // The steps slide where they do not fit; the button that closes the bar is always there.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
        ) {
            GeminiSyncStepButton("-0.5s") { onAdjust(-500L) }
            GeminiSyncStepButton("-0.1s") { onAdjust(-100L) }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (offsetMs != 0L) Color.White else Color.White.copy(alpha = 0.14f))
                    .clickable(role = Role.Button, onClick = onReset)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = formatGeminiLyricsOffset(offsetMs),
                    style = TextStyle(
                        fontFamily = LFlyFont,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        fontFeatureSettings = "tnum",
                    ),
                    color = if (offsetMs != 0L) Color(0xFF141418) else Color.White,
                )
            }
            GeminiSyncStepButton("+0.1s") { onAdjust(100L) }
            GeminiSyncStepButton("+0.5s") { onAdjust(500L) }
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(GeminiMinTouchTarget)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClose),
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.queue_close_content_description),
                tint = Color.White.copy(alpha = 0.78f),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun GeminiSyncStepButton(label: String, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(width = 44.dp, height = GeminiMinTouchTarget)
            .clip(RoundedCornerShape(50))
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Text(
            text = label,
            style = TextStyle(
                fontFamily = LFlyFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                fontFeatureSettings = "tnum",
            ),
            color = Color.White,
        )
    }
}

private fun formatGeminiLyricsOffset(offsetMs: Long): String {
    val sec = offsetMs / 1000.0
    val sign = if (offsetMs > 0L) "+" else ""
    return String.format(java.util.Locale.US, "%s%.1fs", sign, sec)
}
