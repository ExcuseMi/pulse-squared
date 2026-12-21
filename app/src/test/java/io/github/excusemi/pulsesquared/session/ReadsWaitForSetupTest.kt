package io.github.excusemi.pulsesquared.session

import android.bluetooth.BluetoothDevice
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.avmedia.gshockapi.ConnectionSetupState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * emu476b: a page's read pending when the link came back went out before the connection setup and held it up 20 s
 * (the fake left the reads unanswered). The pages read only once the watch's setup of the link is done.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadsWaitForSetupTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val watch = mockk<BluetoothDevice> { every { address } returns "AA:BB" }
    private var setupDone = false
    private var asked = 0

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun session(setup: (String) -> LinkSetup? = { asked++; LinkSetup({ setupDone }) }) =
        Session("s", mockk<GShockRepository>(relaxed = true), watch, initialWatch = WatchSnapshot(address = "AA:BB"), setupOf = setup).apply {
            setReady(button = ConnectionButton.ALWAYS_CONNECTED)
        }

    @Test fun aReturnReadsOnlyAfterTheSetupOfItsLink() = runTest(dispatcher) {
        setupDone = true
        val s = session()
        s.markSetupComplete()
        assertTrue("the first link set up: reads go", s.state.value.readsReady)

        s.onLinkDropped()
        assertFalse("away", s.state.value.readsReady)
        assertFalse(s.state.value.watchSetUp)

        setupDone = false
        s.onLinkRestored()
        s.markSetupComplete()
        assertEquals(LinkState.UP, s.state.value.link)
        assertFalse("the link is up, its setup runs: no page read yet", s.state.value.readsReady)
        advanceTimeBy(1_000)
        assertFalse(s.state.value.readsReady)

        setupDone = true
        advanceTimeBy(200)
        assertTrue("the setup ended: the reads go", s.state.value.readsReady)
    }

    @Test fun aSetupThatNeverEndsHoldsTheReadsOnlyForItsWait() = runTest(dispatcher) {
        val s = session()
        s.markSetupComplete()
        assertFalse(s.state.value.readsReady)
        advanceTimeBy(Session.SETUP_WAIT_MS - 1_000)
        assertFalse(s.state.value.readsReady)
        advanceTimeBy(1_200)
        assertTrue("the wait ran out: the reads go on", s.state.value.readsReady)
    }

    @Test fun aDropDuringTheSetupWaitKeepsTheReadsHeld() = runTest(dispatcher) {
        val s = session()
        s.markSetupComplete()
        s.onLinkDropped()
        advanceTimeBy(Session.SETUP_WAIT_MS + 1_000)
        assertFalse("the dropped link's wait ended with it", s.state.value.watchSetUp)
        setupDone = true
        s.onLinkRestored()
        assertTrue(s.state.value.readsReady)
    }

    @Test fun noLinkKnownNothingToWaitFor() = runTest(dispatcher) {
        val s = session { null }
        s.markSetupComplete()
        assertTrue(s.state.value.readsReady)
    }

    /** Review of emu476b: the library's own steps ended, on every kind; 47 01 only as an early end, never waited for. */
    @Test fun whenTheSetupOfALinkIsDone() {
        fun st(kind: Int?, automatic: Boolean = false, running: Boolean = false, done: Boolean = false, ended: Boolean = false) =
            ConnectionSetupState(kind, automatic, running, done, ended)
        assertTrue("kind 14, steps ended, no 47 01 yet (it comes 15 to 16 s later): reads go", LinkSetup.done(st(14, automatic = true, ended = true)))
        assertTrue("kind 10, steps ended (no 47 01 on it)", LinkSetup.done(st(10, ended = true)))
        assertTrue("47 01 first", LinkSetup.done(st(14, automatic = true, done = true)))
        assertFalse("kind 14, steps running", LinkSetup.done(st(14, automatic = true, running = true)))
        assertFalse("kind 10 known, setup deferred by a transfer or held for a busy watch: not running, not ended", LinkSetup.done(st(10)))
        assertFalse("kind 0 known, before its setup starts", LinkSetup.done(st(0)))
        assertFalse("no kind yet (the link just came up)", LinkSetup.done(st(null)))
    }
}
