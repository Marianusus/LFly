package org.sonora.android.ui

import android.os.Build
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import org.sonora.android.api.WordTiming
import kotlin.math.PI
import kotlin.math.sin

/*
 * LFly's lyrics, the same as on lfly-c6a50.web.app:
 *
 * - Each word fills from dim to lit with its own soft edge while it is sung, on an ease-out
 *   curve, so the light starts quickly and lands gently on the last letter.
 * - The word being sung lifts a little and glows, then settles back once it is over.
 * - The sung line grows a touch; finished lines rest a little brighter than the coming ones, and
 *   lines away from the sung one are blurred.
 *
 * Everything that follows the clock is read while drawing (graphicsLayer / drawWithContent): a
 * frame redraws the sung words, it never composes or measures them again.
 */

internal object Spicy {
    /** The part already sung, the coming lines, and a line once it is over. */
    const val LIT = 0.95f
    const val DIM = 0.18f
    const val PAST = 0.30f

    /** A line changing state: how long its tone and size take. */
    const val LINE_MS = 700

    /** The sung line's size. */
    const val ACTIVE_SCALE = 1.02f

    /** The site's curve, cubic-bezier(.2, .8, .2, 1). */
    val Smooth = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

    /** Blur of a line [distance] lines from the sung one, in dp. */
    fun blur(distance: Int): Dp = if (distance <= 0) 0.dp else (1f + 0.5f * (distance - 1)).coerceAtMost(3f).dp
}

/** Where a line stands against the clock. */
internal enum class SpicyState { NotSung, Active, Sung }

/** The fill of one word, as plain numbers (tested in LyricFillTest). */
internal object LyricFill {
    /** The soft edge: this share of the word, and never under this many font sizes. */
    const val FADE_SHARE = 0.18f
    const val FADE_MIN_EM = 0.35f

    /** The lift: up in [RISE_MS] as the word starts, held [HOLD_MS] past its end, down in [FALL_MS]. */
    const val RISE_MS = 250f
    const val HOLD_MS = 260f
    const val FALL_MS = 500f
    const val LIFT_EM = 0.07f

    /** The glow behind a sung word: its strongest alpha and its blur, in font sizes. */
    const val GLOW_ALPHA = 0.45f
    const val GLOW_EM = 0.3f

    private fun easeOutCubic(x: Float): Float { val k = 1f - x; return 1f - k * k * k }
    private fun smooth(x: Float): Float = x * x * (3f - 2f * x)

    /** How much of the word is sung at [positionMs], eased: 0 before it, 1 once it is over. */
    fun progress(startMs: Long, endMs: Long, positionMs: Long): Float {
        if (positionMs <= startMs) return 0f
        if (positionMs >= endMs) return 1f
        return easeOutCubic((positionMs - startMs).toFloat() / (endMs - startMs).coerceAtLeast(1L))
    }

    /** The fade's width for a word [width] px wide in a [fontPx] font. */
    fun fade(width: Float, fontPx: Float): Float = maxOf(width * FADE_SHARE, fontPx * FADE_MIN_EM)

    /** Where the fade starts, in px from the word's first letter: before it at 0, past its end at 1. */
    fun edge(progress: Float, width: Float, fade: Float): Float = -fade + progress * (width + fade)

    /** 0 to 1: how far the word is lifted and glowing at [positionMs]. */
    fun lift(startMs: Long, endMs: Long, positionMs: Long): Float {
        if (positionMs <= startMs || positionMs == Long.MAX_VALUE) return 0f
        val rise = smooth(((positionMs - startMs) / RISE_MS).coerceIn(0f, 1f))
        val fall = smooth(((positionMs - endMs - HOLD_MS) / FALL_MS).coerceIn(0f, 1f))
        return rise * (1f - fall)
    }
}

/**
 * True when [text] is read from the right: Arabic, Hebrew, Persian… Its first letter decides, as it
 * does for a paragraph; null when it has no letter that says (a number, "…").
 */
internal fun readFromRight(text: String): Boolean? {
    var i = 0
    while (i < text.length) {
        val letter = text.codePointAt(i)
        when (Character.getDirectionality(letter)) {
            Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
        }
        i += Character.charCount(letter)
    }
    return null
}

/** Words next to each other that are read the same way. */
internal data class LyricRun(val fromRight: Boolean, val words: List<WordTiming>)

/**
 * A line's words in runs of one direction: an English "let's go" inside an Arabic line keeps its own
 * order. A word without letters stays with the words around it when they agree, else it follows the line.
 */
internal fun lyricRuns(words: List<WordTiming>, lineFromRight: Boolean): List<LyricRun> {
    val own = words.map { readFromRight(it.text) }
    val runs = ArrayList<LyricRun>()
    words.forEachIndexed { i, word ->
        val before = (i - 1 downTo 0).firstNotNullOfOrNull { own[it] } ?: lineFromRight
        val after = (i + 1..own.lastIndex).firstNotNullOfOrNull { own[it] } ?: lineFromRight
        val fromRight = own[i] ?: if (before == after) before else lineFromRight
        val last = runs.lastOrNull()
        if (last?.fromRight == fromRight) {
            runs[runs.lastIndex] = last.copy(words = last.words + word)
        } else {
            runs += LyricRun(fromRight, listOf(word))
        }
    }
    return runs
}

