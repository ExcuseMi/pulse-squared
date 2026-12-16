package io.github.excusemi.pulsesquared.session

import android.bluetooth.BluetoothDevice
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.log.AppLog
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A delay does not run while the phone sleeps: the link lines say the real time away, from the drop. */
@OptIn(ExperimentalCoroutinesApi::class)
class LinkAwayTimesTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val watch = mockk<BluetoothDevice> { every { address } returns "AA:BB" }
    private var clock = 1_000_000L

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        AppLog.clear()
        AppLog.clearedAt = 0
    }

    @After fun tearDown() = Dispatchers.resetMain()

    private fun session() = Session("s", mockk<GShockRepository>(relaxed = true), watch, clock = { clock }).apply {
        setReady(button = ConnectionButton.ALWAYS_CONNECTED)
    }

    private fun linkLines() = AppLog.recentLines().filter { "Link: " in it }

    @Test fun theReconnectingLineSaysTheRealTimeAway() = runTest(dispatcher) {
        val s = session()
        s.onLinkDropped()
        // The phone slept: 29 s passed while the 5 s timer waited.
        clock += 29_000
        advanceTimeBy(Session.LINK_BAR_AFTER_MS + 1)
        assertTrue(linkLines().toString(), linkLines().single().contains("the watch is away 29.0 s"))
    }

    @Test fun theDisconnectedBarComesAtTheWindowFromTheDrop() = runTest(dispatcher) {
        val s = session()
        s.onLinkDropped()
        clock += Session.RECONNECT_WINDOW_MS + 20_000
        advanceTimeBy(Session.LINK_BAR_AFTER_MS + 1)
        // Past the window by the clock: the bar shows at once, with the real time away.
        assertEquals(LinkState.LOST, s.state.value.link)
        assertTrue(linkLines().toString(), linkLines().last().contains("away ${(Session.RECONNECT_WINDOW_MS + 20_000) / 1000}.0 s"))
    }
}
