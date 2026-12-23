package org.sonora.android.ui.variants.gemini

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import org.sonora.android.ui.player.v2.rememberArtworkGradient
import org.sonora.android.ui.theme.BackgroundScheme
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.LocalMotionPreferences
import org.sonora.android.ui.theme.mixColor
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Four calibrated colours sampled from a cover for the animated mesh backdrop.
 * Every tone is luminance-capped so white typography and transport controls stay crisp.
 */
@Immutable
internal data class GeminiMeshPalette(
    val base: Color,
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val quaternary: Color,
)


/**
 * The mesh colours, derived from the same artwork gradient the rest of the app uses
 * (rememberArtworkGradient: one extraction, one cache), spread across neighbouring hues.
 */
@Composable
internal fun rememberGeminiMeshPalette(
    url: String?,
    fallbackAccent: Color,
): GeminiMeshPalette {
    val gradient = org.sonora.android.ui.player.v2.rememberArtworkGradient(url, fallbackAccent)
    return remember(gradient, url, fallbackAccent) {
        if (url.isNullOrBlank()) fallbackMeshPalette(fallbackAccent) else meshFromGradient(gradient.top, gradient.bottom)
    }
}

private fun meshFromGradient(top: Color, bottom: Color): GeminiMeshPalette {
    val c1 = calibrateMeshColor(top, maxLuminance = 0.24f, minSat = 0.55f)
    val c2 = calibrateMeshColor(bottom, maxLuminance = 0.18f, minSat = 0.50f)
    val c3 = shiftHue(c1, deltaHue = 38f, valueScale = 0.92f, maxLuminance = 0.20f)
    val c4 = shiftHue(c2, deltaHue = -34f, valueScale = 0.80f, maxLuminance = 0.15f)
    val base = calibrateMeshColor(bottom, maxLuminance = 0.06f, minSat = 0.40f)
    return GeminiMeshPalette(base = base, primary = c1, secondary = c3, tertiary = c2, quaternary = c4)
}

internal fun fallbackMeshPalette(accent: Color): GeminiMeshPalette {
    val c1 = calibrateMeshColor(accent, maxLuminance = 0.22f, minSat = 0.55f)
    val c2 = shiftHue(c1, deltaHue = 32f, valueScale = 0.88f, maxLuminance = 0.12f)
    val c3 = shiftHue(c1, deltaHue = -38f, valueScale = 0.75f, maxLuminance = 0.10f)
    val c4 = shiftHue(c1, deltaHue = 14f, valueScale = 0.62f, maxLuminance = 0.08f)
    val base = calibrateMeshColor(accent, maxLuminance = 0.045f, minSat = 0.35f)
    return GeminiMeshPalette(
        base = base,
        primary = c1,
        secondary = c2,
        tertiary = c3,
        quaternary = c4,
    )
}




private fun calibrateMeshColor(
    source: Color,
    maxLuminance: Float,
    minSat: Float,
): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(source.toArgb(), hsv)
    val sat = if (hsv[1] < 0.08f) hsv[1] else hsv[1].coerceIn(minSat, 0.92f)
    var value = hsv[2].coerceIn(0.22f, 0.80f)
    var result = Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], sat, value)))
    var guard = 0
    while (result.luminance() > maxLuminance && value > 0.06f && guard < 28) {
        value -= 0.025f
        result = Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], sat, value)))
        guard++
    }
    return result
}

private fun shiftHue(
    source: Color,
    deltaHue: Float,
    valueScale: Float,
    maxLuminance: Float,
): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(source.toArgb(), hsv)
    val hue = (hsv[0] + deltaHue + 360f) % 360f
    val sat = if (hsv[1] < 0.08f) hsv[1] else hsv[1].coerceIn(0.38f, 0.86f)
    val value = (hsv[2] * valueScale).coerceIn(0.12f, 0.62f)
    val shifted = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value)))
    return calibrateMeshColor(shifted, maxLuminance = maxLuminance, minSat = 0.36f)
}




/**
 * Animated iOS 26 Apple Music-style mesh gradient driven by 4 artwork colours.
 * No blurred cover bitmap; drifts gently along incommensurate orbits and freezes under Reduce Motion.
 */
