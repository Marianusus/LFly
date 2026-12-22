package org.sonora.android.ui.components

import org.sonora.android.ui.theme.Springs
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.sonora.android.api.Track
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.LocalMotionPreferences
import org.sonora.android.ui.theme.SonoraOpaqueSurfaceCard
import kotlin.math.roundToInt

/** One row inside a [HeldTrackMenuGroup]. */
data class HeldTrackAction(
    val icon: ImageVector,
    val label: String,
    val tint: Color? = null,
    val enabled: Boolean = true,
    /** Shown instead of [label] when the action sits in a quick-action tile. */
    val shortLabel: String? = null,
    val onClick: () -> Unit
)

/**
 * Actions separated from the previous group by a hairline. A [quick] group is drawn as a row of
 * tiles across the top of the panel (two to four actions read best).
 */
data class HeldTrackMenuGroup(val actions: List<HeldTrackAction>, val quick: Boolean = false)

/**
 * Mutable window anchor kept outside Compose state: rows update it on every layout/scroll,
 * and only the long-press callback reads it. A snapshot state here would recompose every
 * visible row on every scroll frame.
 */
@Stable
class TrackAnchor {
    var rect: Rect = Rect.Zero
}

/** Opens the shared long-press menu for a row or card at [anchor] (window coordinates). */
class TrackContextMenuController internal constructor(
    private val show: (Track, Rect, List<HeldTrackMenuGroup>) -> Unit
) {
    fun open(
        track: Track,
        anchor: Rect,
        extraGroups: List<HeldTrackMenuGroup> = emptyList()
    ) = show(track, anchor, extraGroups)
}

val LocalTrackContextMenu = staticCompositionLocalOf<TrackContextMenuController?> { null }

/** A long-press menu request anchored to the pressed row. */
data class HeldTrackMenuRequest(
    val track: Track,
    val anchor: Rect,
    val groups: List<HeldTrackMenuGroup>,
    val onDismiss: () -> Unit
)

private const val EDGE_MARGIN = 8f
private const val ANCHOR_GAP = 8f

/**
 * Places a floating panel of [menuSize] next to [anchor].
 *
 * Coordinates are unit-agnostic: pass screen/anchor/menu values in the same unit
 * (the host converts px → dp so the 8dp margins stay density-correct).
 * The panel prefers the space below the anchor, falls back above it, and is
 * finally clamped inside the safe top/bottom edges. A panel taller than the
 * available space is pinned to the top safe edge and is expected to scroll.
 */
fun calculateHeldMenuPosition(
    anchor: Rect,
    screenSize: Size,
    menuSize: Size,
    safeTop: Float,
    safeBottom: Float
): Offset {
    val contentTop = safeTop + EDGE_MARGIN
    val contentBottom = (screenSize.height - safeBottom - EDGE_MARGIN)
        .coerceAtLeast(contentTop)

    val belowY = anchor.bottom + ANCHOR_GAP
    val aboveY = anchor.top - ANCHOR_GAP - menuSize.height
    val spaceBelow = contentBottom - belowY
    val spaceAbove = anchor.top - ANCHOR_GAP - contentTop

    val fitsBelow = menuSize.height <= spaceBelow
    val fitsAbove = menuSize.height <= spaceAbove
    val placeBelow = when {
        fitsBelow -> true
        fitsAbove -> false
        else -> spaceBelow >= spaceAbove
    }

    val rawY = if (placeBelow) belowY else aboveY
    val maxY = (contentBottom - menuSize.height).coerceAtLeast(contentTop)
    val y = rawY.coerceIn(contentTop, maxY)

    val maxX = (screenSize.width - EDGE_MARGIN - menuSize.width)
        .coerceAtLeast(EDGE_MARGIN)
    val rawX = anchor.center.x - menuSize.width / 2f
    val x = rawX.coerceIn(EDGE_MARGIN, maxX)

    return Offset(x, y)
}

/**
 * BitChord-style long-press surface: a lifted track card plus a compact,
 * neutral-glass menu anchored above/below the pressed row.
 *
 * Deliberately separate from [TrackActionsSheet]: no artwork-tinted sheet and
 * no bottom-sheet chrome. The dialog is full-screen so the menu can sit next to
 * the row while a dark scrim keeps the rest of the list behind it.
 */
