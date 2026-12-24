package org.sonora.android.party

import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.tasks.OnCompleteListener
import com.google.android.gms.tasks.OnFailureListener
import com.google.android.gms.tasks.OnSuccessListener
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonora.android.playback.TestPlayback
import java.util.concurrent.Executor

@OptIn(ExperimentalCoroutinesApi::class)
class PartyManagerTest {
    private val playback = TestPlayback()

    @After
    fun tearDown() = playback.close()

    /** Answers at once, on the caller's thread. */
    private class Answered(private val error: Exception? = null) : Task<Void?>() {
        override fun addOnSuccessListener(l: OnSuccessListener<in Void?>) = apply { if (error == null) l.onSuccess(null) }
        override fun addOnSuccessListener(e: Executor, l: OnSuccessListener<in Void?>) = addOnSuccessListener(l)
        override fun addOnSuccessListener(a: android.app.Activity, l: OnSuccessListener<in Void?>) = addOnSuccessListener(l)
        override fun addOnFailureListener(l: OnFailureListener) = apply { error?.let(l::onFailure) }
        override fun addOnFailureListener(e: Executor, l: OnFailureListener) = addOnFailureListener(l)
        override fun addOnFailureListener(a: android.app.Activity, l: OnFailureListener) = addOnFailureListener(l)
        override fun addOnCompleteListener(l: OnCompleteListener<Void?>) = apply { l.onComplete(this) }
        override fun getException() = error
        override fun getResult(): Void? = null
        override fun <X : Throwable?> getResult(type: Class<X>): Void? = null
        override fun isCanceled() = false
        override fun isComplete() = true
        override fun isSuccessful() = error == null
    }

    /** Google's Nearby Connections, played by the test. */
    private class Nearby {
        val asked = ArrayList<String>()
        var discovery: EndpointDiscoveryCallback? = null
        var connection: ConnectionLifecycleCallback? = null
        var scanRefused: Exception? = null

        val client = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ConnectionsClient::class.java)) { _, method, args ->
            var error: Exception? = null
            when (method.name) {
                "startDiscovery" -> { asked += "scan"; discovery = args[1] as EndpointDiscoveryCallback; error = scanRefused }
                "stopDiscovery" -> { asked += "stop"; discovery = null }
                "requestConnection" -> { asked += "request ${args[1]}"; connection = args[2] as ConnectionLifecycleCallback }
                "acceptConnection" -> asked += "accept ${args[0]}"
                "disconnectFromEndpoint" -> asked += "disconnect ${args[0]}"
                "sendPayload" -> asked += "send ${PartyProtocol.decode((args[1] as Payload).asBytes()!!)!!::class.simpleName}"
            }
            if (method.returnType == Task::class.java) Answered(error) else null
        } as ConnectionsClient

        fun appears(endpoint: String, code: String) =
            discovery!!.onEndpointFound(endpoint, DiscoveredEndpointInfo("x", PartyCode.endpointName(code)))

        fun answers(endpoint: String, status: Int) {
            connection!!.onConnectionInitiated(endpoint, ConnectionInfo("LFly-Party-ABCDEF", "1234", false))
            connection!!.onConnectionResult(endpoint, ConnectionResolution(Status(status, null)))
        }
    }

    private fun TestScope.party(nearby: Nearby): PartyManager {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        return PartyManager(playback.context, nearby.client, playback.manager)
    }

    @Test
    fun `looking for a Party shows the ones nearby, and is not being in one`() = runTest {
        val nearby = Nearby()
        val party = party(nearby)
        party.startDiscovery()
        nearby.appears("host1", "K7M2QX")

        assertTrue(party.state.value.scanning)
        // The screen lists them only to who is in none, and the phone's queue stays the listener's own.
        assertEquals(PartyRole.IDLE, party.state.value.role)
        assertEquals(listOf("K7M2QX"), party.discovered.value.map { it.code })
        assertFalse(playback.manager.partyGuestMode)

        party.join("host1")
        assertTrue(party.state.value.busy)
        assertEquals(PartyRole.IDLE, party.state.value.role)
        nearby.answers("host1", CommonStatusCodes.SUCCESS)
        runCurrent()
        assertEquals(PartyRole.GUEST, party.state.value.role)
        assertFalse(party.state.value.scanning || party.state.value.busy)
        assertTrue(playback.manager.partyGuestMode)
        assertEquals(listOf("scan", "request host1", "accept host1", "stop", "send Hello", "send Ping"), nearby.asked)
        party.leave()
        assertFalse(playback.manager.partyGuestMode)
    }

    @Test
    fun `a host that says no leaves the list there`() = runTest {
        val nearby = Nearby()
        val party = party(nearby)
        party.startDiscovery()
        nearby.appears("host1", "K7M2QX")
        party.join("host1")
        nearby.answers("host1", CommonStatusCodes.ERROR)

        assertEquals(PartyRole.IDLE, party.state.value.role)
        assertFalse(party.state.value.busy)
        assertTrue(party.state.value.error != null && party.state.value.scanning)
        assertEquals(1, party.discovered.value.size)

        party.join("host1")
        nearby.answers("host1", CommonStatusCodes.SUCCESS)
        assertEquals(PartyRole.GUEST, party.state.value.role)
        party.leave()
    }

    @Test
    fun `with the code it is joined as soon as it is found`() = runTest {
        val nearby = Nearby()
        val party = party(nearby)
        assertFalse(party.joinByCode("no"))
        assertTrue(party.joinByCode("k7m2qx"))
        // The listener closes the sheet: it is still looked for.
        party.stopBrowsing()
        advanceTimeBy(5_000)
        nearby.appears("other", "ABCDEF")
        nearby.appears("host1", "K7M2QX")
        runCurrent()
        assertEquals(listOf("scan", "request host1"), nearby.asked)
    }

    @Test
    fun `a code nobody has is told, and the search ends`() = runTest {
        val nearby = Nearby()
        val party = party(nearby)
        party.joinByCode("K7M2QX")
        advanceTimeBy(30_000)
        assertEquals("code_not_found", party.state.value.error)
        assertEquals(PartyRole.IDLE, party.state.value.role)
        assertFalse(party.state.value.scanning)
        assertEquals(listOf("scan", "stop"), nearby.asked)
    }

    @Test
    fun `once stopped, nothing is joined nor told any more`() = runTest {
        val nearby = Nearby()
        val party = party(nearby)
        party.joinByCode("K7M2QX")
        val found = nearby.discovery!!
        party.stopDiscovery()
        found.onEndpointFound("host1", DiscoveredEndpointInfo("x", PartyCode.endpointName("K7M2QX")))
        advanceTimeBy(30_000)
        assertNull(party.state.value.error)
        assertEquals(listOf("scan", "stop"), nearby.asked)
    }

    @Test
    fun `with the sheet closed the search ends`() = runTest {
        val nearby = Nearby()
        val party = party(nearby)
        party.startDiscovery()
        party.stopBrowsing()
        assertFalse(party.state.value.scanning)
        assertEquals(listOf("scan", "stop"), nearby.asked)
    }

    @Test
    fun `a phone that cannot search says so`() = runTest {
        val nearby = Nearby().apply { scanRefused = IllegalStateException("8034: MISSING_PERMISSION") }
        val party = party(nearby)
        party.startDiscovery()
        assertFalse(party.state.value.scanning)
        assertTrue(party.state.value.error != null)
    }
}
