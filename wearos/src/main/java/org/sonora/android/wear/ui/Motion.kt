package org.sonora.android.wear.ui

import android.animation.ValueAnimator
import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.ExperimentalWearFoundationApi
import androidx.wear.compose.foundation.LocalReduceMotion
import kotlinx.coroutines.delay

/**
 * LFly's motion on the watch, in one place: every animation in the Wear app takes its timing from
 * here, so the player, the lists and the volume all move alike.
 *
 * Rules kept here on purpose:
 *  - Enter with ease-out, move on screen with ease-in-out or a spring, never ease-in; exits run at
 *    about 70% of their enter.
 *  - What the finger touches springs, so it can be interrupted and keeps its velocity.
 *  - Only transform and alpha animate, read in graphicsLayer / draw lambdas, so a Galaxy Watch 4
 *    redraws instead of recomposing.
 *  - Nothing animates in ambient (see Ambient.kt): the always-on player is drawn once a minute.
 *  - With reduce motion (the watch's own setting, or animations turned off) movement turns into
 *    short fades; feedback stays.
 */
internal object WearMotion {
    // ---- Durations (ms) ----
    /** Icon swaps, colour changes, press dims. */
    const val Micro = 140
    /** Content changes, rows coming in, crossfades. */
    const val Standard = 240
    /** Screen-sized changes: the backdrop between songs, the ring gliding after a seek. */
    const val Emphasized = 400

    /** An exit lasts about 70% of its enter. */
    fun exitOf(enter: Int): Int = enter * 7 / 10

    // ---- Easing ----
    /** Enter: fast start, long soft landing. */
    val EaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
    /** Something already on screen moving or morphing. */
    val EaseInOut = CubicBezierEasing(0.77f, 0f, 0.175f, 1f)

    // ---- Springs ----
    /** Presses and quick state answers. */
    fun <T> snappy(): SpringSpec<T> = spring(dampingRatio = 0.9f, stiffness = 700f)
    /** Values that settle: volume arc, colours that follow the finger. */
    fun <T> smooth(): SpringSpec<T> = spring(dampingRatio = 0.86f, stiffness = 380f)
    /** Only for a little celebration, like a song going into the liked ones. */
    fun <T> bouncy(): SpringSpec<T> = spring(dampingRatio = 0.6f, stiffness = 500f)

    // ---- Tweens ----
    fun <T> enter(duration: Int = Standard, delay: Int = 0): TweenSpec<T> = tween(duration, delay, EaseOut)
    fun <T> exit(enterDuration: Int = Standard): TweenSpec<T> = tween(exitOf(enterDuration), easing = EaseOut)
    fun <T> move(duration: Int = Standard): TweenSpec<T> = tween(duration, easing = EaseInOut)

    // ---- Scales and distances ----
    /** A surface (disc, chip, row) under the finger. */
    const val PressScale = 0.96f
    /** A bare glyph with no surface: it needs more travel to be seen on a 1.4" screen. */
    const val PressScaleGlyph = 0.88f
    /** With reduce motion a press dims instead of shrinking. */
    const val PressDimAlpha = 0.6f
    /** Where something that appears starts from. */
    const val EnterScale = 0.95f
    val EnterOffset: Dp = 8.dp
    /** An icon swapping for another (play/pause, repeat/repeat one). */
    const val IconSwapScale = 0.8f
    /** The heart's pop when a song is liked. */
    const val LikePopScale = 1.25f
    /** How far previous/next lean towards where they skip. */
    val NudgeOffset: Dp = 4.dp
    /** Disabled controls. */
    const val DisabledAlpha = 0.35f
    /** The pager page leaving the screen recedes a little and dims. */
    const val PageRecedeScale = 0.92f
    const val PageRecedeAlpha = 0.5f
    /** The volume arc thickens this much when the crown pushes past 0% or 100%. */
    const val EdgeBump = 0.35f

    // ---- Lists ----
    const val StaggerStep = 35
    /** Only the first rows stagger; on a watch that is about everything on screen. */
    const val StaggerMax = 8
    /** Rows composed this long after the first one are just there (scrolling never replays it). */
    const val StaggerWindowMs = 600L
    /** An empty-list note comes in a beat after the list. */
    const val NoteDelay = 100
    /** A cover decoded faster than this came from the cache: shown at once, no fade. */
    const val CacheHitMs = 50L
    /** Skeleton rows breathe at this pace while a list loads (only while it loads). */
    const val SkeletonPulse = 900
    const val SkeletonDim = 0.45f
    const val SkeletonRows = 3
    /** The playing row's three bars: each its own period, so they never line up. */
    val EqualizerPeriods = listOf(420, 560, 680)
    /** The bars at rest (paused, or reduce motion), and how low they dip while moving. */
    val EqualizerRest = listOf(0.55f, 0.9f, 0.4f)
    const val EqualizerLow = 0.3f

    // ---- Player ----
    /** The ring glides, instead of jumping, when the playhead moves by more than this (a seek, a new song). */
    const val ProgressJump = 0.02f
    /** The crown's volume arc on the player stays this long after the last notch. */
    const val VolumeOverlayHoldMs = 1_200L
    /** "Connecting" shows only if connecting takes longer than this, so quick connects never flash it. */
    const val ConnectingLabelDelay = 400
}

/** True when the watch asks for less motion: its own setting, or animations turned off. */
internal val LocalReducedMotion = compositionLocalOf { false }

