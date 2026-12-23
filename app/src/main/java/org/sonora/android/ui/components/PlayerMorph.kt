package org.sonora.android.ui.components

import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlin.math.roundToInt

/**
 * Where the mini player and the full player's cover sit on screen, so opening the player can
 * grow it out of the mini player's capsule and fly the cover from the thumbnail to the hero,
 * the way Apple Music's sheet comes out of its accessory — and back the same way on close.
 */
@Stable
class PlayerMorphGeometry {
    var miniSurface by mutableStateOf<Rect?>(null)
    var miniArt by mutableStateOf<Rect?>(null)
    var hero by mutableStateOf<Rect?>(null)

    /** 0 = collapsed into the mini player, 1 = open. Reads 1 when no morph is running. */
    var progress: () -> Float = { 1f }

    val canMorph: Boolean get() = miniSurface != null && miniArt != null
}

/** Progress at which the flying cover hands over to the real one (springs settle within a pixel). */
private const val HAND_OFF = 0.995f

val LocalPlayerMorph = staticCompositionLocalOf<PlayerMorphGeometry?> { null }

/** Reports the mini player's capsule; cleared when it leaves the screen. */
@Composable
fun Modifier.reportMiniPlayerSurface(): Modifier {
    val geo = LocalPlayerMorph.current ?: return this
    // Inline and expanded accessories overlap during their cross-fade: only clear our own rect.
    val mine = remember { arrayOfNulls<Rect>(1) }
    DisposableEffect(geo) { onDispose { if (geo.miniSurface == mine[0]) geo.miniSurface = null } }
    return onGloballyPositioned { coordinates ->
        coordinates.boundsInRoot().also { mine[0] = it; geo.miniSurface = it }
    }
}

/** Reports the mini player's cover thumbnail; cleared when it leaves the screen. */
@Composable
fun Modifier.reportMiniPlayerArt(): Modifier {
    val geo = LocalPlayerMorph.current ?: return this
    val mine = remember { arrayOfNulls<Rect>(1) }
    DisposableEffect(geo) { onDispose { if (geo.miniArt == mine[0]) geo.miniArt = null } }
    return onGloballyPositioned { coordinates ->
        coordinates.boundsInRoot().also { mine[0] = it; geo.miniArt = it }
    }
}

/** The full player's hero cover, hidden while the flying copy stands in for it. */
@Composable
fun Modifier.playerHeroMorph(): Modifier {
    val geo = LocalPlayerMorph.current ?: return this
    return onGloballyPositioned { geo.hero = it.boundsInRoot() }
        // A hard hand-off once the flying copy has landed on it: a cross-fade while the
        // two are still a few pixels apart reads as a double image.
        .graphicsLayer { alpha = if (geo.progress() >= HAND_OFF) 1f else 0f }
}

/**
 * Clips the full player to a rounded rectangle that grows from the mini player's capsule to the
 * screen. The sheet's colour arrives at once; the player's content fades in behind it.
 */
fun Modifier.playerMorphClip(
    geo: PlayerMorphGeometry,
    sheetColor: Color,
    progress: () -> Float
): Modifier = this
    .drawWithContent {
        val p = progress().coerceIn(0f, 1f)
        val from = geo.miniSurface
        if (p >= 1f || from == null) {
            drawContent()
            return@drawWithContent
        }
        val radius = lerp(from.height / 2f, 36.dp.toPx(), p)
        val path = Path().apply {
            addRoundRect(
                RoundRect(
                    left = lerp(from.left, 0f, p),
                    top = lerp(from.top, 0f, p),
                    right = lerp(from.right, size.width, p),
                    bottom = lerp(from.bottom, size.height, p),
                    cornerRadius = CornerRadius(radius)
                )
            )
        }
        clipPath(path) {
            drawRect(sheetColor.copy(alpha = (p / 0.12f).coerceIn(0f, 1f)))
            this@drawWithContent.drawContent()
        }
    }
    .graphicsLayer { alpha = ((progress() - 0.10f) / 0.45f).coerceIn(0f, 1f) }

/** The cover in flight, from the mini player's thumbnail to the full player's hero. */
@Composable
fun MorphingPlayerArtwork(artworkUrl: String?, geo: PlayerMorphGeometry, progress: () -> Float) {
    if (artworkUrl.isNullOrBlank()) return
    val context = LocalContext.current
    // One fixed request size, so the thumbnail-sized first frame doesn't pin a blurry bitmap.
    val request = remember(artworkUrl) {
        ImageRequest.Builder(context).data(artworkUrl).size(1024).crossfade(false).build()
    }
    Box(Modifier.fillMaxSize()) {
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .layout { measurable, constraints ->
                    val p = progress().coerceIn(0f, 1f)
                    val from = geo.miniArt
                    val to = geo.hero
                    if (from == null || to == null || p <= 0f || p >= 1f) {
                        val placeable = measurable.measure(Constraints.fixed(1, 1))
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            placeable.place(-10, -10)
                        }
                    } else {
                        val w = lerp(from.width, to.width, p).roundToInt().coerceAtLeast(1)
                        val h = lerp(from.height, to.height, p).roundToInt().coerceAtLeast(1)
                        val placeable = measurable.measure(Constraints.fixed(w, h))
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            placeable.place(lerp(from.left, to.left, p).roundToInt(), lerp(from.top, to.top, p).roundToInt())
                        }
                    }
                }
                .graphicsLayer {
                    val p = progress().coerceIn(0f, 1f)
                    val from = geo.miniArt
                    val corner = if (from != null) lerp(from.width * 0.19f, 0f, p) else 0f
                    shape = RoundedCornerShape(corner)
                    clip = true
                    alpha = if (p <= 0f || p >= HAND_OFF) 0f else 1f
                    compositingStrategy = CompositingStrategy.Offscreen
                }
                // Grows the hero's own bottom fade as it lands, so the swap leaves no edge.
                .drawWithContent {
                    drawContent()
                    val p = progress().coerceIn(0f, 1f)
                    val start = lerp(1f, 0.76f, p)
                    if (start < 1f) {
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to Color.Black,
                                start to Color.Black,
                                1f to Color.Transparent
                            ),
                            blendMode = BlendMode.DstIn
                        )
                    }
                }
        )
    }
}