@Composable
fun HeldTrackMenuHost(request: HeldTrackMenuRequest?) {
    if (request == null) return

    val scheme = LocalBackgroundScheme.current
    val motion = LocalMotionPreferences.current
    val dismiss by rememberUpdatedState(request.onDismiss)
    val animationKey = request.track.id to request.anchor
    var appeared by remember(animationKey) { mutableStateOf(false) }
    LaunchedEffect(animationKey) { appeared = true }

    val scale by animateFloatAsState(
        targetValue = if (appeared) 1f else 0.88f,
        animationSpec = if (motion.reduceMotion) {
            snap()
        } else {
            spring(dampingRatio = 0.78f, stiffness = 520f)
        },
        label = "heldTrackMenuScale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = if (motion.reduceMotion) snap() else tween(durationMillis = 160),
        label = "heldTrackMenuAlpha"
    )

    // The anchor is in the app window's coordinates and the app window knows the real system bar
    // insets; the dialog window may start below the status bar and get no insets, so positions
    // are converted between the two windows.
    val hostRoot = LocalView.current.rootView
    val hostDensity = LocalDensity.current
    val hostSafeTop = WindowInsets.safeDrawing.getTop(hostDensity)
    val hostSafeBottom = WindowInsets.safeDrawing.getBottom(hostDensity)

    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val widthPx = constraints.maxWidth.toFloat()
            val heightPx = constraints.maxHeight.toFloat()
            val safeTopPx = WindowInsets.safeDrawing.getTop(density).toFloat()
            val safeBottomPx = WindowInsets.safeDrawing.getBottom(density).toFloat()

            val widthDp = widthPx / density.density
            val heightDp = heightPx / density.density
            val safeTopDp = safeTopPx / density.density
            val safeBottomDp = safeBottomPx / density.density

            val dialogView = LocalView.current
            val gapPx = with(density) { 10.dp.roundToPx() }
            val edgePx = with(density) { EDGE_MARGIN.dp.roundToPx() }
            val panelMaxWidthPx = with(density) { 288.dp.roundToPx() }
            val minMenuPx = with(density) { 220.dp.roundToPx() }
            val menuColors = lflyMenuColors()
            val panelAlpha = alpha
            // The lifted row rises a touch while the menu grows in.
            val cardLift = 1f + ((scale - 0.88f) / 0.12f).coerceIn(0f, 1f) * 0.02f

            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer { this.alpha = alpha }
                    .background(
                        Color.Black.copy(alpha = if (scheme.isLight) 0.30f else 0.50f)
                    )
                    .pointerInput(Unit) {
                        detectTapGestures { dismiss() }
                    }
            )

            CompositionLocalProvider(LocalLFlyMenuColors provides menuColors) {
                // The lifted row stays exactly where the pressed row is (same width), and the
                // menu opens above or below it. A menu taller than the free space scrolls
                // instead of pushing the row away; the row only moves when even a short menu
                // would not fit (row at the very top or bottom of the screen).
                Layout(
                    modifier = Modifier.matchParentSize(),
                    content = {
                        Box(Modifier.pointerInput(Unit) { detectTapGestures(onTap = {}) }) {
                            HeldTrackCard(track = request.track, colors = menuColors)
                        }
                        Box(Modifier.pointerInput(Unit) { detectTapGestures(onTap = {}) }) {
                            HeldMenuPanel(request, heightDp.dp)
                        }
                    }
                ) { measurables, constraints ->
                    val screenW = constraints.maxWidth
                    val screenH = constraints.maxHeight
                    val hostLoc = IntArray(2).also { hostRoot.getLocationOnScreen(it) }
                    val dialogLoc = IntArray(2).also { dialogView.getLocationOnScreen(it) }
                    val dx = (hostLoc[0] - dialogLoc[0]).toFloat()
                    val dy = (hostLoc[1] - dialogLoc[1]).toFloat()
                    val anchor = request.anchor.translate(dx, dy)
                    val contentTop = (dy + hostSafeTop + edgePx).coerceAtLeast(edgePx.toFloat())
                    val contentBottom = minOf(dy + hostRoot.height - hostSafeBottom, screenH.toFloat()) - edgePx
                    val cardW = anchor.width.roundToInt().coerceIn(1, (screenW - 2 * edgePx).coerceAtLeast(1))
                    val card = measurables[0].measure(Constraints.fixedWidth(cardW))
                    val panelW = minOf(panelMaxWidthPx, screenW - 2 * edgePx).coerceAtLeast(1)
                    val natural = measurables[1].maxIntrinsicHeight(panelW)
                    val l = heldMenuLayout(
                        anchorTop = anchor.top,
                        anchorBottom = anchor.bottom,
                        cardHeight = card.height.toFloat(),
                        menuHeight = natural.toFloat(),
                        contentTop = contentTop,
                        contentBottom = contentBottom,
                        gap = gapPx.toFloat(),
                        minMenu = minMenuPx.toFloat(),
                    )
                    val panel = measurables[1].measure(
                        Constraints(minWidth = panelW, maxWidth = panelW, minHeight = 0, maxHeight = l.menuHeight.roundToInt().coerceAtLeast(0))
                    )
                    val cardX = anchor.left.roundToInt().coerceIn(edgePx, (screenW - edgePx - cardW).coerceAtLeast(edgePx))
                    val panelXRaw = if (anchor.center.x <= screenW / 2f) anchor.left.roundToInt() else anchor.right.roundToInt() - panelW
                    val panelX = panelXRaw.coerceIn(edgePx, (screenW - edgePx - panelW).coerceAtLeast(edgePx))
                    val panelY = if (l.below) l.cardTop + card.height + gapPx else l.cardTop - gapPx - panel.height
                    val originX = ((anchor.center.x - panelX) / panelW).coerceIn(0f, 1f)
                    layout(screenW, screenH) {
                        card.placeWithLayer(cardX, l.cardTop.roundToInt()) {
                            scaleX = cardLift
                            scaleY = cardLift
                            this.alpha = panelAlpha
                        }
                        panel.placeWithLayer(panelX, panelY.roundToInt()) {
                            transformOrigin = TransformOrigin(originX, if (l.below) 0f else 1f)
                            scaleX = scale
                            scaleY = scale
                            this.alpha = panelAlpha
                        }
                    }
                }
            }
        }
    }
}

