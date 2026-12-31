package io.github.excusemi.pulsesquared.wakeup

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.os.UserManager
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.services.BootReceiver
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** A restart overnight: the wake-up is set and rung from the device-protected copy before the first unlock. */
@RunWith(RobolectricTestRunner::class)
class LockedWakeUpTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val manager get() = context.getSystemService(AlarmManager::class.java)
    private fun locked(v: Boolean) = shadowOf(context.getSystemService(UserManager::class.java)).setUserUnlocked(!v)

    @Before fun clear() {
        context.getSharedPreferences("wake_up", Context.MODE_PRIVATE).edit().clear().commit()
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
        LockedWakeUp.save(context, null)
    }

    @After fun unlock() = locked(false)

    @Test fun theCopyRoundTrips() {
        val c = BootCopy(Instant.parse("2026-12-03T05:45:00Z"), "wake-1", WakeLevel.WATCH_THEN_PHONE, "content://media/internal/audio/media/12")
        assertEquals(c, LockedWakeUp.decode(LockedWakeUp.encode(c)))
        assertEquals(c.copy(sound = null), LockedWakeUp.decode(LockedWakeUp.encode(c.copy(sound = null))))
        assertNull(LockedWakeUp.decode("garbage"))
    }

    @Test fun theLinesSayPhoneTime() {
        assertEquals("Sat 10:00", LockedWakeUp.phoneTime(Instant.parse("2026-12-12T09:00:00Z"), java.time.ZoneId.of("Europe/Brussels")))
    }

    @Test fun planningKeepsTheCopyAndALockedBootSetsIt() {
        val store = WakeUpStore(context)
        store.save(WakeUpSettings(sound = "content://tone/1"))
        store.saveAlarms(listOf(WakeAlarm("wake-1", time = LocalTime.of(6, 45), level = WakeLevel.WATCH_THEN_PHONE)))
        val r = WakeUpRuntime.replan(context, ZonedDateTime.now()) as WakeUpScheduler.Result.Planned
        val copy = LockedWakeUp.load(context)
        assertEquals(BootCopy(r.next.instant, "wake-1", WakeLevel.WATCH_THEN_PHONE, "content://tone/1"), copy)

        // The restart: Android drops every alarm; still locked, the boot receiver sets the alarm clock from the copy.
        manager.cancel(WakeUpRuntime.broadcast(context, WakeUpRuntime.CODE_FIRE, WakeUpRuntime.ACTION_FIRE, null))
        assertNull(manager.nextAlarmClock)
        locked(true)
        BootReceiver().onReceive(context, Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        assertEquals(r.next.instant.toEpochMilli(), manager.nextAlarmClock?.triggerTime)
        val fire = shadowOf(manager).scheduledAlarms.first { it.triggerAtTime == r.next.instant.toEpochMilli() }
        val intent = shadowOf(fire.operation).savedIntent
        assertEquals(WakeUpRuntime.ACTION_FIRE, intent.action)

        // The alarm comes while still locked: the locked ringer starts, not the full service.
        WakeUpReceiver().onReceive(context, intent)
        val started = shadowOf(context as android.app.Application).nextStartedService
        assertNotNull(started)
        assertEquals(LockedWakeUpService.ACTION_RING, started.action)
        assertEquals("content://tone/1", started.getStringExtra(LockedWakeUpService.EXTRA_SOUND))

        // No alarm on: the copy is gone.
        locked(false)
        store.saveAlarms(listOf(store.alarms().single().copy(on = false)))
        WakeUpRuntime.replan(context, ZonedDateTime.now())
        assertNull(LockedWakeUp.load(context))
    }

    /** A restart at 03:00, still locked at the 07:00 watch-only alarm: the app cannot reach the watch, so the phone rings. */
    @Test fun aWatchOnlyAlarmRingsThePhoneWhileLocked() {
        val at = Instant.now().plusSeconds(60)
        LockedWakeUp.save(context, BootCopy(at, "w", WakeLevel.WATCH, null))
        locked(true)
        assertTrue(LockedWakeUp.locked(context))
        assertTrue(LockedWakeUp.onLockedAlarm(context, WakeUpRuntime.ACTION_FIRE, at.toEpochMilli()))
        assertEquals(LockedWakeUpService.ACTION_RING, shadowOf(context as android.app.Application).nextStartedService?.action)
        // A replan broadcast while locked waits for the unlock.
        assertFalse(LockedWakeUp.onLockedAlarm(context, Intent.ACTION_TIME_CHANGED, 0))
    }

    @Test fun aLongPassedCopyIsNotSet() {
        LockedWakeUp.save(context, BootCopy(Instant.now().minusSeconds(3 * 3600), "w", WakeLevel.WATCH_THEN_PHONE, null))
        assertNull(LockedWakeUp.rearm(context))
        assertTrue(LockedWakeUp.drainLines(context).any { it.contains("passed") })
    }

    /** Android refuses the alarm clock before the first unlock: the alarm is set inexact, not lost, and the log says so. */
    @Test fun aRefusedAlarmClockIsSetInexactAfterARestart() {
        val at = Instant.ofEpochMilli(Instant.now().plusSeconds(3_600).toEpochMilli())
        val copy = BootCopy(at, "w", WakeLevel.WATCH_THEN_PHONE, null)
        LockedWakeUp.save(context, copy)
        val refusing = mockk<AlarmManager>(relaxed = true)
        every { refusing.setAlarmClock(any(), any()) } throws SecurityException("needs to hold SCHEDULE_EXACT_ALARM")
        assertEquals(copy, LockedWakeUp.rearm(context, manager = refusing))
        verify { refusing.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), any()) }
        assertTrue(LockedWakeUp.drainLines(context).any { "inexact" in it })
    }

    /** The alarm that was asking "Are you awake?" at the restart rings all the same. */
    @Test fun anAskingAlarmIsSetInexactToo() {
        val asked = Instant.ofEpochMilli(Instant.now().minusSeconds(60).toEpochMilli())
        LockedWakeUp.saveAsking(context, WakeState.Asking(asked, asked, true), null)
        val refusing = mockk<AlarmManager>(relaxed = true)
        every { refusing.setAlarmClock(any(), any()) } throws SecurityException("needs to hold SCHEDULE_EXACT_ALARM")
        LockedWakeUp.rearm(context, manager = refusing)
        verify { refusing.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, (asked + WakeUpMachine.ANSWER).toEpochMilli(), any()) }
        LockedWakeUp.saveAsking(context, null, null)
    }
}
