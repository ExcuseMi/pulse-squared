package io.github.excusemi.pulsesquared.multiwatch

import android.bluetooth.BluetoothDevice
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The library's "Error" event of B (its initialization failed) closed the focused session A as an error and
 * let A go. The error now closes B's own session only.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ErrorClosesItsOwnWatchTest {
    private val a = "AA:00:00:00:00:01"
    private val b = "BB:00:00:00:00:02"
    private val devA = mockk<BluetoothDevice> { every { address } returns a }
    private val devB = mockk<BluetoothDevice> { every { address } returns b }

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        OpenedWatch.close()
        KeepConnected.resetForTest(a, b)
    }

    @After fun tearDown() {
        OpenedWatch.close()
        KeepConnected.resetForTest()
        Dispatchers.resetMain()
    }

    @Test fun anErrorOfBEndsBsSessionAndLeavesTheFocusedA() {
        val m = SessionManager(mockk<GShockRepository>(relaxed = true))
        m.onConnecting(devA, a); m.onSetupComplete(devA, a)
        val sa = m.onConnected(address = a)
        OpenedWatch.open(a)
        // B connects and its initialization fails while A is focused.
        val sb = m.onConnecting(devB, b)
        m.onError("init failed", address = b)
        assertFalse(sb.isActive)
        assertTrue((sb.state.value.phase as SessionPhase.Closed).isError)
        assertTrue(sa.isActive)
        assertTrue(m.currentSession.value === sa)
    }

    @Test fun theBridgeAndTheAlarmsPageNameTheirWatch() {
        val bridge = File("src/main/java/io/github/excusemi/pulsesquared/session/SessionEventBridge.kt").readText()
        assertTrue("sessionManager.onError(errorMsg, ProgressEvents.getAddress(\"Error\"))" in bridge)
        val alarms = File("src/main/java/io/github/excusemi/pulsesquared/ui/alarms/AlarmViewModel.kt").readText()
        assertTrue("sessionManager.onError(address = watch, error = it)" in alarms)
    }
}
