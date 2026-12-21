package io.github.excusemi.pulsesquared.multiwatch

import android.bluetooth.BluetoothDevice
import io.github.excusemi.pulsesquared.ActionContainer
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.session.Session
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.ui.actions.ActionRunner
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * The session-driven work (connection actions, plugin values, card read) followed the focus. Opening another
 * watch and going back gave A's session again (its actions and reads ran again), and a watch that connected beside the
 * focused one got none of it. Each session now runs it once, for its own watch.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionWorkOncePerWatchTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val a = "AA:00:00:00:00:01"
    private val b = "BB:00:00:00:00:02"
    private val c = "CC:00:00:00:00:03"
    private val devA = mockk<BluetoothDevice> { every { address } returns a }
    private val devB = mockk<BluetoothDevice> { every { address } returns b }
    private val repository = mockk<GShockRepository>(relaxed = true)

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        OpenedWatch.close()
        KeepConnected.resetForTest(a, b)
    }

    @After fun tearDown() {
        OpenedWatch.close()
        KeepConnected.resetForTest()
        Dispatchers.resetMain()
    }

    private fun manager() = SessionManager(repository)

    private fun connect(m: SessionManager, device: BluetoothDevice, name: String): Session {
        m.onConnecting(device, device.address)
        m.onDeviceName(name, device.address)
        m.onDeviceAddress(device.address, device.address)
        m.onSetupComplete(device, device.address)
        return m.onConnected(address = device.address)
    }

    @Test fun eachSessionIsGivenOnceAndAWatchBesideTheFocusedOneIsNotMissed() = runTest(dispatcher) {
        val m = manager()
        val seen = mutableListOf<Session>()
        val job = backgroundScope.launch { m.everySession().collect { seen += it } }
        val sa = connect(m, devA, "GBX-H5600")
        val sb = connect(m, devB, "GBX-H5600")
        // The focus moves to B, to an offline watch (no session), and back to A.
        OpenedWatch.open(b)
        OpenedWatch.open(c)
        OpenedWatch.open(a)
        OpenedWatch.close()
        assertEquals(listOf(sa, sb), seen)
        job.cancel()
    }

    @Test fun theActionsRunOncePerSessionForItsOwnWatchWhateverTheFocusDoes() = runTest(dispatcher) {
        val m = manager()
        val actions = mockk<ActionContainer>(relaxed = true)
        val hub = mockk<PluginHub>(relaxed = true)
        val runner = ActionRunner(mockk(relaxed = true), m, actions, hub, mockk(relaxed = true), repository, mockk(relaxed = true))
        runner.setupActionSubscriptions()
        connect(m, devA, "GBX-H5600")
        // B connects while A is focused: its own work runs, for B.
        connect(m, devB, "GBX-H5600")
        verify(exactly = 1) { hub.onSync(a) }
        verify(exactly = 1) { hub.onSync(b) }
        verify(exactly = 1) { actions.runActionForConnection(any(), a) }
        verify(exactly = 1) { actions.runActionForConnection(any(), b) }
        // Focus moved mid-session (to B, to an offline watch, back to A): nothing runs again.
        OpenedWatch.open(b)
        OpenedWatch.open(c)
        OpenedWatch.open(a)
        verify(exactly = 1) { hub.onSync(a) }
        verify(exactly = 1) { hub.onSync(b) }
        verify(exactly = 1) { actions.runActionForConnection(any(), a) }
        verify(exactly = 1) { actions.runActionForConnection(any(), b) }
    }

    @Test fun aWatchsRunActionsRequestRunsItsOwnActionsOnly() = runTest(dispatcher) {
        val m = manager()
        val actions = mockk<ActionContainer>(relaxed = true)
        val runner = ActionRunner(mockk(relaxed = true), m, actions, mockk(relaxed = true), mockk(relaxed = true), repository, mockk(relaxed = true))
        runner.setupActionSubscriptions()
        connect(m, devA, "GBX-H5600")
        connect(m, devB, "GBX-H5600")
        OpenedWatch.open(a)
        m.onRunActionsRequested(b)
        verify(exactly = 1) { actions.runActionsForActionButton(any(), b, any(), any()) }
        verify(exactly = 0) { actions.runActionsForActionButton(any(), a, any(), any()) }
    }

    @Test fun oneWatchsSessionRunsItOnceAsBefore() = runTest(dispatcher) {
        val m = SessionManager(repository)
        val actions = mockk<ActionContainer>(relaxed = true)
        val hub = mockk<PluginHub>(relaxed = true)
        ActionRunner(mockk(relaxed = true), m, actions, hub, mockk(relaxed = true), repository, mockk(relaxed = true)).setupActionSubscriptions()
        connect(m, devA, "GBX-H5600")
        verify(exactly = 1) { hub.onSync(a) }
        verify(exactly = 1) { actions.runActionForConnection(any(), a) }
        assertEquals(listOf(a), m.sessions.value.keys.toList())
    }
}
