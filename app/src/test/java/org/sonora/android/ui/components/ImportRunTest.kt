package org.sonora.android.ui.components

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ImportRunTest {
    @Test
    fun `the steps of an import are shown until its end`() = runTest {
        val run = ImportRun("idle", backgroundScope)
        val songs = CompletableDeferred<Unit>()
        run.start("reading") { tell ->
            tell("1 of 2")
            songs.await()
            tell("done")
        }
        runCurrent()
        assertEquals("1 of 2", run.state)
        songs.complete(Unit)
        runCurrent()
        assertEquals("done", run.state)
        run.clear()
        assertEquals("idle", run.state)
    }

    @Test
    fun `what a cancelled import still says is not shown`() = runTest {
        val run = ImportRun("idle", backgroundScope)
        val answer = CompletableDeferred<Unit>()
        var saved = false
        run.start("reading") { tell ->
            // The song being asked for arrives after "Cancel".
            withContext(NonCancellable) { answer.await() }
            tell("1 of 2")
            kotlinx.coroutines.yield()
            saved = true
        }
        runCurrent()
        run.clear()
        answer.complete(Unit)
        runCurrent()
        assertEquals("idle", run.state)
        assertFalse(saved)
    }

    @Test
    fun `a second import takes the place of the first`() = runTest {
        val run = ImportRun("idle", backgroundScope)
        val first = CompletableDeferred<Unit>()
        run.start("first") { tell ->
            withContext(NonCancellable) { first.await() }
            tell("first done")
        }
        run.start("second") { tell -> tell("second done") }
        runCurrent()
        first.complete(Unit)
        runCurrent()
        assertEquals("second done", run.state)
    }
}
