package org.sonora.android.ui.mix

import org.sonora.android.ui.theme.rememberMotionTransitions
import org.sonora.android.ui.theme.pressScale
import org.sonora.android.ui.theme.MotionSpecs
import org.sonora.android.ui.theme.Durations
import org.sonora.android.ui.haptics.rememberLFlyHaptics
import org.sonora.android.ui.haptics.Haptic
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedContent
import org.sonora.android.ui.theme.dialogEnter

import androidx.compose.material3.LocalContentColor
import org.sonora.android.ui.components.LFlyMenuItem
import org.sonora.android.ui.components.LFlyDropdownMenu
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.sp
import org.sonora.android.playback.automix.AutomixPlanner
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.playback.automix.MixAnalysisProgress
import org.sonora.android.playback.automix.EffectCurve
import org.sonora.android.playback.automix.EqCurve
import org.sonora.android.playback.automix.FilterCurve
import org.sonora.android.playback.automix.JogwheelCurve
import org.sonora.android.playback.automix.LoopCurve
import org.sonora.android.playback.automix.MixPreset
import org.sonora.android.playback.automix.MixRecipe
import org.sonora.android.playback.automix.MixTrackInfo
import org.sonora.android.playback.automix.MixTransition
import org.sonora.android.playback.automix.VolumeCurve
import org.sonora.android.playback.automix.Waveform
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.SonoraOpaqueSurfaceCard
import org.sonora.android.ui.theme.Spacing
import org.sonora.android.ui.theme.onColorFor
import kotlin.math.abs
import kotlin.math.roundToInt

// ── Labels ──────────────────────────────────────────────────────────────────

@Composable
fun presetLabel(preset: MixPreset): String = stringResource(
    when (preset) {
        MixPreset.AUTO -> R.string.playlist_mixing_preset_auto
        MixPreset.FADE -> R.string.playlist_mixing_preset_fade
        MixPreset.RISE -> R.string.playlist_mixing_preset_rise
        MixPreset.BLEND -> R.string.playlist_mixing_preset_blend
        MixPreset.WAVE -> R.string.playlist_mixing_preset_wave
        MixPreset.MELT -> R.string.playlist_mixing_preset_melt
        MixPreset.SLAM -> R.string.playlist_mixing_preset_slam
        MixPreset.NONE -> R.string.playlist_mixing_preset_none
    }
)

@Composable
fun transitionLabel(transition: MixTransition): String =
    if (transition.custom != null) stringResource(R.string.playlist_mixing_preset_custom) else presetLabel(transition.preset)

@Composable
internal fun volumeLabel(curve: VolumeCurve): String = stringResource(
    when (curve) {
        VolumeCurve.CROSSFADE -> R.string.playlist_mixing_volume_crossfade
        VolumeCurve.SMOOTH_CROSSFADE -> R.string.playlist_mixing_volume_smooth
        VolumeCurve.OVERLAP -> R.string.playlist_mixing_volume_overlap
        VolumeCurve.FADE_IN_FADE_OUT -> R.string.playlist_mixing_volume_fade_fade
        VolumeCurve.CUT_IN_FADE_OUT -> R.string.playlist_mixing_volume_cut_fade
        VolumeCurve.FADE_IN_CUT_OUT -> R.string.playlist_mixing_volume_fade_cut
        VolumeCurve.CENTER_CUT -> R.string.playlist_mixing_volume_center_cut
    }
)

@Composable
internal fun eqLabel(curve: EqCurve): String = stringResource(
    when (curve) {
        EqCurve.NONE -> R.string.playlist_mixing_eq_none
        EqCurve.CENTER_BASS_SWAP -> R.string.playlist_mixing_eq_center_swap
        EqCurve.END_BASS_SWAP -> R.string.playlist_mixing_eq_end_swap
        EqCurve.THREE_BAND -> R.string.playlist_mixing_eq_three_band
    }
)

@Composable
internal fun filterLabel(curve: FilterCurve): String = stringResource(
    when (curve) {
        FilterCurve.NONE -> R.string.playlist_mixing_filter_none
        FilterCurve.LOW_PASS -> R.string.playlist_mixing_filter_low
        FilterCurve.HIGH_PASS -> R.string.playlist_mixing_filter_high
    }
)

