package org.sonora.android.ui

import org.sonora.android.ui.theme.rememberMotionTransitions
import org.sonora.android.ui.theme.enterOnce
import org.sonora.android.ui.theme.MotionTokens
import org.sonora.android.ui.components.shimmer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.animation.AnimatedContent
import org.sonora.android.ui.components.LFlyMenuSeparator
import androidx.compose.material3.LocalContentColor
import org.sonora.android.ui.components.LFlyMenuItem
import org.sonora.android.ui.components.LFlyDropdownMenu
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import org.sonora.android.R
import org.sonora.android.api.HighlightMode
import org.sonora.android.api.LyricLine
import org.sonora.android.api.WordTiming
import org.sonora.android.api.Lyrics
import org.sonora.android.api.LyricsTiming
import org.sonora.android.api.Track
import org.sonora.android.api.TranslationStatus
import org.sonora.android.api.lyrics.sources.LyricsProviderState
import org.sonora.android.api.lyrics.sources.LyricsSource
import org.sonora.android.api.activeLineIndex
import org.sonora.android.playback.PlaybackState
import org.sonora.android.ui.components.LyricsProviderSheet
import org.sonora.android.ui.player.v2.isSideways
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.LocalMotionPreferences
import org.sonora.android.ui.theme.SonoraEmerald
import org.sonora.android.ui.theme.SonoraTextPrimary
import org.sonora.android.ui.theme.SonoraTextSecondary
import org.sonora.android.ui.theme.SonoraTextTertiary
import org.sonora.android.ui.theme.SonoraOpaqueSurfaceCard
import org.sonora.android.ui.theme.SonoraTheme
import android.os.Build
import android.os.SystemClock
import kotlin.math.abs

private const val LYRICS_ANCHOR_FRACTION = 0.33f
private const val FOLLOW_RESUME_DELAY_MS = 3_000L

/** Under this height the note in place of the lyrics has no room for its icon. */
internal val LYRICS_NOTE_ROOM = 200.dp

/** A first line later than this has the intro's dots before it, as a row of their own. */
internal const val LYRICS_INTRO_MS = 3_000L

/** The row of the lyrics list with line [activeIndex] on it; null before the first line. */
internal fun lyricsListIndex(lines: List<LyricLine>, activeIndex: Int): Int? = when {
    activeIndex < 0 -> null
    (lines.firstOrNull()?.timeMs ?: 0L) > LYRICS_INTRO_MS -> activeIndex + 1
    else -> activeIndex
}

/** Tells one song's words from another's: a translation that arrives later does not change it. */
internal fun lyricsIdentity(lines: List<LyricLine>): Int = lines.fold(lines.size) { sum, line -> (sum * 31 + line.timeMs.hashCode()) * 31 + line.text.hashCode() }