/** The tone a line's text is drawn at: animated between its states, read while drawing. */
@Composable
private fun rememberLineTone(state: SpicyState, reduceMotion: Boolean): State<Float> = animateFloatAsState(
    targetValue = when (state) {
        SpicyState.Active -> Spicy.LIT
        SpicyState.Sung -> Spicy.PAST
        SpicyState.NotSung -> Spicy.DIM
    },
    animationSpec = when {
        reduceMotion -> snap()
        state == SpicyState.Active -> tween(240, easing = FastOutSlowInEasing)
        state == SpicyState.Sung -> tween(Spicy.LINE_MS, delayMillis = 150, easing = Spicy.Smooth)
        else -> tween(Spicy.LINE_MS, easing = Spicy.Smooth)
    },
    label = "lyricTone",
)

/**
 * A line of lyrics. [words] are its timed words (real or estimated), filled one by one; with none
 * the line lights up as a whole while it is sung. [position] is read only while drawing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SpicyLine(
    text: String,
    words: List<WordTiming>,
    lineStartMs: Long,
    lineEndMs: Long,
    position: () -> Long,
    state: SpicyState,
    style: TextStyle,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val fromRight = remember(text) { readFromRight(text) == true }
    val tone = rememberLineTone(state, reduceMotion)
    val grow = animateFloatAsState(
        targetValue = if (state == SpicyState.Active && !reduceMotion) Spicy.ACTIVE_SCALE else 1f,
        animationSpec = if (reduceMotion) snap() else tween(Spicy.LINE_MS, easing = Spicy.Smooth),
        label = "lyricGrow",
    )
    val lineModifier = modifier
        .fillMaxWidth()
        .graphicsLayer {
            val s = grow.value
            scaleX = s
            scaleY = s
            transformOrigin = TransformOrigin(if (fromRight) 1f else 0f, 0.5f)
        }
    val plain = style.copy(color = Color.White, shadow = null)

    if (words.isEmpty()) {
        ReadingFrom(fromRight) {
            androidx.compose.material3.Text(
                text = text,
                style = plain,
                modifier = lineModifier.toned { tone.value },
            )
        }
        return
    }

    val fontPx = with(LocalDensity.current) { style.fontSize.toPx() }
    val gapDp = (style.fontSize.value * 0.26f).dp
    // The glow needs a blur, which Android draws from 12 on.
    val glows = !reduceMotion && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && state != SpicyState.NotSung
    val runs = remember(words, fromRight) { lyricRuns(words, fromRight) }
    ReadingFrom(fromRight) {
        FlowRow(
            modifier = lineModifier,
            horizontalArrangement = Arrangement.spacedBy(gapDp),
        ) {
            runs.forEach { run ->
                if (run.fromRight == fromRight) {
                    run.words.forEach { w ->
                        LyricWord(w, run.fromRight, state, position, tone, plain, fontPx, glows, reduceMotion)
                    }
                } else {
                    ReadingFrom(run.fromRight) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(gapDp)) {
                            run.words.forEach { w ->
                                LyricWord(w, run.fromRight, state, position, tone, plain, fontPx, glows, reduceMotion)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Lays [content] out from the right when [fromRight], from the left otherwise, whatever the phone's language. */
@Composable
private fun ReadingFrom(fromRight: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalLayoutDirection provides if (fromRight) LayoutDirection.Rtl else LayoutDirection.Ltr,
        content = content,
    )
}

/** One word: drawn white, then masked to its tone, with the fill's edge while the line is sung. */
@Composable
private fun LyricWord(
    word: WordTiming,
    fromRight: Boolean,
    state: SpicyState,
    position: () -> Long,
    tone: State<Float>,
    style: TextStyle,
    fontPx: Float,
    glows: Boolean,
    reduceMotion: Boolean,
) {
    val moves = state != SpicyState.NotSung && !reduceMotion
    Box {
        if (glows) {
            val radius = fontPx * LyricFill.GLOW_EM
            androidx.compose.material3.Text(
                text = word.text,
                style = style,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.graphicsLayer {
                    val e = LyricFill.lift(word.startMs, word.endMs, position())
                    alpha = LyricFill.GLOW_ALPHA * e
                    translationY = -LyricFill.LIFT_EM * fontPx * e
                    renderEffect = if (e > 0.01f) BlurEffect(radius, radius, TileMode.Decal) else null
                },
            )
        }
        androidx.compose.material3.Text(
            text = word.text,
            style = style,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .graphicsLayer {
                    compositingStrategy = CompositingStrategy.Offscreen
                    translationY = if (moves) -LyricFill.LIFT_EM * fontPx * LyricFill.lift(word.startMs, word.endMs, position()) else 0f
                }
                .drawWithContent {
                    drawContent()
                    val lit = tone.value
                    if (state != SpicyState.Active) {
                        drawRect(Color.Black.copy(alpha = lit), blendMode = BlendMode.DstIn)
                        return@drawWithContent
                    }
                    val p = LyricFill.progress(word.startMs, word.endMs, position())
                    val fade = LyricFill.fade(size.width, fontPx)
                    val e = LyricFill.edge(p, size.width, fade)
                    val sung = Color.Black.copy(alpha = lit)
                    val coming = Color.Black.copy(alpha = Spicy.DIM)
                    drawRect(
                        brush = if (fromRight) {
                            Brush.horizontalGradient(listOf(coming, sung), startX = size.width - e - fade, endX = size.width - e)
                        } else {
                            Brush.horizontalGradient(listOf(sung, coming), startX = e, endX = e + fade)
                        },
                        blendMode = BlendMode.DstIn,
                    )
                },
        )
    }
}

