package org.sonora.android.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import org.sonora.android.ui.haptics.Haptic
import org.sonora.android.ui.haptics.rememberLFlyHaptics
import org.sonora.android.ui.theme.LFlyFont
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.LocalMotionPreferences
import org.sonora.android.ui.theme.interTracking
import kotlin.math.roundToInt

/**
 * LFly's menus, in the manner of iOS: a charcoal slab with a large continuous corner that grows
 * out of the button that opened it, over a dimmed page; rows 44dp tall with a rounded press fill
 * instead of a ripple, glyphs in a fixed column so labels line up, hairline breaks between groups
 * and, for songs, a row of quick-action tiles across the top.
 *
 * [LFlyDropdownMenu] and [LFlyMenuItem] take the same arguments as Material's DropdownMenu and
 * DropdownMenuItem, so every menu in the app switches over without rewriting its items.
 */
@Immutable
data class LFlyMenuColors(
    val dark: Boolean,
    val fill: Color,
    val rim: Color,
    val label: Color,
    val secondaryLabel: Color,
    val separator: Color,
    val pressed: Color,
    val destructive: Color,
)

private val DarkMenu = LFlyMenuColors(
    dark = true,
    fill = Color(0xFF1C1C1E),
    rim = Color.White.copy(alpha = 0.10f),
    label = Color.White.copy(alpha = 0.94f),
    secondaryLabel = Color.White.copy(alpha = 0.60f),
    separator = Color.White.copy(alpha = 0.10f),
    pressed = Color.White.copy(alpha = 0.10f),
    destructive = Color(0xFFFF453A),
)

private val LightMenu = LFlyMenuColors(
    dark = false,
    fill = Color(0xFFF6F6F7),
    rim = Color.Black.copy(alpha = 0.06f),
    label = Color(0xFF1A1A1A),
    secondaryLabel = Color(0xFF1A1A1A).copy(alpha = 0.55f),
    separator = Color.Black.copy(alpha = 0.09f),
    pressed = Color.Black.copy(alpha = 0.07f),
    destructive = Color(0xFFFF3B30),
)

@Composable
fun lflyMenuColors(): LFlyMenuColors = if (LocalBackgroundScheme.current.isLight) LightMenu else DarkMenu

internal val LocalLFlyMenuColors = staticCompositionLocalOf { DarkMenu }

val LFlyMenuShape = RoundedCornerShape(28.dp)
val LFlyMenuWidth = 256.dp

private val LabelStyle = TextStyle(
    fontFamily = LFlyFont,
    fontSize = 16.sp,
    lineHeight = 21.sp,
    fontWeight = FontWeight.Normal,
    letterSpacing = interTracking(16f),
)

/** The slab: shadow, fill and rim. */
fun Modifier.lflyMenuPanel(colors: LFlyMenuColors): Modifier = this
    .shadow(24.dp, LFlyMenuShape, ambientColor = Color.Black.copy(alpha = 0.30f), spotColor = Color.Black.copy(alpha = 0.30f))
    .clip(LFlyMenuShape)
    .background(colors.fill)
    .border(0.5.dp, colors.rim, LFlyMenuShape)

/**
 * Drop-in for Material's DropdownMenu. Hung off its parent (the button's Box), the panel lines
 * its trailing edge up with the button's and grows from the nearest corner: down from a button in
 * the top half of the screen, up from one in the bottom half. [shape], [containerColor] and
 * [offset] are accepted for source compatibility; the menu has one look.
 */
@Composable
fun LFlyDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    @Suppress("UNUSED_PARAMETER") shape: Shape? = null,
    @Suppress("UNUSED_PARAMETER") containerColor: Color? = null,
    @Suppress("UNUSED_PARAMETER") border: BorderStroke? = null,
    @Suppress("UNUSED_PARAMETER") shadowElevation: Dp = 0.dp,
    @Suppress("UNUSED_PARAMETER") tonalElevation: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    // The anchor is the parent layout, as with DropdownMenu: read it from a zero-size node.
    var anchor by remember { mutableStateOf<Rect?>(null) }
    Layout(
        content = {},
        modifier = Modifier.onPlaced { coordinates ->
            anchor = coordinates.parentLayoutCoordinates?.boundsInWindow()
        }
    ) { _, _ -> layout(0, 0) {} }

    val reduceMotion = LocalMotionPreferences.current.reduceMotion
    val progress = remember { Animatable(0f) }
    var showing by remember { mutableStateOf(false) }
    val haptics = rememberLFlyHaptics()
    LaunchedEffect(expanded) {
        if (expanded) {
            showing = true
            haptics.play(Haptic.Tap)
            progress.animateTo(
                1f,
                if (reduceMotion) tween(120, easing = LinearEasing)
                else spring(dampingRatio = 1f, stiffness = 600f)
            )
        } else if (showing) {
            progress.animateTo(0f, tween(if (reduceMotion) 100 else 170, easing = FastOutSlowInEasing))
            showing = false
        }
    }
    if (!showing && !expanded) return

    val colors = lflyMenuColors()
    Popup(
        popupPositionProvider = FullWindow,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = true, clippingEnabled = false)
    ) {
        MenuOverlay(
            anchor = anchor,
            progress = { progress.value },
            reduceMotion = reduceMotion,
            colors = colors,
            offset = offset,
            onDismiss = onDismissRequest,
            modifier = modifier,
            content = content
        )
    }
}

/** The popup covers the window; the panel is placed inside it. */
private object FullWindow : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize
    ): IntOffset = IntOffset.Zero
}

