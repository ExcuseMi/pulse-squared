package io.github.excusemi.pulsesquared.pairing

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.multiwatch.harness.FakeClock
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.LinkKeeper
import io.github.excusemi.pulsesquared.session.LinkRedial
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * emu481: Android froze the cached app mid-try; the try's delays and the next wait's alarm only ran when something else
 * woke it, and no redial alarm was pending meanwhile. A guard alarm now lies under each try.
 */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@Config(sdk = [33])
class RedialTryGuardTest {
    private val address = "AA:BB:CC:DD:EE:41"
    private val clock = FakeClock()
    private var coordinator: CompanionDeviceCoordinator? = null
    private val min = 60_000L
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    /** Connects running now and the most at once. */
    private var inFlight = 0
    private var mostAtOnce = 0
    private var calls = 0

    @Before fun setUp() {
        KeepConnected.resetForTest(address)
        LinkKeeper.resetForTest()
        clock.install()
        val adapter = context.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter
        shadowOf(adapter).setState(android.bluetooth.BluetoothAdapter.STATE_ON)
        shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.BLUETOOTH_CONNECT)
    }

    @After fun tearDown() {
        coordinator?.coordinatorScope?.cancel()
        RedialAlarm.cancel(context, address)
        RedialAlarm.release(address)
        clock.uninstall()
        KeepConnected.resetForTest()
        LinkKeeper.resetForTest()
    }

    /** Connects that never succeed; the first one waits for [firstEnds] (never completed: a frozen try). */
    private fun coordinator(firstEnds: CompletableDeferred<Unit>): CompanionDeviceCoordinator {
        val repository = mockk<GShockRepository>(relaxed = true)
        every { repository.isConnectedTo(any()) } returns false
        coEvery { repository.waitForConnection(address) } coAnswers {
            calls++
            inFlight++
            mostAtOnce = maxOf(mostAtOnce, inFlight)
            try {
                if (calls == 1) firstEnds.await()
                throw IllegalStateException("status 0x93")
            } finally {
                inFlight--
            }
        }
        return CompanionDeviceCoordinator(context, repository).also {
            it.coordinatorScope = CoroutineScope(SupervisorJob() + clock.dispatcher)
            it.clock = clock::now
            coordinator = it
        }
    }

    private class Alarm(val at: Long, val guard: Boolean)

    private fun alarm(): Alarm? = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms
        .map { it to shadowOf(it.operation).savedIntent }
        .firstOrNull { (_, i) -> i.getStringExtra(RedialAlarm.EXTRA_ADDRESS) == address }
        ?.let { (a, i) -> Alarm(a.triggerAtTime, i.getBooleanExtra(RedialAlarm.EXTRA_GUARD, false)) }

    @Test fun aGuardAlarmIsPendingDuringTheTryAndTheWaitsAlarmReplacesIt() {
        val firstEnds = CompletableDeferred<Unit>()
        val c = coordinator(firstEnds)
        val plan = LinkRedial.Plan(clock.now(), firstTry = 1)
        val start = clock.now()
        c.startRedial(address, plan, now = true)
        clock.advance(1_000)
        assertEquals("the try runs", 1, calls)
        val guard = alarm()
        assertNotNull("an alarm is pending during the try", guard)
        assertTrue(guard!!.guard)
        assertEquals(start + RedialAlarm.TRY_GUARD_MS, guard.at)

        firstEnds.complete(Unit)
        clock.advance(min)
        val wait = alarm()
        assertNotNull(wait)
        assertFalse("the wait's own alarm replaced the guard", wait!!.guard)
        assertEquals(plan.dueAt, wait.at)
        assertTrue(plan.dueAt > clock.now())
    }

    @Test fun aFrozenTryIsRecoveredByItsAlarmWithoutASecondAttemptBesideIt() {
        val firstEnds = CompletableDeferred<Unit>()
        val c = coordinator(firstEnds)
        val plan = LinkRedial.Plan(clock.now(), firstTry = 1)
        c.startRedial(address, plan, now = true)
        clock.advance(1_000)
        assertEquals(1, calls)

        // Frozen: the wall clock moves, no delay runs. The guard wakes the app: the try goes on, guarded again.
        clock.jump(RedialAlarm.TRY_GUARD_MS)
        c.onRedialAlarm(address, guard = true)
        clock.advance(0)
        assertEquals("no second attempt", 1, calls)
        assertTrue(alarm()!!.guard)
        assertEquals(clock.now() + RedialAlarm.TRY_GUARD_MS, alarm()!!.at)

        // Still not ended at the second guard: the redial goes on from its next wait, with its alarm.
        clock.jump(RedialAlarm.TRY_GUARD_MS)
        c.onRedialAlarm(address, guard = true)
        clock.advance(0)
        val wait = alarm()
        assertNotNull(wait)
        assertFalse(wait!!.guard)
        assertTrue("a wait runs", plan.dueAt > clock.now())
        assertEquals(plan.dueAt, wait.at)

        // Its next try joins the stuck attempt (one claim): no connect beside it, and it does not count.
        clock.advance(plan.dueAt - clock.now() + 1_000)
        assertEquals("joined, not doubled", 1, calls)

        // The stuck attempt ends; later tries connect again, one at a time, and the chain of alarms goes on.
        firstEnds.complete(Unit)
        clock.advance(30 * min)
        assertTrue("tried again: $calls", calls > 1)
        assertEquals("never two attempts at once", 1, mostAtOnce)
        assertNotNull("an alarm is still pending", alarm())
    }

    @Test fun anAlarmDuringATryNeitherOverlapsItNorCutsTheNextWait() {
        val firstEnds = CompletableDeferred<Unit>()
        val c = coordinator(firstEnds)
        val plan = LinkRedial.Plan(clock.now(), firstTry = 1)
        c.startRedial(address, plan, now = true)
        clock.advance(1_000)
        // An ordinary alarm (or the guard) during the try: no poke, so no try at once after it.
        c.onRedialAlarm(address)
        clock.advance(0)
        assertEquals(1, calls)
        firstEnds.complete(Unit)
        clock.advance(LinkRedial.WINDOW_MS + 5_000)
        val afterTry = calls
        val due = plan.dueAt
        assertTrue("a wait runs", due > clock.now() + 30_000)
        clock.advance(due - clock.now() - 1_000)
        assertEquals("the wait is not cut short", afterTry, calls)
        clock.advance(5_000)
        assertTrue("the next try at its time", calls > afterTry)
        assertEquals(1, mostAtOnce)
    }

    /** A plan of a watch unseen for 6 h whose next wait is 4 h. */
    private fun fourHourPlan(): LinkRedial.Plan = LinkRedial.Plan(clock.now() - 6 * 60 * min, firstTry = 12).also { p ->
        repeat(3) { p.nextWait(clock.now(), present = null, saver = false) }
    }

    @Test fun aRedialForgottenDuringItsWaitLeavesNoPlanForAPresenceEventToArm() {
        val c = coordinator(CompletableDeferred<Unit>().also { it.complete(Unit) })
        c.startRedial(address, fourHourPlan(), now = false)
        clock.advance(min)
        assertNotNull(alarm())
        c.forget(address, "was removed")
        clock.advance(1_000)
        assertEquals(null, alarm())
        c.onPresenceAppeared(address)
        assertEquals("no alarm for a redial that ended", null, alarm())
    }

    @Test fun aStrayAlarmDoesNotRedialAWatchLetGoSinceItsDrop() {
        val c = coordinator(CompletableDeferred<Unit>().also { it.complete(Unit) })
        LinkKeeper.intendedDisconnect(address)
        clock.advance(5_000)
        c.onRedialAlarm(address)
        clock.advance(10 * min)
        assertEquals("no try", 0, calls)
        assertEquals(null, alarm())
    }

    @Test fun anOlderLoopsTryStillEndingIsNoTryOfTheNewLoop() {
        val firstEnds = CompletableDeferred<Unit>()
        val c = coordinator(firstEnds)
        c.startRedial(address, LinkRedial.Plan(clock.now(), firstTry = 1), now = true)
        clock.advance(1_000)
        assertEquals(1, calls)
        // A new loop replaces it while the old try still runs (it is not cancellable).
        val plan2 = LinkRedial.Plan(clock.now(), firstTry = 1)
        c.startRedial(address, plan2, now = false)
        clock.advance(1_000)
        val wait = alarm()!!
        assertFalse(wait.guard)
        assertEquals(plan2.dueAt, wait.at)
        // Its wait's alarm pokes the new loop: a try (joining the old attempt), not a guard strike on the old try.
        c.onRedialAlarm(address)
        clock.advance(1_000)
        assertEquals("joined, not doubled", 1, calls)
        assertEquals("a try that only joined does not count", 1, plan2.n)
        assertTrue("the next try is planned", plan2.dueAt > clock.now())
        assertEquals(plan2.dueAt, alarm()!!.at)
        firstEnds.complete(Unit)
        clock.advance(min)
        assertEquals(1, mostAtOnce)
    }

    /** 12-25: a try that met a running attempt was said "not connected in 30 s" 2 ms later, and the back-off stepped. */
    @Test fun aTryThatJoinsARunningAttemptIsNoFailedTryAndTheNextOneIsPlanned() {
        val firstEnds = CompletableDeferred<Unit>()
        val c = coordinator(firstEnds)
        // A presence event's attempt runs.
        c.connectNow(address)
        clock.advance(1_000)
        assertEquals(1, calls)
        // Down 4 h: the tries are far apart.
        val plan = LinkRedial.Plan(clock.now() - 4 * 60 * min, firstTry = 5)
        val expected = LinkRedial.Plan(plan.droppedAt, firstTry = 5).nextWait(clock.now(), present = null, saver = false)
        io.github.excusemi.pulsesquared.log.AppLog.clear()
        c.startRedial(address, plan, now = true)
        clock.advance(1_000)
        assertEquals("no attempt beside it", 1, calls)
        assertEquals("not counted", 5, plan.n)
        val lines = io.github.excusemi.pulsesquared.log.AppLog.recentLines()
        assertTrue(lines.toString(), lines.none { "not connected in" in it })
        assertTrue(lines.toString(), lines.any { "an attempt was already running, this try does not count" in it })
        // The next try is planned with its alarm, after the wait this try had.
        assertEquals(expected, plan.dueAt - clock.now() + 1_000)
        assertEquals(plan.dueAt, alarm()!!.at)
        assertFalse(alarm()!!.guard)
        // The running attempt fails; the redial tries by itself at its time, and that try counts.
        firstEnds.complete(Unit)
        clock.advance(3 * min)
        val before = calls
        clock.advance(plan.dueAt - clock.now() + 1_000)
        assertTrue("its own try", calls > before)
        assertEquals(6, plan.n)
        assertEquals(1, mostAtOnce)
    }

    @Test fun anOrdinaryAlarmEarlyInATryIsNoStrikeAndKeepsTheGuard() {
        val firstEnds = CompletableDeferred<Unit>()
        val c = coordinator(firstEnds)
        val start = clock.now()
        c.startRedial(address, LinkRedial.Plan(clock.now(), firstTry = 1), now = true)
        clock.advance(5_000)
        c.onRedialAlarm(address)
        clock.advance(0)
        val guard = alarm()!!
        assertTrue(guard.guard)
        assertEquals("the guard is not re-armed", start + RedialAlarm.TRY_GUARD_MS, guard.at)
        // A guard alarm at its time is a strike: re-armed from now.
        clock.jump(RedialAlarm.TRY_GUARD_MS)
        c.onRedialAlarm(address, guard = true)
        clock.advance(0)
        assertEquals(clock.now() + RedialAlarm.TRY_GUARD_MS, alarm()!!.at)
        firstEnds.complete(Unit)
    }

    /** The wake lock the redial took last (one per watch); null: it was let go or never taken. */
    private fun awake(): Boolean = org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock()?.isHeld == true

    @Test fun theWakeLockGoesWhenTheTryFailedAndNotBeforeTheNextAlarmIsSet() {
        val firstEnds = CompletableDeferred<Unit>()
        val c = coordinator(firstEnds)
        val plan = LinkRedial.Plan(clock.now(), firstTry = 1)
        c.startRedial(address, plan, now = true)
        clock.advance(1_000)
        assertTrue("held during the try", awake())
        // The wait's own alarm goes off during the try: the same lock, nothing left over after the try.
        RedialAlarmReceiver().onReceive(context, RedialAlarm.intent(context, address))
        assertTrue(awake())
        firstEnds.complete(Unit)
        clock.advance(LinkRedial.WINDOW_MS + 5_000)
        assertTrue("a wait runs", plan.dueAt > clock.now())
        assertEquals("its alarm wakes the phone", plan.dueAt, alarm()!!.at)
        assertFalse("nothing keeps the phone awake in the wait", awake())
        // The next try holds it again.
        clock.advance(plan.dueAt - clock.now() + 100)
        assertTrue(calls > 1)
        assertTrue(awake())
    }

    /** Android's wake lock that tells when it is let go. */
    @org.robolectric.annotation.Implements(android.os.PowerManager.WakeLock::class)
    class ToldWakeLock : org.robolectric.shadows.ShadowPowerManager.ShadowWakeLock() {
        @org.robolectric.annotation.Implementation
        override fun release(flags: Int) {
            onRelease?.invoke()
            super.release(flags)
        }
        companion object { var onRelease: (() -> Unit)? = null }
    }

    /** Let go before the wait's alarm is set, the phone could sleep with only the guard's alarm ahead of it. */
    @Test @Config(shadows = [ToldWakeLock::class])
    fun theWaitsAlarmIsSetWhenTheWakeLockGoes() {
        val plan = LinkRedial.Plan(clock.now(), firstTry = 1)
        val firstEnds = CompletableDeferred<Unit>()
        val c = coordinator(firstEnds)
        // At each release: the alarm pending then, and when the wait ends.
        val released = mutableListOf<Pair<Alarm?, Long>>()
        ToldWakeLock.onRelease = { released += alarm() to plan.dueAt }
        try {
            c.startRedial(address, plan, now = true)
            clock.advance(1_000)
            assertTrue(awake())
            assertEquals("not during the try", 0, released.size)
            firstEnds.complete(Unit)
            clock.advance(LinkRedial.WINDOW_MS + 5_000)
        } finally {
            ToldWakeLock.onRelease = null
        }
        assertEquals(1, released.size)
        val (alarm, due) = released.single()
        assertTrue("a wait was planned", due > 0)
        assertNotNull("an alarm is set", alarm)
        assertEquals("the wait's own", due, alarm!!.at)
        assertFalse("not the guard under the try", alarm.guard)
    }

    @Test fun theWakeLockStaysWhileAnotherTriggersAttemptRuns() {
        val firstEnds = CompletableDeferred<Unit>()
        val c = coordinator(firstEnds)
        c.connectNow(address)
        clock.advance(1_000)
        c.startRedial(address, LinkRedial.Plan(clock.now(), firstTry = 1), now = true)
        clock.advance(1_000)
        assertEquals("joined", 1, calls)
        assertTrue("only its time ends it", awake())
        firstEnds.complete(Unit)
    }

    @Test fun theWakeLockGoesAtOnceForAWaitWithoutATry() {
        val adapter = context.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter
        shadowOf(adapter).setState(android.bluetooth.BluetoothAdapter.STATE_OFF)
        val c = coordinator(CompletableDeferred<Unit>().also { it.complete(Unit) })
        RedialAlarm.hold(context, address)
        assertTrue(awake())
        c.startRedial(address, LinkRedial.Plan(clock.now(), firstTry = 1), now = true)
        clock.advance(100)
        assertEquals("Bluetooth is off: no try", 0, calls)
        assertNotNull("the next look has its alarm", alarm())
        assertFalse(awake())
    }

    @Test fun aRedialThatEndsWithAConnectionLeavesTheWakeLockToItsTime() {
        var up = false
        val repository = mockk<GShockRepository>(relaxed = true)
        every { repository.isConnectedTo(any()) } answers { up }
        coEvery { repository.waitForConnection(address) } coAnswers { up = true }
        val c = CompanionDeviceCoordinator(context, repository).also {
            it.coordinatorScope = CoroutineScope(SupervisorJob() + clock.dispatcher)
            it.clock = clock::now
            coordinator = it
        }
        c.startRedial(address, LinkRedial.Plan(clock.now(), firstTry = 1), now = true)
        clock.advance(1_000)
        assertTrue(up)
        assertEquals("the redial ended", null, alarm())
        assertTrue("the first read after it goes on under the lock", awake())
    }
}
