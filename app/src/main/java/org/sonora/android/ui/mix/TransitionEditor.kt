package org.sonora.android.ui.mix

import org.sonora.android.ui.theme.dialogEnter

import org.sonora.android.ui.components.LFlyMenuItem
import org.sonora.android.ui.components.LFlyDropdownMenu
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.playback.PreviewState
import org.sonora.android.playback.automix.DeckMix
import org.sonora.android.playback.automix.EffectCurve
import org.sonora.android.playback.automix.EqCurve
import org.sonora.android.playback.automix.FilterCurve
import org.sonora.android.playback.automix.JogwheelCurve
import org.sonora.android.playback.automix.LoopCurve
import org.sonora.android.playback.automix.MixPreset
import org.sonora.android.playback.automix.MixRecipe
import org.sonora.android.playback.automix.MixTransition
import org.sonora.android.playback.automix.MusicalKey
import org.sonora.android.playback.automix.TransitionCurves
import org.sonora.android.playback.automix.VolumeCurve
import org.sonora.android.playback.automix.Waveform
import org.sonora.android.ui.rememberLivePosition
import org.sonora.android.ui.theme.GlassCard
import org.sonora.android.ui.theme.GlassChip
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.Radius
import org.sonora.android.ui.theme.liquidGlass
import org.sonora.android.ui.theme.SonoraOpaqueSurfaceCard
import org.sonora.android.ui.theme.Spacing
import org.sonora.android.ui.theme.onColorFor
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt

/*
 * The transition editor, laid out as Spotify's: the outgoing song over the incoming one, both whole,
 * slid past a fixed box that is the mix. Dragging a song moves where it leaves or enters (to the
 * nearest bar when the finger lifts) and plays the result. The transition's lines are drawn on the
 * songs in the colours of the rows that change them.
 */

/** The colours of the transition's lines, shared by the timeline and the rows under it. */
private object CurveColors {
    val Volume = Color(0xFF4FB3F6)
    val Eq = Color(0xFFFFC93C)
    val Filter = Color(0xFFF28DEB)
    val Effects = Color(0xFFE6E6E6)
    val Jog = Color(0xFF9AA3AD)
    val Loop = Color(0xFFFF9F43)
}

/** The three bands of a waveform: lows, mids, highs; the highs also draw a wave without bands. */
private class WavePalette(val low: Color, val mid: Color, val high: Color)

/** The bar counts the length sheet offers; null is Auto. */
private val BAR_CHOICES = listOf<Int?>(null, 4, 8, 16, 32)

