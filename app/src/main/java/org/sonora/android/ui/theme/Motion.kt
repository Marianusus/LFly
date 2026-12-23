package org.sonora.android.ui.theme

import androidx.compose.foundation.layout.offset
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
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.expandVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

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
 * [pushTransition] for sub-pages inside a sheet: the same push, plus a size spring so the sheet's
 * height glides to the new page instead of jumping (pushTransition itself keeps no size transform).
 */
fun sheetPushTransition(back: Boolean, reduceMotion: Boolean): ContentTransform {
    val push = pushTransition(back, reduceMotion)
    return ContentTransform(
        targetContentEnter = push.targetContentEnter,
        initialContentExit = push.initialContentExit,
        targetContentZIndex = push.targetContentZIndex,
        sizeTransform = SizeTransform(clip = true) { _, _ -> if (reduceMotion) snap() else Springs.smooth() }
    )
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


// ============================================================================================
// LFly motion language: the tokens every new animation reads, so no call site carries its own
// numbers. Durations: Durations.MICRO (160) / STANDARD (240) / NAVIGATION (400); springs: Springs.
// ============================================================================================

/** The curves of the motion language. Nothing in the app eases in. */
object Easings {
    /** Things arriving (and leaving): ease-out cubic, quick start, long settle. */
    val Enter: Easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

    /** Something already on screen moving or morphing: ease-in-out. */
    val Move: Easing = CubicBezierEasing(0.77f, 0f, 0.175f, 1f)
}

/** The scalar tokens of the motion language. */
object MotionTokens {
    /** Content changes (title, artwork, counters, state swaps) cross-fade in this long. */
    const val CONTENT_FADE_MS = 200

    /** Exits run at this fraction of their enter. */
    const val EXIT_FRACTION = 0.7f

    /** Overlays that take the whole screen (Ambient, the full player without the morph). */
    const val EMPHASIZED_MS = 420

    /** A full-screen overlay (Ambient) settles from this scale as it fades in. */
    const val OVERLAY_SETTLE_SCALE = 1.04f

    /** Press sink of small controls (chips, circles); cards and rows use [MotionPreferences.pressScale]. */
    const val CONTROL_PRESS_SCALE = 0.96f

    /** Press sink of full-width rows: wide surfaces need less to read as pressed. */
    const val ROW_PRESS_SCALE = 0.98f

    /** Where an arriving surface starts: a touch smaller, transparent, a few pixels low. */
    const val ENTER_SCALE = 0.95f
    val ENTER_OFFSET = 8.dp

    /** Where a popping glyph (check mark, badge, status icon) starts. */
    const val POP_SCALE = 0.6f

    /** First-load stagger: only the first items, a few tens of ms apart, the whole group short. */
    const val STAGGER_STEP_MS = 32
    const val STAGGER_MAX_ITEMS = 8
    const val STAGGER_WINDOW_MS = 360L

    /** A detail following the surface it belongs to (an empty state's icon after its card). */
    const val FOLLOW_DELAY_MS = 60

    /** A dragged row lifts by this much. */
    const val DRAG_LIFT_SCALE = 1.03f
}

/** The duration of an exit paired with an enter of [enterMs]. */
fun exitMs(enterMs: Int): Int = (enterMs * MotionTokens.EXIT_FRACTION).roundToInt()

/** Timed specs on the motion curves. */
object MotionSpecs {
    fun <T> enter(durationMs: Int = Durations.STANDARD, delayMs: Int = 0): TweenSpec<T> =
        tween(durationMs, delayMillis = delayMs, easing = Easings.Enter)

    fun <T> exit(enterMs: Int = Durations.STANDARD): TweenSpec<T> =
        tween(exitMs(enterMs), easing = Easings.Enter)

    fun <T> move(durationMs: Int = Durations.STANDARD): TweenSpec<T> =
        tween(durationMs, easing = Easings.Move)
}

/**
 * Enter/exit/content transitions of the motion language, already resolved for Reduce Motion:
 * under it every movement becomes a short fade, feedback stays. Get one with
 * [rememberMotionTransitions] and use it inside transitionSpec / enter / exit.
 */
@Stable
class MotionTransitions(val reduceMotion: Boolean, private val offsetPx: Int) {

    private fun fadeInContent() = fadeIn(MotionSpecs.enter(MotionTokens.CONTENT_FADE_MS))
    private fun fadeOutContent() = fadeOut(MotionSpecs.exit(MotionTokens.CONTENT_FADE_MS))

    /** Same place, new content (a title, a label, an artwork): a plain cross-fade. */
    fun crossfade(): ContentTransform = ContentTransform(fadeInContent(), fadeOutContent(), sizeTransform = null)

    /** Loading -> content -> empty: the new state rises a few pixels into place. */
    fun state(): ContentTransform {
        if (reduceMotion) return crossfade()
        return ContentTransform(
            targetContentEnter = fadeIn(MotionSpecs.enter(Durations.STANDARD, delayMs = 40)) +
                slideInVertically(Springs.smooth()) { offsetPx },
            initialContentExit = fadeOut(MotionSpecs.exit(MotionTokens.CONTENT_FADE_MS)),
            sizeTransform = null
        )
    }

    /** A sideways step between siblings (category tabs): [forward] when moving to a later one. */
    fun lateral(forward: Boolean): ContentTransform {
        if (reduceMotion) return crossfade()
        val dir = if (forward) 1 else -1
        return ContentTransform(
            targetContentEnter = slideInHorizontally(Springs.smooth()) { dir * offsetPx * 4 } +
                fadeIn(MotionSpecs.enter(Durations.STANDARD)),
            initialContentExit = slideOutHorizontally(MotionSpecs.exit(Durations.STANDARD)) { -dir * offsetPx * 2 } +
                fadeOut(MotionSpecs.exit(MotionTokens.CONTENT_FADE_MS)),
            sizeTransform = null
        )
    }

    /** A number or short label rolling like an odometer: [up] when the value grew. */
    fun roll(up: Boolean = true): ContentTransform {
        if (reduceMotion) return crossfade()
        val dir = if (up) 1 else -1
        return ContentTransform(
            targetContentEnter = slideInVertically(Springs.snappy()) { dir * it / 2 } + fadeInContent(),
            initialContentExit = slideOutVertically(MotionSpecs.exit(MotionTokens.CONTENT_FADE_MS)) { -dir * it / 2 } + fadeOutContent(),
            sizeTransform = SizeTransform(clip = false)
        )
    }

    /**
     * A new song in a compact row (mini player): the new one drops in from above while the old
     * one slides down and out, as the glass now-bar does.
     */
    fun trackChange(): ContentTransform {
        if (reduceMotion) return crossfade()
        return ContentTransform(
            targetContentEnter = slideInVertically(Springs.smooth()) { -it / 2 } + fadeInContent(),
            initialContentExit = slideOutVertically(MotionSpecs.exit(Durations.STANDARD)) { it / 2 } + fadeOutContent(),
            sizeTransform = null
        )
    }

    /** One glyph swapping for another (play/pause, download states, check marks). */
    fun glyph(): ContentTransform = ContentTransform(popIn(), popOut(), sizeTransform = null)

    /** A surface arriving: scale up from [MotionTokens.ENTER_SCALE], fade, rise a few pixels. */
    fun appear(origin: TransformOrigin = TransformOrigin.Center): EnterTransition =
        if (reduceMotion) fadeIn(MotionSpecs.enter(Durations.MICRO))
        else fadeIn(MotionSpecs.enter(Durations.STANDARD)) +
            scaleIn(Springs.smooth(), initialScale = MotionTokens.ENTER_SCALE, transformOrigin = origin) +
            slideInVertically(Springs.smooth()) { offsetPx }

    fun disappear(origin: TransformOrigin = TransformOrigin.Center): ExitTransition =
        if (reduceMotion) fadeOut(MotionSpecs.exit(Durations.MICRO))
        else fadeOut(MotionSpecs.exit(Durations.STANDARD)) +
            scaleOut(MotionSpecs.exit(Durations.STANDARD), targetScale = MotionTokens.ENTER_SCALE, transformOrigin = origin)

    /** A small glyph popping in with one soft overshoot. */
    fun popIn(): EnterTransition =
        if (reduceMotion) fadeIn(MotionSpecs.enter(Durations.MICRO))
        else scaleIn(Springs.bouncy(), initialScale = MotionTokens.POP_SCALE) + fadeIn(MotionSpecs.enter(Durations.MICRO))

    fun popOut(): ExitTransition =
        if (reduceMotion) fadeOut(MotionSpecs.exit(Durations.MICRO))
        else scaleOut(MotionSpecs.exit(Durations.MICRO), targetScale = MotionTokens.ENTER_SCALE) + fadeOut(MotionSpecs.exit(Durations.MICRO))

    /** A row or block opening inside a list or card: the space grows, then the content fades in. */
    fun expand(): EnterTransition =
        if (reduceMotion) fadeIn(MotionSpecs.enter(Durations.MICRO))
        else expandVertically(Springs.smooth(), expandFrom = Alignment.Top) + fadeIn(MotionSpecs.enter(Durations.MICRO, delayMs = 40))

    fun collapse(): ExitTransition =
        if (reduceMotion) fadeOut(MotionSpecs.exit(Durations.MICRO))
        else shrinkVertically(MotionSpecs.exit(Durations.STANDARD), shrinkTowards = Alignment.Top) + fadeOut(MotionSpecs.exit(Durations.MICRO))

    /** A short label arriving from below (a compact title appearing in a bar). */
    fun riseIn(): EnterTransition =
        if (reduceMotion) fadeIn(MotionSpecs.enter(Durations.MICRO))
        else slideInVertically(Springs.snappy()) { it / 2 } + fadeIn(MotionSpecs.enter(Durations.MICRO))

    fun dropOut(): ExitTransition =
        if (reduceMotion) fadeOut(MotionSpecs.exit(Durations.MICRO))
        else slideOutVertically(MotionSpecs.exit(Durations.MICRO)) { it / 2 } + fadeOut(MotionSpecs.exit(Durations.MICRO))

    /** A full-screen opaque overlay (Ambient): fades in while settling from a touch larger. */
    fun overlayIn(): EnterTransition =
        if (reduceMotion) fadeIn(MotionSpecs.enter(Durations.MICRO))
        else fadeIn(MotionSpecs.enter(MotionTokens.EMPHASIZED_MS)) +
            scaleIn(MotionSpecs.enter(MotionTokens.EMPHASIZED_MS), initialScale = MotionTokens.OVERLAY_SETTLE_SCALE)

    fun overlayOut(): ExitTransition =
        if (reduceMotion) fadeOut(MotionSpecs.exit(Durations.MICRO))
        else fadeOut(MotionSpecs.exit(MotionTokens.EMPHASIZED_MS))

    /** A bar sliding up from the bottom edge (chrome, mini player, sheets drawn by the app). */
    fun riseFromBottom(): EnterTransition =
        if (reduceMotion) fadeIn(MotionSpecs.enter(Durations.MICRO))
        else slideInVertically(Springs.smooth()) { it } + fadeIn(MotionSpecs.enter(Durations.MICRO))

    fun sinkToBottom(): ExitTransition =
        if (reduceMotion) fadeOut(MotionSpecs.exit(Durations.MICRO))
        else slideOutVertically(MotionSpecs.exit(Durations.STANDARD)) { it } + fadeOut(MotionSpecs.exit(Durations.MICRO))
}

@Composable
fun rememberMotionTransitions(): MotionTransitions {
    val reduceMotion = LocalMotionPreferences.current.reduceMotion
    val offsetPx = with(LocalDensity.current) { MotionTokens.ENTER_OFFSET.roundToPx() }
    return remember(reduceMotion, offsetPx) { MotionTransitions(reduceMotion, offsetPx) }
}

/** `transitionSpec` for an AnimatedContent over sibling values ordered by [order]. */
fun <S> AnimatedContentTransitionScope<S>.lateralBy(tx: MotionTransitions, order: (S) -> Int): ContentTransform =
    tx.lateral(forward = order(targetState) >= order(initialState))

/**
 * The time a list's first load starts, shared by its rows so only the first
 * [MotionTokens.STAGGER_MAX_ITEMS] rows composed inside [MotionTokens.STAGGER_WINDOW_MS] cascade in;
 * rows scrolled into view later, or composed again, simply appear.
 */
@Stable
class StaggerClock internal constructor(internal val startedAt: Long)

@Composable
fun rememberStaggerClock(key: Any? = Unit): StaggerClock =
    remember(key) { StaggerClock(android.os.SystemClock.uptimeMillis()) }

private val playedStaggers = java.util.Collections.synchronizedSet(HashSet<String>())

/**
 * A [StaggerClock] that runs once per app process for [tag] (Home's first reveal, say): later
 * visits to the same screen get null, and rows simply appear.
 */
@Composable
fun rememberStaggerClockOnce(tag: String): StaggerClock? =
    remember(tag) { if (playedStaggers.add(tag)) StaggerClock(android.os.SystemClock.uptimeMillis()) else null }

/**
 * First-load cascade for the row at [index] of a list timed by [clock]: fades in, rising a few
 * pixels from a touch smaller, 32 ms after the row above. Draw-phase only, never blocks a tap.
 * Under Reduce Motion a short fade without delay or movement.
 */
@Composable
fun Modifier.staggeredEnter(clock: StaggerClock?, index: Int): Modifier {
    if (clock == null) return this
    val play = remember(clock) {
        index in 0 until MotionTokens.STAGGER_MAX_ITEMS &&
            android.os.SystemClock.uptimeMillis() - clock.startedAt < MotionTokens.STAGGER_WINDOW_MS
    }
    if (!play) return this
    val reduceMotion = LocalMotionPreferences.current.reduceMotion
    val offsetPx = with(LocalDensity.current) { MotionTokens.ENTER_OFFSET.toPx() }
    val progress = remember(clock) { Animatable(0f) }
    LaunchedEffect(clock) {
        progress.animateTo(
            1f,
            if (reduceMotion) MotionSpecs.enter(Durations.MICRO)
            else MotionSpecs.enter(Durations.STANDARD, delayMs = index * MotionTokens.STAGGER_STEP_MS)
        )
    }
    // The rise is a placement offset, not a layer transform, and there is no scale: rows read
    // their window bounds (long-press menu anchor) from onGloballyPositioned, which layer-only
    // changes never refresh, so a layer rise left the menu's lifted row shifted and shrunk.
    return this
        .offset { IntOffset(0, if (reduceMotion) 0 else ((1f - progress.value) * offsetPx).roundToInt()) }
        .graphicsLayer { alpha = progress.value }
}

/**
 * One-shot entrance for something shown for the first time (an empty state, a hero): it fades
 * in, a touch smaller and a few pixels low, after [delayMs]. Draw-phase only.
 */
@Composable
fun Modifier.enterOnce(
    delayMs: Int = 0,
    fromScale: Float = MotionTokens.ENTER_SCALE,
    rise: Boolean = true
): Modifier {
    val reduceMotion = LocalMotionPreferences.current.reduceMotion
    val offsetPx = with(LocalDensity.current) { MotionTokens.ENTER_OFFSET.toPx() }
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(
            1f,
            if (reduceMotion) MotionSpecs.enter(Durations.MICRO)
            else MotionSpecs.enter(Durations.STANDARD, delayMs = delayMs)
        )
    }
    return graphicsLayer {
        val p = progress.value
        alpha = p
        if (!reduceMotion) {
            if (rise) translationY = (1f - p) * offsetPx
            val s = fromScale + (1f - fromScale) * p
            scaleX = s
            scaleY = s
        }
    }
}

