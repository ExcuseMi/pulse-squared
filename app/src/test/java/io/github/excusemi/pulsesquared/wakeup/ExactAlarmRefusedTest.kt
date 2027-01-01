package io.github.excusemi.pulsesquared.wakeup

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.pairing.RedialAlarm
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime
import io.github.excusemi.pulsesquared.plugins.ExactAlarm
import io.github.excusemi.pulsesquared.routine.live.RoutineAlarm
import io.github.excusemi.pulsesquared.services.EveningCheck
import io.github.excusemi.pulsesquared.sleepleft.SleepLeftRunner
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/**
 * Emulator round 3: Android said that exact alarms are allowed and refused them when they were set. That ended the app;
 * now the alarm is set inexact, and the plan says so.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ExactAlarmRefusedTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val manager = mockk<AlarmManager>(relaxed = true)
    private val port get() = WakeUpRuntime.SchedulerPort(context, manager)
    private val alarm = Instant.now().plusSeconds(7_200)
    private val window = alarm.minusSeconds(1_800)
    private val refusal = SecurityException("needs to hold SCHEDULE_EXACT_ALARM")

    @Before fun allowed() = ShadowAlarmManager.setCanScheduleExactAlarms(true)
    @After fun reset() = ShadowAlarmManager.setCanScheduleExactAlarms(true)

    @Test fun nothingRefusedIsSetExact() {
        assertTrue(port.set(alarm, window, phone = true, exact = true))
        verify { manager.setAlarmClock(any(), any()) }
        verify { manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, window.toEpochMilli(), any()) }
        verify(exactly = 0) { manager.setAndAllowWhileIdle(any(), any(), any()) }
    }

    @Test fun aRefusedWindowIsSetInexactAndTold() {
        every { manager.setExactAndAllowWhileIdle(any(), any(), any<PendingIntent>()) } throws refusal
        assertFalse(port.set(alarm, window, phone = true, exact = true))
        verify { manager.setAlarmClock(any(), any()) }
        verify { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, window.toEpochMilli(), any()) }
    }

    @Test fun aRefusedAlarmAndWindowAreBothSetInexact() {
        every { manager.setAlarmClock(any(), any()) } throws refusal
        every { manager.setExactAndAllowWhileIdle(any(), any(), any<PendingIntent>()) } throws refusal
        assertFalse(port.set(alarm, window, phone = true, exact = true))
        verify { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alarm.toEpochMilli(), any()) }
        verify { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, window.toEpochMilli(), any()) }
    }

    @Test fun anAlarmThatCannotBeSetAtAllDoesNotThrow() {
        every { manager.setAlarmClock(any(), any()) } throws refusal
        every { manager.setAndAllowWhileIdle(any(), any(), any()) } throws IllegalStateException("too many alarms")
        assertFalse(port.set(alarm, window = null, phone = true, exact = true))
    }

    @Test fun triedAgainOnlyJustAfterARestartOrAnUpdate() {
        val span = ExactAgainWorker.SPAN_MS
        val now = 1_800_000_000_000L
        assertTrue("restart", ExactAgainWorker.soon(60_000, now, updated = 0))
        assertTrue("update", ExactAgainWorker.soon(span * 10, now, updated = now - 60_000))
        assertFalse("long after both", ExactAgainWorker.soon(span, now, updated = now - span))
        assertFalse("a clock set back", ExactAgainWorker.soon(span, now, updated = now + 60_000))
    }

    private fun phone(): Context = object : ContextWrapper(context) {
        override fun getSystemService(name: String): Any? = if (name == Context.ALARM_SERVICE) manager else super.getSystemService(name)
    }

    @Test fun theOtherAlarmsAreSetInexactToo() {
        every { manager.canScheduleExactAlarms() } returns true
        every { manager.setExactAndAllowWhileIdle(any(), any(), any<PendingIntent>()) } throws refusal
        val c = phone()
        val at = alarm.toEpochMilli()
        RoutineAlarm.set(c, at)
        RedialAlarm.set(c, "AA:BB:CC:DD:EE:01", at + 1)
        PhoneEventsRuntime.driveStopAlarm(c, at + 2)
        EveningCheck.schedule(c, alarm.plusMillis(3))
        assertFalse(SleepLeftRunner.schedule(c, Instant.ofEpochMilli(at + 4).atZone(ZoneId.systemDefault())))
        for (i in 0L..4L) verify(exactly = 1) { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at + i, any()) }
    }

    @Test fun thePluginsAlarmIsSetInexactToo() {
        every { manager.setExactAndAllowWhileIdle(any(), any(), any<PendingIntent>()) } throws refusal
        ExactAlarm.Android(phone()).set(alarm.toEpochMilli())
        verify { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alarm.toEpochMilli(), any()) }
    }
}
