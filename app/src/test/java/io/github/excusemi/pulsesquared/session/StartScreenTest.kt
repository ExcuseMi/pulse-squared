package io.github.excusemi.pulsesquared.session

import android.bluetooth.BluetoothDevice
import io.github.excusemi.pulsesquared.AppScreen
import io.github.excusemi.pulsesquared.AppScreenState
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.plugins.ui.PluginScreenState
import io.github.excusemi.pulsesquared.utils.AppForeground
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** Two paired watches, the app opened from its icon: the pages of [last], the one opened last, show and stay. */
@OptIn(ExperimentalCoroutinesApi::class)
class StartScreenTest {
    private val last = "AA:00:00:00:00:01"
    private val other = "BB:00:00:00:00:02"
    private val listener = OpenedWatch.listener
    private val supported = OpenedWatch.supported
    private lateinit var sessions: SessionManager
    private lateinit var screen: AppScreenState

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        WatchRoles.resetForTest(last to WatchRoles.Role.ALWAYS_CONNECTED, other to WatchRoles.Role.ALWAYS_CONNECTED)
        KeepConnected.resetForTest(last, other)
        WatchList.hide(); OpenOnConnect.cancelWaiting(); OpenedWatch.close()
        OpenedWatch.supported = { true }
        OpenedWatch.paired = { listOf(last, other) }
        OpenedWatch.last = { last }
        sessions = SessionManager(mockk<GShockRepository>(relaxed = true))
        AppForeground.activityStarted()
    }

    @After fun tearDown() {
        screen.scope.cancel()
        AppForeground.activityStopped()
        WatchList.hide(); OpenedWatch.close()
        OpenedWatch.listener = listener; OpenedWatch.supported = supported
        OpenedWatch.paired = { emptyList() }; OpenedWatch.last = { null }
        KeepConnected.resetForTest(); WatchRoles.resetForTest()
        Dispatchers.resetMain()
    }

    private fun start() {
        OpenedWatch.openAtStart()
        screen = AppScreenState(sessions, PluginScreenState(), mockk(relaxed = true))
    }

    private fun connect(address: String, cause: ConnectionCause): Session {
        val device = mockk<BluetoothDevice> { every { this@mockk.address } returns address }
        val s = sessions.onConnecting(device)
        s.updateWatch { it.copy(address = address) }
        s.setReady(button = ConnectionButton.ALWAYS_CONNECTED, cause = cause)
        return s
    }

    private fun shows(address: String) {
        assertEquals(AppScreen.MAIN_NAVIGATION, screen.state.value.screen)
        assertEquals(address, OpenedWatch.address.value)
    }

    @Test fun anotherWatchThatConnectsFirstDoesNotTakeTheScreen() {
        start()
        shows(last)
        connect(other, ConnectionCause.WATCH)
        shows(last)
        val own = connect(last, ConnectionCause.WATCH)
        shows(last)
        // Away again: still its pages, not the watch list.
        own.close("Watch disconnected")
        shows(last)
    }

    @Test fun anotherWatchConnectedBeforeTheAppOpenedDoesNotTakeTheScreen() {
        connect(other, ConnectionCause.USER)
        start()
        shows(last)
    }

    /** A watch that only visits: its visit changes nothing on the screen. */
    @Test fun aVisitDoesNotTakeTheScreen() {
        WatchRoles.resetForTest(last to WatchRoles.Role.ALWAYS_CONNECTED, other to WatchRoles.Role.SYNC_WHEN_NEARBY)
        start()
        connect(other, ConnectionCause.USER)
        shows(last)
    }

    /** The connect button of the other watch, pressed while the start's watch is away: its pages open, as before. */
    @Test fun aWatchThePersonConnectsOpensWhileTheStartsWatchIsAway() {
        start()
        connect(other, ConnectionCause.USER)
        shows(other)
    }
}