@Composable
internal fun effectLabel(curve: EffectCurve): String = stringResource(
    when (curve) {
        EffectCurve.NONE -> R.string.playlist_mixing_fx_none
        EffectCurve.ECHO_HALF_OUT -> R.string.playlist_mixing_fx_echo_half_out
        EffectCurve.ECHO_3Q_OUT -> R.string.playlist_mixing_fx_echo_3q_out
        EffectCurve.ECHO_1_OUT -> R.string.playlist_mixing_fx_echo_1_out
        EffectCurve.ECHO_HALF_CUT -> R.string.playlist_mixing_fx_echo_half_cut
        EffectCurve.ECHO_3Q_CUT -> R.string.playlist_mixing_fx_echo_3q_cut
        EffectCurve.ECHO_1_CUT -> R.string.playlist_mixing_fx_echo_1_cut
        EffectCurve.DELAY_HALF_CUT -> R.string.playlist_mixing_fx_delay_half_cut
        EffectCurve.DELAY_3Q_CUT -> R.string.playlist_mixing_fx_delay_3q_cut
        EffectCurve.REVERB_OUT_CENTER -> R.string.playlist_mixing_fx_reverb_out_center
        EffectCurve.REVERB_OUT_END -> R.string.playlist_mixing_fx_reverb_out_end
        EffectCurve.REVERB_CUT_END -> R.string.playlist_mixing_fx_reverb_cut_end
        EffectCurve.NOISE_OUT_END -> R.string.playlist_mixing_fx_noise_out_end
    }
)

@Composable
internal fun jogwheelLabel(curve: JogwheelCurve): String = stringResource(
    when (curve) {
        JogwheelCurve.NONE -> R.string.playlist_mixing_jog_none
        JogwheelCurve.VINYL_STOP_FAST_1 -> R.string.playlist_mixing_jog_vinyl_fast_1
        JogwheelCurve.VINYL_STOP_FAST_2 -> R.string.playlist_mixing_jog_vinyl_fast_2
        JogwheelCurve.VINYL_STOP_FAST_4 -> R.string.playlist_mixing_jog_vinyl_fast_4
        JogwheelCurve.VINYL_STOP_SLOW -> R.string.playlist_mixing_jog_vinyl_slow
        JogwheelCurve.SPINBACK_1 -> R.string.playlist_mixing_jog_spinback_1
        JogwheelCurve.SPINBACK_2 -> R.string.playlist_mixing_jog_spinback_2
        JogwheelCurve.SPINBACK_4 -> R.string.playlist_mixing_jog_spinback_4
    }
)

@Composable
internal fun loopLabel(curve: LoopCurve): String = stringResource(
    when (curve) {
        LoopCurve.NONE -> R.string.playlist_mixing_loop_none
        LoopCurve.ONE_BEAT -> R.string.playlist_mixing_loop_1
        LoopCurve.TWO_BEAT -> R.string.playlist_mixing_loop_2
        LoopCurve.FOUR_BEAT -> R.string.playlist_mixing_loop_4
        LoopCurve.EIGHT_BEAT -> R.string.playlist_mixing_loop_8
        LoopCurve.SIXTEEN_BEAT -> R.string.playlist_mixing_loop_16
        LoopCurve.HALVING -> R.string.playlist_mixing_loop_halving
    }
)

/** "124 BPM · 8A", or what is known of it; [ending] shows the tempo of the song's ending instead of its start. */
@Composable
fun trackMixLabel(info: MixTrackInfo?, ending: Boolean = false): String? {
    if (info == null) return null
    val tempo = if (ending) info.tailBpm ?: info.headBpm else info.bpm
    val bpm = tempo?.let { stringResource(R.string.playlist_mixing_bpm, it.roundToInt().toString()) }
    return listOfNotNull(bpm, info.key?.camelot).joinToString(" · ").ifBlank { null }
}

// ── Playlist header and rows ────────────────────────────────────────────────

/**
 * The Mix pill in the playlist's action row, as in Spotify. Off, it turns Mix on; on, it shows
 * "Mixed" and opens a menu with Smart Reorder and turning Mix off.
 */
