package org.sonora.android.ui.mix

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.sonora.android.api.Track
import org.sonora.android.data.MusicRepository
import org.sonora.android.data.Playlist
import org.sonora.android.playback.PlaybackManager
import org.sonora.android.playback.PreviewState
import org.sonora.android.playback.TransitionPreview
import org.sonora.android.playback.automix.AutomixAnalyzer
import org.sonora.android.playback.automix.AutomixPlanner
import org.sonora.android.playback.automix.BeatGrid
import org.sonora.android.playback.automix.EnergyProfile
import org.sonora.android.playback.automix.Loudness
import org.sonora.android.playback.automix.MixAnalysisProgress
import org.sonora.android.playback.automix.MixOrder
import org.sonora.android.playback.automix.MixPreset
import org.sonora.android.playback.automix.MixRecipe
import org.sonora.android.playback.automix.MixTrackInfo
import org.sonora.android.playback.automix.MixTransition
import org.sonora.android.playback.automix.PlanFixes
import org.sonora.android.playback.automix.PlaylistMix
import org.sonora.android.playback.automix.TransitionCurves
import org.sonora.android.playback.automix.EffectCurve
import org.sonora.android.playback.automix.JogwheelCurve
import org.sonora.android.playback.automix.LoopCurve
import org.sonora.android.playback.automix.TransitionStyle
import org.sonora.android.playback.automix.Waveform


/** One song of the editor: its stretch next to the transition and what is known about it. */
class EditorSide internal constructor(
    val track: Track,
    val waveform: Waveform?,
    val info: MixTrackInfo,
    internal val grid: BeatGrid?,
    internal val energy: EnergyProfile?,
    internal val loudness: Double?
)

/**
 * A whole song, analysed after the editor opens so the transition can go anywhere in it: the
 * waveform comes first (once the audio is read), the beats a few seconds later. [done] is false
 * while it is still being read or tracked.
 */
class FullSong internal constructor(
    val waveform: Waveform?,
    internal val grid: BeatGrid?,
    internal val energy: EnergyProfile?,
    val done: Boolean,
)

/** The editor's two whole songs, as far as they are analysed. */
data class EditorFull(val outgoing: FullSong? = null, val incoming: FullSong? = null)

/** What the editor needs about a transition, once both songs are analysed. */
class TransitionEditorData(
    val playlistId: String,
    val outgoing: EditorSide,
    val incoming: EditorSide,
    val saved: MixTransition
) {
    /** True when the two tempos are close enough for the beats to be matched. */
    val beatmatchPossible: Boolean
        get() {
            val a = outgoing.grid?.bpm ?: return false
            val b = incoming.grid?.bpm ?: return false
            return kotlin.math.abs(a / b - 1.0) <= AutomixPlanner.MAX_STRETCH &&
                (outgoing.grid.confidence >= AutomixPlanner.MIN_CONFIDENCE) &&
                (incoming.grid.confidence >= AutomixPlanner.MIN_CONFIDENCE)
        }
}

/** Where a transition lands with the editor's choices: what the waveforms show and the preview plays. */
data class EditorPlan(
    val exitMs: Long,
    val entryMs: Long,
    val mixMs: Long,
    val bars: Int,
    val beatMatched: Boolean,
    val incomingRate: Float,
    /** The ingredients that will play: the listener's, or what AUTO picked for these songs. */
    val recipe: MixRecipe?,
    /** What AUTO picks here, to show next to "Auto". */
    val autoPreset: MixPreset?,
    /** Bar lines the outgoing and incoming regions can be dragged to. */
    val exitChoicesMs: List<Long>,
    val entryChoicesMs: List<Long>,
    /** The beats this plan is laid on (the whole song's when the listener moved that side). */
    val grids: PlanGrids? = null,
)

/** The two songs' beats a plan is laid on, for the preview to line them up the same way. */
class PlanGrids internal constructor(internal val outgoing: BeatGrid?, internal val incoming: BeatGrid?)

/**
 * The listener's side of Spotify-style playlist mixing: turning Mix on, analysing the songs so each
 * transition can show tempo and key, the transition editor with its preview, and Smart Reorder.
 */
