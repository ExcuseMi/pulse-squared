package io.github.excusemi.pulsesquared.session

import android.bluetooth.BluetoothDevice
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Review 12-18 slice 01 M4: a watch whose earlier keyed session closed has an active unkeyed session with its address:
 * its disconnect ends that session (not "already closed, ignored") and releases its own link. Another watch's unkeyed
 * session, or one whose watch is not known yet, is never ended by it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ClosedKeyedSessionTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val a = "AA:00:00:00:00:01"
    private val b = "BB:00:00:00:00:02"
    private val watchA = mockk<BluetoothDevice> { every { address } returns a }
    private val repository = mockk<GShockRepository>(relaxed = true)

    @Before fun setUp() { Dispatchers.setMain(dispatcher); OpenedWatch.close(); KeepConnected.resetForTest() }

    @After fun tearDown() { OpenedWatch.close(); KeepConnected.resetForTest(); Dispatchers.resetMain() }

    private fun closedA(m: SessionManager) {
        val first = m.onConnecting(watchA, a)
        m.onDisconnected(watchA, "init failed", isError = true, address = a)
        assertFalse(first.isActive)
    }

    @Test fun theActiveUnkeyedSessionOfThisWatchEnds() = runTest(dispatcher) {
        val m = SessionManager(repository)
        closedA(m)
        val second = m.onConnecting(null, null)
        second.updateWatch { it.copy(address = a) }
        m.onDisconnected(watchA, "init failed", isError = true, address = a)
        assertFalse("the active session ended", second.isActive)
        verify(exactly = 0) { repository.disconnect() }
        verify(atLeast = 2) { repository.disconnect(a) }
    }

    @Test fun anotherWatchsUnkeyedSessionStays() = runTest(dispatcher) {
        val m = SessionManager(repository)
        closedA(m)
        val other = m.onConnecting(null, null)
        other.updateWatch { it.copy(address = b) }
        m.onDisconnected(watchA, "drop", address = a)
        assertTrue("watch B's session is not A's", other.isActive)
        val unknown = SessionManager(repository).also { closedA(it) }
        val notKnown = unknown.onConnecting(null, null)
        unknown.onDisconnected(watchA, "drop", address = a)
        assertTrue("a session whose watch is not known yet stays", notKnown.isActive)
    }
}
