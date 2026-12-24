package org.sonora.android.api.potoken

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.UnknownHostException

@OptIn(ExperimentalCoroutinesApi::class)
class PoTokenSourceTest {

    private class Generator(val number: Int) : PoTokenGenerator {
        var broken = false
        var closed = 0
        val minted = ArrayList<String>()

        override fun isExpired() = broken
        override suspend fun mint(identifier: String): String {
            delay(20)
            minted += identifier
            return "$number:$identifier"
        }

        override suspend fun close() {
            closed++
        }
    }

    private class Phone(test: TestScope, private val readyIn: Long = 10_000) {
        val made = ArrayList<Generator>()
        var visitors = 0
        var tries = 0

        /** What goes wrong while a generator is made. */
        var failure: Throwable? = null
        private val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(test.testScheduler))
        val source = PoTokenSource(
            scope = scope,
            clock = { test.currentTime },
            visitor = { "visitor${++visitors}" },
            create = {
                tries++
                delay(readyIn)
                failure?.let { throw it }
                Generator(made.size + 1).also { made += it }
            }
        )
    }

    @Test
    fun `a skipped song is no failure and does not start everything over`() = runTest {
        val phone = Phone(this)
        repeat(5) { n ->
            val song = launch { phone.source.tokensFor("song$n") }
            advanceTimeBy(1_000)
            song.cancel()
        }
        advanceTimeBy(6_000)

        assertEquals(PoTokens("visitor1", "1:song9", "1:visitor1"), phone.source.tokensFor("song9"))
        assertEquals(1, phone.tries)
        // The visitor's token comes first, and nothing was minted for the songs that went away.
        assertEquals(listOf("visitor1", "song9"), phone.made.single().minted)
    }

    @Test
    fun `a song waits only so long, and the next one finds the tokens`() = runTest {
        val phone = Phone(this)
        assertNull(phone.source.tokensFor("first"))
        assertEquals(PoTokenSource.WAIT_MS, currentTime)

        advanceTimeBy(10_000)
        val asked = currentTime
        assertNotNull(phone.source.tokensFor("second"))
        assertTrue(currentTime - asked < 100)
        assertEquals(1, phone.tries)
    }

    @Test
    fun `the same song is minted once`() = runTest {
        val phone = Phone(this, readyIn = 500)
        val first = phone.source.tokensFor("song")
        assertEquals(first, phone.source.tokensFor("song"))
        assertEquals(listOf("visitor1", "song"), phone.made.single().minted)
    }

    @Test
    fun `when it keeps failing it is left alone, until another network`() = runTest {
        val phone = Phone(this, readyIn = 100)
        phone.failure = IllegalStateException("BotGuard")
        repeat(5) { assertNull(phone.source.tokensFor("song")) }
        assertEquals(PoTokenSource.MAX_FAILURES, phone.tries)

        phone.failure = null
        advanceTimeBy(PoTokenSource.PAUSE_MS / 2)
        assertNull(phone.source.tokensFor("song"))
        phone.source.onNetworkChanged()
        runCurrent()
        assertNotNull(phone.source.tokensFor("song"))
    }

    @Test
    fun `without a connection the pause is short`() = runTest {
        val phone = Phone(this, readyIn = 100)
        phone.failure = UnknownHostException("www.youtube.com")
        repeat(4) { assertNull(phone.source.tokensFor("song")) }
        assertEquals(PoTokenSource.MAX_FAILURES, phone.tries)

        phone.failure = null
        advanceTimeBy(PoTokenSource.OFFLINE_PAUSE_MS + 1)
        assertNotNull(phone.source.tokensFor("song"))
    }

    @Test
    fun `a generator that broke is closed and replaced`() = runTest {
        val phone = Phone(this, readyIn = 100)
        phone.source.tokensFor("song")
        phone.made.single().broken = true
        assertEquals(PoTokens("visitor2", "2:song", "2:visitor2"), phone.source.tokensFor("song"))
        assertEquals(1, phone.made.first().closed)
    }

    @Test
    fun `only the refused visitor is thrown away`() = runTest {
        val phone = Phone(this, readyIn = 100)
        val refused = phone.source.tokensFor("song")!!
        phone.source.invalidate(refused.visitorData)
        val renewed = phone.source.tokensFor("song")!!
        assertEquals("visitor2", renewed.visitorData)

        // Another song, asked with the same old visitor, says it later: the new one is good.
        phone.source.invalidate(refused.visitorData)
        assertEquals(renewed, phone.source.tokensFor("song"))
        assertEquals(2, phone.tries)
    }
}
