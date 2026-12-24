package org.sonora.android.api.lyrics

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** A song whose lyrics could not be looked up properly, [attempt] times after the first. */
internal class MissedLyrics(
    val trackId: String,
    /** Nobody answered; else some source did, and had nothing. */
    val silent: Boolean,
    val attempt: Int,
) {
    /**
     * Suspends until asking again makes sense: the phone has moved to another network, or, when
     * nobody answered, some time has passed (more each time). Only while the song plays.
     */
    suspend fun untilWorthAsking(network: StateFlow<Long?>, playing: Flow<Boolean>) {
        val then = network.value
        val pause = PAUSES_MS.getOrNull(attempt).takeIf { silent }
        if (pause == null) {
            network.first { it != null && it != then }
        } else {
            withTimeoutOrNull(pause) { network.first { it != null && it != then } }
            network.first { it != null }
        }
        playing.first { it }
    }

    companion object {
        internal val PAUSES_MS = listOf(15_000L, 30_000L, 60_000L, 120_000L, 300_000L)
    }
}
