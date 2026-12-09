package io.github.excusemi.pulsesquared.multiwatch

import android.bluetooth.BluetoothDevice
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.data.repository.Watches
import io.github.excusemi.pulsesquared.session.ConnectionButton
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.session.SessionManager
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.avmedia.gshockapi.WatchApi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * B's session got the focused A's connection button, and B's button press ("RunActions") ran A's actions and
 * reached the plugins as A's press. Each session reads its own watch's button; the press runs for its own watch.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ButtonOfItsOwnWatchTest {
    private val a = "AA:00:00:00:00:01"
    private val b = "BB:00:00:00:00:02"
    private val devA = mockk<BluetoothDevice> { every { address } returns a }
    private val devB = mockk<BluetoothDevice> { every { address } returns b }
    private val repository = mockk<GShockRepository>(relaxed = true)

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

    private fun linkOf(action: Boolean, always: Boolean): WatchApi = mockk(relaxed = true) {
        every { isActionButtonPressed() } returns action
        every { isAlwaysConnectedConnectionPressed() } returns always
    }

    @Test fun eachSessionReadsItsOwnWatchsButtonNotTheFocusedOnes() {
        // The single-watch flags (the focused link) say "always connected"; B's own link says its action button.
        every { repository.isAlwaysConnectedConnectionPressed() } returns true
        every { repository.watch(a) } returns linkOf(action = false, always = true)
        every { repository.watch(b) } returns linkOf(action = true, always = false)
        val m = SessionManager(repository)
        m.onConnecting(devA, a); m.onSetupComplete(devA, a)
        val sa = m.onConnected(address = a)
        OpenedWatch.open(a)
        m.onConnecting(devB, b); m.onSetupComplete(devB, b)
        val sb = m.onConnected(address = b)
        assertEquals(ConnectionButton.ALWAYS_CONNECTED, sa.button)
        assertEquals(ConnectionButton.FROM_ACTION, sb.button)
    }

    @Test fun aRunActionsRequestOfBRunsBsSessionWhileAIsFocused() {
        val m = SessionManager(repository)
        m.onConnecting(devA, a); m.onSetupComplete(devA, a)
        val sa = m.onConnected(address = a)
        m.onConnecting(devB, b); m.onSetupComplete(devB, b)
        val sb = m.onConnected(address = b)
        OpenedWatch.open(a)
        m.onRunActionsRequested(b)
        assertTrue(sb.state.value.isRunningActions)
        assertFalse(sa.state.value.isRunningActions)
    }

    @Test fun theRunActionsAdapterNamesTheWatchItCan() {
        assertEquals("the library's own address first", b, Watches.runActionsWatch("bb:00:00:00:00:02", listOf(a, b), a))
        assertEquals("the only watch with a session", b, Watches.runActionsWatch(null, listOf(b), a))
        assertEquals("several and none sent: the focused one", a, Watches.runActionsWatch(null, listOf(a, b), a))
    }

    @Test fun thePressGoesToThePluginsAsItsOwnWatchs() {
        val action = File("src/main/java/io/github/excusemi/pulsesquared/ActionContainer.kt").readText()
            .substringAfter("inner class PluginButtonAction").substringBefore("inner class SetAlarmAction")
        assertTrue(action, "watchButton.press(actingWatch())" in action && "pluginHub.buttonPressed(actingWatch())" in action)
        val hub = File("src/main/java/io/github/excusemi/pulsesquared/plugins/PluginHub.kt").readText()
        val pressed = hub.substringAfter("fun buttonPressed(address: String?) {").substringBefore("\n    }\n")
        assertFalse(pressed, "CurrentWatch" in pressed)
    }
}