@Composable
fun PlaylistMixButton(
    mixed: Boolean,
    canMix: Boolean,
    onToggle: () -> Unit,
    onSmartReorder: () -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    var menu by remember { mutableStateOf(false) }
    // Turning Mix on tints the pill gradually and the label cross-fades to "Mixed".
    val colorSpec = MotionSpecs.enter<Color>(Durations.STANDARD)
    val fill by animateColorAsState(if (mixed) scheme.accent.copy(alpha = 0.18f) else Color.Transparent, colorSpec, label = "mixFill")
    val edge by animateColorAsState(if (mixed) scheme.accent else scheme.onBackgroundSecondary.copy(alpha = 0.6f), colorSpec, label = "mixEdge")
    val glyph by animateColorAsState(if (mixed) scheme.accent else scheme.onBackground, colorSpec, label = "mixGlyph")
    val label by animateColorAsState(
        when {
            mixed -> scheme.accent
            canMix -> scheme.onBackground
            else -> scheme.onBackgroundTertiary
        },
        colorSpec,
        label = "mixLabel"
    )
    val motionTx = rememberMotionTransitions()
    val haptics = rememberLFlyHaptics()
    Box {
        Row(
            modifier = Modifier
                .padding(start = Spacing.xs)
                .pressScale()
                .heightIn(min = 36.dp)
                .clip(RoundedCornerShape(50))
                .background(fill)
                .border(BorderStroke(1.dp, edge), RoundedCornerShape(50))
                .clickable(enabled = canMix || mixed, role = Role.Button) {
                    if (mixed) {
                        menu = true
                    } else {
                        haptics.play(Haptic.ToggleOn)
                        onToggle()
                    }
                }
                .padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.GraphicEq,
                contentDescription = null,
                tint = glyph,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            AnimatedContent(
                targetState = mixed,
                transitionSpec = { motionTx.crossfade() },
                label = "mixButtonLabel",
            ) { isMixed ->
                Text(
                    stringResource(if (isMixed) R.string.playlist_mixing_on else R.string.playlist_mixing_button),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = label,
                )
            }
        }
        LFlyDropdownMenu(
            expanded = menu,
            onDismissRequest = { menu = false },
            shape = RoundedCornerShape(16.dp),
            containerColor = SonoraOpaqueSurfaceCard,
            border = BorderStroke(1.dp, scheme.glassBorder),
        ) {
            LFlyMenuItem(
                text = { Text(stringResource(R.string.playlist_mixing_smart_reorder)) },
                leadingIcon = { Icon(Icons.Default.SwapVert, contentDescription = null, tint = LocalContentColor.current) },
                onClick = {
                    menu = false
                    onSmartReorder()
                },
            )
            LFlyMenuItem(
                text = { Text(stringResource(R.string.playlist_mixing_turn_off)) },
                leadingIcon = { Icon(Icons.Default.GraphicEq, contentDescription = null, tint = LocalContentColor.current) },
                onClick = {
                    menu = false
                    onToggle()
                },
            )
        }
    }
}

/** Under the action row while a mixed playlist's songs are analysed, or when it cannot be mixed yet. */
@Composable
fun PlaylistMixStatus(mixed: Boolean, canMix: Boolean, progress: MixAnalysisProgress?) {
    val scheme = LocalBackgroundScheme.current
    val text = when {
        progress != null -> stringResource(R.string.playlist_mixing_analyzing, (progress.done + 1).coerceAtMost(progress.total), progress.total)
        !canMix && !mixed -> stringResource(R.string.playlist_mixing_needs_tracks)
        else -> null
    }
    // The status line opens and closes instead of popping; while closing it keeps its last text.
    val lastText = remember { arrayOf(text.orEmpty()) }
    if (text != null) lastText[0] = text
    val analysing = progress != null
    androidx.compose.animation.AnimatedVisibility(
        visible = text != null,
        enter = rememberMotionTransitions().expand(),
        exit = rememberMotionTransitions().collapse(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (analysing) {
                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp, color = scheme.accent)
                Spacer(Modifier.width(Spacing.sm))
            }
            Text(lastText[0], style = MaterialTheme.typography.bodySmall, color = scheme.onBackgroundSecondary)
        }
    }
}

/**
 * The transition between two songs of a mixed playlist, as Spotify shows it: a dotted thread from
 * one cover to the next and, on it, a pill with the transition's shape, its name and both tempos
 * and keys. It opens the editor.
 */
