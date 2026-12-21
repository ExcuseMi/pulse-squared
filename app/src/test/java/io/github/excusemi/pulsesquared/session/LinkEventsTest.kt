package io.github.excusemi.pulsesquared.session

import android.bluetooth.BluetoothDevice
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.log.AppLog
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

/** An always-connected watch is disconnected only when the Watch disconnected bar shows, and connected again once. */
@OptIn(ExperimentalCoroutinesApi::class)
class LinkEventsTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val watch = mockk<BluetoothDevice> { every { address } returns "AA:BB" }
    private var clock = 1_000_000L

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        AppLog.clear()
        AppLog.clearedAt = 0
    }

    @After fun tearDown() = Dispatchers.resetMain()

    private var wall = 1_800_000_000_000L

    private fun session() = Session("s", mockk<GShockRepository>(relaxed = true), watch, clock = { clock }, wall = { wall }).apply {
        setReady(button = ConnectionButton.ALWAYS_CONNECTED)
    }

    private fun away(ms: Long, advance: (Long) -> Unit) { clock += ms; advance(ms) }

    @Test fun aShortDropSaysNothing() = runTest(dispatcher) {
        val s = session()
        val events = mutableListOf<Boolean>()
        val link = LinkEvents { connected, _ -> events += connected }
        val job = launch { link.follow(s.state) }
        s.onLinkDropped()
        away(Session.LINK_BAR_AFTER_MS + 10_000) { advanceTimeBy(it) }
        s.onLinkRestored()
        assertEquals(emptyList<Boolean>(), events)
        job.cancel()
    }

    @Test fun aLongDropIsOneDisconnectThenOneConnectOnReturn() = runTest(dispatcher) {
        val s = session()
        val events = mutableListOf<Boolean>()
        val link = LinkEvents { connected, _ -> events += connected }
        val job = launch { link.follow(s.state) }
        s.onLinkDropped()
        away(Session.RECONNECT_WINDOW_MS + 1_000) { advanceTimeBy(it) }
        assertEquals(LinkState.LOST, s.state.value.link)
        away(60_000) { advanceTimeBy(it) }
        assertEquals(listOf(false), events)
        s.onLinkRestored()
        assertEquals(listOf(false, true), events)
        // A short drop after the return says nothing.
        s.onLinkDropped()
        away(3_000) { advanceTimeBy(it) }
        s.onLinkRestored()
        assertEquals(listOf(false, true), events)
        assertFalse(link.gone)
        job.cancel()
    }

    @Test fun aCloseWhileGoneEndsTheFollowWithTheWatchStillGone() = runTest(dispatcher) {
        val s = session()
        val events = mutableListOf<Boolean>()
        val link = LinkEvents { connected, _ -> events += connected }
        val job = launch { link.follow(s.state) }
        s.onLinkDropped()
        away(Session.RECONNECT_WINDOW_MS + 1_000) { advanceTimeBy(it) }
        s.close()
        assertEquals(true, job.isCompleted)
        // The caller sends no second disconnect: the watch is already gone.
        assertEquals(true, link.gone)
        assertEquals(listOf(false), events)
    }

    @Test fun aLongDropWhileThePhoneSleptIsADisconnectAtTheWindowThenAConnect() = runTest(dispatcher) {
        val s = session()
        val events = mutableListOf<Pair<Boolean, Long?>>()
        val link = LinkEvents { connected, at -> events += connected to at }
        val job = launch { link.follow(s.state) }
        s.onLinkDropped()
        val dropWall = wall
        // The phone slept: 10 min passed by the clocks, the timers did not run.
        clock += 10 * 60_000L; wall += 10 * 60_000L
        s.onLinkRestored()
        assertEquals(listOf(false to dropWall + Session.RECONNECT_WINDOW_MS, true to null), events)
        job.cancel()
    }
}
