package org.sonora.android.api

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The endpoints are asked how they are only while somebody listens. */
class ApiHealthIdleTest {
    private var now = 1_000_000L

    /** Its scope is already over, so nothing goes out on the network. */
    private val health = ApiHealthManager(scope = CoroutineScope(Job().apply { cancel() }), clock = { now })

    private fun minutes(n: Int) { now += n * 60_000L }

    @Test
    fun `with nobody listening the endpoints are left in peace`() {
        assertTrue(health.inUse())
        minutes(9)
        assertTrue("a long song is still playing", health.inUse())
        minutes(2)
        assertFalse(health.inUse())
    }

    @Test
    fun `the next song wakes the checks up`() {
        minutes(60)
        assertFalse(health.inUse())
        health.getActiveMirrors(EndpointType.MONOCHROME)
        assertTrue(health.inUse())
    }

    @Test
    fun `an answer to a check is not somebody listening`() {
        minutes(60)
        val endpoint = ApiHealthManager.DEFAULT_ENDPOINTS.first()
        health.recordPing(endpoint, true, 120)
        health.recordPing(endpoint, false, 120)
        assertFalse(health.inUse())
    }
}
