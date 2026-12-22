package org.sonora.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.LocalMotionPreferences
import org.sonora.android.ui.theme.Radius

/** One sweep of the sheen across the screen. Linear: it is a progress-like loop. */
private const val SHIMMER_CYCLE_MS = 1200L

/** The sheen band is this fraction of the screen width. */
private const val SHIMMER_BAND_FRACTION = 0.6f

/**
 * Loading placeholder surface with a single, cheap horizontal sheen.
 *
 * Every placeholder on screen derives its phase from the shared frame clock and positions the
 * band in window coordinates, so the sheen sweeps across all of them as one light instead of
 * each box running its own. The phase is read only while drawing: nothing recomposes per frame.
 *
 * Under Reduce Motion this degrades to a flat glass tint (no continuous animation),
 * satisfying the "no continuous motion" accessibility policy.
 */
@Composable
fun Modifier.shimmer(shape: Shape = RoundedCornerShape(Radius.Small)): Modifier {
    val motion = LocalMotionPreferences.current
    val scheme = LocalBackgroundScheme.current
    if (!motion.allowContinuousMotion) {
        return this.background(scheme.glassTint, shape)
    }
    val phase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameMillis { now -> phase.floatValue = (now % SHIMMER_CYCLE_MS) / SHIMMER_CYCLE_MS.toFloat() }
        }
    }
    val screenWidthPx = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
    val windowX = remember { FloatArray(1) }
    val base = scheme.glassTint
    val highlight = scheme.onBackground.copy(alpha = 0.10f)
    return this
        .onGloballyPositioned { windowX[0] = it.positionInWindow().x }
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val band = screenWidthPx * SHIMMER_BAND_FRACTION
            onDrawBehind {
                drawOutline(outline, base)
                // Band start in window space, from fully off the left edge to fully off the right.
                val start = -band + phase.floatValue * (screenWidthPx + band * 2f) - windowX[0]
                drawOutline(
                    outline,
                    Brush.linearGradient(
                        colors = listOf(Color.Transparent, highlight, Color.Transparent),
                        start = Offset(start, 0f),
                        end = Offset(start + band, 0f)
                    )
                )
            }
        }
}
