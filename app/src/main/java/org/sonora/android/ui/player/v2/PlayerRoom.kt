package org.sonora.android.ui.player.v2

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * How the full player shares its window between the cover and the controls.
 *
 * The cover sits above the controls while both have room. A phone on its side, or a window split
 * in two, is too short for that: the cover would push play, next and the queue off the screen.
 *
 * @param sideways the cover has the left of the window and the controls the right.
 * @param tight the window is short: the controls stand close together.
 */
internal data class PlayerRoom(
    val sideways: Boolean,
    val tight: Boolean,
    val coverWidth: Dp,
    val coverHeight: Dp,
)

/** Below this height a cover and the full-size controls do not fit one above the other. */
internal val PLAYER_SHORT = 600.dp

/** The least a cover over the full-size controls may be, under the clock: a smaller one takes the close ones. */
private val LEAST_COVER = 160.dp

/** From this width a short window has room for two panes. */
internal val PLAYER_TWO_PANES = 540.dp

private const val COVER_FRACTION = 0.56f
private const val SIDE_FRACTION = 0.44f

/**
 * @param controls what the full-size controls need, texts and system bars included.
 * @param close what they need when set closely.
 * @param top the part of the window the status bar covers.
 */
internal fun playerRoom(width: Dp, height: Dp, controls: Dp, close: Dp, top: Dp): PlayerRoom {
    if (isSideways(width, height)) {
        return PlayerRoom(sideways = true, tight = true, coverWidth = width * SIDE_FRACTION, coverHeight = height)
    }
    // Large texts and the three navigation buttons take their room from the cover, never from the buttons.
    val over = minOf(height * COVER_FRACTION, height - 360.dp, height - controls)
    if (height >= PLAYER_SHORT && over >= top + LEAST_COVER) {
        return PlayerRoom(sideways = false, tight = false, coverWidth = width, coverHeight = over)
    }
    return PlayerRoom(
        sideways = false,
        tight = true,
        coverWidth = width,
        coverHeight = (height - close).coerceIn(top + 8.dp, (height * COVER_FRACTION).coerceAtLeast(top + 8.dp)),
    )
}

/** A short, wide window: a phone on its side. */
internal fun isSideways(width: Dp, height: Dp): Boolean =
    height < PLAYER_SHORT && width >= PLAYER_TWO_PANES && width > height
