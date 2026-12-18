package io.github.excusemi.pulsesquared.ui.actions

import android.bluetooth.BluetoothDevice
import io.github.excusemi.pulsesquared.AppScreen
import io.github.excusemi.pulsesquared.AppScreenState
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.mainOrScreen
import io.github.excusemi.pulsesquared.session.ConnectionButton
import io.github.excusemi.pulsesquared.session.Session
import io.github.excusemi.pulsesquared.session.SessionManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** After the ring of the watch's find phone button ends, by any path, the app leaves the Find phone screen for good. */
@OptIn(ExperimentalCoroutinesApi::class)
class FindPhoneLeaveTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val watch = mockk<BluetoothDevice> { every { address } returns "AA:BB" }
    private val ended = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun session(button: ConnectionButton): Pair<SessionManager, Session> {
        val m = SessionManager(mockk<GShockRepository>(relaxed = true))
        val s = m.onConnecting(watch)
        s.setReady(button = button)
        return m to s
    }

    /** The screen the app shows (also after a relaunch: it is derived from the session alone). */
    private fun shown(m: SessionManager): AppScreen {
        val state = m.sessionState.value
        return mainOrScreen(AppScreenState.navigationFor(state).screen, state.button)
    }

    @Test fun theRingEndsAndTheScreenLeaves() = runTest(dispatcher) {
        val (m, s) = session(ConnectionButton.FIND)
        assertEquals(AppScreen.FIND_PHONE, shown(m))
        val job = launch(start = CoroutineStart.UNDISPATCHED) { leaveFindPhoneWhenRingEnds(s, ended) }
        assertEquals(AppScreen.FIND_PHONE, shown(m))
        ended.emit(Unit)
        assertEquals(AppScreen.MAIN_NAVIGATION, shown(m))
        assertTrue(job.isCompleted)
    }

    @Test fun aSessionThatClosesFirstStopsWaiting() = runTest(dispatcher) {
        val (m, s) = session(ConnectionButton.FIND)
        val job = launch(start = CoroutineStart.UNDISPATCHED) { leaveFindPhoneWhenRingEnds(s, ended) }
        s.close("Watch Disconnected")
        assertTrue(job.isCompleted)
        assertEquals(AppScreen.INITIAL, shown(m))
    }

    @Test fun onlyTheFindPhoneEntryLeaves() {
        val (m, s) = session(ConnectionButton.ALWAYS_CONNECTED)
        val before = shown(m)
        s.leaveFindPhone()
        assertEquals(before, shown(m))
        val (m2, s2) = session(ConnectionButton.FROM_ACTION)
        s2.leaveFindPhone()
        assertEquals(AppScreen.RUN_ACTIONS, shown(m2))
    }
}