@Composable
fun MixTransitionRow(
    transition: MixTransition,
    from: MixTrackInfo?,
    to: MixTrackInfo?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = LocalBackgroundScheme.current
    val fromBpm = from?.tailBpm ?: from?.bpm
    val toBpm = to?.headBpm ?: to?.bpm
    val matchable = fromBpm == null || toBpm == null || abs(toBpm / fromBpm - 1.0) <= AutomixPlanner.MAX_STRETCH
    val active = !transition.isNone
    val tint = if (active) scheme.accent else scheme.onBackgroundTertiary
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = Spacing.gutter + 23.dp, end = Spacing.gutter)
            .heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The thread between the two covers.
        Canvas(Modifier.width(2.dp).height(44.dp)) {
            drawLine(
                tint.copy(alpha = 0.7f),
                Offset(size.width / 2, 0f),
                Offset(size.width / 2, size.height),
                strokeWidth = size.width,
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
            )
        }
        Spacer(Modifier.width(Spacing.md + 8.dp))
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(if (active) scheme.accent.copy(alpha = 0.14f) else scheme.glassTint)
                .border(BorderStroke(1.dp, if (active) scheme.accent.copy(alpha = 0.45f) else scheme.glassBorder), RoundedCornerShape(50))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(start = 10.dp, end = 12.dp, top = 6.dp, bottom = 6.dp)
                .weight(1f, fill = false),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (matchable) {
                MiniCurve(transition.custom ?: transition.preset.recipe, none = transition.isNone, out = scheme.onBackground, inc = tint)
            } else {
                Icon(Icons.Default.WarningAmber, contentDescription = null, tint = scheme.onBackgroundSecondary, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = transitionLabel(transition),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = scheme.onBackground,
                maxLines = 1,
            )
            val detail = when {
                !matchable -> stringResource(R.string.playlist_mixing_no_beatmatch)
                fromBpm != null && toBpm != null -> "${fromBpm.roundToInt()} → ${toBpm.roundToInt()} BPM" +
                    (if (from?.key != null && to?.key != null) " · ${from.key.camelot} → ${to.key.camelot}" else "")
                else -> null
            }
            if (detail != null) {
                Text(
                    text = "  $detail",
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onBackgroundSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(4.dp))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = scheme.onBackgroundSecondary, modifier = Modifier.size(16.dp))
        }
    }
}

/** A transition's shape in a few pixels: the outgoing level falling, the incoming one rising. */
@Composable
private fun MiniCurve(recipe: MixRecipe?, none: Boolean, out: Color, inc: Color, modifier: Modifier = Modifier.size(width = 22.dp, height = 14.dp)) {
    Canvas(modifier) { drawCurves(recipe, none, out.copy(alpha = 0.8f), inc, 1.6.dp.toPx()) }
}

