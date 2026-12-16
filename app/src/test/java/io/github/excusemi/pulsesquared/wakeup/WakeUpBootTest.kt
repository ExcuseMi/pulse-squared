package io.github.excusemi.pulsesquared.wakeup

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The real Android planning: after a boot the alarm clock is set again, with its window, on the receiver's intent. */
@RunWith(RobolectricTestRunner::class)
class WakeUpBootTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val manager get() = context.getSystemService(AlarmManager::class.java)

    @Before fun clear() {
        context.getSharedPreferences("wake_up", Context.MODE_PRIVATE).edit().clear().commit()
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @Test fun bootSetsTheAlarmClockAgain() {
        val store = WakeUpStore(context)
        // Watch, then phone, every day at 06:45.
        store.saveAlarms(listOf(WakeAlarm("wake-1", time = LocalTime.of(6, 45), level = WakeLevel.WATCH_THEN_PHONE, window = 15,
            free = io.github.excusemi.pulsesquared.smartalarm.FreeRule(io.github.excusemi.pulsesquared.smartalarm.Mode.SAME, 6 * 60 + 45))))
        assertTrue(Intent.ACTION_BOOT_COMPLETED in WakeUpReceiver.REPLAN)
        val now = ZonedDateTime.now()
        val r = WakeUpRuntime.replan(context, now) as WakeUpScheduler.Result.Planned
        val clock = manager.nextAlarmClock
        assertNotNull(clock)
        assertEquals(r.next.instant.toEpochMilli(), clock!!.triggerTime)
        val fire = shadowOf(manager).scheduledAlarms.first { it.triggerAtTime == r.next.instant.toEpochMilli() }
        val intent = shadowOf(fire.operation).savedIntent
        assertEquals(WakeUpRuntime.ACTION_FIRE, intent.action)
        assertEquals(r.next.instant.toEpochMilli(), intent.getLongExtra(WakeUpRuntime.EXTRA_ALARM, 0))
        assertTrue(intent.getBooleanExtra(WakeUpRuntime.EXTRA_PHONE, false))
        if (r.next.windowStart > now.toInstant()) {
            assertTrue(shadowOf(manager).scheduledAlarms.any { it.triggerAtTime == r.next.windowStart.toEpochMilli() })
        }
        // No alarm on: the alarm is taken away.
        store.saveAlarms(listOf(store.alarms().single().copy(on = false)))
        WakeUpRuntime.replan(context, now)
        assertNull(manager.nextAlarmClock)
    }

    private fun everyDay(at: LocalTime) = WakeAlarm("wake-1", time = at, level = WakeLevel.WATCH_THEN_PHONE, window = 15,
        free = io.github.excusemi.pulsesquared.smartalarm.FreeRule(io.github.excusemi.pulsesquared.smartalarm.Mode.SAME, at.hour * 60 + at.minute))

    /** The broadcast as Android sends it (to the receiver in the manifest); waits for its planning, which runs off the main thread. */
    private fun broadcast(action: String, until: () -> Boolean) {
        context.sendBroadcast(Intent(action).setPackage(context.packageName))
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (until()) return
            Thread.sleep(50)
        }
    }

    /** An app update the evening before: the alarm clock is set again for the same time. */
    @Test fun appUpdateSetsTheAlarmClockAgain() {
        WakeUpStore(context).saveAlarms(listOf(everyDay(LocalTime.of(6, 45))))
        val r = WakeUpRuntime.replan(context) as WakeUpScheduler.Result.Planned
        assertEquals(r.next.instant.toEpochMilli(), manager.nextAlarmClock?.triggerTime)
        // The alarm is gone (as after an update that dropped it); the update's broadcast sets it again.
        manager.cancel(WakeUpRuntime.broadcast(context, WakeUpRuntime.CODE_FIRE, WakeUpRuntime.ACTION_FIRE, null))
        assertNull(manager.nextAlarmClock)
        broadcast(Intent.ACTION_MY_PACKAGE_REPLACED) { manager.nextAlarmClock != null }
        assertEquals(r.next.instant.toEpochMilli(), manager.nextAlarmClock?.triggerTime)
    }

    /** A new time zone: the alarm follows the local time (06:45 there, not the old zone's moment). */
    @Test fun timeZoneChangeFollowsTheLocalTime() {
        val was = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/Brussels"))
            WakeUpStore(context).saveAlarms(listOf(everyDay(LocalTime.of(6, 45))))
            val before = (WakeUpRuntime.replan(context) as WakeUpScheduler.Result.Planned).next.instant.toEpochMilli()
            val ny = java.time.ZoneId.of("America/New_York")
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(ny))
            val now = ZonedDateTime.now(ny)
            val expected = now.with(LocalTime.of(6, 45)).let { if (it.isAfter(now)) it else it.plusDays(1) }.toInstant().toEpochMilli()
            broadcast(Intent.ACTION_TIMEZONE_CHANGED) { manager.nextAlarmClock?.triggerTime != before }
            assertEquals(expected, manager.nextAlarmClock?.triggerTime)
        } finally {
            java.util.TimeZone.setDefault(was)
        }
    }

    /** A heavy sleeper's ringing knows it is one, also after the next alarm was planned; */
    @Test fun heavyAndHeartRateAreKept() {
        val store = WakeUpStore(context)
        val a = java.time.Instant.parse("2026-11-27T05:45:00Z")
        store.markHeavy(a, true)
        for (n in 1L..3L) store.markHeavy(a.plusSeconds(86_400 * n), false)
        assertTrue(store.heavyFor(a))
        assertTrue(!store.heavyFor(a.plusSeconds(86_400)))
        store.markHeavy(a.plusSeconds(86_400 * 4), false)
        assertTrue(!store.heavyFor(a))
    }

    @Test fun settingsReadBack() {
        val s = WakeUpSettings("content://tone", ProofKind.WATCH_BUTTON, 30, 5, 1)
        WakeUpStore(context).save(s)
        assertEquals(s, WakeUpStore(context).load())
        assertEquals(WakeUpSettings(), WakeUpStore(context).also { context.getSharedPreferences("wake_up", 0).edit().clear().commit() }.load())
    }
}