/** Where the lifted row and the menu go; see [heldMenuLayout]. */
data class HeldMenuLayout(val cardTop: Float, val below: Boolean, val menuHeight: Float)

/**
 * The lifted row is centred on the pressed row; the menu takes the side that fits it (else the
 * roomier side) and is capped to the free space there, scrolling inside. The row is nudged only
 * as far as needed to leave at least [minMenu] (or the whole menu, if shorter) for the menu.
 */
fun heldMenuLayout(
    anchorTop: Float,
    anchorBottom: Float,
    cardHeight: Float,
    menuHeight: Float,
    contentTop: Float,
    contentBottom: Float,
    gap: Float,
    minMenu: Float,
): HeldMenuLayout {
    val maxCardTop = (contentBottom - cardHeight).coerceAtLeast(contentTop)
    val cardTop0 = ((anchorTop + anchorBottom) / 2f - cardHeight / 2f).coerceIn(contentTop, maxCardTop)
    val spaceBelow = contentBottom - (cardTop0 + cardHeight + gap)
    val spaceAbove = cardTop0 - gap - contentTop
    val below = when {
        menuHeight <= spaceBelow -> true
        menuHeight <= spaceAbove -> false
        else -> spaceBelow >= spaceAbove
    }
    val need = minOf(menuHeight, minMenu)
    val cardTop = if (below) {
        if (spaceBelow < need) (cardTop0 - (need - spaceBelow)).coerceAtLeast(contentTop) else cardTop0
    } else {
        if (spaceAbove < need) (cardTop0 + (need - spaceAbove)).coerceAtMost(maxCardTop) else cardTop0
    }
    val avail = if (below) contentBottom - (cardTop + cardHeight + gap) else cardTop - gap - contentTop
    return HeldMenuLayout(cardTop = cardTop, below = below, menuHeight = minOf(menuHeight, avail).coerceAtLeast(0f))
}

@Composable
private fun HeldMenuPanel(request: HeldTrackMenuRequest, maxHeight: androidx.compose.ui.unit.Dp) {
    val colors = LocalLFlyMenuColors.current
    val visibleGroups = request.groups.filter { it.actions.isNotEmpty() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lflyMenuPanel(colors)
            .heightIn(max = maxHeight)
            .verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp)
    ) {
        visibleGroups.forEachIndexed { groupIndex, group ->
            if (groupIndex > 0) LFlyMenuSeparator()
            if (group.quick) {
                LFlyMenuQuickActions {
                    group.actions.forEach { action ->
                        LFlyMenuQuickAction(
                            icon = action.icon,
                            label = action.shortLabel ?: action.label,
                            tint = action.tint,
                            enabled = action.enabled,
                            onClick = {
                                action.onClick()
                                request.onDismiss()
                            }
                        )
                    }
                }
            } else {
                group.actions.forEach { action ->
                    LFlyMenuItem(
                        text = { Text(action.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = {
                            Icon(
                                imageVector = action.icon,
                                contentDescription = null,
                                tint = action.tint ?: LocalContentColor.current
                            )
                        },
                        enabled = action.enabled,
                        destructive = action.tint == HeldMenuDestructive,
                        onClick = {
                            action.onClick()
                            request.onDismiss()
                        }
                    )
                }
            }
        }
    }
}

/** Tint that marks an action as destructive: its row is drawn in the menu's red. */
val HeldMenuDestructive = Color(0xFFE57373)

/** The pressed song, lifted out of the list above (or below) its menu. */
@Composable
private fun HeldTrackCard(track: Track, colors: LFlyMenuColors) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .lflyMenuPanel(colors)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TrackThumb(
            url = track.artworkUrl,
            size = 46.dp,
            shape = RoundedCornerShape(8.dp),
            contentDescription = track.title
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = track.artist,
                style = MaterialTheme.typography.bodySmall,
                color = colors.secondaryLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
