package io.github.excusemi.pulsesquared.pairing

import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.multiwatch.harness.FakeClock
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.LinkKeeper
import io.github.excusemi.pulsesquared.session.LinkRedial
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Fable review of the reconnect gap: a presence event only told the plan, and a redial already waiting a 4 h gap kept
 * it, so when the event's own connect failed the next try was still hours away. The event now cuts the running wait
 * (and its alarm) to at most 10 min, without a second try beside the event's own.
 */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@Config(sdk = [33])
class RedialPresenceCutTest {
    private val address = "AA:BB:CC:DD:EE:31"
    private val clock = FakeClock()
    private var coordinator: CompanionDeviceCoordinator? = null
    private val min = 60_000L
    private val hour = 60 * min

    @Before fun setUp() {
        KeepConnected.resetForTest(address)
        LinkKeeper.resetForTest()
        clock.install()
        // Bluetooth on: else the redial waits instead of trying.
        val adapter = ApplicationProvider.getApplicationContext<android.content.Context>().getSystemService(android.bluetooth.BluetoothManager::class.java).adapter
        org.robolectric.Shadows.shadowOf(adapter).setState(android.bluetooth.BluetoothAdapter.STATE_ON)
        org.robolectric.Shadows.shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).grantPermissions(android.Manifest.permission.BLUETOOTH_CONNECT)
    }

    @After fun tearDown() {
        coordinator?.coordinatorScope?.cancel()
        clock.uninstall()
        KeepConnected.resetForTest()
        LinkKeeper.resetForTest()
    }

    /** A coordinator on the fake clock whose connects all fail; each connect try's time goes to [tries]. */
    private fun failing(tries: MutableList<Long>): CompanionDeviceCoordinator {
        val repository = mockk<GShockRepository>(relaxed = true)
        every { repository.isConnectedTo(any()) } returns false
        coEvery { repository.waitForConnection(address) } coAnswers { tries += clock.now(); throw IllegalStateException("status 0x93") }
        return CompanionDeviceCoordinator(ApplicationProvider.getApplicationContext(), repository).also {
            it.coordinatorScope = CoroutineScope(SupervisorJob() + clock.dispatcher)
            it.clock = clock::now
            coordinator = it
        }
    }

    /** A plan of a watch unseen for 6 h whose next wait is 4 h (30 min, 1 h and 2 h before it). */
    private fun fourHourPlan(): LinkRedial.Plan = LinkRedial.Plan(clock.now() - 6 * hour, firstTry = 12).also { p ->
        repeat(3) { p.nextWait(clock.now(), present = null, saver = false) }
    }

    @Test fun aPresenceEventDuringAFourHourGapWhoseConnectFailsHasTheNextTryWithinTenMinutes() {
        val tries = mutableListOf<Long>()
        val c = failing(tries)
        val plan = fourHourPlan()
        c.startRedial(address, plan, now = false)
        clock.advance(min)
        assertTrue("a 4 h wait runs: ${(plan.dueAt - clock.now()) / min} min", plan.dueAt - clock.now() > 3 * hour)
        assertTrue(tries.isEmpty())

        val event = clock.now()
        c.onDeviceAppeared(address)
        assertTrue("the wait now ends within 10 min", plan.dueAt in event..event + 10 * min)
        // The event's own connect: its window, every attempt refused.
        clock.advance(3 * min)
        assertTrue("the event connected at once", tries.isNotEmpty() && tries.first() - event < 1000)
        val ofTheEvent = tries.size
        assertTrue("no other try beside the event's window", tries.all { it <= event + 121_000 })

        clock.advance(8 * min)
        val redial = tries.drop(ofTheEvent)
        assertTrue("the redial tried again", redial.isNotEmpty())
        assertTrue("within 10 min of the event: ${(redial.first() - event) / 1000} s", redial.first() - event <= 10 * min)
        assertTrue("not beside the event's window", redial.first() - event > 121_000)
    }

    @Test fun anEventAfterTheAppsOwnReArmIsAnEchoAndCutsNothing() {
        val tries = mutableListOf<Long>()
        val c = failing(tries)
        val plan = fourHourPlan()
        c.startRedial(address, plan, now = false)
        clock.advance(min)
        val due = plan.dueAt
        // The app asked presence again (its try): the event 30 s later is its echo.
        plan.rearmed(clock.now())
        clock.advance(30_000)
        c.onDeviceAppeared(address)
        assertEquals("the wait is not cut", due, plan.dueAt)
        // Still a connect, as before.
        clock.advance(3 * min)
        assertTrue(tries.isNotEmpty())
    }
}
