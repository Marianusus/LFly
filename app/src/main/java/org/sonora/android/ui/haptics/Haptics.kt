package org.sonora.android.ui.haptics

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/**
 * What a touch means, not how strong it is. Every gesture in LFly plays one of these, so
 * the same action always feels the same and different actions feel different.
 */
enum class Haptic {
    /** A detent: a slider step, a list snapping, a picker moving. */
    Tick,
    /** A plain button. */
    Tap,
    /** Choosing one of several: a tab, a segment, a chip. */
    Select,
    /** Turning something on: favourite, follow, a switch. Rises. */
    ToggleOn,
    /** Turning something off. Falls. */
    ToggleOff,
    /** Next track: a light tap leading into a firm one, forward. */
    SkipNext,
    /** Previous track: the same two beats in reverse. */
    SkipPrevious,
    /** Playback starts: a short swell. */
    Play,
    /** Playback stops: a tap that dies away. */
    Pause,
    /** A sheet or the player opening. */
    Expand,
    /** A sheet or the player closing. */
    Collapse,
    /** A long press that picked something up or opened a menu. */
    LongPress,
    /** Something finished well: sent, saved, added. */
    Confirm,
    /** Something was refused. */
    Reject,
}

/**
 * Plays [Haptic]s. On Android 11+ phones whose motor supports vibration primitives, each one is
 * a short composition of ticks, clicks and swells; elsewhere it falls back to the closest
 * system haptic constant. Respects the system "touch feedback" switch either way.
 */
@Stable
class LFlyHaptics internal constructor(private val view: View) {

    fun play(haptic: Haptic) {
        if (!view.isHapticFeedbackEnabled || !systemTouchFeedbackOn(view.context)) return
        val vibrator = vibrator(view.context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && vibrator != null) {
            val effect = Compositions.effect(vibrator, haptic)
            if (effect != null) {
                vibrate(vibrator, effect)
                return
            }
        }
        view.performHapticFeedback(fallbackConstant(haptic))
    }

    private fun fallbackConstant(haptic: Haptic): Int = when (haptic) {
        Haptic.Tick, Haptic.Select -> HapticFeedbackConstants.CLOCK_TICK
        Haptic.Tap, Haptic.SkipNext, Haptic.SkipPrevious, Haptic.Play, Haptic.Pause ->
            HapticFeedbackConstants.VIRTUAL_KEY
        Haptic.ToggleOn ->
            if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.TOGGLE_ON
            else HapticFeedbackConstants.CONTEXT_CLICK
        Haptic.ToggleOff ->
            if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.TOGGLE_OFF
            else HapticFeedbackConstants.CLOCK_TICK
        Haptic.Expand -> HapticFeedbackConstants.CONTEXT_CLICK
        Haptic.Collapse -> HapticFeedbackConstants.CLOCK_TICK
        Haptic.LongPress -> HapticFeedbackConstants.LONG_PRESS
        Haptic.Confirm ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM
            else HapticFeedbackConstants.VIRTUAL_KEY
        Haptic.Reject ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.REJECT
            else HapticFeedbackConstants.LONG_PRESS
    }

    private companion object {
        fun vibrator(context: Context): Vibrator? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }?.takeIf { it.hasVibrator() }

        /** From Android 13 the touch usage below already honours the switch; before, read it. */
        fun systemTouchFeedbackOn(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ||
                Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0

        fun vibrate(vibrator: Vibrator, effect: VibrationEffect) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(
                    effect,
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
            }
        }
    }
}

/** The compositions, built once per process for the phone's motor and cached. */
@RequiresApi(Build.VERSION_CODES.R)
private object Compositions {
    private class Beat(val primitive: Int, val scale: Float, val delayMs: Int = 0)

    private val cache = HashMap<Haptic, VibrationEffect?>()

    @Synchronized
    fun effect(vibrator: Vibrator, haptic: Haptic): VibrationEffect? =
        cache.getOrPut(haptic) { build(vibrator, haptic) }

    private fun build(vibrator: Vibrator, haptic: Haptic): VibrationEffect? {
        val tick = VibrationEffect.Composition.PRIMITIVE_TICK
        val click = VibrationEffect.Composition.PRIMITIVE_CLICK
        val rise = VibrationEffect.Composition.PRIMITIVE_QUICK_RISE
        val fall = VibrationEffect.Composition.PRIMITIVE_QUICK_FALL
        val thud = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) VibrationEffect.Composition.PRIMITIVE_THUD else click
        if (!vibrator.areAllPrimitivesSupported(tick, click)) return null
        val swells = vibrator.areAllPrimitivesSupported(rise, fall)
        val thuds = thud != click && vibrator.areAllPrimitivesSupported(thud)

        val beats = when (haptic) {
            Haptic.Tick -> listOf(Beat(tick, 0.55f))
            Haptic.Tap -> listOf(Beat(click, 0.55f))
            Haptic.Select -> listOf(Beat(tick, 0.9f))
            Haptic.ToggleOn -> listOf(Beat(tick, 0.5f), Beat(click, 0.85f, 35))
            Haptic.ToggleOff -> listOf(Beat(click, 0.7f), Beat(tick, 0.35f, 35))
            Haptic.SkipNext -> listOf(Beat(tick, 0.45f), Beat(click, 0.8f, 28))
            Haptic.SkipPrevious -> listOf(Beat(click, 0.8f), Beat(tick, 0.45f, 28))
            Haptic.Play ->
                if (swells) listOf(Beat(rise, 0.5f), Beat(click, 0.7f))
                else listOf(Beat(click, 0.75f))
            Haptic.Pause ->
                if (swells) listOf(Beat(click, 0.6f), Beat(fall, 0.35f))
                else listOf(Beat(click, 0.5f))
            Haptic.Expand -> if (swells) listOf(Beat(rise, 0.45f)) else listOf(Beat(tick, 0.7f))
            Haptic.Collapse -> if (swells) listOf(Beat(fall, 0.45f)) else listOf(Beat(tick, 0.5f))
            Haptic.LongPress -> if (thuds) listOf(Beat(thud, 0.7f)) else listOf(Beat(click, 1f))
            Haptic.Confirm -> listOf(Beat(click, 0.6f), Beat(click, 0.95f, 70))
            Haptic.Reject -> listOf(Beat(click, 0.85f), Beat(click, 0.85f, 90))
        }
        val composition = VibrationEffect.startComposition()
        beats.forEach { composition.addPrimitive(it.primitive, it.scale, it.delayMs) }
        return composition.compose()
    }
}

@Composable
fun rememberLFlyHaptics(): LFlyHaptics {
    val view = LocalView.current
    return remember(view) { LFlyHaptics(view) }
}