/** Masks white content to [alpha], read while drawing. */
private fun Modifier.toned(alpha: () -> Float): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(Color.Black.copy(alpha = alpha()), blendMode = BlendMode.DstIn)
    }

/**
 * A pause between lines: three dots that light one after another over its length and
 * breathe while it lasts.
 */
@Composable
internal fun SpicyInterlude(startMs: Long, endMs: Long, positionMs: Long, active: Boolean, reduceMotion: Boolean, modifier: Modifier = Modifier) {
    val breathe = rememberInfiniteTransition(label = "spicyBreath")
    val phase by breathe.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2_400, easing = LinearEasing), RepeatMode.Restart),
        label = "spicyBreathPhase",
    )
    val span = (endMs - startMs).coerceAtLeast(1L).toFloat()
    val fill = if (active) ((positionMs - startMs) / span).coerceIn(0f, 1f) else 0f
    // Grows while breathing, shrinks away in its last 400 ms.
    val exit = if (active) ((endMs - positionMs) / 400f).coerceIn(0f, 1f) else 1f
    val scale = if (!active || reduceMotion) 1f else (1f + 0.08f * sin(phase * 2f * PI.toFloat())) * (0.6f + 0.4f * exit)
    Row(
        modifier = modifier
            .padding(vertical = 10.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0.5f)
            },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(3) { k ->
            val f = ((fill * 3f) - k).coerceIn(0f, 1f)
            val a = if (active) 0.35f + 0.65f * f else 0.35f
            Box(
                Modifier
                    .size(12.dp)
                    .background(Color.White.copy(alpha = a), CircleShape)
            )
        }
    }
}

/**
 * Spicy's background: the cover twice, large, turning slowly in opposite directions, blurred,
 * saturated ×2.5 and darkened to 65%.
 */
@Composable
internal fun SpicyBackground(artworkUrl: String?, reduceMotion: Boolean, modifier: Modifier = Modifier) {
    val spin = rememberInfiniteTransition(label = "spicyBg")
    val turn by spin.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(90_000, easing = LinearEasing), RepeatMode.Restart),
        label = "spicyBgTurn",
    )
    val filter = remember {
        val m = ColorMatrix().apply { setToSaturation(2.5f) }
        val b = 0.65f
        val bright = ColorMatrix(floatArrayOf(b, 0f, 0f, 0f, 0f, 0f, b, 0f, 0f, 0f, 0f, 0f, b, 0f, 0f, 0f, 0f, 0f, 1f, 0f))
        m.timesAssign(bright)
        ColorFilter.colorMatrix(m)
    }
    BoxWithConstraints(modifier.fillMaxSize().background(Color.Black)) {
        if (artworkUrl.isNullOrBlank()) return@BoxWithConstraints
        val side = maxOf(maxWidth, maxHeight) * 1.6f
        val angle = if (reduceMotion) 0f else turn
        listOf(Triple(Alignment.TopStart, 1f, 0f), Triple(Alignment.BottomEnd, -0.75f, 0.55f)).forEach { (align, dir, alpha) ->
            AsyncImage(
                model = artworkUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = filter,
                modifier = Modifier
                    .align(align)
                    .requiredSize(side)
                    .graphicsLayer {
                        rotationZ = angle * dir
                        this.alpha = if (alpha == 0f) 1f else alpha
                    }
                    .blur(110.dp),
            )
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.22f)))
    }
}

/** Fades the content out over [edge] at the top and the bottom (Spicy's mask). */
internal fun Modifier.spicyFadeEdges(edge: Dp = 64.dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val h = size.height
        if (h <= 0f) return@drawWithContent
        val inner = 16.dp.toPx().coerceIn(0f, h * 0.25f)
        val e = edge.toPx().coerceIn(0f, (h * 0.5f - inner).coerceAtLeast(0f))
        val s1 = (inner / h).coerceIn(0f, 0.5f)
        val s2 = ((inner + e) / h).coerceIn(s1, 0.5f)
        val s3 = (1f - s2).coerceIn(s2, 1f)
        val s4 = (1f - s1).coerceIn(s3, 1f)
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent,
                s1 to Color.Transparent,
                s2 to Color.Black,
                s3 to Color.Black,
                s4 to Color.Transparent,
                1f to Color.Transparent,
            ),
            blendMode = BlendMode.DstIn,
        )
    }
