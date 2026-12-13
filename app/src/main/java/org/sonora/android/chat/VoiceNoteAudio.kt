package org.sonora.android.chat

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.sonora.android.playback.PlaybackManager
import java.io.File
import kotlin.math.abs

/**
 * Compact M4A/AAC voice note recorder for chat (up to [MAX_DURATION_MS], <= ~120 KB base64).
 */
class VoiceNoteRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var startedAt: Long = 0L

    val isRecording: Boolean get() = recorder != null

    fun start(): Boolean {
        cancel()
        val file = File(context.cacheDir, "chat_voice_${System.currentTimeMillis()}.m4a")
        val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        return runCatching {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(16_000)
            r.setAudioEncodingBitRate(24_000)
            r.setMaxDuration(MAX_DURATION_MS.toInt())
            r.setOutputFile(file.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            outputFile = file
            startedAt = SystemClock.elapsedRealtime()
            true
        }.onFailure { err ->
            Log.w(TAG, "start failed: ${err.message}")
            runCatching { r.release() }
            runCatching { file.delete() }
        }.getOrDefault(false)
    }

    /** Normalized mic amplitude in 0f..1f for live recording waveform bars. */
    fun amplitude(): Float {
        val r = recorder ?: return 0f
        val raw = runCatching { r.maxAmplitude }.getOrDefault(0)
        return (raw / 18_000f).coerceIn(0.08f, 1f)
    }

    fun elapsedMs(): Long =
        if (recorder == null) 0L else (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)

    /** Stops recording and returns (dataUri, durationMs) or null if too short / failed. */
    fun stopAndEncode(): Pair<String, Long>? {
        val r = recorder ?: return null
        val file = outputFile
        val duration = (SystemClock.elapsedRealtime() - startedAt).coerceIn(0L, MAX_DURATION_MS)
        recorder = null
        outputFile = null
        runCatching { r.stop() }.onFailure { Log.w(TAG, "stop: ${it.message}") }
        runCatching { r.release() }
        if (file == null || !file.exists() || duration < MIN_DURATION_MS) {
            runCatching { file?.delete() }
            return null
        }
        return runCatching {
            val bytes = file.readBytes()
            file.delete()
            if (bytes.isEmpty() || bytes.size > MAX_RAW_BYTES) return null
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            "data:audio/mp4;base64,$b64" to duration
        }.onFailure {
            runCatching { file.delete() }
        }.getOrNull()
    }

    fun cancel() {
        val r = recorder
        val file = outputFile
        recorder = null
        outputFile = null
        if (r != null) {
            runCatching { r.stop() }
            runCatching { r.release() }
        }
        runCatching { file?.delete() }
    }

    companion object {
        private const val TAG = "VoiceNoteRecorder"
        const val MIN_DURATION_MS = 500L
        const val MAX_DURATION_MS = 30_000L
        private const val MAX_RAW_BYTES = 260_000
    }
}

data class VoicePlayState(
    val messageId: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
)

/**
 * Lightweight single-stream playback engine for chat voice notes.
 * Pauses music playback when a voice note starts so the two never overlap.
 */
object VoiceNotePlayer {
    private const val TAG = "VoiceNotePlayer"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var player: MediaPlayer? = null
    private var progressJob: Job? = null
    private var activeId: String? = null

    private val _state = MutableStateFlow(VoicePlayState())
    val state: StateFlow<VoicePlayState> = _state.asStateFlow()