@Composable
internal fun TransitionEditor(
    model: PlaylistMixModel,
    data: TransitionEditorData,
    preview: PreviewState?,
    onClose: () -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    val full by model.editorFull.collectAsState()
    var transition by remember(data) { mutableStateOf(data.saved) }
    val undo = remember(data) { mutableStateListOf<MixTransition>() }
    val redo = remember(data) { mutableStateListOf<MixTransition>() }
    var showDiscard by remember { mutableStateOf(false) }
    var showBars by remember { mutableStateOf(false) }
    // Set by a drop: the preview starts once the plan for the new spot is ready.
    var playAfterChange by remember(data) { mutableIntStateOf(0) }
    val plan = remember(data, transition, full) { model.plan(data, transition, full) }
    val changed = transition != data.saved
    val playing = preview?.playing == true
    val preparing by model.previewPreparing.collectAsState()
    val canPlay = !transition.isNone && plan != null

    fun change(next: MixTransition, play: Boolean = false) {
        if (next == transition) {
            if (play) playAfterChange++
            return
        }
        model.stopPreview()
        undo += transition
        redo.clear()
        transition = next
        if (play) playAfterChange++
    }

    fun close() {
        model.stopPreview()
        if (changed) showDiscard = true else onClose()
    }

    LaunchedEffect(playAfterChange) {
        if (playAfterChange == 0) return@LaunchedEffect
        val p = plan ?: return@LaunchedEffect
        if (!transition.isNone) model.preview(data, p)
    }

    androidx.activity.compose.BackHandler(onBack = ::close)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // The bar: out, undo and redo once something changed, and Save.
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.gutter, vertical = Spacing.sm).heightIn(min = 52.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .liquidGlass(CircleShape, scheme.glassTint, scheme.glassBorder)
                    .clickable(role = Role.Button, onClick = ::close),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.playlist_mixing_cancel), tint = scheme.onBackground, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.weight(1f))
            AnimatedVisibility(visible = undo.isNotEmpty() || redo.isNotEmpty(), enter = fadeIn(), exit = fadeOut()) {
                Row(Modifier.height(44.dp).liquidGlass(RoundedCornerShape(50), scheme.glassTint, scheme.glassBorder)) {
                    IconButton(enabled = undo.isNotEmpty(), onClick = {
                        model.stopPreview()
                        redo += transition
                        transition = undo.removeAt(undo.lastIndex)
                    }) {
                        Icon(
                            Icons.AutoMirrored.Filled.Undo,
                            contentDescription = stringResource(R.string.playlist_mixing_undo),
                            tint = if (undo.isNotEmpty()) scheme.onBackground else scheme.onBackgroundTertiary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(enabled = redo.isNotEmpty(), onClick = {
                        model.stopPreview()
                        undo += transition
                        transition = redo.removeAt(redo.lastIndex)
                    }) {
                        Icon(
                            Icons.AutoMirrored.Filled.Redo,
                            contentDescription = stringResource(R.string.playlist_mixing_redo),
                            tint = if (redo.isNotEmpty()) scheme.onBackground else scheme.onBackgroundTertiary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.width(Spacing.sm))
            // Save: the accent once there is something to keep, a quiet glass pill until then.
            val saveShape = RoundedCornerShape(50)
            Box(
                modifier = Modifier
                    .height(44.dp)
                    .then(
                        if (changed) Modifier.clip(saveShape).background(scheme.accent)
                        else Modifier.liquidGlass(saveShape, scheme.glassTint, scheme.glassBorder)
                    )
                    .clickable(enabled = changed, role = Role.Button) {
                        model.save(data, transition)
                        model.stopPreview()
                        onClose()
                    }
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.playlist_mixing_save),
                    color = if (changed) onColorFor(scheme.accent) else scheme.onBackgroundTertiary,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height(Spacing.md))
            SongHeader(data.outgoing.track, data.outgoing.info.tailBpm ?: data.outgoing.info.bpm, data.outgoing.info.key)
            Spacer(Modifier.height(Spacing.md))
            Timeline(
                data = data,
                plan = plan,
                transition = transition,
                full = full,
                preview = preview,
                playing = playing,
                preparing = preparing,
                canPlay = canPlay,
                onPlay = { if (playing || preparing) model.stopPreview() else plan?.let { model.preview(data, it) } },
                onBars = { showBars = true },
                onDragStart = { model.stopPreview() },
                onExit = { change(transition.copy(exitMs = it), play = true) },
                onEntry = { change(transition.copy(entryMs = it), play = true) },
            )
            Spacer(Modifier.height(Spacing.md))
            SongHeader(data.incoming.track, data.incoming.info.headBpm ?: data.incoming.info.bpm, data.incoming.info.key)

            // While the whole songs are read, the mix can only move near their ends.
            val reading = listOf(full.outgoing, full.incoming).any { it == null || !it.done }
            val failed = preview?.failed == true
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.gutter, vertical = Spacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                if (reading && !failed) {
                    CircularProgressIndicator(color = scheme.accent, strokeWidth = 1.5.dp, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    stringResource(
                        when {
                            failed -> R.string.playlist_mixing_preview_failed
                            reading -> R.string.playlist_mixing_reading_whole
                            else -> R.string.playlist_mixing_drag_hint
                        }
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (failed) scheme.accent else scheme.onBackgroundTertiary,
                )
            }

            // Presets.
            SectionTitle(stringResource(R.string.playlist_mixing_presets))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Spacing.gutter),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                GlassChip(
                    label = presetLabel(MixPreset.AUTO),
                    selected = transition.custom == null && transition.preset == MixPreset.AUTO,
                    onClick = { change(transition.copy(preset = MixPreset.AUTO, custom = null)) },
                    leadingIcon = Icons.Default.AutoAwesome,
                )
                if (transition.custom != null) {
                    GlassChip(stringResource(R.string.playlist_mixing_preset_custom), selected = true, onClick = {})
                }
                MixPreset.SHOWN.filter { it != MixPreset.AUTO }.forEach { preset ->
                    GlassChip(presetLabel(preset), selected = transition.custom == null && transition.preset == preset, onClick = {
                        change(transition.copy(preset = preset, custom = null))
                    })
                }
            }

            if (!transition.isNone) {
                val base = transition.custom ?: plan?.recipe ?: MixRecipe(VolumeCurve.CROSSFADE)
                fun custom(recipe: MixRecipe) = change(transition.copy(custom = recipe.copy(riser = false)))
                SectionTitle(stringResource(R.string.playlist_mixing_transition_parts))
                GlassCard(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.gutter),
                    shape = RoundedCornerShape(Radius.Small),
                    tint = scheme.glassTint,
                    border = scheme.glassBorder,
                ) {
                    CurveRow(CurveColors.Volume, stringResource(R.string.playlist_mixing_volume), VolumeCurve.entries, base.volume, { volumeLabel(it) }) {
                        custom(base.copy(volume = it))
                    }
                    RowDivider()
                    CurveRow(CurveColors.Eq, stringResource(R.string.playlist_mixing_eq), EqCurve.entries, base.eq, { eqLabel(it) }) {
                        custom(base.copy(eq = it))
                    }
                    RowDivider()
                    CurveRow(CurveColors.Filter, stringResource(R.string.playlist_mixing_filter_out), FilterCurve.entries, base.filterOut, { filterLabel(it) }) {
                        custom(base.copy(filterOut = it))
                    }
                    RowDivider()
                    CurveRow(CurveColors.Filter, stringResource(R.string.playlist_mixing_filter_in), FilterCurve.entries, base.filterIn, { filterLabel(it) }) {
                        custom(base.copy(filterIn = it))
                    }
                }
                SectionTitle(stringResource(R.string.playlist_mixing_dj_moves))
                GlassCard(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.gutter),
                    shape = RoundedCornerShape(Radius.Small),
                    tint = scheme.glassTint,
                    border = scheme.glassBorder,
                ) {
                    CurveRow(CurveColors.Effects, stringResource(R.string.playlist_mixing_effects), EffectCurve.entries, base.effect, { effectLabel(it) }) {
                        custom(base.copy(effect = it))
                    }
                    RowDivider()
                    CurveRow(CurveColors.Jog, stringResource(R.string.playlist_mixing_jogwheel), JogwheelCurve.entries, base.jogwheel, { jogwheelLabel(it) }) {
                        custom(base.copy(jogwheel = it))
                    }
                    RowDivider()
                    CurveRow(CurveColors.Loop, stringResource(R.string.playlist_mixing_looping), LoopCurve.entries, base.loop, { loopLabel(it) }) {
                        custom(base.copy(loop = it))
                    }
                    RowDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = transition.beatmatch && data.beatmatchPossible,
                                enabled = data.beatmatchPossible,
                                role = Role.Switch,
                                onValueChange = { change(transition.copy(beatmatch = it)) },
                            )
                            .padding(horizontal = Spacing.md, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.playlist_mixing_beatmatching), style = MaterialTheme.typography.bodyLarge, color = scheme.onBackground)
                            Text(
                                stringResource(if (data.beatmatchPossible) R.string.playlist_mixing_beatmatching_desc else R.string.playlist_mixing_no_beatmatch),
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onBackgroundTertiary,
                            )
                        }
                        Spacer(Modifier.width(Spacing.sm))
                        Switch(
                            checked = transition.beatmatch && data.beatmatchPossible,
                            onCheckedChange = null,
                            enabled = data.beatmatchPossible,
                            colors = SwitchDefaults.colors(
                                checkedTrackColor = scheme.accent,
                                checkedThumbColor = onColorFor(scheme.accent),
                                uncheckedThumbColor = scheme.onBackgroundSecondary,
                                uncheckedTrackColor = scheme.glassTint,
                                uncheckedBorderColor = scheme.glassBorder,
                            ),
                        )
                    }
                }
            }
            Spacer(Modifier.height(Spacing.xl))
        }
    }

    if (showBars) {
        BarsSheet(selected = transition.bars, onDismiss = { showBars = false }) {
            showBars = false
            change(transition.copy(bars = it), play = true)
        }
    }

    if (showDiscard) {
        AlertDialog(
            modifier = Modifier.dialogEnter(),
            onDismissRequest = { showDiscard = false },
            containerColor = SonoraOpaqueSurfaceCard,
            title = { Text(stringResource(R.string.playlist_mixing_discard_title), color = scheme.onBackground) },
            text = { Text(stringResource(R.string.playlist_mixing_discard_body), color = scheme.onBackgroundSecondary) },
            confirmButton = {
                TextButton(onClick = { showDiscard = false }) {
                    Text(stringResource(R.string.playlist_mixing_keep_editing), color = scheme.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showDiscard = false
                    onClose()
                }) {
                    Text(stringResource(R.string.playlist_mixing_discard), color = scheme.onBackgroundSecondary)
                }
            },
        )
    }
}

