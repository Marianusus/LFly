package org.sonora.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import kotlin.math.abs

/**
 * The song's clock for the lyrics, one step per frame. The player reports its position four
 * times a second, and each report is a few tens of ms off what the frames counted: taking it as
 * is made the fill jump back and forth four times a second. Here a small difference is folded in
 * over [SETTLE_MS] and the clock never runs backwards; a seek (a difference over [SNAP_MS]) jumps.
 * It counts at the song's own speed: counting a song played at 1.5x as if it ran at 1x left the
 * words about a quarter of a second late.
 */
internal class LyricsClock(startMs: Long) {
    private var position = startMs.toDouble()
    private var error = 0.0
    private var lastFrameNanos = 0L

    val positionMs: Long get() = position.toLong()

    /** A report from the player. */
    fun sample(ms: Long) {
        val off = ms - (position + error)
        if (abs(ms - position) > SNAP_MS) jump(ms) else error += off
    }

    fun jump(ms: Long) {
        position = ms.toDouble()
        error = 0.0
    }

    /** Stops counting until the next frame, so a pause is not counted as time played. */
    fun hold() {
        lastFrameNanos = 0L
    }

    /** Moves to the frame at [frameNanos], the song playing at [speed]. */
    fun frame(frameNanos: Long, speed: Float = 1f): Long {
        val dt = if (lastFrameNanos == 0L) 0.0 else ((frameNanos - lastFrameNanos) / 1e6).coerceIn(0.0, MAX_STEP_MS)
        lastFrameNanos = frameNanos
        val played = dt * speed
        val fix = error * (dt / SETTLE_MS).coerceAtMost(1.0)
        val step = (played + fix).coerceAtLeast(0.0)
        position += step
        error -= step - played
        return positionMs
    }

    companion object {
        const val SETTLE_MS = 400.0
        const val SNAP_MS = 600L
        const val MAX_STEP_MS = 100.0
    }
}

/**
 * The live position as state, read where it is needed so only those parts redraw each frame.
 */
@Composable
internal fun rememberLivePosition(authoritativeMs: Long, isPlaying: Boolean, speed: Float = 1f): State<Long> {
    val currentSpeed by rememberUpdatedState(speed)
    val clock = remember { LyricsClock(authoritativeMs) }
    val live = remember { mutableLongStateOf(authoritativeMs) }
    LaunchedEffect(authoritativeMs, isPlaying) {
        if (isPlaying) {
            clock.sample(authoritativeMs)
        } else {
            clock.jump(authoritativeMs)
            live.longValue = authoritativeMs
        }
    }
    LaunchedEffect(isPlaying) {
        clock.hold()
        if (!isPlaying) return@LaunchedEffect
        while (true) withFrameNanos { t -> live.longValue = clock.frame(t, currentSpeed) }
    }
    return live
}

/** A frame-rate playback position from the player's 250 ms reports (see [LyricsClock]). */
@Composable
internal fun rememberLivePositionMs(authoritativeMs: Long, isPlaying: Boolean, speed: Float = 1f): Long =
    rememberLivePosition(authoritativeMs, isPlaying, speed).value
