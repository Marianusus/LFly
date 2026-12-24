package org.sonora.android.ui.player.v2

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whatever the window, the player's controls must have room: the cover gets what is left. */
class PlayerRoomTest {
    /** Usual text size, a line at the bottom for the gestures. */
    private val controls = 362.dp
    private val close = 300.dp
    private val clock = 24.dp

    private fun room(width: Int, height: Int, controls: Dp = this.controls, close: Dp = this.close) =
        playerRoom(width.dp, height.dp, controls, close, clock)

    private fun assertDp(expected: Dp, actual: Dp) = assertEquals(expected.value, actual.value, 0.1f)

    @Test
    fun `a phone held upright keeps its big cover over the controls`() {
        val phone = room(411, 891)
        assertFalse(phone.sideways)
        assertFalse(phone.tight)
        assertDp(411.dp, phone.coverWidth)
        assertDp(499.dp, phone.coverHeight)
        assertDp(278.dp, room(360, 640).coverHeight)
    }

    @Test
    fun `large texts and the navigation buttons take room from the cover, not from the buttons`() {
        val large = room(360, 640, controls = 420.dp, close = 357.dp)
        assertFalse(large.tight)
        assertDp(220.dp, large.coverHeight)
        // When the cover would be too small the controls stand closer, and it grows again.
        val larger = room(360, 640, controls = 470.dp, close = 390.dp)
        assertTrue(larger.tight)
        assertDp(250.dp, larger.coverHeight)
        for (needed in 300..620 step 20) {
            val phone = room(360, 640, controls = needed.dp, close = (needed - 60).dp)
            val left = 640.dp - phone.coverHeight
            assertTrue("$needed", left >= if (phone.tight) (needed - 60).dp else needed.dp)
        }
    }

    @Test
    fun `a phone on its side has the controls beside the cover`() {
        for ((width, height) in listOf(640 to 360, 780 to 360, 891 to 411, 568 to 320)) {
            val phone = room(width, height)
            assertTrue("$width x $height", phone.sideways)
            assertDp(height.dp, phone.coverHeight)
            // The buttons under the transport are the widest thing on that side.
            assertTrue("$width x $height", width.dp - phone.coverWidth >= 302.dp)
        }
    }

    @Test
    fun `a tablet has room for the usual page either way`() {
        assertFalse(room(1280, 800).tight)
        assertFalse(room(800, 1280).tight)
    }

    @Test
    fun `half a window leaves the cover only what the controls do not need`() {
        val half = room(411, 420)
        assertFalse(half.sideways)
        assertTrue(half.tight)
        assertDp(120.dp, half.coverHeight)
        // Two apps side by side on a phone on its side: too narrow for two panes.
        assertFalse(room(390, 360).sideways)
    }

    @Test
    fun `the title never goes under the clock`() {
        assertDp(32.dp, room(411, 260).coverHeight)
        assertDp(32.dp, room(411, 40).coverHeight)
    }
}