/** Draws [recipe]'s two levels across the box (or, with none, one song ending and the next starting). */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCurves(recipe: MixRecipe?, none: Boolean, out: Color, inc: Color, stroke: Float) {
    val r = recipe ?: if (none) null else MixRecipe(VolumeCurve.CROSSFADE)
    if (none || r == null) {
        val mid = size.width / 2
        val y = size.height * 0.2f
        drawLine(out, Offset(0f, y), Offset(mid - stroke * 2, y), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(inc, Offset(mid + stroke * 2, y), Offset(size.width, y), strokeWidth = stroke, cap = StrokeCap.Round)
        return
    }
    val steps = 40
    val outPath = androidx.compose.ui.graphics.Path()
    val inPath = androidx.compose.ui.graphics.Path()
    for (i in 0..steps) {
        val p = i / steps.toFloat()
        val frame = org.sonora.android.playback.automix.TransitionCurves.frame(r, p, swapWidth = 1f / 32)
        val x = p * size.width
        val yOut = size.height * (1f - 0.9f * presence(frame.outgoing)) + stroke / 2
        val yIn = size.height * (1f - 0.9f * presence(frame.incoming)) + stroke / 2
        if (i == 0) {
            outPath.moveTo(x, yOut); inPath.moveTo(x, yIn)
        } else {
            outPath.lineTo(x, yOut); inPath.lineTo(x, yIn)
        }
    }
    val style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
    drawPath(outPath, out, style = style)
    drawPath(inPath, inc, style = style)
}

/** Smart Reorder's suggestion, to apply or keep the current order. */
@Composable
fun SmartReorderDialog(suggested: List<Track>, info: Map<String, MixTrackInfo>, onApply: () -> Unit, onDismiss: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    AlertDialog(
        modifier = Modifier.dialogEnter(),
        onDismissRequest = onDismiss,
        containerColor = SonoraOpaqueSurfaceCard,
        title = { Text(stringResource(R.string.playlist_mixing_reorder_title), color = scheme.onBackground) },
        text = {
            Column {
                Text(stringResource(R.string.playlist_mixing_reorder_body), color = scheme.onBackgroundSecondary)
                Spacer(Modifier.height(Spacing.md))
                Text(
                    stringResource(R.string.playlist_mixing_reorder_suggested),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = scheme.onBackground,
                )
                Spacer(Modifier.height(Spacing.xs))
                Column(
                    modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    suggested.forEachIndexed { index, track ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${index + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onBackgroundTertiary,
                                modifier = Modifier.width(22.dp),
                            )
                            Text(
                                track.title,
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            trackMixLabel(info[track.id])?.let {
                                Text(it, style = MaterialTheme.typography.labelSmall, color = scheme.onBackgroundSecondary)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onApply) {
                Text(stringResource(R.string.playlist_mixing_reorder_apply), color = scheme.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.playlist_mixing_reorder_keep), color = scheme.onBackgroundSecondary)
            }
        },
    )
}

// ── Editor ──────────────────────────────────────────────────────────────────

/** Spotify-style "Edit transition", full screen. Shows a spinner until both songs are analysed. */
@Composable
fun TransitionEditorDialog(model: PlaylistMixModel, onClose: () -> Unit) {
    val data by model.editor.collectAsState()
    val loading by model.editorLoading.collectAsState()
    val preview by model.preview.collectAsState()
    val scheme = LocalBackgroundScheme.current

    DisposableEffect(Unit) { onDispose { model.stopPreview() } }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // The app's own backdrop, coloured by the outgoing song's cover, as every LFly page.
        org.sonora.android.ui.theme.SonoraBackground(
            modifier = Modifier.fillMaxSize(),
            coverUrl = data?.outgoing?.track?.coverUrl,
        ) {
            val current = data
            if (current == null) {
                Column(
                    modifier = Modifier.fillMaxSize().statusBarsPadding(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (loading) CircularProgressIndicator(color = scheme.accent)
                    Spacer(Modifier.height(Spacing.md))
                    Text(
                        stringResource(if (loading) R.string.playlist_mixing_loading else R.string.playlist_mixing_unavailable),
                        color = scheme.onBackgroundSecondary,
                    )
                    Spacer(Modifier.height(Spacing.lg))
                    TextButton(onClick = onClose) {
                        Text(stringResource(R.string.playlist_mixing_cancel), color = scheme.accent)
                    }
                }
            } else {
                TransitionEditor(model, current, preview, onClose)
            }
        }
    }
}

/** How much of a deck is heard, 0..1: its fader, thinned by its EQ cuts and by a filter's sweep. */
private fun presence(deck: org.sonora.android.playback.automix.DeckMix): Float {
    val f = deck.filter
    var share = 1f
    if (f.bassDb < -1f) share -= 0.35f * (-f.bassDb / 20f).coerceAtMost(1f)
    if (f.midDb < -1f) share -= 0.2f * (-f.midDb / 12f).coerceAtMost(1f)
    if (f.highDb < -1f) share -= 0.1f * (-f.highDb / 12f).coerceAtMost(1f)
    if (f.highPassHz > 30f) share *= (1f - (kotlin.math.ln(f.highPassHz / 20f) / kotlin.math.ln(1_000f)).coerceIn(0f, 1f) * 0.8f)
    if (f.lowPassHz in 1f..19_000f) share *= (kotlin.math.ln(f.lowPassHz / 20f) / kotlin.math.ln(1_000f)).coerceIn(0.15f, 1f)
    return (deck.volume * share).coerceIn(0f, 1f)
}

/** What a playlist screen needs to show Mix: its state and what to do on each tap. */
class PlaylistMixUiState(
    val mixed: Boolean,
    val progress: MixAnalysisProgress?,
    val info: Map<String, MixTrackInfo>,
    val transitionFor: (Track, Track) -> MixTransition,
    val onToggle: () -> Unit,
    val onSmartReorder: () -> Unit,
    val onEditTransition: (index: Int) -> Unit,
)
