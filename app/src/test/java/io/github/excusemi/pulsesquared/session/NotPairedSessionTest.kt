package io.github.excusemi.pulsesquared.session

import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.pairing.AssociatedTwice
import io.github.excusemi.pulsesquared.ui.devices.removedShortId
import io.github.excusemi.pulsesquared.watch.RemovedWatchData
import io.mockk.mockk
import io.mockk.verify
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * emu479b: a watch removed (or its bond refused) got a session 20 s later from a connect retry that started before:
 * settings writes, a step read, and its card back. A watch that is not associated gets no session; the bond is not
 * asked for (review: the library ran unbonded links before Android 14, an associated unbonded watch must connect).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NotPairedSessionTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val gone = "C4:BC:6A:92:8F:86"
    private val kept = "AA:00:00:00:00:01"
    private val repository = mockk<GShockRepository>(relaxed = true)
    private val state0 = WatchPaired.state

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher); OpenedWatch.close(); KeepConnected.resetForTest()
        WatchPaired.state = { a -> when (a) { gone -> WatchPaired.State.NOT_ASSOCIATED; else -> WatchPaired.State.PAIRED } }
    }

    @After fun tearDown() { WatchPaired.state = state0; OpenedWatch.close(); KeepConnected.resetForTest(); Dispatchers.resetMain() }

    @Test fun aWatchThatIsNotAssociatedGetsNoSessionAndIsLetGo() = runTest(dispatcher) {
        val m = SessionManager(repository)
        assertFalse("its connection gives no active session", m.onConnecting(null, gone).isActive)
        assertFalse(m.onConnected(address = gone).isActive)
        m.onSetupComplete(null, gone)
        assertTrue("no active session of it", gone !in m.activeAddresses())
        verify(atLeast = 1) { repository.disconnect(gone) }
        // Another watch is not touched.
        assertTrue(m.onConnecting(null, kept).isActive)
        verify(exactly = 0) { repository.disconnect(kept) }
    }

    @Test fun anActiveSessionEndsWhenItsWatchIsNoLongerPaired() = runTest(dispatcher) {
        var paired = WatchPaired.State.PAIRED
        WatchPaired.state = { paired }
        val m = SessionManager(repository)
        val s = m.onConnecting(null, kept)
        assertTrue(s.isActive)
        paired = WatchPaired.State.NOT_BONDED
        m.onSetupComplete(null, kept)
        assertTrue("no bond: still its session", s.isActive)
        paired = WatchPaired.State.NOT_ASSOCIATED
        m.onSetupComplete(null, kept)
        assertFalse("its association is gone: the session ends", s.isActive)
    }

    @Test fun aBondBeingMadeOrNotKnownRefusesNothing() {
        WatchPaired.state = { WatchPaired.State.NOT_BONDED }
        assertEquals("no bond refuses nothing", null, WatchPaired.refusal(kept))
        WatchPaired.state = { WatchPaired.State.BONDING }
        assertEquals(null, WatchPaired.refusal(kept))
        WatchPaired.state = { WatchPaired.State.UNKNOWN }
        assertEquals(null, WatchPaired.refusal(kept))
        WatchPaired.state = { error("no Bluetooth") }
        assertEquals("a failing check refuses nothing", null, WatchPaired.refusal(kept))
    }

    /** The connect retries stop for a removed watch, and each attempt asks whether it is still paired. */
    @Test fun theRetriesStopForAWatchThatIsGone() {
        val text = File("src/main/java/io/github/excusemi/pulsesquared/pairing/CompanionDeviceCoordinator.kt").readText()
        assertTrue(Regex("""fun forget\(address: String, why: String\)[\s\S]{0,400}redials\.remove\(a\)[\s\S]{0,200}RedialAlarm\.cancel""").containsMatchIn(text))
        assertTrue(Regex("""stopGen\(normalizedAddress\) != stop[\s\S]{0,700}WatchPaired\.State\.NOT_ASSOCIATED""").containsMatchIn(text))
        assertFalse("tries never wait for a bond", "NOT_BONDED" in text || "BONDING" in text)
        assertTrue("a request after a removal never joins the window from before it",
            Regex("""running == null \|\| running == stop[\s\S]{0,1200}delay\(CONNECTION_RETRY_DELAY_MS\)""").containsMatchIn(text))
        val vm = File("src/main/java/io/github/excusemi/pulsesquared/ui/devices/DevicesViewModel.kt").readText()
        assertTrue("a removal (and a bond not made) stops them, once the association is gone",
            Regex("""api\.disassociate\(context, address\)[\s\S]{0,700}companionDeviceCoordinator\.forget\(address""").containsMatchIn(vm))
        assertFalse("never before the removal", Regex("""companionDeviceCoordinator\.forget\([\s\S]{0,1500}api\.disassociate\(context, address\)""").containsMatchIn(vm))
    }

    /** "Add a watch" offered a watch the app had already: the chooser's second association goes, a new watch keeps its one. */
    @Test fun aSecondAssociationOfAKnownWatchIsUndone() {
        val before = mapOf(3 to "C4:BC:6A:92:8F:86", 4 to "AA:00:00:00:00:01")
        assertEquals(listOf(7), AssociatedTwice.extraIds("c4:bc:6a:92:8f:86", before, before + (7 to "C4:BC:6A:92:8F:86")))
        assertEquals("a new watch", emptyList<Int>(), AssociatedTwice.extraIds("BB:00:00:00:00:09", before, before + (8 to "BB:00:00:00:00:09")))
        assertEquals("nothing new", emptyList<Int>(), AssociatedTwice.extraIds("C4:BC:6A:92:8F:86", before, before))
        assertEquals("the older one went during the chooser: the new one is its only association", emptyList<Int>(),
            AssociatedTwice.extraIds("C4:BC:6A:92:8F:86", before, mapOf(4 to "AA:00:00:00:00:01", 7 to "C4:BC:6A:92:8F:86")))
    }

    /** The Removed watches list names a watch without a name by its last two bytes, never its full address. */
    @Test fun aRemovedWatchWithoutANameShowsItsLastTwoBytes() {
        assertEquals("..8F:86", removedShortId(RemovedWatchData.Entry("gshock-c4bc6a928f86", "", "C4:BC:6A:92:8F:86", null, null)))
        assertEquals("..8F:86", removedShortId(RemovedWatchData.Entry("gshock-c4bc6a928f86", "", null, null, null)))
    }
}