/** A song's row: cover, title and artist, and on the right its tempo, key and length. */
@Composable
private fun SongHeader(track: Track, bpm: Double?, key: MusicalKey?) {
    val scheme = LocalBackgroundScheme.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = track.coverUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(scheme.glassTint),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = scheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                track.artist,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onBackgroundSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(Spacing.sm))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (bpm != null) InfoPill("${bpm.roundToInt()} BPM", scheme.onBackgroundSecondary)
            if (key != null) KeyPill(key)
            Text(clock(track.durationMs), style = MaterialTheme.typography.labelMedium, color = scheme.onBackgroundTertiary)
        }
    }
}

/** A small glass label, as the tempo. */
@Composable
private fun InfoPill(text: String, color: Color) {
    val scheme = LocalBackgroundScheme.current
    Text(
        text,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
        color = color,
        maxLines = 1,
        modifier = Modifier
            .liquidGlass(RoundedCornerShape(50), scheme.glassTint, scheme.glassBorder)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** The Camelot key in its colour of the wheel: neighbours, which mix well, look alike. */
@Composable
private fun KeyPill(key: MusicalKey) {
    val hue = ((key.camelotNumber - 1).coerceIn(0, 11) * 30f + 180f) % 360f
    val color = Color.hsv(hue, if (key.minor) 0.5f else 0.35f, 1f)
    Text(
        key.camelot,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
        color = color,
        maxLines = 1,
        modifier = Modifier
            .liquidGlass(RoundedCornerShape(50), color.copy(alpha = 0.16f), color.copy(alpha = 0.45f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

private fun clock(ms: Long): String {
    val seconds = (ms / 1_000).coerceAtLeast(0)
    return "%02d:%02d".format(seconds / 60, seconds % 60)
}

/**
 * The two songs past the mix. The box in the middle is the mix and stays put; the outgoing song
 * lies over it, the incoming one under it, and each is dragged sideways to change where it leaves
 * or enters. Music outside the transition is dimmed.
 */
@Composable
private fun Timeline(
    data: TransitionEditorData,
    plan: EditorPlan?,
    transition: MixTransition,
    full: EditorFull,
    preview: PreviewState?,
    playing: Boolean,
    preparing: Boolean,
    canPlay: Boolean,
    onPlay: () -> Unit,
    onBars: () -> Unit,
    onDragStart: () -> Unit,
    onExit: (Long) -> Unit,
    onEntry: (Long) -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    val exit = plan?.exitMs ?: (data.outgoing.track.durationMs - 5_000L).coerceAtLeast(0L)
    val entry = plan?.entryMs ?: 0L
    val mix = (plan?.mixMs ?: 5_000L).coerceAtLeast(500L)
    val rate = plan?.incomingRate ?: 1f
    val bars = plan?.bars ?: transition.bars ?: 4
    val outWave = full.outgoing?.waveform ?: data.outgoing.waveform
    val inWave = full.incoming?.waveform ?: data.incoming.waveform
    val outBeats = (full.outgoing?.grid ?: data.outgoing.grid)?.beats
    val inBeats = (full.incoming?.grid ?: data.incoming.grid)?.beats
    val enabled = !transition.isNone && plan != null
    val recipe = (transition.custom ?: plan?.recipe).takeIf { enabled }
    val exitRange = plan?.exitChoicesMs?.takeIf { it.isNotEmpty() }?.let { it.min()..it.max() }
    val entryRange = plan?.entryChoicesMs?.takeIf { it.isNotEmpty() }?.let { it.min()..it.max() }

    // How far the finger has moved each song, in that song's milliseconds; 0 when not dragging.
    var dragOut by remember(data, exit) { mutableFloatStateOf(0f) }
    var dragIn by remember(data, entry) { mutableFloatStateOf(0f) }
    var dragging by remember { mutableIntStateOf(0) }
    val latestPlan by rememberUpdatedState(plan)
    val latestDragStart by rememberUpdatedState(onDragStart)
    val latestExit by rememberUpdatedState(onExit)
    val latestEntry by rememberUpdatedState(onEntry)

    // The preview's playhead, on the outgoing song's clock, moving every frame.
    // The waves in the app's colours: lows in the accent, mids in its partner, highs in the text colour.
    val waveColors = WavePalette(scheme.accent, scheme.accentSecondary, scheme.onBackground)
    val boxTint = scheme.glassTint
    val boxBorder = scheme.glassBorder
    val gridLine = scheme.onBackground
    // A song still being read shows its ends only, softer, until the whole of it is in.
    val outAlpha = if (full.outgoing?.done == true) 1f else 0.6f
    val inAlpha = if (full.incoming?.done == true) 1f else 0.6f
    val previewGrid = plan?.grids?.outgoing ?: data.outgoing.grid
    val barMs = previewGrid?.let { 4 * it.beatSeconds * 1_000 } ?: 2_000.0
    val reported = preview?.let {
        val start = (exit - 2 * barMs).coerceAtLeast(0.0)
        val end = exit + mix + 2 * barMs
        (start + (end - start) * it.progress).toLong()
    }
    val live = rememberLivePosition(reported ?: 0L, isPlaying = preview?.moving == true)
    val showPlayhead = reported != null
    val playheadColor = scheme.accent

    Box(Modifier.fillMaxWidth().height(380.dp)) {
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(enabled, exit, entry, mix, rate, exitRange, entryRange) {
                    if (!enabled) return@pointerInput
                    var lane = 0
                    detectHorizontalDragGestures(
                        onDragStart = { at ->
                            lane = if (at.y < size.height / 2f) 1 else 2
                            dragging = lane
                            latestDragStart()
                        },
                        onDragEnd = {
                            val p = latestPlan
                            if (p != null && lane == 1) {
                                val wanted = exit + dragOut
                                val snapped = p.exitChoicesMs.minByOrNull { abs(it - wanted) } ?: wanted.toLong()
                                latestExit(snapped)
                            } else if (p != null && lane == 2) {
                                val wanted = entry + dragIn
                                val snapped = p.entryChoicesMs.minByOrNull { abs(it - wanted) } ?: wanted.toLong().coerceAtLeast(0L)
                                latestEntry(snapped)
                            }
                            dragOut = 0f
                            dragIn = 0f
                            dragging = 0
                        },
                        onDragCancel = {
                            dragOut = 0f
                            dragIn = 0f
                            dragging = 0
                        },
                    ) { change, dx ->
                        change.consume()
                        val msPerPx = mix / (size.width * BOX_SHARE)
                        // Pulling a song left brings its later music into the mix.
                        if (lane == 1) {
                            val wanted = exit + dragOut - dx * msPerPx
                            dragOut = (exitRange?.let { wanted.coerceIn(it.first.toFloat(), it.last.toFloat()) } ?: wanted) - exit
                        } else if (lane == 2) {
                            val wanted = entry + dragIn - dx * msPerPx * rate
                            dragIn = (entryRange?.let { wanted.coerceIn(it.first.toFloat(), it.last.toFloat()) } ?: wanted.coerceAtLeast(0f)) - entry
                        }
                    }
                },
        ) {
            val g = geometry(size.width, size.height)
            val k = (g.right - g.left) / mix
            val outAt = exit + dragOut
            val inAt = entry + dragIn
            fun xOut(ms: Double) = g.left + ((ms - outAt) * k).toFloat()
            fun xIn(ms: Double) = g.left + ((ms - inAt) / rate * k).toFloat()

            // The mix: a box with its beats.
            drawRoundRect(
                boxTint,
                topLeft = Offset(g.left, g.top),
                size = Size(g.right - g.left, g.bottom - g.top),
                cornerRadius = CornerRadius(Radius.Small.toPx()),
            )
            drawRoundRect(
                boxBorder,
                topLeft = Offset(g.left, g.top),
                size = Size(g.right - g.left, g.bottom - g.top),
                cornerRadius = CornerRadius(Radius.Small.toPx()),
                style = Stroke(1.dp.toPx()),
            )
            val beats = bars * 4
            for (i in 1 until beats) {
                val x = g.left + (g.right - g.left) * i / beats
                drawLine(
                    gridLine.copy(alpha = if (i % 4 == 0) 0.10f else 0.04f),
                    Offset(x, g.top + 6.dp.toPx()),
                    Offset(x, g.bottom - 6.dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                )
            }

            // The songs: heard in full where they play, dimmed outside the transition.
            outWave?.let { wave ->
                clipRect(right = g.right) { drawWave(wave, g.outCenter, g.amp, ::xOut, outAlpha, waveColors) }
                clipRect(left = g.right) { drawWave(wave, g.outCenter, g.amp, ::xOut, 0.25f * outAlpha, waveColors) }
            }
            inWave?.let { wave ->
                clipRect(left = g.left) { drawWave(wave, g.inCenter, g.amp, ::xIn, inAlpha, waveColors) }
                clipRect(right = g.left) { drawWave(wave, g.inCenter, g.amp, ::xIn, 0.25f * inAlpha, waveColors) }
            }

            // While dragging, both songs' beats between them, to line them up by eye.
            if (dragging != 0) {
                val mid = (g.outCenter + g.inCenter) / 2f
                val tick = 9.dp.toPx()
                outBeats?.forEach { s ->
                    val x = xOut(s * 1_000)
                    if (x in 0f..size.width) drawLine(gridLine.copy(alpha = 0.55f), Offset(x, mid - tick - 2f), Offset(x, mid - 2f), strokeWidth = 2f)
                }
                inBeats?.forEach { s ->
                    val x = xIn(s * 1_000)
                    if (x in 0f..size.width) drawLine(playheadColor, Offset(x, mid + 2f), Offset(x, mid + tick + 2f), strokeWidth = 2f)
                }
            }

            // The transition's lines over each song.
            if (recipe != null) drawCurves(recipe, g)
        }

        // The playhead: its own layer, so only it redraws every frame.
        if (showPlayhead) {
            Canvas(Modifier.fillMaxSize()) {
                val g = geometry(size.width, size.height)
                val k = (g.right - g.left) / mix
                val x = g.left + ((live.value - exit) * k).toFloat()
                if (x in 0f..size.width) {
                    drawLine(playheadColor.copy(alpha = 0.25f), Offset(x, g.top), Offset(x, g.bottom), strokeWidth = 8.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(playheadColor, Offset(x, g.top), Offset(x, g.bottom), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                }
            }
        }

        // Play, between the two songs: the accent, with the preview's progress around it.
        val onAccent = onColorFor(scheme.accent)
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(56.dp)
                .clip(CircleShape)
                .background(if (canPlay) scheme.accent else scheme.glassTint)
                .clickable(enabled = canPlay, role = Role.Button, onClick = onPlay),
            contentAlignment = Alignment.Center,
        ) {
            if (preparing || (playing && preview?.moving != true)) {
                CircularProgressIndicator(color = onAccent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
            } else {
                Icon(
                    imageVector = if (playing) Icons.Default.Stop else Icons.Default.PlayArrow,
                    contentDescription = stringResource(if (playing) R.string.playlist_mixing_stop_preview else R.string.playlist_mixing_play_preview),
                    tint = if (canPlay) onAccent else scheme.onBackgroundTertiary,
                    modifier = Modifier.size(28.dp),
                )
            }
            if (playing && preview?.moving == true) {
                val ringColor = onAccent.copy(alpha = 0.9f)
                val ringTrack = onAccent.copy(alpha = 0.25f)
                Canvas(Modifier.fillMaxSize().padding(3.dp)) {
                    val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
                    drawArc(ringTrack, 0f, 360f, useCenter = false, style = stroke)
                    drawArc(ringColor, -90f, 360f * (preview.progress), useCenter = false, style = stroke)
                }
            }
        }

        // The transition's length, under the box.
        if (!transition.isNone) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .liquidGlass(RoundedCornerShape(50), scheme.glassTint, scheme.glassBorder)
                    .clickable(role = Role.DropdownList, onClick = onBars)
                    .padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.playlist_mixing_bars, bars),
                    style = MaterialTheme.typography.labelLarge,
                    color = scheme.onBackground,
                )
                Spacer(Modifier.width(2.dp))
                Icon(Icons.Default.ExpandMore, contentDescription = null, tint = scheme.onBackgroundSecondary, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** The box's share of the width: the mix always fills it, whatever its length. */
private const val BOX_SHARE = 0.72f

private class TimelineGeometry(
    val left: Float,
    val right: Float,
    val top: Float,
    val bottom: Float,
    val outCenter: Float,
    val inCenter: Float,
    val amp: Float,
)

private fun DrawScope.geometry(width: Float, height: Float): TimelineGeometry {
    val left = width * (1f - BOX_SHARE) / 2f
    val top = 4.dp.toPx()
    // The length chip sits on the box's lower edge.
    val bottom = height - 22.dp.toPx()
    val inner = bottom - top
    return TimelineGeometry(
        left = left,
        right = width - left,
        top = top,
        bottom = bottom,
        outCenter = top + inner * 0.25f,
        inCenter = top + inner * 0.75f,
        amp = inner * 0.15f,
    )
}

/**
 * A waveform around [center]: lows, mids and highs stacked in their colours (one colour for older
 * analyses without bands). Points closer than a pixel are folded into their loudest.
 */
private fun DrawScope.drawWave(wave: Waveform, center: Float, amp: Float, xOf: (Double) -> Float, alpha: Float, colors: WavePalette) {
    val n = wave.levels.size
    if (n < 2) return
    fun msOf(i: Int) = (wave.startSeconds + i / wave.rate) * 1_000
    val x0 = xOf(msOf(0))
    val dx = xOf(msOf(1)) - x0
    if (dx <= 0f) return
    val first = floor((-x0) / dx - 1).toInt().coerceIn(0, n - 1)
    val last = ceil((size.width - x0) / dx + 1).toInt().coerceIn(0, n - 1)
    if (last <= first) return
    val group = (1f / dx).toInt().coerceAtLeast(1)
    val bands: List<Triple<FloatArray, Color, Float>> = if (wave.hasBands) {
        listOf(
            Triple(wave.low!!, colors.low.copy(alpha = 0.9f), 1f),
            Triple(wave.mid!!, colors.mid.copy(alpha = 0.9f), 0.85f),
            Triple(wave.high!!, colors.high.copy(alpha = 0.85f), 0.6f),
        )
    } else {
        listOf(Triple(wave.levels, colors.high.copy(alpha = 0.55f), 1f))
    }
    for ((values, color, scale) in bands) {
        val xs = ArrayList<Float>((last - first) / group + 2)
        val hs = ArrayList<Float>((last - first) / group + 2)
        var i = first
        while (i <= last) {
            var peak = 0f
            val end = minOf(last, i + group - 1)
            for (j in i..end) if (values[j] > peak) peak = values[j]
            xs += xOf(msOf(i))
            hs += (peak * amp * scale).coerceAtLeast(0.6f)
            i += group
        }
        val path = Path()
        path.moveTo(xs[0], center - hs[0])
        for (j in 1 until xs.size) path.lineTo(xs[j], center - hs[j])
        for (j in xs.indices.reversed()) path.lineTo(xs[j], center + hs[j])
        path.close()
        drawPath(path, color.copy(alpha = color.alpha * alpha))
    }
}

/**
 * The transition's lines across the box, on each song: its level (top of the song's band at full),
 * its bass and its filter (the song's middle line at full), each dropping to the bottom where the
 * song is not heard.
 */
private fun DrawScope.drawCurves(recipe: MixRecipe, g: TimelineGeometry) {
    val steps = 64
    val frames = (0..steps).map { TransitionCurves.frame(recipe, it / steps.toFloat(), swapWidth = 1f / 32) }
    val stroke = Stroke(1.75.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun lane(center: Float, outgoing: Boolean) {
        val top = center - g.amp * 1.15f
        val bottom = center + g.amp * 1.15f
        val lines = listOf<Pair<Color, (DeckMix) -> Pair<Float, Boolean>>>(
            CurveColors.Filter to { d -> openness(d) to false },
            CurveColors.Eq to { d -> bass(d) to false },
            CurveColors.Volume to { d -> d.volume.coerceIn(0f, 1f) to true },
        )
        for ((color, value) in lines) {
            val path = Path()
            frames.forEachIndexed { i, frame ->
                val (v, full) = value(if (outgoing) frame.outgoing else frame.incoming)
                val ceiling = if (full) top else center
                val x = g.left + (g.right - g.left) * i / steps
                val y = bottom - v * (bottom - ceiling)
                if (i == 0) {
                    // The incoming song is silent before the box; the outgoing one rises into it.
                    if (!outgoing) path.moveTo(x, bottom) else path.moveTo(x, y)
                    if (!outgoing) path.lineTo(x, y)
                } else {
                    path.lineTo(x, y)
                }
            }
            // After the box the outgoing song is gone.
            if (outgoing) path.lineTo(g.right, bottom)
            drawPath(path, color, style = stroke)
        }
    }
    lane(g.outCenter, outgoing = true)
    lane(g.inCenter, outgoing = false)
}

/** How much of the bass is let through, 0..1. */
private fun bass(deck: DeckMix): Float = 1f - (-deck.filter.bassDb / 24f).coerceIn(0f, 1f)

/** How open the filters are, 0..1: a high-pass rising or a low-pass falling closes them. */
private fun openness(deck: DeckMix): Float {
    val f = deck.filter
    var open = 1f
    if (f.highPassHz > 30f) open = minOf(open, 1f - (ln(f.highPassHz / 20f) / ln(1_000f)).coerceIn(0f, 1f))
    if (f.lowPassHz in 1f..19_000f) open = minOf(open, (ln(f.lowPassHz / 20f) / ln(1_000f)).coerceIn(0f, 1f))
    return open
}

/** A small title over a group, as in the app's settings. */
@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        color = LocalBackgroundScheme.current.onBackgroundSecondary,
        modifier = Modifier.padding(start = Spacing.gutter + 4.dp, end = Spacing.gutter, top = Spacing.lg, bottom = Spacing.sm),
    )
}

@Composable
private fun RowDivider() {
    Box(Modifier.fillMaxWidth().padding(start = Spacing.md + 20.dp).height(0.5.dp).background(LocalBackgroundScheme.current.glassBorder))
}

/** One ingredient of the transition: its line's colour, its name, and its choice in a menu. */
@Composable
private fun <T> CurveRow(color: Color, title: String, options: List<T>, selected: T, label: @Composable (T) -> String, onSelect: (T) -> Unit) {
    val scheme = LocalBackgroundScheme.current
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.DropdownList) { open = true }
                .padding(horizontal = Spacing.md, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(12.dp))
            Text(title, style = MaterialTheme.typography.bodyLarge, color = scheme.onBackground, modifier = Modifier.weight(1f), maxLines = 1)
            Spacer(Modifier.width(12.dp))
            Text(
                label(selected),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onBackgroundSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1.2f, fill = false),
            )
            Icon(Icons.Default.ExpandMore, contentDescription = null, tint = scheme.onBackgroundTertiary, modifier = Modifier.padding(start = 4.dp).size(20.dp))
        }
        LFlyDropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = RoundedCornerShape(16.dp),
            containerColor = SonoraOpaqueSurfaceCard,
        ) {
            options.forEach { option ->
                LFlyMenuItem(
                    text = { Text(label(option)) },
                    trailingIcon = if (option == selected) {
                        { Icon(Icons.Default.Check, contentDescription = null, tint = scheme.accent) }
                    } else null,
                    onClick = {
                        open = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

/** The transition's length in bars, as a sheet of choices. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BarsSheet(selected: Int?, onDismiss: () -> Unit, onSelect: (Int?) -> Unit) {
    val scheme = LocalBackgroundScheme.current
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = SonoraOpaqueSurfaceCard) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Spacing.gutter),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            BAR_CHOICES.forEach { bars ->
                GlassChip(
                    label = bars?.let { stringResource(R.string.playlist_mixing_bars, it) } ?: presetLabel(MixPreset.AUTO),
                    selected = bars == selected,
                    onClick = { onSelect(bars) },
                    leadingIcon = if (bars == null) Icons.Default.AutoAwesome else null,
                )
            }
        }
        Text(
            stringResource(R.string.playlist_mixing_bars_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onBackgroundSecondary,
            modifier = Modifier.padding(horizontal = Spacing.gutter, vertical = Spacing.lg),
        )
    }
}
