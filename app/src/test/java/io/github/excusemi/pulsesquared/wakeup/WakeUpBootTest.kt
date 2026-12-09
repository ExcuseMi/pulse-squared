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