/**
 * A centered dialog's card growing from its center as the window opens (pass it as the
 * dialog's modifier). The window's own fade handles the exit.
 */
@Composable
fun Modifier.dialogEnter(): Modifier = enterOnce(fromScale = MotionTokens.ENTER_SCALE, rise = false)

/**
 * True while the system's "Remove animations" (animator duration scale 0) is on, followed live.
 * Folded into [MotionPreferences.reduceMotion] at the root so custom gates honour it too.
 */
@Composable
fun rememberSystemAnimationsOff(): Boolean {
    val context = LocalContext.current
    val resolver = context.contentResolver
    fun read(): Boolean = runCatching {
        android.provider.Settings.Global.getFloat(resolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
    var off by remember { mutableStateOf(read()) }
    DisposableEffect(resolver) {
        val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                off = read()
            }
        }
        runCatching {
            resolver.registerContentObserver(
                android.provider.Settings.Global.getUriFor(android.provider.Settings.Global.ANIMATOR_DURATION_SCALE),
                false,
                observer
            )
        }
        onDispose { runCatching { resolver.unregisterContentObserver(observer) } }
    }
    return off
}

/**
 * An image model that never cross-fades, for covers that already have their own transition
 * (the player cover Crossfade, the morphing artwork, the glass now-bar): the app-wide Coil
 * cross-fade would make them flash mid-morph.
 */
