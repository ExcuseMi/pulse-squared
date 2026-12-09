package io.github.excusemi.pulsesquared.session

import android.bluetooth.BluetoothDevice
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Several watches connected at once: one session per watch, the screens on the focused one. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionMapTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val a = "AA:00:00:00:00:01"
    private val b = "BB:00:00:00:00:02"
    private val watchA = mockk<BluetoothDevice> { every { address } returns a }
    private val watchB = mockk<BluetoothDevice> { every { address } returns b }
    private val repository = mockk<GShockRepository>(relaxed = true)

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        OpenedWatch.close()
        KeepConnected.resetForTest(a, b) // both always connected
    }

    @After fun tearDown() {
        OpenedWatch.close()
        KeepConnected.resetForTest()
        Dispatchers.resetMain()
    }

    private fun manager() = SessionManager(repository)

    /** The library's events of one watch's connection, as the event bridge hands them over. */
    private fun connect(m: SessionManager, device: BluetoothDevice, name: String): Session {
        m.onConnecting(device, device.address)
        m.onDeviceName(name, device.address)
        m.onDeviceAddress(device.address, device.address)
        m.onSetupComplete(device, device.address)
        return m.onConnected(address = device.address).also { it.setReady(button = ConnectionButton.ALWAYS_CONNECTED) }
    }

    @Test fun oneWatchIsTheFocusedSessionAsBefore() = runTest(dispatcher) {
        val m = manager()
        val s = connect(m, watchA, "GBX-H5600")
        assertSame(s, m.currentSession.value)
        assertSame(s, m.activeSession)
        assertEquals("GBX-H5600", m.sessionState.value.watch.name)
        assertEquals(a, m.connectedAddress())
        assertEquals(listOf(a), m.activeAddresses())
    }

    @Test fun aSecondWatchGetsItsOwnSessionAndTheFocusStays() = runTest(dispatcher) {
        val m = manager()
        val sa = connect(m, watchA, "GBX-H5600")
        val sb = connect(m, watchB, "GW-B5600")
        assertNotSame(sa, sb)
        assertTrue(sa.isActive && sb.isActive)
        assertSame("the screens stay on the first watch", sa, m.currentSession.value)
        assertEquals("GBX-H5600", m.sessionState.value.watch.name)
        assertEquals("GW-B5600", m.sessions.value.getValue(b).state.value.watch.name)
        assertEquals(setOf(a, b), m.activeAddresses().toSet())
        verify(exactly = 0) { repository.disconnect() }
        verify(exactly = 0) { repository.teardownConnection(any()) }
    }

    @Test fun oneWatchDroppingLeavesTheOtherConnected() = runTest(dispatcher) {
        val m = manager()
        val sa = connect(m, watchA, "GBX-H5600")
        val sb = connect(m, watchB, "GW-B5600")
        KeepConnected.resetForTest(a) // B without Keep connected: its drop ends its session
        m.onDisconnected(watchB, "Watch Disconnected", address = b)
        assertFalse(sb.isActive)
        assertTrue(sa.isActive)
        assertEquals(LinkState.UP, sa.state.value.link)
        assertSame(sa, m.currentSession.value)
    }

    @Test fun aKeptWatchReconnectsWhileTheOtherStays() = runTest(dispatcher) {
        val m = manager()
        val sa = connect(m, watchA, "GBX-H5600")
        val sb = connect(m, watchB, "GBX-H5600")
        m.onDisconnected(watchA, "Watch Disconnected", address = a)
        assertEquals(LinkState.RECONNECTING, sa.state.value.link)
        assertEquals(LinkState.UP, sb.state.value.link)
        advanceTimeBy(60_000)
        m.onConnecting(watchA, a)
        m.onSetupComplete(watchA, a)
        assertEquals(LinkState.UP, sa.state.value.link)
        assertSame("the same visit goes on", sa, m.sessions.value[a])
        assertTrue(sb.isActive)
    }

    @Test fun openingAWatchFocusesItWithoutDisconnectingTheOther() = runTest(dispatcher) {
        val m = manager()
        val sa = connect(m, watchA, "GBX-H5600")
        val sb = connect(m, watchB, "GW-B5600")
        OpenedWatch.open(b)
        assertSame(sb, m.currentSession.value)
        assertEquals("GW-B5600", m.sessionState.value.watch.name)
        assertTrue(sa.isActive)
        verify(exactly = 0) { repository.disconnect(any<String>()) }
        OpenedWatch.open(a)
        assertSame(sa, m.currentSession.value)
    }

    @Test fun anOpenedWatchWithoutASessionShowsNothingConnected() = runTest(dispatcher) {
        val m = manager()
        connect(m, watchA, "GBX-H5600")
        OpenedWatch.open("CC:00:00:00:00:03")
        assertEquals(SessionPhase.Disconnected, m.sessionState.value.phase)
        OpenedWatch.close()
        assertEquals("GBX-H5600", m.sessionState.value.watch.name)
    }

    @Test fun lettingOneWatchGoEndsOnlyItsSession() = runTest(dispatcher) {
        val m = manager()
        val sa = connect(m, watchA, "GBX-H5600")
        val sb = connect(m, watchB, "GW-B5600")
        m.letGo(b, "Another watch chosen")
        assertFalse(sb.isActive)
        assertTrue(sa.isActive)
        verify { repository.disconnect(b) }
        verify(exactly = 0) { repository.disconnect() }
    }

    @Test fun whenTheFocusedWatchEndsTheOtherConnectedOneIsFocused() = runTest(dispatcher) {
        val m = manager()
        val sa = connect(m, watchA, "GBX-H5600")
        val sb = connect(m, watchB, "GW-B5600")
        m.onDisconnected(watchA, "Watch disconnected", isError = true, address = a)
        assertFalse(sa.isActive)
        assertSame(sb, m.currentSession.value)
        verify { repository.disconnect(a) }
    }

    @Test fun anApiErrorOfOneWatchDuringItsConnectLeavesTheOtherAlone() = runTest(dispatcher) {
        val m = manager()
        val sa = connect(m, watchA, "GBX-H5600")
        val sb = m.onConnecting(watchB, b)
        m.onApiError("Connection error", b)
        assertFalse(sb.isActive)
        assertTrue(sa.isActive)
        m.onApiError("Failed write", a) // Ready: just a failed operation
        assertTrue(sa.isActive)
    }

    @Test fun oneWatchHasItsOwnSessionAndItsDropWaitsForIt() = runTest(dispatcher) {
        val m = SessionManager(repository)
        val sa = connect(m, watchA, "GBX-H5600")
        assertEquals(setOf(a), m.sessions.value.keys)
        assertSame(sa, m.currentSession.value)
        m.onDisconnected(watchA, "Watch Disconnected", address = a)
        assertEquals(LinkState.RECONNECTING, sa.state.value.link)
    }

    @Test fun aSyncWatchsVisitIsNotFocusedUnlessOpened() = runTest(dispatcher) {
        WatchRoles.resetForTest()
        WatchRoles.nameOf = { if (it.uppercase() == b) "CASIO GW-B5600" else "CASIO GBX-H5600" }
        try {
            val m = manager()
            val sb = connect(m, watchB, "GW-B5600")
            assertEquals("a visit alone shows nothing connected", SessionPhase.Disconnected, m.sessionState.value.phase)
            val sa = connect(m, watchA, "GBX-H5600")
            assertSame(sa, m.currentSession.value)
            OpenedWatch.open(b)
            assertSame(sb, m.currentSession.value)
        } finally {
            WatchRoles.resetForTest()
        }
    }
}
