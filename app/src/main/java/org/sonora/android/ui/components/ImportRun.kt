package org.sonora.android.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * An import under way and the step it is at. It outlives the window that shows it: turning the phone
 * makes the window again, and an import that belonged to the old one stopped there without a word.
 * Closing the window is what ends it ([clear]).
 */
internal class ImportRun<S : Any>(
    private val idle: S,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    var state: S by mutableStateOf(idle)
        private set
    @Volatile
    private var job: Job? = null

    /** Runs [work], which gets how to tell the step it reaches; a run already going stops. */
    fun start(first: S, work: suspend CoroutineScope.(tell: (S) -> Unit) -> Unit) {
        job?.cancel()
        state = first
        lateinit var mine: Job
        mine = scope.launch(start = CoroutineStart.LAZY) {
            // A step told after "Cancel", or by a run another took over from, is not shown.
            work { step -> if (job === mine && mine.isActive) state = step }
        }
        job = mine
        mine.start()
    }

    /** Stops the run and forgets what it had reached. */
    fun clear() {
        job?.cancel()
        job = null
        state = idle
    }
}