@Composable
fun rememberInstantImage(url: String?): Any? {
    val context = LocalContext.current
    return remember(url) {
        if (url.isNullOrBlank()) url
        else coil.request.ImageRequest.Builder(context).data(url).crossfade(false).build()
    }
}

/**
 * Insert / remove / reorder motion for a lazy list row: new rows fade in, removed rows fade out
 * quickly, the rest glide to their new places. Under Reduce Motion rows only fade.
 */
fun androidx.compose.foundation.lazy.LazyItemScope.motionItem(reduceMotion: Boolean): Modifier =
    with(this) {
        Modifier.animateItem(
            fadeInSpec = MotionSpecs.enter(Durations.STANDARD),
            placementSpec = if (reduceMotion) null else Springs.smooth(),
            fadeOutSpec = MotionSpecs.exit(Durations.MICRO)
        )
    }

/** [motionItem] for lazy grids. */
fun androidx.compose.foundation.lazy.grid.LazyGridItemScope.motionItem(reduceMotion: Boolean): Modifier =
    with(this) {
        Modifier.animateItem(
            fadeInSpec = MotionSpecs.enter(Durations.STANDARD),
            placementSpec = if (reduceMotion) null else Springs.smooth(),
            fadeOutSpec = MotionSpecs.exit(Durations.MICRO)
        )
    }