@Composable
fun LyricsView(
    track: Track?,
    lyrics: Lyrics?,
    isLoading: Boolean,
    playbackState: PlaybackState,
    translateLyrics: Boolean,
    targetLang: String,
    translationStatus: TranslationStatus = TranslationStatus.IDLE,
    highlightMode: HighlightMode,
    onToggleTranslate: (Boolean) -> Unit,
    onTargetLangChange: (String) -> Unit,
    onHighlightModeChange: (HighlightMode) -> Unit = {},
    musixmatchEnabled: Boolean = true,
    onToggleMusixmatch: (Boolean) -> Unit = {},
    lrclibEnabled: Boolean = true,
    onToggleLrclib: (Boolean) -> Unit = {},
    activeSource: LyricsSource? = null,
    sourceOrder: List<LyricsSource> = LyricsSource.offered,
    providerStates: Map<LyricsSource, LyricsProviderState> = emptyMap(),
    onSelectLyricsSource: (LyricsSource?) -> Unit = {},
    lyricsOffsetMs: Long = 0L,
    onAdjustLyricsOffset: (Long) -> Unit = {},
    onResetLyricsOffset: () -> Unit = {},
    onSeekTo: (Long) -> Unit,
    onPlayPause: () -> Unit,
    onPlayPrevious: () -> Unit,
    onPlayNext: () -> Unit,
    onToggleShuffle: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = LocalBackgroundScheme.current
    // Frame-rate live position (see LyricsClock). Kept as state: only the sung line reads it.
    val livePosition = rememberLivePosition(playbackState.positionMs, playbackState.isPlaying, playbackState.speed)
    val effectivePosition = remember(livePosition, lyricsOffsetMs) {
        derivedStateOf { (livePosition.value + lyricsOffsetMs).coerceAtLeast(0L) }
    }

    var languageDialogOpen by remember { mutableStateOf(false) }
    var sourceSheetOpen by remember { mutableStateOf(false) }
    var syncBarOpen by remember(track?.id) { mutableStateOf(false) }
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
            }
        )
    }

    // Convx / Apple Music lyric surface: full-bleed blurred artwork with a dark scrim.
    val activeLineColor = Color.White
    val inactiveLineColor = Color.White.copy(alpha = 0.62f)
    val futureLineColor = Color.White.copy(alpha = 0.44f)
    val shimmerColor = Color.White.copy(alpha = 0.20f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {} // Intercept click gestures so they don't leak to player controls beneath
            )
    ) {
        // Spicy Lyrics' background: the cover turning slowly, saturated and darkened.
        SpicyBackground(track?.artworkUrl, reduceMotion = LocalMotionPreferences.current.reduceMotion)

        // The parts of the page, the same in every window; only their places change.
        // ── Header: collapse + "COMING UP NEXT" + next track ────────────────────────────────
        val header: @Composable () -> Unit = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(42.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.lyrics_close_desc),
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = stringResource(R.string.lyrics_now_reproducing),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.4.sp
                        ),
                        color = Color.White.copy(alpha = 0.60f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = track?.let {
                            stringResource(R.string.lyrics_track_artist_title, it.artist, it.title)
                        } ?: "",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (lyrics?.hasSynced == true) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (syncBarOpen || lyricsOffsetMs != 0L) Color.White.copy(alpha = 0.2f)
                                else Color.Transparent
                            )
                            .clickable { syncBarOpen = !syncBarOpen }
                            .padding(horizontal = if (lyricsOffsetMs != 0L) 10.dp else 9.dp, vertical = 7.dp)
                    ) {
                        if (lyricsOffsetMs != 0L) {
                            Text(
                                text = formatLyricsOffset(lyricsOffsetMs),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = SonoraEmerald,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = stringResource(R.string.lyrics_sync_offset),
                                tint = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.size(42.dp))
                }
            }
        }

        // Translation status indicator (translating / same language / failed)
        val status: @Composable () -> Unit = {
            val showTranslationPill = translateLyrics && lyrics != null && !isLoading && (
                translationStatus == TranslationStatus.TRANSLATING ||
                    translationStatus == TranslationStatus.FAILED ||
                    translationStatus == TranslationStatus.SAME_LANGUAGE
            )
            AnimatedVisibility(
                visible = showTranslationPill,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.14f))
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (translationStatus == TranslationStatus.TRANSLATING) {
                            CircularProgressIndicator(
                                color = SonoraEmerald,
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
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.88f),
                        )
                    }
                }
            }
        }

        // ── Body ───────────────────────────────────────────────────────────────────────────
        val body: @Composable (Modifier) -> Unit = { place ->
            val lyricsTx = rememberMotionTransitions()
            Box(modifier = place) {
                // Loading -> lyrics (or the empty note) rise into place instead of cutting; updates
                // within one state (a translation arriving) do not replay it.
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
                    label = "lyricsBody"
                ) { state ->
                when (state) {
                    LyricsBodyState.LOADING -> LyricsLoadingSkeleton()

                    LyricsBodyState.EMPTY -> {
                        BoxWithConstraints(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            val roomy = maxHeight >= LYRICS_NOTE_ROOM
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 32.dp)
                            ) {
                                if (roomy) {
                                    Icon(
                                        imageVector = Icons.Default.MusicNote,
                                        contentDescription = null,
                                        tint = SonoraTextTertiary,
                                        modifier = Modifier
                                            .enterOnce(delayMs = MotionTokens.FOLLOW_DELAY_MS, fromScale = MotionTokens.POP_SCALE)
                                            .size(56.dp)
                                    )
                                    Spacer(modifier = Modifier.height(16.dp))
                                }
                                Text(
                                    text = stringResource(if (lyrics?.unreachable == true) R.string.lyrics_unreachable else R.string.lyrics_not_found),
                                    color = SonoraTextSecondary,
                                    style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = stringResource(if (lyrics?.unreachable == true) R.string.lyrics_unreachable_hint else R.string.lyrics_not_found_hint),
                                    color = SonoraTextTertiary,
                                    style = MaterialTheme.typography.bodySmall,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }

                    LyricsBodyState.SYNCED -> {
                        if (lyrics == null) return@AnimatedContent
                        SyncedLyricsList(
                            lyrics = lyrics,
                            position = effectivePosition,
                            durationMs = playbackState.durationMs,
                            highlightMode = highlightMode,
                            activeColor = activeLineColor,
                            accentColor = scheme.accent,
                            pastColor = inactiveLineColor,
                            futureColor = futureLineColor,
                            onSeekTo = { lineTimeMs ->
                                onSeekTo((lineTimeMs - lyricsOffsetMs).coerceAtLeast(0L))
                            }
                        )
                    }

                    LyricsBodyState.PLAIN -> {
                        if (lyrics == null) return@AnimatedContent
                        val plainTranslated = lyrics.translatedPlainLines
                        if (!plainTranslated.isNullOrEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 20.dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Spacer(modifier = Modifier.height(8.dp))
                                plainTranslated.forEach { line ->
                                    if (line.text.isBlank()) {
                                        Spacer(modifier = Modifier.height(10.dp))
                                    } else {
                                        Column {
                                            Text(
                                                text = line.text,
                                                style = MaterialTheme.typography.bodyLarge.copy(
                                                    color = Color.White,
                                                    lineHeight = 30.sp,
                                                    fontSize = 22.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    textDirection = TextDirection.Content
                                                ),
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            val tr = line.translation?.takeIf { it.isNotBlank() }
                                            if (tr != null) {
                                                Text(
                                                    text = tr,
                                                    style = MaterialTheme.typography.bodyMedium.copy(
                                                        fontWeight = FontWeight.Normal,
                                                        fontSize = 15.sp,
                                                        lineHeight = 22.sp,
                                                        textDirection = TextDirection.Content
                                                    ),
                                                    color = Color.White.copy(alpha = 0.65f),
                                                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(24.dp))
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 20.dp)
                                    .verticalScroll(rememberScrollState())
                            ) {
                                Text(
                                    text = lyrics.plainLyrics ?: "",
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        color = Color.White,
                                        lineHeight = 34.sp,
                                        fontSize = 22.sp,
                                        fontWeight = FontWeight.Medium,
                                        textDirection = TextDirection.Content
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
                }
            }
        }

        // Live Per-Track Lyrics Sync Offset Bar (adjusts timing live over the playing lyrics)
        val timing: @Composable () -> Unit = {
            AnimatedVisibility(
                visible = syncBarOpen && lyrics?.hasSynced == true,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                LyricsSyncOffsetBar(
                    offsetMs = lyricsOffsetMs,
                    onAdjust = onAdjustLyricsOffset,
                    onReset = onResetLyricsOffset,
                    onClose = { syncBarOpen = false },
                )
            }
        }

        // ── Footer: thin seek bar + time + controls ────────────────────────────────────────
        val footer: @Composable () -> Unit = {
            LyricsFooter(
                playbackState = playbackState,
                accentColor = Color.White,
                shimmerColor = shimmerColor,
                translateLyrics = translateLyrics,
                targetLang = targetLang,
                highlightMode = highlightMode,
                onToggleTranslate = onToggleTranslate,
                onOpenLanguagePicker = { languageDialogOpen = true },
                onHighlightModeChange = onHighlightModeChange,
                musixmatchEnabled = musixmatchEnabled,
                onToggleMusixmatch = onToggleMusixmatch,
                lrclibEnabled = lrclibEnabled,
                onToggleLrclib = onToggleLrclib,
                activeSource = activeSource,
                onOpenSourcePicker = { sourceSheetOpen = true },
                lyricsOffsetMs = lyricsOffsetMs,
                hasSyncedLyrics = lyrics?.hasSynced == true,
                onOpenSyncBar = { syncBarOpen = true },
                onSeekTo = onSeekTo,
                onPlayPause = onPlayPause,
                onPlayPrevious = onPlayPrevious,
                onPlayNext = onPlayNext,
                onToggleShuffle = onToggleShuffle
            )
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val sideways = isSideways(maxWidth, maxHeight)
            // The footer's five buttons need this much.
            val controlsWidth = maxOf(maxWidth * 0.44f, 290.dp)
            val bars = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
            if (sideways) {
                // A phone on its side: the words have the whole height, the controls stand beside them.
                Row(modifier = bars) {
                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        status()
                        body(Modifier.weight(1f))
                        timing()
                    }
                    Column(
                        modifier = Modifier.width(controlsWidth).fillMaxHeight(),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        header()
                        footer()
                    }
                }
            } else {
                Column(modifier = bars) {
                    header()
                    status()
                    body(Modifier.weight(1f))
                    timing()
                    footer()
                }
            }
        }
    }
}

// ──────────────────────────────────────────────────────────────────────────────────────────────
// Synced list with word-level (or line-level) karaoke highlighting
// ──────────────────────────────────────────────────────────────────────────────────────────────

/**
 * The words [SpicyLine] fills one by one: only when the source really has word timings, otherwise
 * the line sweeps as a whole. HighlightMode.WORD still estimates the words.
 */
internal fun spicyWords(line: LyricLine, timed: List<WordTiming>, highlightMode: HighlightMode): List<WordTiming> {
    val useWords = when (highlightMode) {
        HighlightMode.WORD -> true
        HighlightMode.AUTO -> !line.wordTimings.isNullOrEmpty()
        HighlightMode.LINE -> false
    }
    return if (useWords && timed.size == LyricsTiming.splitWords(line.text).size) timed else emptyList()
}

/** The pause's dots, reading the clock in their own scope. */
@Composable
private fun LiveInterlude(startMs: Long, endMs: Long, position: () -> Long, active: Boolean, reduceMotion: Boolean) {
    SpicyInterlude(startMs, endMs, position(), active, reduceMotion)
}

@Composable
private fun SyncedLyricsList(
    lyrics: Lyrics,
    position: State<Long>,
    durationMs: Long,
    highlightMode: HighlightMode,
    activeColor: Color,
    accentColor: Color,
    pastColor: Color,
    futureColor: Color,
    onSeekTo: (Long) -> Unit
) {
    val lines = lyrics.lines
    // Changes once a line, not once a frame.
    val activeIndex by remember(lines) { derivedStateOf { activeLineIndex(lines, position.value) } }
    val listState = rememberLazyListState()

    // Pause auto-follow while the user is dragging (and briefly after) so the scroll
    // never fights the finger. Resumes on the next line change.
    var followPausedUntil by remember { mutableLongStateOf(0L) }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> followPausedUntil = Long.MAX_VALUE
                is DragInteraction.Stop, is DragInteraction.Cancel ->
                    followPausedUntil = SystemClock.elapsedRealtime() + FOLLOW_RESUME_DELAY_MS
                else -> Unit
            }
        }
    }

    // Another song's words start from where that song is, wherever the finger had left the old ones.
    val song = remember(lines) { lyricsIdentity(lines) }
    LaunchedEffect(song) { followPausedUntil = 0L }

    // Keep the active line anchored at a fixed fraction of the viewport (a bit above center),
    // with a single short animated nudge per line change. A translation that arrives makes the
    // lines taller, so the place is taken again then too.
    LaunchedEffect(activeIndex, lines) {
        if (SystemClock.elapsedRealtime() < followPausedUntil) return@LaunchedEffect
        val target = lyricsListIndex(lines, activeIndex)
        if (target == null) {
            listState.scrollToItem(0)
            return@LaunchedEffect
        }

        val viewport = listState.layoutInfo.viewportSize.height
        if (viewport <= 0) {
            listState.scrollToItem(target)
            return@LaunchedEffect
        }

        var item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }
        if (item == null) {
            // Not composed yet (seek/fast jump): bring it in, then measure for real.
            listState.animateScrollToItem(target)
            item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }
        }

        if (item != null) {
            // Item offsets share the content origin, which is shifted by the (non-zero)
            // beforeContentPadding: the visible viewport starts at [viewportStartOffset],
            // not at 0. Anchoring must be measured from there.
            val viewportStart = listState.layoutInfo.viewportStartOffset
            val desiredTop = viewportStart + viewport * LYRICS_ANCHOR_FRACTION - item.size / 2f
            val delta = item.offset - desiredTop
            if (abs(delta) > 2f) {
                listState.animateScrollBy(delta, animationSpec = tween(900, easing = Spicy.Smooth))
            }
        }
    }

    val motion = LocalMotionPreferences.current
    val introMs = lines.firstOrNull()?.timeMs ?: 0L
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().spicyFadeEdges(minOf(64.dp, maxHeight * 0.14f)),
            // Before the first line the words start where the sung one will stand, also in a short window.
            contentPadding = PaddingValues(
                start = 24.dp,
                end = 24.dp,
                top = minOf(180.dp, maxHeight * LYRICS_ANCHOR_FRACTION),
                bottom = minOf(180.dp, maxHeight * (1f - LYRICS_ANCHOR_FRACTION)),
            ),
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            // The intro: dots until the first line, when it comes after a few seconds.
            if (introMs > LYRICS_INTRO_MS) {
                item(key = "intro") {
                    val intro = activeIndex < 0
                    SpicyInterlude(0L, introMs, if (intro) position.value else 0L, active = intro, reduceMotion = motion.reduceMotion)
                }
            }
            itemsIndexed(lines, key = { index, line -> "$index-${line.timeMs}" }) { index, line ->
                val isActive = index == activeIndex
                val isPast = index < activeIndex
                val nextLineStartMs = lines.getOrNull(index + 1)?.timeMs
                // Only the sung line, and the one before it while its last word settles, follow the
                // clock; the rest stay still and are not redrawn each frame. The clock is read while
                // drawing, so this item is not composed again on every frame.
                val follows = isActive || index == activeIndex - 1
                val positionOf: () -> Long = if (follows) ({ position.value }) else ({ Long.MAX_VALUE })
                val state = when {
                    isActive -> SpicyState.Active
                    isPast -> SpicyState.Sung
                    else -> SpicyState.NotSung
                }
                // The line stays opaque; its words carry the tones (Spicy.LIT, Spicy.PAST, Spicy.DIM).
                val distance = if (activeIndex < 0) index + 1 else abs(index - activeIndex)
                val blurTarget = if (Build.VERSION.SDK_INT >= 31) Spicy.blur(distance) else 0.dp
                val blurRadius = androidx.compose.animation.core.animateDpAsState(
                    targetValue = blurTarget,
                    animationSpec = tween(durationMillis = Spicy.LINE_MS, easing = Spicy.Smooth),
                    label = "lyricsBlur"
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        // No clip: it would cut the blur of the lines around the sung one.
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            // A line beyond the track's length (lyrics from a longer edit) must not
                            // seek past the end and trip the "ended"/restart path.
                            val lastSafe = if (durationMs > 0L) (durationMs - 500L).coerceAtLeast(0L) else line.timeMs
                            onSeekTo(line.timeMs.coerceIn(0L, lastSafe))
                        }
                        .padding(vertical = 2.dp)
                        // The blur is read while drawing: a line change moves every line's blur at
                        // once, and that must not compose every line every frame.
                        .graphicsLayer {
                            val radius = blurRadius.value.toPx()
                            renderEffect = if (radius >= 0.5f) BlurEffect(radius, radius, TileMode.Decal) else null
                        }
                ) {
                    if (line.text.isBlank()) {
                        // An instrumental pause: Spicy's breathing dots.
                        LiveInterlude(
                            startMs = line.timeMs,
                            endMs = nextLineStartMs ?: (line.timeMs + 4_000L),
                            position = positionOf,
                            active = isActive,
                            reduceMotion = motion.reduceMotion
                        )
                        return@Column
                    }
                    // Immersive player style: bigger sung lines, Apple Music's lyrics size.
                    val bigLyrics = org.sonora.android.ui.theme.LocalInterfaceChoices.current.playerStyle ==
                        org.sonora.android.ui.theme.PlayerStyle.IMMERSIVE
                    val lineStyle = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = if (bigLyrics) 34.sp else 28.sp,
                        lineHeight = if (bigLyrics) 46.sp else 40.sp
                    )
                    val timed = remember(line, nextLineStartMs) { LyricsTiming.wordTimingsForLine(line, nextLineStartMs) }
                    val words = remember(timed, highlightMode) { spicyWords(line, timed, highlightMode) }
                    SpicyLine(
                        text = line.text,
                        words = words,
                        lineStartMs = line.timeMs,
                        lineEndMs = timed.lastOrNull()?.endMs ?: (nextLineStartMs ?: (line.timeMs + 4_000L)),
                        position = positionOf,
                        state = state,
                        style = lineStyle,
                        reduceMotion = motion.reduceMotion,
                    )

                    val background = line.background?.takeIf { it.isNotBlank() }
                    if (background != null) {
                        Text(
                            text = background,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 20.sp,
                                lineHeight = 28.sp,
                                textDirection = TextDirection.Content
                            ),
                            color = Color.White.copy(alpha = if (isActive) 0.6f else Spicy.DIM),
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            textAlign = TextAlign.Start
                        )
                    }

                    val translated = line.translation?.takeIf { it.isNotBlank() }
                    if (translated != null) {
                        Text(
                            text = translated,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.Normal,
                                fontSize = 15.sp,
                                lineHeight = 22.sp,
                                textDirection = TextDirection.Content
                            ),
                            color = Color.White.copy(alpha = 0.65f),
                            modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
                            textAlign = TextAlign.Start
                        )
                    }
                }
            }
        }

    }
}

