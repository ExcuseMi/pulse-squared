package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.smartalarm.FreeRule
import io.github.excusemi.pulsesquared.smartalarm.Mode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

/**
 * An alarm turned off or moved while its window is open: the window closes and nothing rings at the old time. Alarm
 * 11:00 with its window from 10:30, tomorrow (made-up times). Anything but the person's settings leaves the window open.
 */
@RunWith(RobolectricTestRunner::class)
class WindowClosedTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val zone = ZoneId.systemDefault()
    private val day = LocalDate.now().plusDays(1)
    private val store get() = WakeUpStore(context)
    private var now: Instant = Instant.EPOCH
    private var records = 0
    private lateinit var c: WakeUpController

    private fun at(hm: String): ZonedDateTime = day.atTime(LocalTime.parse(hm)).atZone(zone)
    private fun i(hm: String): Instant = at(hm).toInstant()

    private fun shared(c: WakeUpController?) =
        WakeUpRuntime::class.java.getDeclaredField("shared").apply { isAccessible = true }.set(null, c)

    /** The app's controller on the kept state, with the test's clock; again: a new process. */
    private fun start() {
        val port = object : WakeUpController.Port {
            override fun keepRunning() = Unit
            override fun snoozeAlarm(at: Instant?) = Unit
            override fun backupAlarm(at: Instant?) = Unit
            override fun record(r: WakeUpRecord) { records++ }
            override fun capped(alarm: Instant) = Unit
            override fun missed(alarm: Instant) = Unit
            override fun replan() = Unit
        }
        val kept = store
        c = WakeUpController(port, object : WakeUpController.Memory {
            override fun load() = kept.wake()
            override fun save(w: Wake) = kept.saveWake(w)
        }, { WakeUpMachine(1, watchFirst = true) { WakeUpProof.Sum(3, 4) } }, { now })
        shared(c)
    }

    @Before fun setUp() {
        context.getSharedPreferences("wake_up", Context.MODE_PRIVATE).edit().clear().commit()
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
        start()
    }

    @After fun tearDown() = shared(null)

    private fun alarm(hm: String, id: String = "a", on: Boolean = true, appointment: FirstAppointment? = null) =
        WakeAlarm(id, on = on, time = LocalTime.parse(hm), appointment = appointment, free = FreeRule(Mode.SAME), window = 30)

    private fun replan(hm: String, z: ZoneId = zone) {
        now = i(hm)
        WakeUpRuntime.replan(context, now.atZone(z))
        ShadowLooper.idleMainLooper()
    }

    private fun open(vararg alarms: WakeAlarm) {
        store.saveAlarms(alarms.toList())
        replan("10:35")
        assertEquals(i("11:00"), (c.state.value as WakeState.Early).alarm)
    }

    /** The service's timer at the old time. */
    private fun tick(hm: String): WakeState { now = i(hm); return c.handle(WakeEvent.Tick) }

    @Test fun turnedOffInItsWindowDoesNotRing() {
        open(alarm("11:00"))
        store.saveAlarms(listOf(alarm("11:00", on = false)))
        replan("10:40")
        assertEquals(WakeState.Idle, c.state.value)
        assertEquals(WakeState.Idle, tick("11:00"))
        assertNull("not counted as rung", store.wake().lastFired)
        assertEquals("no morning record", 0, records)
        // On again before its time: the window opens again and it rings.
        store.saveAlarms(listOf(alarm("11:00")))
        replan("10:45")
        assertTrue(tick("11:00") is WakeState.Ringing)
    }

    @Test fun movedLaterRingsAtTheNewTimeOnly() {
        open(alarm("11:00"))
        store.saveAlarms(listOf(alarm("12:00")))
        replan("10:40")
        assertEquals(WakeState.Idle, tick("11:00"))
        replan("11:30")
        assertEquals(i("12:00"), (c.state.value as WakeState.Early).alarm)
        assertTrue(tick("12:00") is WakeState.Ringing)
    }

    @Test fun movedInsideTheOpenWindowOpensItsOwnWindowAtOnce() {
        open(alarm("11:00"))
        val old = c.state.value
        val states = mutableListOf<WakeState>()
        store.saveAlarms(listOf(alarm("11:05")))
        val watching = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch { c.state.collect { states += it } }
        replan("10:40")
        watching.cancel()
        assertEquals("one step, never idle between: the service goes on", listOf(old, WakeState.Early(i("11:05"), phone = false)), states)
        assertTrue(tick("11:01") is WakeState.Early)
        assertTrue(tick("11:05") is WakeState.Ringing)
    }

    @Test fun removedOrOffForTheDayCloses() {
        open(alarm("11:00"))
        store.saveOneOffs(listOf(OneOff(day, "a", null)))
        replan("10:40")
        assertEquals(WakeState.Idle, c.state.value)
        store.saveOneOffs(emptyList())
        replan("10:41")
        assertTrue(c.state.value is WakeState.Early)
        store.saveAlarms(emptyList())
        replan("10:42")
        assertEquals(WakeState.Idle, c.state.value)
    }

    @Test fun aSecondAlarmAtTheSameTimeKeepsTheWindow() {
        open(alarm("11:00"), alarm("11:00", id = "b"))
        store.saveAlarms(listOf(alarm("11:00", on = false), alarm("11:00", id = "b")))
        replan("10:40")
        assertTrue(tick("11:00") is WakeState.Ringing)
    }

    /** 11:00 is an hour before the first appointment; the calendar gives nothing (not loaded), so no alarm is planned that day. */
    @Test fun aCalendarThatFailsToLoadKeepsTheWindowTurnedOffClosesIt() {
        val a = alarm("07:00", appointment = FirstAppointment(60, fallback = false))
        store.saveAlarms(listOf(a))
        store.markPlannedFrom(i("11:00"), PlannedFrom(zone.id, io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner.watchKey(context), "a"))
        now = i("10:35")
        c.handle(WakeEvent.Window(i("11:00")))
        replan("10:40")
        assertTrue(c.state.value is WakeState.Early)
        store.saveAlarms(listOf(a.copy(on = false)))
        replan("10:42")
        assertEquals(WakeState.Idle, c.state.value)
    }

    @Test fun aSkipMarkARestartOrALateTickKeepsTheWindow() {
        open(alarm("11:00"))
        store.saveSkips(listOf(SkipMark(i("11:00"), i("10:36"))))
        replan("10:40")
        assertTrue("a skip mark", c.state.value is WakeState.Early)
        store.saveSkips(emptyList())
        start()
        replan("10:42")
        assertTrue("a restart", c.state.value is WakeState.Early)
        // Turned off, but the planning comes only after the alarm's time: too late to close it.
        store.saveAlarms(listOf(alarm("11:00", on = false)))
        replan("11:01")
        assertTrue(tick("11:01") is WakeState.Ringing)
    }

    @Test fun anotherTimeZoneOrAnUnknownSourceKeepsTheWindow() {
        open(alarm("11:00"))
        val there = ZoneId.ofOffset("UTC", java.time.ZoneOffset.ofTotalSeconds(at("11:00").offset.totalSeconds + 3 * 3600))
        replan("10:40", there)
        assertTrue("another time zone", c.state.value is WakeState.Early)
        context.getSharedPreferences("wake_up", Context.MODE_PRIVATE).edit().remove("planned_from").commit()
        store.saveAlarms(listOf(alarm("12:00")))
        replan("10:42")
        assertTrue("not known what it was planned from", c.state.value is WakeState.Early)
        assertTrue(tick("11:00") is WakeState.Ringing)
    }

    /** Only an open window ahead of its alarm closes: nothing that rings or checks. */
    @Test fun aRingingAlarmIsNotClosed() {
        val m = WakeUpMachine(1) { WakeUpProof.Sum(3, 4) }
        for (s in listOf(WakeState.Ringing(i("11:00"), i("11:00"), WakeUpProof.Sum(3, 4), 1), WakeState.Buzzing(i("11:00"), i("11:00"), true),
            WakeState.Snoozed(i("11:00"), i("11:09"), 1), WakeState.Early(i("11:10")), WakeState.Early(i("11:00"))))
            assertEquals(Wake(s), m.unplanned(Wake(s), i("11:00"), null, i("11:00")).wake)
    }

    /** The running service: the window closed, it stops itself and takes its notification away. */
    @Test fun theServiceStopsWithItsWindow() {
        open(alarm("11:00"))
        val service = Robolectric.buildService(WakeUpService::class.java, Intent(context, WakeUpService::class.java).setAction(WakeUpService.ACTION_SHOW))
            .create().startCommand(0, 1).get()
        ShadowLooper.idleMainLooper()
        assertFalse(shadowOf(service).isStoppedBySelf)
        store.saveAlarms(listOf(alarm("11:00", on = false)))
        replan("10:40")
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertTrue(shadowOf(service).isForegroundStopped)
        assertTrue(shadowOf(service).notificationShouldRemoved)
        service.onDestroy()
    }
}
