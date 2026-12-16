package io.github.excusemi.pulsesquared.multiwatch

import android.bluetooth.BluetoothDevice
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.data.repository.Watches
import io.github.excusemi.pulsesquared.plugin.api.ConnectionKind
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.session.ConnectionButton
import io.github.excusemi.pulsesquared.session.ConnectionCause
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.session.currentConnectionCause
import io.github.excusemi.pulsesquared.session.errorCauseOf
import io.github.excusemi.pulsesquared.session.errorShowsSnackbar
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.avmedia.gshockapi.ConnectionSetupState
import org.avmedia.gshockapi.WatchApi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The cause of a connection (the person, or the watch by itself: connection kind 13/14) was read on the
 * library's single-watch link, so a watch got another watch's cause: its plugins heard the wrong connection kind and
 * its error showed (or hid) the wrong snackbar. A is connected by the person, B by the watch: each session, plugin
 * event and snackbar decision uses its own watch's cause, whichever watch is focused.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionCausePerWatchTest {
    private val a = "AA:00:00:00:00:01"
    private val b = "BB:00:00:00:00:02"
    private val devA = mockk<BluetoothDevice> { every { address } returns a }
    private val devB = mockk<BluetoothDevice> { every { address } returns b }
    private val repository = mockk<GShockRepository>(relaxed = true)

    /** A's link: the person pressed its button (kind 1); B's: it connected by itself (kind 14). */
    private val linkA: WatchApi = mockk(relaxed = true) {
        every { connectionSetup } returns ConnectionSetupState(kind = 1, automatic = false, running = false, done = true)
        every { automaticConnect } returns false
    }
    private val linkB: WatchApi = mockk(relaxed = true) {
        every { connectionSetup } returns ConnectionSetupState(kind = 14, automatic = true, running = false, done = true)
        every { automaticConnect } returns true
        every { isAlwaysConnectedConnectionPressed() } returns true
    }

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        OpenedWatch.close()
        KeepConnected.resetForTest(a, b)
        Watches.links = { x -> when (x.uppercase()) { a -> linkA; b -> linkB; else -> null } }
        every { repository.watch(a) } returns linkA
        every { repository.watch(b) } returns linkB
        // The single-watch flags would say "the watch, always connected": never read.
        every { repository.isAlwaysConnectedConnectionPressed() } returns true
        every { repository.isAutoTimeStarted() } returns true
    }

    @After fun tearDown() {
        OpenedWatch.close()
        KeepConnected.resetForTest()
        Watches.reset()
        Dispatchers.resetMain()
    }

    private fun connect(m: SessionManager, dev: BluetoothDevice, address: String) =
        m.onConnecting(dev, address).let { m.onSetupComplete(dev, address); m.onConnected(address = address) }

    @Test fun eachSessionHasItsOwnWatchsCauseWhicheverIsFocused() {
        val m = SessionManager(repository)
        OpenedWatch.open(b)
        val sa = connect(m, devA, a)
        OpenedWatch.open(a)
        val sb = connect(m, devB, b)
        assertEquals(ConnectionCause.USER, sa.state.value.cause)
        assertEquals(ConnectionCause.WATCH, sb.state.value.cause)
        assertEquals(ConnectionButton.NORMAL, sa.button)
        assertEquals(ConnectionButton.ALWAYS_CONNECTED, sb.button)
    }

    @Test fun oneWatchReadsItsOwnLinkToo() {
        val m = SessionManager(repository)
        val sa = connect(m, devA, a)
        assertEquals(ConnectionCause.USER, sa.state.value.cause)
        m.onDisconnected(devA, "Watch Disconnected", address = a)
        val sb = connect(m, devB, b)
        assertEquals(ConnectionCause.WATCH, sb.state.value.cause)
    }

    @Test fun eachWatchsPluginsHearItsOwnConnectionKind() {
        assertEquals(ConnectionKind.USER, PluginHub.kindOf(currentConnectionCause(watch = a)))
        assertEquals(ConnectionKind.WATCH, PluginHub.kindOf(currentConnectionCause(watch = b)))
        // A plugin turned on later hears each connected watch's own kind, not the last one that connected.
        val hub = File("src/main/java/io/github/excusemi/pulsesquared/plugins/").listFiles { f -> f.name.startsWith("PluginHub") }!!.joinToString("\n") { it.readText() }
        assertFalse("one kind for every watch is gone", "lastKind" in hub)
        assertTrue(hub, "WatchEvent.Connected(w, kinds[address.uppercase()] ?: ConnectionKind.USER)" in hub)
    }

    @Test fun eachWatchsErrorDecidesItsOwnSnackbar() {
        // Neither session was ready: the cause is read on its own link now.
        assertTrue("A: the person's connection shows its error", errorShowsSnackbar(errorCauseOf(ConnectionCause.USER, a)))
        assertFalse("B: the watch's own connection ends in the log only", errorShowsSnackbar(errorCauseOf(ConnectionCause.USER, b)))
        // A ready session keeps its cause.
        assertFalse(errorShowsSnackbar(errorCauseOf(ConnectionCause.WATCH, a)))
        // No watch known: no link is read, the person's.
        assertEquals(ConnectionCause.USER, errorCauseOf(ConnectionCause.USER, null))
    }
}