class PlaylistMixModel internal constructor(
    private val scope: CoroutineScope,
    private val repository: MusicRepository,
    private val playback: PlaybackManager
) {
    private companion object {
        const val TAG = "PlaylistMix"

        /** Transitions without beat matching fall back to Spotify's length for them. */
        const val UNMATCHED_MS = 5_000L
    }

    val mixes: StateFlow<Map<String, PlaylistMix>> = repository.playlistMixes

    private val _info = MutableStateFlow<Map<String, MixTrackInfo>>(emptyMap())

    /** Tempo and key of the songs analysed so far, by track id. */
    val trackInfo: StateFlow<Map<String, MixTrackInfo>> = _info.asStateFlow()

    /** The analysis runs in the player, so it goes on when this screen is gone. */
    val progress: StateFlow<MixAnalysisProgress?> = playback.playlistAnalysis

    private val _editor = MutableStateFlow<TransitionEditorData?>(null)

    /** The transition being edited, once its songs are analysed. */
    val editor: StateFlow<TransitionEditorData?> = _editor.asStateFlow()

    /** The editor's analysis: a newer open or a close cancels it, so a slow one never shows a stale pair. */
    private var editorJob: kotlinx.coroutines.Job? = null

    private val _editorLoading = MutableStateFlow(false)
    val editorLoading: StateFlow<Boolean> = _editorLoading.asStateFlow()

    val preview: StateFlow<PreviewState?> get() = playback.previewState

    private val _editorFull = MutableStateFlow(EditorFull())

    /** The editor's whole songs, filled in while the editor is open. */
    val editorFull: StateFlow<EditorFull> = _editorFull.asStateFlow()

    init {
        scope.launch { playback.analysedTracks.collect { refreshInfo(listOf(it)) } }
    }

    fun isMixed(playlistId: String): Boolean = repository.playlistMix(playlistId).enabled

    fun setMixed(playlist: Playlist, enabled: Boolean) {
        repository.setPlaylistMixEnabled(playlist.id, enabled)
        if (enabled) analyze(playlist) else if (progress.value?.playlistId == playlist.id) playback.stopPlaylistAnalysis()
    }

    /** Loads what is already known about [playlist]'s songs and, when it is mixed, analyses the rest. */
    fun open(playlist: Playlist) {
        refreshInfo(playlist.tracks.map { it.id })
        if (isMixed(playlist.id)) analyze(playlist)
    }

    fun transition(playlistId: String, from: Track, to: Track): MixTransition =
        repository.playlistMix(playlistId).transition(from.id, to.id)

    /** Analyses what the playlist's transitions still need, in the background; songs done before are skipped. */
    fun analyze(playlist: Playlist) = playback.analyzePlaylist(playlist.id, playlist.tracks)

    /** A long playlist's analyses are hundreds of files: reading them must not hold the screen up. */
    private fun refreshInfo(trackIds: List<String>) {
        scope.launch(Dispatchers.IO) {
            val found = trackIds.associateWith { infoOf(it) }.filterValues { it.bpm != null || it.key != null }
            if (found.isNotEmpty()) _info.update { it + found }
        }
    }

    private fun infoOf(track: Track): MixTrackInfo = infoOf(track.id)

    private fun infoOf(trackId: String): MixTrackInfo {
        val head = playback.mixAnalysis(trackId, AutomixAnalyzer.Part.HEAD)
        val tail = playback.mixAnalysis(trackId, AutomixAnalyzer.Part.TAIL)
        return MixTrackInfo(
            headBpm = head?.grid?.bpm,
            tailBpm = tail?.grid?.bpm,
            key = head?.key ?: tail?.key
        )
    }

    // ── Editor ──────────────────────────────────────────────────────────────

    /** Opens the editor on the transition after the song at [index]; it shows once both ends are analysed. */
    fun openEditor(playlist: Playlist, index: Int) {
        val from = playlist.tracks.getOrNull(index) ?: return
        val to = playlist.tracks.getOrNull(index + 1) ?: return
        editorJob?.cancel()
        _editor.value = null
        _editorFull.value = EditorFull()
        _editorLoading.value = true
        editorJob = scope.launch {
            val tail = savedAnalysis(from, AutomixAnalyzer.Part.TAIL)
                ?: runCatching { playback.analyzeForMix(from, AutomixAnalyzer.Part.TAIL) }.getOrNull()
            val head = savedAnalysis(to, AutomixAnalyzer.Part.HEAD)
                ?: runCatching { playback.analyzeForMix(to, AutomixAnalyzer.Part.HEAD) }.getOrNull()
            // runCatching swallows a cancel: stop here when a newer open or a close came meanwhile.
            kotlinx.coroutines.yield()
            refreshInfo(listOf(from.id, to.id))
            val (outgoing, incoming) = withContext(Dispatchers.IO) { infoOf(from) to infoOf(to) }
            _editor.value = TransitionEditorData(
                playlistId = playlist.id,
                outgoing = EditorSide(from, tail?.waveform, outgoing, tail?.grid, tail?.energy, tail?.loudness),
                incoming = EditorSide(to, head?.waveform, incoming, head?.grid, head?.energy, head?.loudness),
                saved = repository.playlistMix(playlist.id).transition(from.id, to.id)
            )
            _editorLoading.value = false
            // Then each whole song, the outgoing one first: its waveform shows as soon as it is read.
            analyzeWhole(from) { song -> _editorFull.update { it.copy(outgoing = song) } }
            analyzeWhole(to) { song -> _editorFull.update { it.copy(incoming = song) } }
        }
    }

    /** What was found before about this stretch of [track]; it may be read from a file. */
    private suspend fun savedAnalysis(track: Track, part: AutomixAnalyzer.Part) =
        withContext(Dispatchers.IO) { playback.mixAnalysis(track.id, part) }

    private suspend fun analyzeWhole(track: Track, publish: (FullSong) -> Unit) {
        val part = AutomixAnalyzer.Part.FULL
        savedAnalysis(track, part)?.let {
            publish(FullSong(it.waveform, it.grid, it.energy, done = true))
            return
        }
        publish(FullSong(null, null, null, done = false))
        val result = runCatching {
            playback.analyzeForMix(track, part) { wave -> publish(FullSong(wave, null, null, done = false)) }
        }.getOrNull()
        kotlinx.coroutines.yield()
        publish(FullSong(result?.waveform, result?.grid, result?.energy, done = true))
    }

    fun closeEditor() {
        editorJob?.cancel()
        editorJob = null
        stopPreview()
        _editor.value = null
        _editorFull.value = EditorFull()
        _editorLoading.value = false
    }

    fun save(data: TransitionEditorData, transition: MixTransition) {
        repository.setMixTransition(data.playlistId, data.outgoing.track.id, data.incoming.track.id, transition)
    }

    /** Where [transition] lands between the two songs, as the player will play it. */
    fun plan(data: TransitionEditorData, transition: MixTransition, full: EditorFull = EditorFull()): EditorPlan? {
        val out = data.outgoing
        val inc = data.incoming
        // As the player does: a side the listener moved is laid on the whole song's beats.
        val outWhole = full.outgoing?.grid
        val inWhole = full.incoming?.grid
        val outGrid = transition.exitMs?.let { outWhole } ?: out.grid
        val inGrid = transition.entryMs?.let { inWhole } ?: inc.grid
        val outEnergy = transition.exitMs?.let { full.outgoing?.energy } ?: out.energy
        val inEnergy = transition.entryMs?.let { full.incoming?.energy } ?: inc.energy
        val duration = out.track.durationMs
        val barMs = outGrid?.let { 4 * it.beatSeconds * 1_000 }

        if (transition.beatmatch && data.beatmatchPossible && outGrid != null && inGrid != null) {
            val fixes = PlanFixes(transition.bars, transition.exitMs?.div(1_000.0), transition.entryMs?.div(1_000.0))
            val plan = AutomixPlanner.plan(outGrid, duration, inGrid, outEnergy, inEnergy, fixes)
            if (plan != null) {
                val calm = outEnergy?.isCalm == true || inEnergy?.isCalm == true
                val auto = TransitionCurves.resolve(
                    repository.automixStyle.value, true, calm, plan.landsRise,
                    TransitionCurves.pairSeed(out.track.id, inc.track.id)
                )
                val mixSeconds = plan.mixMs / 1_000.0
                return EditorPlan(
                    exitMs = plan.exitMs,
                    entryMs = plan.entryMs,
                    mixMs = plan.mixMs,
                    bars = plan.mixBars,
                    beatMatched = true,
                    incomingRate = plan.incomingRate,
                    recipe = transition.recipe ?: auto.recipe,
                    autoPreset = presetOf(auto),
                    // Anywhere in the song once it is all analysed; until then, near its end or start.
                    exitChoicesMs = AutomixPlanner.exitChoices(outWhole ?: outGrid, duration, mixSeconds).map { (it * 1_000).toLong() },
                    entryChoicesMs = AutomixPlanner.entryChoices(inWhole ?: inGrid, plan.mixBeats).map { (it * 1_000).toLong() },
                    grids = PlanGrids(outGrid, inGrid),
                )
            }
        }

        // Off the beat: the chosen bars at the outgoing tempo when it is known, else Spotify's five seconds.
        val bars = transition.bars ?: 4
        val mixMs = barMs?.let { (bars * it).toLong() } ?: UNMATCHED_MS
        if (duration <= mixMs) return null
        val exit = (transition.exitMs ?: (duration - mixMs)).coerceIn(0L, duration - mixMs)
        val calm = outEnergy?.isCalm == true || inEnergy?.isCalm == true
        val auto = TransitionCurves.resolve(repository.automixStyle.value, false, calm)
        val outWave = full.outgoing?.waveform ?: out.waveform
        val inWave = full.incoming?.waveform ?: inc.waveform
        return EditorPlan(
            exitMs = exit,
            entryMs = transition.entryMs ?: 0L,
            mixMs = mixMs,
            bars = bars,
            beatMatched = false,
            incomingRate = 1f,
            recipe = transition.recipe?.takeIf { !it.needsBeatMatch || !transition.beatmatch } ?: auto.recipe,
            autoPreset = presetOf(auto),
            exitChoicesMs = outWave?.let { wave -> stepsMs(wave.startSeconds, duration / 1_000.0 - mixMs / 1_000.0, barMs) }
                ?: emptyList(),
            entryChoicesMs = inWave?.let { wave -> stepsMs(0.0, wave.endSeconds - mixMs / 1_000.0, barMs) }
                ?: emptyList(),
            grids = PlanGrids(outGrid, inGrid),
        )
    }

    private var previewJob: kotlinx.coroutines.Job? = null
    private val _previewPreparing = MutableStateFlow(false)

    /** True while the preview's two streams are being found, before it plays. */
    val previewPreparing: StateFlow<Boolean> = _previewPreparing.asStateFlow()

    /**
     * Plays [plan] between the editor's two songs. Finding the streams can take seconds: a stop or a
     * close meanwhile cancels it, so a preview never starts after the editor is gone.
     */
    fun preview(data: TransitionEditorData, plan: EditorPlan) {
        val recipe = plan.recipe ?: return
        previewJob?.cancel()
        _previewPreparing.value = true
        previewJob = scope.launch {
            val outSource = playback.mixSourceFor(data.outgoing.track)
            val inSource = playback.mixSourceFor(data.incoming.track)
            _previewPreparing.value = false
            if (outSource == null || inSource == null) return@launch
            kotlinx.coroutines.yield()
            playback.previewTransition(
                TransitionPreview.Request(
                    outgoingSource = outSource,
                    incomingSource = inSource,
                    outgoingGrid = plan.grids?.outgoing ?: data.outgoing.grid,
                    incomingGrid = plan.grids?.incoming ?: data.incoming.grid,
                    exitMs = plan.exitMs,
                    entryMs = plan.entryMs,
                    mixMs = plan.mixMs,
                    incomingRate = plan.incomingRate,
                    recipe = recipe,
                    outgoingGainDb = Loudness.matchGainDb(data.outgoing.loudness, data.incoming.loudness),
                    beatMatched = plan.beatMatched
                )
            )
        }
    }

    fun stopPreview() {
        previewJob?.cancel()
        previewJob = null
        _previewPreparing.value = false
        playback.stopTransitionPreview()
    }

    // ── Smart Reorder ───────────────────────────────────────────────────────

    /** The order Smart Reorder suggests for [playlist], or null when too little is known to suggest one. */
    fun suggestOrder(playlist: Playlist): List<Track>? {
        val infos = playlist.tracks.map { track -> _info.value[track.id]?.takeIf { it.bpm != null } }
        if (infos.count { it != null } < 3) return null
        val order = MixOrder.suggest(infos)
        if (order == playlist.tracks.indices.toList()) return null
        return order.map { playlist.tracks[it] }
    }

    /** True when every song of [playlist] has been analysed at least at one end. */
    fun knowsAll(playlist: Playlist): Boolean = playlist.tracks.all { _info.value[it.id]?.bpm != null }

    fun applyOrder(playlist: Playlist, tracks: List<Track>) {
        repository.savePlaylist(playlist.copy(tracks = tracks, updatedAt = System.currentTimeMillis()))
    }

    /** The preset AUTO's choice is built on; an effect AUTO adds on top does not make it another one. */
    private fun presetOf(style: TransitionStyle): MixPreset? {
        val base = style.recipe.copy(effect = EffectCurve.NONE, jogwheel = JogwheelCurve.NONE, loop = LoopCurve.NONE)
        return MixPreset.entries.firstOrNull { it.recipe == base }
    }

    private fun stepsMs(from: Double, to: Double, barMs: Double?): List<Long> {
        val step = (barMs ?: 2_000.0) / 1_000.0
        if (to <= from) return emptyList()
        return generateSequence(from) { it + step }.takeWhile { it <= to }.map { (it * 1_000).toLong() }.toList()
    }
}