@Composable
private fun MenuOverlay(
    anchor: Rect?,
    progress: () -> Float,
    reduceMotion: Boolean,
    colors: LFlyMenuColors,
    offset: DpOffset,
    onDismiss: () -> Unit,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val insets = WindowInsets.safeDrawing
    var hangsDown by remember { mutableStateOf(true) }
    Layout(
        content = {
            // Scrim: dims the page and takes the tap that closes the menu.
            Box(
                Modifier
                    .graphicsLayer { alpha = progress().coerceIn(0f, 1f) }
                    .background(Color.Black.copy(alpha = if (colors.dark) 0.30f else 0.14f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )
            CompositionLocalProvider(LocalLFlyMenuColors provides colors) {
                Column(
                    modifier = modifier
                        .graphicsLayer {
                            val p = progress()
                            alpha = (p * 2.5f).coerceIn(0f, 1f)
                            if (!reduceMotion) {
                                transformOrigin = TransformOrigin(1f, if (hangsDown) 0f else 1f)
                                val scale = lerp(0.3f, 1f, p.coerceIn(0f, 1.1f))
                                scaleX = scale
                                scaleY = scale
                            }
                        }
                        .lflyMenuPanel(colors)
                        // Taps between rows land on the panel, not on the scrim.
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 8.dp),
                    content = content
                )
            }
        }
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val margin = 14.dp.roundToPx()
        val top = insets.getTop(this) + 8.dp.roundToPx()
        val bottom = height - insets.getBottom(this) - 12.dp.roundToPx()
        val scrim = measurables[0].measure(Constraints.fixed(width, height))
        val panelWidth = LFlyMenuWidth.roundToPx().coerceAtMost(width - margin * 2)
        val panel = measurables[1].measure(
            Constraints(
                minWidth = panelWidth,
                maxWidth = panelWidth,
                maxHeight = (bottom - top).coerceAtLeast(0)
            )
        )
        val right = anchor?.right?.roundToInt() ?: (width - margin)
        val x = (right - panel.width + offset.x.roundToPx())
            .coerceIn(margin, (width - margin - panel.width).coerceAtLeast(margin))
        val down = anchor == null || anchor.center.y < height / 2f
        hangsDown = down
        val y = if (down) {
            ((anchor?.top?.roundToInt() ?: top) + offset.y.roundToPx())
                .coerceIn(top, (bottom - panel.height).coerceAtLeast(top))
        } else {
            ((anchor?.bottom?.roundToInt() ?: bottom) - panel.height)
                .coerceIn(top, (bottom - panel.height).coerceAtLeast(top))
        }
        layout(width, height) {
            scrim.place(0, 0)
            panel.place(x, y)
        }
    }
}

/**
 * Drop-in for Material's DropdownMenuItem: glyph in a fixed 28dp column, the label at 16sp,
 * an optional trailing slot, and a rounded fill while pressed. [colors] and [contentPadding]
 * are accepted for source compatibility.
 */
@Composable
fun LFlyMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    @Suppress("UNUSED_PARAMETER") colors: MenuItemColors? = null,
    @Suppress("UNUSED_PARAMETER") contentPadding: PaddingValues? = null,
    destructive: Boolean = false,
) {
    val menu = LocalLFlyMenuColors.current
    val haptics = rememberLFlyHaptics()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val alpha = if (enabled) 1f else 0.4f
    val foreground = (if (destructive) menu.destructive else menu.label).let { it.copy(alpha = it.alpha * alpha) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (pressed && enabled) menu.pressed else Color.Transparent)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled
            ) {
                haptics.play(Haptic.Tick)
                onClick()
            }
            .heightIn(min = 44.dp)
            .padding(start = 12.dp, end = 14.dp, top = 11.dp, bottom = 11.dp)
    ) {
        CompositionLocalProvider(
            LocalContentColor provides foreground,
            LocalTextStyle provides LabelStyle.copy(color = foreground)
        ) {
            if (leadingIcon != null) {
                Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(21.dp), contentAlignment = Alignment.Center) { leadingIcon() }
                }
                Spacer(Modifier.width(10.dp))
            }
            Box(Modifier.weight(1f)) { text() }
            if (trailingIcon != null) {
                Spacer(Modifier.width(10.dp))
                CompositionLocalProvider(LocalContentColor provides menu.secondaryLabel.copy(alpha = menu.secondaryLabel.alpha * alpha)) {
                    Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { trailingIcon() }
                }
            }
        }
    }
}

/** A break between groups of rows: a hairline inset from the panel's edges, with air either side. */
@Composable
fun LFlyMenuSeparator() {
    val menu = LocalLFlyMenuColors.current
    Box(
        Modifier
            .fillMaxWidth()
            .height(17.dp)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(menu.separator)
        )
    }
}

/** The tiles across the top of a song menu: the actions reached for most, side by side. */
@Composable
fun LFlyMenuQuickActions(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(66.dp)
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        content = content
    )
}

/** One tile of [LFlyMenuQuickActions]: the glyph over a short label. */
@Composable
fun RowScope.LFlyMenuQuickAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color? = null,
    enabled: Boolean = true,
) {
    val menu = LocalLFlyMenuColors.current
    val haptics = rememberLFlyHaptics()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val alpha = if (enabled) 1f else 0.4f
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(16.dp))
            .background(if (pressed && enabled) menu.pressed else Color.Transparent)
            .clickable(interactionSource = source, indication = null, enabled = enabled) {
                haptics.play(Haptic.Tick)
                onClick()
            }
            .padding(horizontal = 2.dp, vertical = 8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = (tint ?: menu.label).let { it.copy(alpha = it.alpha * alpha) },
            modifier = Modifier.size(23.dp)
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            style = TextStyle(
                fontFamily = LFlyFont,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = interTracking(11f),
                textAlign = TextAlign.Center
            ),
            color = menu.label.copy(alpha = menu.label.alpha * alpha),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
