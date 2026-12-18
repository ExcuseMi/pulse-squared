package io.github.excusemi.pulsesquared.wakeup

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Review 12-18 slice 02 I1: without "Alarms & reminders" the alarm clock throws; the snooze's end is then set as the
 * inexact alarm, so a snooze rings again. With it, the alarm clock as before.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SnoozeWithoutExactAlarmsTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun withoutExactAlarmsTheSnoozeEndIsAnInexactAlarm() {
        val manager = mockk<AlarmManager>(relaxed = true)
        every { manager.setAlarmClock(any(), any()) } throws SecurityException("exact alarms not allowed")
        val at = Instant.now().plusSeconds(540)
        WakeUpRuntime.setSnoozeAlarm(context, at, manager)
        verify { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), any()) }
    }

    @Test fun withExactAlarmsItIsTheAlarmClock() {
        val manager = mockk<AlarmManager>(relaxed = true)
        val at = Instant.now().plusSeconds(540)
        WakeUpRuntime.setSnoozeAlarm(context, at, manager)
        verify { manager.setAlarmClock(any(), any()) }
        verify(exactly = 0) { manager.setAndAllowWhileIdle(any(), any(), any()) }
    }
}