@Composable
internal fun GeminiMeshBackground(
    artworkUrl: String?,
    fallbackAccent: Color,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = rememberGeminiMeshPalette(artworkUrl, fallbackAccent)
    val transitionMs = if (reduceMotion) 0 else 950

    val base by animateColorAsState(palette.base, tween(transitionMs), label = "meshBase")
    val c1 by animateColorAsState(palette.primary, tween(transitionMs), label = "meshC1")
    val c2 by animateColorAsState(palette.secondary, tween(transitionMs), label = "meshC2")
    val c3 by animateColorAsState(palette.tertiary, tween(transitionMs), label = "meshC3")
    val c4 by animateColorAsState(palette.quaternary, tween(transitionMs), label = "meshC4")

    val phaseA: Float
    val phaseB: Float
    val phaseC: Float
    if (reduceMotion) {
        phaseA = 0.18f
        phaseB = 0.62f
        phaseC = 0.84f
    } else {
        val infinite = rememberInfiniteTransition(label = "geminiMeshOrbits")
        val a by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 19_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "orbitA",
        )
        val b by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 27_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "orbitB",
        )
        val c by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 35_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "orbitC",
        )
        phaseA = a
        phaseB = b
        phaseC = c
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val twoPi = (2.0 * PI).toFloat()

        // Deep base canvas
        drawRect(
            brush = Brush.verticalGradient(
                0f to mixColor(base, c1, 0.35f),
                0.55f to base,
                1f to mixColor(Color(0xFF06060A), base, 0.72f),
            )
        )

        val angleA = phaseA * twoPi
        val angleB = phaseB * twoPi
        val angleC = phaseC * twoPi

        // Lobe 1: upper-left luminous swell
        val p1 = Offset(
            x = w * (0.24f + 0.22f * cos(angleA)),
            y = h * (0.20f + 0.14f * sin(angleB)),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(c1.copy(alpha = 0.92f), c1.copy(alpha = 0.38f), Color.Transparent),
                center = p1,
                radius = maxOf(w, h) * 0.78f,
            )
        )

        // Lobe 2: upper-right counter-orbit
        val p2 = Offset(
            x = w * (0.78f + 0.20f * sin(angleB)),
            y = h * (0.26f + 0.16f * cos(angleA)),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(c2.copy(alpha = 0.86f), c2.copy(alpha = 0.34f), Color.Transparent),
                center = p2,
                radius = maxOf(w, h) * 0.74f,
            )
        )

        // Lobe 3: lower-left slow tide
        val p3 = Offset(
            x = w * (0.28f + 0.24f * cos(angleC + 1.2f)),
            y = h * (0.76f + 0.15f * sin(angleA + 0.7f)),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(c3.copy(alpha = 0.88f), c3.copy(alpha = 0.34f), Color.Transparent),
                center = p3,
                radius = maxOf(w, h) * 0.76f,
            )
        )

        // Lobe 4: lower-right warmth/depth anchor
        val p4 = Offset(
            x = w * (0.76f + 0.22f * sin(angleC + 2.1f)),
            y = h * (0.72f + 0.16f * cos(angleB + 1.4f)),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(c4.copy(alpha = 0.85f), c4.copy(alpha = 0.30f), Color.Transparent),
                center = p4,
                radius = maxOf(w, h) * 0.72f,
            )
        )

        // Subtle top/bottom contrast veil so status bar and bottom icons always read clearly
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Black.copy(alpha = 0.22f),
                0.22f to Color.Transparent,
                0.76f to Color.Transparent,
                1f to Color.Black.copy(alpha = 0.28f),
            )
        )
    }
}

/**
 * Page backdrop for Album, Playlist and YouTube detail screens:
 * a gentle artwork-tinted wash at the top that melts into the active background scheme colour.
 */
@Composable
internal fun GeminiCollectionCanvas(
    coverUrl: String?,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    val motion = LocalMotionPreferences.current
    val artworkGradient = rememberArtworkGradient(coverUrl, scheme.accent)
    val baseColor = remember(scheme) { collectionPageBaseColor(scheme) }

    val tintTarget = remember(artworkGradient, scheme, baseColor) {
        if (scheme.isLight) {
            mixColor(baseColor, artworkGradient.edge, 0.22f)
        } else {
            // The cover's own hue, lifted so even dull sleeves tint the page (Apple Music does).
            mixColor(baseColor, calibrateMeshColor(artworkGradient.top, maxLuminance = 0.20f, minSat = 0.50f), 0.88f)
        }
    }
    val midTarget = remember(artworkGradient, scheme, baseColor) {
        if (scheme.isLight) {
            mixColor(baseColor, artworkGradient.top, 0.08f)
        } else {
            mixColor(baseColor, calibrateMeshColor(artworkGradient.bottom, maxLuminance = 0.12f, minSat = 0.40f), 0.55f)
        }
    }

    val topColor by animateColorAsState(tintTarget, tween(motion.backgroundMs), label = "colTop")
    val midColor by animateColorAsState(midTarget, tween(motion.backgroundMs), label = "colMid")

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0.0f to topColor,
                    0.42f to midColor,
                    0.78f to baseColor,
                    1.0f to baseColor,
                )
            ),
    ) {
        // A dull cover gives a grey accent and the Play/Shuffle capsules look disabled:
        // inside these pages the accent is always a readable, saturated one.
        val vivid = remember(scheme) { vividAccent(scheme) }
        androidx.compose.runtime.CompositionLocalProvider(
            LocalBackgroundScheme provides scheme.copy(accent = vivid),
        ) { content() }
    }
}

/** [scheme]'s accent if it has colour, else its second accent, else LFly's default accent. */
internal fun vividAccent(scheme: org.sonora.android.ui.theme.BackgroundScheme): Color {
    fun saturation(c: Color): Float {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(c.toArgb(), hsv)
        return hsv[1]
    }
    val pick = when {
        saturation(scheme.accent) >= 0.30f -> scheme.accent
        saturation(scheme.accentSecondary) >= 0.30f -> scheme.accentSecondary
        else -> org.sonora.android.ui.theme.AccentPalette.DEFAULT.color
    }
    return org.sonora.android.ui.theme.accentForDisplay(pick, scheme.isLight)
}

internal fun collectionPageBaseColor(scheme: BackgroundScheme): Color =
    if (scheme.isLight) {
        scheme.gradient.lastOrNull() ?: Color(0xFFFBFBFD)
    } else {
        scheme.gradient.lastOrNull() ?: Color(0xFF000000)
    }

internal fun collectionCollapsedBarColor(scheme: BackgroundScheme, artworkTop: Color): Color =
    if (scheme.isLight) {
        mixColor(Color(0xFFF8F8FA), artworkTop, 0.08f).copy(alpha = 1f)
    } else {
        mixColor(Color(0xFF121216), artworkTop, 0.24f).copy(alpha = 1f)
    }

/** The page scheme with the vivid accent, for code that reads it outside [GeminiCollectionCanvas]. */
@Composable
internal fun rememberGeminiPageScheme(): org.sonora.android.ui.theme.BackgroundScheme {
    val scheme = LocalBackgroundScheme.current
    return remember(scheme) { scheme.copy(accent = vividAccent(scheme)) }
}