/** How far a header recedes (shrinks toward its bottom edge) as it scrolls away. */
private const val RECEDE_SCALE = 0.06f

/**
 * A list header (a collection hero at [itemIndex] of [state]) that recedes as it scrolls away:
 * it shrinks a little toward its bottom edge and fades, so the list seems to slide over it.
 * Read in the draw phase only; nothing under Reduce Motion.
 */
@Composable
fun Modifier.recedeOnScroll(state: androidx.compose.foundation.lazy.LazyListState?, itemIndex: Int = 0): Modifier {
    if (state == null || LocalMotionPreferences.current.reduceMotion) return this
    return graphicsLayer {
        val offset = if (state.firstVisibleItemIndex == itemIndex) state.firstVisibleItemScrollOffset.toFloat() else 0f
        val f = (offset / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val s = 1f - RECEDE_SCALE * f
        scaleX = s
        scaleY = s
        alpha = 1f - f
        transformOrigin = TransformOrigin(0.5f, 1f)
    }
}

/**
 * A row being dragged to a new place lifts a little (and settles back when dropped), on the
 * snappy spring, drawn in the layer. Under Reduce Motion it stays flat (the row's highlight
 * still marks it).
 */
@Composable
fun Modifier.dragLift(isDragging: Boolean): Modifier {
    val reduceMotion = LocalMotionPreferences.current.reduceMotion
    val lift = androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (isDragging && !reduceMotion) MotionTokens.DRAG_LIFT_SCALE else 1f,
        animationSpec = Springs.snappy(),
        label = "dragLift"
    )
    return graphicsLayer {
        scaleX = lift.value
        scaleY = lift.value
    }
}

/**
 * A looping value (a live dot's pulse, a spinner's turn) that only runs while continuous motion
 * is allowed; under Reduce Motion (or the system's Remove animations) it holds [still].
 * Read it in a draw or layer lambda where possible.
 */
@Composable
fun rememberContinuousFloat(
    initialValue: Float,
    targetValue: Float,
    animationSpec: androidx.compose.animation.core.InfiniteRepeatableSpec<Float>,
    still: Float,
    label: String
): androidx.compose.runtime.State<Float> =
    if (LocalMotionPreferences.current.allowContinuousMotion) {
        androidx.compose.animation.core.rememberInfiniteTransition(label = label)
            .animateFloat(initialValue, targetValue, animationSpec, label = label)
    } else {
        remember(still) { androidx.compose.runtime.mutableFloatStateOf(still) }
    }
