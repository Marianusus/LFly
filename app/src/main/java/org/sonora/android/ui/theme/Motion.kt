package org.sonora.android.ui.theme

import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.ContentTransform
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Motion preferences resolved from user settings + the system animator scale.
 *
 * The design system reads all animation timings through this object so that a single
 * toggle (Reduce Motion) can disable continuous effects (shimmer, parallax, spring
 * scale) without touching call sites.
 */
@Immutable
data class MotionPreferences(
    val reduceMotion: Boolean = false,
    val vinylRotation: Boolean = true
) {
    val microMs: Int get() = if (reduceMotion) 0 else Durations.MICRO
    val standardMs: Int get() = if (reduceMotion) 0 else Durations.STANDARD
    val navigationMs: Int get() = if (reduceMotion) 0 else Durations.NAVIGATION
    val backgroundMs: Int get() = if (reduceMotion) 0 else Durations.BACKGROUND

    /** Press target scale for cards/buttons. Never scales under Reduce Motion. */
    val pressScale: Float get() = if (reduceMotion) 1f else 0.97f

    /** Continuous shimmer is disallowed entirely under Reduce Motion. */
    val allowContinuousMotion: Boolean get() = !reduceMotion

    fun <T> tween(spec: FiniteAnimationSpec<T> = tween(Durations.STANDARD, easing = FastOutSlowInEasing), durationMs: Int): FiniteAnimationSpec<T> {
        if (reduceMotion || durationMs <= 0) return tween(0)
        @Suppress("UNCHECKED_CAST")
        return spec
    }

    /** Spring for physical elements (press, sheet, pill). Snaps when reduced. */
    fun springSnap(): FiniteAnimationSpec<Float> =
        if (reduceMotion) tween(0)
        else spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium)

    companion object {
        val Default = MotionPreferences()
    }
}

/**
 * The three springs everything that moves physically uses: one feel across the app.
 * - [snappy]: controls and toggles, settles in ~150 ms with no overshoot.
 * - [smooth]: sheets, cards and the player morph, ~300 ms, no visible bounce.
 * - [bouncy]: small playful responses (a glyph nudge, a heart), one soft overshoot.
 */
object Springs {
    fun <T> snappy() = spring<T>(dampingRatio = 0.9f, stiffness = 700f)
    fun <T> smooth() = spring<T>(dampingRatio = 0.86f, stiffness = 380f)
    fun <T> bouncy() = spring<T>(dampingRatio = 0.55f, stiffness = 500f)
}

val LocalMotionPreferences = staticCompositionLocalOf { MotionPreferences.Default }

/** The ease of every pushed page: a quick start that settles long, close to iOS's navigation spring. */
val PushEasing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

/**
 * Pushing a page, as iOS does, shared by the main stack, Chat and Settings: the new page slides
 * in across the whole width while the one under it drifts a third of the way and fades out
 * (pages can be transparent over the glass backdrop, so the old one must not show through);
 * going back runs the same motion in reverse. Reduce Motion gets a plain cross-fade.
 */
fun pushTransition(back: Boolean, reduceMotion: Boolean): ContentTransform {
    if (reduceMotion) {
        return ContentTransform(fadeIn(tween(160)), fadeOut(tween(120)), sizeTransform = null)
    }
    val slide = tween<IntOffset>(460, easing = PushEasing)
    return if (!back) {
        ContentTransform(
            targetContentEnter = slideInHorizontally(slide) { it } + fadeIn(tween(180)),
            initialContentExit = slideOutHorizontally(slide) { -it / 3 } + fadeOut(tween(220)),
            targetContentZIndex = 1f,
            sizeTransform = null
        )
    } else {
        ContentTransform(
            targetContentEnter = slideInHorizontally(slide) { -it / 3 } + fadeIn(tween(260, delayMillis = 40)),
            initialContentExit = slideOutHorizontally(slide) { it } + fadeOut(tween(300)),
            targetContentZIndex = -1f,
            sizeTransform = null
        )
    }
}

/**
 * The heart's response, used by every heart in the app: one beat (up to 132%, a soft overshoot
 * back) when a song is loved, a small dip when it's unloved, nothing on first show or under
 * Reduce Motion. Read the returned value inside a graphicsLayer.
 */
@Composable
fun rememberHeartPulse(loved: Boolean): () -> Float {
    val pulse = remember { Animatable(1f) }
    val reduceMotion = LocalMotionPreferences.current.reduceMotion
    val seen = remember { booleanArrayOf(loved) }
    LaunchedEffect(loved) {
        if (seen[0] == loved) return@LaunchedEffect
        seen[0] = loved
        if (reduceMotion) return@LaunchedEffect
        if (loved) {
            pulse.animateTo(1.32f, tween(110, easing = FastOutLinearInEasing))
            pulse.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 420f))
        } else {
            pulse.animateTo(0.82f, tween(90))
            pulse.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 500f))
        }
    }
    return { pulse.value }
}

@Composable
fun sonoraMotion(): MotionPreferences = LocalMotionPreferences.current