/** Read where motion is added: true means fades instead of movement. */
@Composable
internal fun reduceMotion(): Boolean = LocalReducedMotion.current

@OptIn(ExperimentalWearFoundationApi::class)
@Composable
internal fun systemReduceMotion(): Boolean {
    val wear = LocalReduceMotion.current.enabled()
    val animatorsOff = remember { !ValueAnimator.areAnimatorsEnabled() }
    return wear || animatorsOff
}

/**
 * Press feedback for anything tappable: it shrinks a little under the finger and springs back
 * (with reduce motion it dims instead). Pass the same [source] to the clickable.
 */
@Composable
internal fun Modifier.pressFeedback(source: InteractionSource, scale: Float = WearMotion.PressScale): Modifier {
    val pressed by source.collectIsPressedAsState()
    val reduce = reduceMotion()
    val amount by animateFloatAsState(if (pressed) 1f else 0f, WearMotion.snappy(), label = "press")
    return graphicsLayer {
        val p = amount
        if (reduce) {
            alpha = 1f - (1f - WearMotion.PressDimAlpha) * p
        } else {
            val s = 1f - (1f - scale) * p
            scaleX = s
            scaleY = s
        }
    }
}

/**
 * A one-shot entrance: from [WearMotion.EnterScale], transparent and [WearMotion.EnterOffset] lower,
 * after [delayMillis]. Null means no entrance at all (already seen, or scrolled into view later).
 * A new [key] (a list slot now showing another item) decides again. Never blocks taps: only the
 * layer moves.
 */
@Composable
internal fun Modifier.enterOnce(delayMillis: Int?, key: Any? = Unit): Modifier {
    val reduce = reduceMotion()
    val progress = remember(key) { Animatable(if (delayMillis == null) 1f else 0f) }
    LaunchedEffect(progress) {
        if (progress.value < 1f) {
            if (delayMillis != null && delayMillis > 0) delay(delayMillis.toLong())
            progress.animateTo(1f, WearMotion.enter())
        }
    }
    val offset = with(LocalDensity.current) { WearMotion.EnterOffset.toPx() }
    return graphicsLayer {
        val p = progress.value
        alpha = p
        if (!reduce) {
            val s = WearMotion.EnterScale + (1f - WearMotion.EnterScale) * p
            scaleX = s
            scaleY = s
            translationY = (1f - p) * offset
        }
    }
}

/**
 * The first-load stagger of one list. [saved] survives leaving and coming back (rememberSaveable),
 * so a list staggers once, not every time it is shown again.
 */
@Stable
internal class ListEntrance(private val saved: BooleanArray) {
    private val stagger = !saved[0]
    private var start = -1L

    /** Delay for row [index] of the first load, or null when the row should simply be there. */
    fun delayFor(index: Int): Int? {
        if (!stagger) return null
        val now = SystemClock.uptimeMillis()
        if (start < 0) {
            start = now
            saved[0] = true
        }
        if (now - start > WearMotion.StaggerWindowMs) return null
        return index.coerceIn(0, WearMotion.StaggerMax - 1) * WearMotion.StaggerStep
    }
}

/** An icon swapping for another: a small scale and a crossfade, a fade only with reduce motion. */
internal fun <S> AnimatedContentTransitionScope<S>.iconSwap(reduce: Boolean): ContentTransform {
    val fadeIn = fadeIn(WearMotion.enter<Float>(WearMotion.Micro))
    val fadeOut = fadeOut(WearMotion.exit<Float>(WearMotion.Micro))
    return if (reduce) {
        fadeIn togetherWith fadeOut
    } else {
        (scaleIn(WearMotion.snappy(), initialScale = WearMotion.IconSwapScale) + fadeIn) togetherWith
            (scaleOut(WearMotion.exit(WearMotion.Micro), targetScale = WearMotion.IconSwapScale) + fadeOut)
    }
}

/** Text or a number changing in place: a plain crossfade. */
internal fun <S> AnimatedContentTransitionScope<S>.contentFade(): ContentTransform =
    (fadeIn(WearMotion.enter<Float>()) togetherWith fadeOut(WearMotion.exit<Float>()))
        .using(SizeTransform(clip = false))

/** A tween for a fade, typed for the fadeIn/fadeOut call sites. */
internal fun fadeSpec(duration: Int = WearMotion.Standard): FiniteAnimationSpec<Float> = WearMotion.enter(duration)

/**
 * An arc along the rim, drawn the way the Wear progress indicator draws it (inset by half the
 * stroke, round ends), so a Canvas can take its place and read animated values in the draw phase.
 */
internal fun DrawScope.rimArc(color: Color, startAngle: Float, sweep: Float, stroke: Float) {
    if (sweep <= 0f || color.alpha <= 0f) return
    val diameter = size.minDimension - stroke
    val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
    drawArc(
        color = color,
        startAngle = startAngle,
        sweepAngle = sweep,
        useCenter = false,
        topLeft = topLeft,
        size = Size(diameter, diameter),
        style = Stroke(width = stroke, cap = StrokeCap.Round)
    )
}

/**
 * A detent of the crown, one per volume step, like the lists' own rotary ticks. The system's
 * haptics setting still decides whether it is felt.
 */
internal fun View.crownTick() {
    performHapticFeedback(
        if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK
    )
}

/** The crown pushing past the end of a range (0% or 100%). */
internal fun View.edgeReached() {
    performHapticFeedback(HapticFeedbackConstants.REJECT)
}