// ──────────────────────────────────────────────────────────────────────────────────────────────
// Footer
// ──────────────────────────────────────────────────────────────────────────────────────────────

@Composable
private fun LyricsFooter(
    playbackState: PlaybackState,
    accentColor: Color,
    shimmerColor: Color,
    translateLyrics: Boolean,
    targetLang: String,
    highlightMode: HighlightMode,
    onToggleTranslate: (Boolean) -> Unit,
    onOpenLanguagePicker: () -> Unit,
    onHighlightModeChange: (HighlightMode) -> Unit,
    musixmatchEnabled: Boolean,
    onToggleMusixmatch: (Boolean) -> Unit,
    lrclibEnabled: Boolean,
    onToggleLrclib: (Boolean) -> Unit,
    activeSource: LyricsSource?,
    onOpenSourcePicker: () -> Unit,
    lyricsOffsetMs: Long = 0L,
    hasSyncedLyrics: Boolean = false,
    onOpenSyncBar: () -> Unit = {},
    onSeekTo: (Long) -> Unit,
    onPlayPause: () -> Unit,
    onPlayPrevious: () -> Unit,
    onPlayNext: () -> Unit,
    onToggleShuffle: () -> Unit
) {
    var dragFraction by remember { mutableFloatStateOf(-1f) }
    var menuExpanded by remember { mutableStateOf(false) }

    val durationMs = playbackState.durationMs.coerceAtLeast(1L)
    val liveFraction = if (playbackState.durationMs > 0) {
        (playbackState.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val shownFraction = if (dragFraction >= 0f) dragFraction else liveFraction
    val displayPositionMs =
        if (dragFraction >= 0f) (dragFraction * durationMs).toLong() else playbackState.positionMs

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
    ) {
        // Thin custom seek bar with a draggable thumb dot (matches the reference design)
        val latestDurationMs by androidx.compose.runtime.rememberUpdatedState(durationMs)
        val latestSeekTo by androidx.compose.runtime.rememberUpdatedState(onSeekTo)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        if (size.width <= 0 || latestDurationMs <= 0L) return@detectTapGestures
                        val fraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        latestSeekTo((fraction * latestDurationMs).toLong())
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (size.width <= 0) return@detectHorizontalDragGestures
                            dragFraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            if (dragFraction >= 0f && latestDurationMs > 0L) {
                                latestSeekTo((dragFraction * latestDurationMs).toLong())
                            }
                            dragFraction = -1f
                        },
                        onDragCancel = { dragFraction = -1f },
                        onHorizontalDrag = { change, _ ->
                            if (size.width <= 0) return@detectHorizontalDragGestures
                            dragFraction = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        }
                    )
                }
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(shimmerColor)
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth(shownFraction)
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(accentColor)
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatLyricsTime(displayPositionMs),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.65f)
            )
            Text(
                text = "-" + formatLyricsTime((durationMs - displayPositionMs).coerceAtLeast(0L)),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.65f)
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onToggleShuffle, modifier = Modifier.size(44.dp)) {
                Icon(
                    imageVector = Icons.Default.Shuffle,
                    contentDescription = stringResource(R.string.lyrics_shuffle_desc),
                    tint = if (playbackState.isShuffle) Color.White else Color.White.copy(alpha = 0.55f),
                    modifier = Modifier.size(24.dp)
                )
            }

            IconButton(onClick = onPlayPrevious, modifier = Modifier.size(48.dp)) {
                Icon(
                    painter = painterResource(R.drawable.flamingo_rewind),
                    contentDescription = stringResource(R.string.lyrics_previous_desc),
                    tint = Color.White,
                    modifier = Modifier.size(34.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onPlayPause
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(
                        if (playbackState.isPlaying) R.drawable.flamingo_pause else R.drawable.flamingo_play
                    ),
                    contentDescription = stringResource(
                        if (playbackState.isPlaying) R.string.lyrics_pause_desc else R.string.lyrics_play_desc
                    ),
                    tint = SonoraTextPrimary,
                    modifier = Modifier.size(44.dp)
                )
            }

            IconButton(onClick = onPlayNext, modifier = Modifier.size(48.dp)) {
                Icon(
                    painter = painterResource(R.drawable.flamingo_fforward),
                    contentDescription = stringResource(R.string.lyrics_next_desc),
                    tint = Color.White,
                    modifier = Modifier.size(34.dp)
                )
            }

            Box {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { menuExpanded = true }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.convx_more),
                        contentDescription = stringResource(R.string.lyrics_options_desc),
                        tint = Color.White,
                        modifier = Modifier.size(26.dp)
                    )
                }

                LFlyDropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    shape = RoundedCornerShape(16.dp),
                    containerColor = SonoraOpaqueSurfaceCard,
                    border = androidx.compose.foundation.BorderStroke(1.dp, SonoraTheme.colors.cardBorder)
                ) {
                    LFlyMenuItem(
                        text = {
                            Text(
                                text = stringResource(
                                    if (translateLyrics) R.string.lyrics_translate_on else R.string.lyrics_translate_off
                                )
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Translate,
                                contentDescription = null,
                                tint = if (translateLyrics) accentColor else SonoraTextSecondary
                            )
                        },
                        trailingIcon = {
                            if (translateLyrics) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = accentColor
                                )
                            }
                        },
                        onClick = {
                            menuExpanded = false
                            onToggleTranslate(!translateLyrics)
                        }
                    )
                    LFlyMenuItem(
                        text = {
                            Text(
                                text = stringResource(
                                    R.string.lyrics_language_format,
                                    translationLanguageLabel(targetLang)
                                )
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Translate,
                                contentDescription = null,
                                tint = accentColor
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onOpenLanguagePicker()
                        }
                    )
                    LFlyMenuSeparator()
                    LFlyMenuItem(
                        text = {
                            Text(
                                text = stringResource(
                                    R.string.lyrics_source_format,
                                    activeSource?.label ?: stringResource(R.string.lyrics_source_automatic),
                                )
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = null,
                                tint = LocalContentColor.current
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onOpenSourcePicker()
                        }
                    )
                    if (hasSyncedLyrics) {
                        LFlyMenuItem(
                            text = {
                                Text(
                                    text = stringResource(
                                        R.string.lyrics_sync_offset_format,
                                        formatLyricsOffset(lyricsOffsetMs),
                                    )
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Tune,
                                    contentDescription = null,
                                    tint = if (lyricsOffsetMs != 0L) SonoraEmerald else SonoraTextSecondary
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onOpenSyncBar()
                            }
                        )
                    }
                    LFlyMenuSeparator()
                    listOf(
                        HighlightMode.AUTO to stringResource(R.string.lyrics_highlight_auto),
                        HighlightMode.WORD to stringResource(R.string.lyrics_highlight_word),
                        HighlightMode.LINE to stringResource(R.string.lyrics_highlight_line)
                    ).forEach { (mode, label) ->
                        LFlyMenuItem(
                            text = { Text(label) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Star,
                                    contentDescription = null,
                                    tint = if (mode == highlightMode) accentColor else SonoraTextSecondary
                                )
                            },
                            trailingIcon = {
                                if (mode == highlightMode) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        tint = accentColor
                                    )
                                }
                            },
                            onClick = {
                                menuExpanded = false
                                onHighlightModeChange(mode)
                            }
                        )
                    }
                }
            }
        }

        // Lift the controls a bit above the system navigation bar.
        Spacer(modifier = Modifier.height(18.dp))
    }
}