    fun toggle(context: Context, messageId: String, dataUri: String, durationHintMs: Long) {
        val current = player
        if (activeId == messageId && current != null) {
            if (current.isPlaying) {
                runCatching { current.pause() }
                progressJob?.cancel()
                _state.value = _state.value.copy(isPlaying = false, positionMs = runCatching { current.currentPosition.toLong() }.getOrDefault(0L))
            } else {
                pauseMusicIfPlaying(context)
                runCatching { current.start() }
                startTicker(messageId)
                _state.value = _state.value.copy(isPlaying = true)
            }
            return
        }
        stop()
        val file = decodeToCacheFile(context, messageId, dataUri) ?: return
        pauseMusicIfPlaying(context)
        val mp = MediaPlayer()
        runCatching {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(file.absolutePath)
            mp.prepare()
            val realDuration = mp.duration.toLong().takeIf { it > 0L } ?: durationHintMs
            mp.setOnCompletionListener {
                progressJob?.cancel()
                _state.value = VoicePlayState(messageId = null, isPlaying = false, positionMs = 0L, durationMs = 0L)
                runCatching { mp.release() }
                if (player === mp) {
                    player = null
                    activeId = null
                }
            }
            mp.start()
            player = mp
            activeId = messageId
            _state.value = VoicePlayState(messageId = messageId, isPlaying = true, positionMs = 0L, durationMs = realDuration)
            startTicker(messageId)
        }.onFailure { err ->
            Log.w(TAG, "play failed: ${err.message}")
            runCatching { mp.release() }
            stop()
        }
    }

    fun seekTo(messageId: String, fraction: Float) {
        if (activeId != messageId) return
        val mp = player ?: return
        val duration = mp.duration.takeIf { it > 0 } ?: return
        val target = (duration * fraction.coerceIn(0f, 1f)).toInt()
        runCatching { mp.seekTo(target) }
        _state.value = _state.value.copy(positionMs = target.toLong(), durationMs = duration.toLong())
    }

    fun stop() {
        progressJob?.cancel()
        progressJob = null
        player?.let { mp ->
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
        player = null
        activeId = null
        _state.value = VoicePlayState()
    }

    private fun startTicker(messageId: String) {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive && activeId == messageId) {
                val mp = player ?: break
                val playing = runCatching { mp.isPlaying }.getOrDefault(false)
                val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(0L)
                val dur = runCatching { mp.duration.toLong() }.getOrDefault(_state.value.durationMs)
                _state.value = VoicePlayState(messageId, playing, pos, dur.coerceAtLeast(1L))
                if (!playing) break
                delay(60L)
            }
        }
    }

    private fun pauseMusicIfPlaying(context: Context) {
        runCatching {
            val pm = PlaybackManager.getInstance(context.applicationContext)
            if (pm.playbackState.value.isPlaying) pm.pause()
        }
    }

    private fun decodeToCacheFile(context: Context, messageId: String, dataUri: String): File? = runCatching {
        val dir = File(context.cacheDir, "voice_notes").apply { mkdirs() }
        val safeName = messageId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(40)
        val out = File(dir, "$safeName.m4a")
        if (!out.exists() || out.length() == 0L) {
            val payload = dataUri.substringAfter(',')
            val bytes = Base64.decode(payload, Base64.DEFAULT)
            // From someone else: only a small MP4/M4A container reaches the media decoders.
            if (!MediaGuard.isSafeVoice(bytes)) error("not a voice note")
            out.writeBytes(bytes)
        }
        out
    }.onFailure { Log.w(TAG, "decode failed: ${it.message}") }.getOrNull()

    /** Deterministic visual waveform heights (0.22f..1f) derived from the audio payload. */
    fun waveformBars(seed: String, count: Int = 26): List<Float> {
        if (seed.isEmpty()) return List(count) { 0.4f }
        val step = (seed.length / count).coerceAtLeast(1)
        return List(count) { i ->
            val idx = ((i * step) + 17) % seed.length
            val a = seed[idx].code
            val b = seed[(idx + 7) % seed.length].code
            val raw = abs((a * 31 + b * 17 + i * 13) % 100) / 100f
            0.22f + raw * 0.78f
        }
    }

    fun formatDuration(ms: Long): String {
        val totalSec = ((ms + 400L) / 1000L).coerceAtLeast(0L)
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return "$min:${sec.toString().padStart(2, '0')}"
    }
}
