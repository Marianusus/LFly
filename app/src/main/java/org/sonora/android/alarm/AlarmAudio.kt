package org.sonora.android.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import kotlin.math.roundToInt

private const val TAG = "LFlyAlarm"

private fun audioManager(context: Context) =
    context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

/**
 * The music volume while an alarm plays music: it goes up to the phone's alarm volume and then back
 * to what it was. A change made by hand with the volume keys is respected until the alarm ends.
 *
 * What it was is also written down, so that it is not lost if the process dies in the middle.
 */
internal class AlarmMusicVolume(context: Context) {
    private val audio = audioManager(context)
    private val saved = context.applicationContext.getSharedPreferences("lfly_alarm", Context.MODE_PRIVATE)
    private var asked = -1
    private var before = -1
    private var byHand = false
    private var refused = false

    private fun now() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)

    /** Remembers the volume and starts from [level] of the alarm's. */
    fun begin(level: Float, onHeadphones: Boolean) {
        asked = -1
        byHand = false
        refused = false
        if (!saved.contains(KEY)) saved.edit().putInt(KEY, now()).apply()
        follow(level, onHeadphones)
    }

    fun follow(level: Float, onHeadphones: Boolean) {
        if (byHand || audio.isVolumeFixed) return
        val now = now()
        if (asked >= 0 && now != asked) {
            // Still where it was before asking: the system did not let LFly change it.
            if (now == before) refused = true else byHand = true
            if (byHand) return
        } else {
            refused = false
        }
        val want = (level * target(onHeadphones)).roundToInt().coerceAtLeast(1)
        before = now
        asked = want
        if (want == now) return
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, want, 0) }
            .onFailure { Log.w(TAG, "Music volume: ${it.message}") }
    }

    /**
     * The phone's alarm volume, on the scale of the music, never too low to wake anyone. In
     * headphones it stays moderate: an alarm at full volume is meant for a room, not for an ear.
     */
    private fun target(onHeadphones: Boolean): Float {
        val alarm = audio.getStreamVolume(AudioManager.STREAM_ALARM).toFloat() /
            audio.getStreamMaxVolume(AudioManager.STREAM_ALARM).coerceAtLeast(1)
        return alarm.coerceIn(MIN_LEVEL, if (onHeadphones) MAX_HEADPHONES_LEVEL else 1f) * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    }

    /** Whether music at this volume can be heard: Do Not Disturb can mute it while alarms still ring. */
    fun audible(onHeadphones: Boolean): Boolean =
        now() > 0 && !audio.isStreamMute(AudioManager.STREAM_MUSIC) && (!refused || onHeadphones)

    fun restore() {
        val original = saved.getInt(KEY, -1)
        if (original < 0) return
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, original, 0) }
        saved.edit().remove(KEY).apply()
    }

    private companion object {
        const val KEY = "music_volume"
        const val MIN_LEVEL = 0.3f
        const val MAX_HEADPHONES_LEVEL = 0.6f
    }
}

/** The phone's own alarm sound, repeated, on the alarm volume, with vibration. Needs no network. */
internal class AlarmTone(private val context: Context) {
    private val audio = audioManager(context)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attributes).build()

    @Suppress("DEPRECATION")
    private val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    private var player: MediaPlayer? = null
    private var beeps: ToneGenerator? = null
    private var level = 1f
    private var stopped = false

    /** The alarm volume before it was raised from zero, or -1. */
    private var alarmVolume = -1

    fun start(level: Float) {
        this.level = level
        runCatching { audio.requestAudioFocus(focus) }
        val volume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        if (volume == 0) {
            alarmVolume = volume
            runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, (audio.getStreamMaxVolume(AudioManager.STREAM_ALARM) + 1) / 2, 0) }
        }
        val sounds = listOf(RingtoneManager.TYPE_ALARM, RingtoneManager.TYPE_RINGTONE, RingtoneManager.TYPE_NOTIFICATION).flatMap { type ->
            listOf(
                runCatching { RingtoneManager.getActualDefaultRingtoneUri(context, type) }.getOrNull(),
                RingtoneManager.getDefaultUri(type)
            )
        }.filterNotNull().distinct()
        play(sounds)
        @Suppress("DEPRECATION")
        runCatching { vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 900), 0), attributes) }
    }

    /** The first of [sounds] that plays; without any, beeps made by the phone itself. */
    private fun play(sounds: List<Uri>) {
        sounds.forEachIndexed { index, uri ->
            val next = MediaPlayer()
            try {
                next.setAudioAttributes(attributes)
                next.setDataSource(context, uri)
                next.isLooping = true
                next.setOnErrorListener { failed, what, extra ->
                    Log.w(TAG, "Alarm sound stopped ($what, $extra)")
                    failed.release()
                    if (player === failed) player = null
                    if (!stopped) play(sounds.drop(index + 1))
                    true
                }
                next.prepare()
                player = next
                setLevel(level)
                next.start()
                return
            } catch (e: Exception) {
                Log.w(TAG, "Alarm sound not usable: ${e.message}")
                if (player === next) player = null
                next.release()
            }
        }
        beeps = runCatching {
            ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME).apply { startTone(ToneGenerator.TONE_SUP_RINGTONE) }
        }.onFailure { Log.e(TAG, "No alarm sound at all", it) }.getOrNull()
    }

    fun setLevel(level: Float) {
        this.level = level
        // During a call it is only a reminder in the ear.
        val inCall = audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION
        val heard = if (inCall) minOf(level, 0.15f) else level
        runCatching { player?.setVolume(heard, heard) }
    }

    fun stop() {
        stopped = true
        runCatching { vibrator?.cancel() }
        runCatching { player?.stop() }
        player?.release()
        player = null
        runCatching { beeps?.stopTone() }
        beeps?.release()
        beeps = null
        runCatching { audio.abandonAudioFocusRequest(focus) }
        if (alarmVolume >= 0) runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, alarmVolume, 0) }
    }
}