private fun formatLyricsTime(millis: Long): String {
    val totalSeconds = (millis / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format("%d:%02d", minutes, seconds)
}

private fun formatLyricsOffset(offsetMs: Long): String {
    val sec = offsetMs / 1000.0
    val sign = if (offsetMs > 0L) "+" else ""
    return String.format(java.util.Locale.US, "%s%.1fs", sign, sec)
}

@Composable
private fun LyricsSyncOffsetBar(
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
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.52f))
            .border(0.8.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 5.dp)
    ) {
        // The steps slide where they do not fit; the button that closes the bar is always there.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState())
        ) {
            SyncStepChip("-0.5s") { onAdjust(-500L) }
            SyncStepChip("-0.1s") { onAdjust(-100L) }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (offsetMs != 0L) SonoraEmerald.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.10f))
                    .clickable(onClick = onReset)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = formatLyricsOffset(offsetMs),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = if (offsetMs != 0L) SonoraEmerald else Color.White,
                )
            }
            SyncStepChip("+0.1s") { onAdjust(100L) }
            SyncStepChip("+0.5s") { onAdjust(500L) }
        }
        IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.queue_close_content_description),
                tint = Color.White.copy(alpha = 0.7f),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun SyncStepChip(label: String, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.12f))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White,
        )
    }
}

internal enum class LyricsBodyState { LOADING, EMPTY, SYNCED, PLAIN }

/** Line widths of the lyrics skeleton, as fractions of the column. */
private val LYRICS_SKELETON_WIDTHS = floatArrayOf(0.70f, 0.90f, 0.60f, 0.80f, 0.50f, 0.75f)

/** Shimmering lines where the lyrics will be, instead of a spinner. */
@Composable
private fun LyricsLoadingSkeleton() {
    val loading = stringResource(R.string.lyrics_loading)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 24.dp)
            .semantics { contentDescription = loading },
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        LYRICS_SKELETON_WIDTHS.forEach { width ->
            Box(
                modifier = Modifier
                    .fillMaxWidth(width)
                    .height(22.dp)
                    .shimmer(RoundedCornerShape(8.dp))
            )
        }
    }
}
