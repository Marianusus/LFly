package org.sonora.android.playback

import android.media.AudioManager

internal fun audioVolumeFraction(value: Int, max: Int): Float {
    if (max <= 0) return 0f
    return (value.toFloat() / max.toFloat()).coerceIn(0f, 1f)
}

internal fun audioVolumeIndex(fraction: Float, max: Int): Int {
    if (max <= 0) return 0
    return (fraction.coerceIn(0f, 1f) * max).toInt().coerceIn(0, max)
}

/** The music stream's top volume step, at least 1. */
internal fun musicMaxVolume(manager: AudioManager): Int =
    runCatching { manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }
        .getOrDefault(1)
        .coerceAtLeast(1)

/** The music stream's volume as a fraction of its top step. */
internal fun readMusicVolume(manager: AudioManager): Float {
    val value = runCatching { manager.getStreamVolume(AudioManager.STREAM_MUSIC) }
        .getOrDefault(0)
    return audioVolumeFraction(value, musicMaxVolume(manager))
}

/** Sets the music stream to [fraction] of [max], without the system volume panel. */
internal fun writeMusicVolume(manager: AudioManager, fraction: Float, max: Int) {
    val value = audioVolumeIndex(fraction, max)
    runCatching { manager.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0) }
}
