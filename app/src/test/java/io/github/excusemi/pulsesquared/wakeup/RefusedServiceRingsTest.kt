package io.github.excusemi.pulsesquared.wakeup

import android.app.AlarmManager
import android.app.Application
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Looper
import android.os.UserManager
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Duration
import java.time.Instant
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/**
 * "Alarms & reminders" off: the alarm comes inexact, and Android then refuses the service that rings (emulator, 0.1.522:
 * locked after a restart, nothing rang and the log said it did). A notification rings instead, locked and unlocked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RefusedServiceRingsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private val lockedStart = LockedWakeUpService.startService
    private val fullStart = WakeUpService.startService
    private val ring get() = shadowOf(manager).getNotification(WakeUpNotifications.ID_FALLBACK)
    private fun locked(v: Boolean) = shadowOf(app.getSystemService(UserManager::class.java)).setUserUnlocked(!v)
    private fun forget() = WakeUpRuntime::class.java.getDeclaredField("shared").apply { isAccessible = true }.set(null, null)
    private fun ago(minutes: Long) = Instant.ofEpochMilli(Instant.now().minusSeconds(minutes * 60).toEpochMilli())
    private val refuse: (Context, Intent) -> Unit = { _, _ -> throw ForegroundServiceStartNotAllowedException("mAllowStartForeground false") }

    @Before fun setUp() {
        app.getSharedPreferences("wake_up", Context.MODE_PRIVATE).edit().clear().commit()
        app.createDeviceProtectedStorageContext().getSharedPreferences("wake_up_boot", Context.MODE_PRIVATE).edit().clear().commit()
        forget()
        LockedWakeUpService.startService = refuse
        WakeUpService.startService = refuse
    }

    @After fun tearDown() {
        LockedWakeUpService.startService = lockedStart
        WakeUpService.startService = fullStart
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        locked(false)
        forget()
    }

    /** The alarm's broadcast while locked, for an alarm [minutes] ago. */
    private fun ringLocked(minutes: Long): Instant = ringLocked(ago(minutes))

    private fun ringLocked(at: Instant): Instant {
        LockedWakeUp.save(app, BootCopy(at, "w", WakeLevel.WATCH_THEN_PHONE, null))
        locked(true)
        WakeUpReceiver().onReceive(app, Intent(WakeUpRuntime.ACTION_FIRE).putExtra(WakeUpRuntime.EXTRA_ALARM, at.toEpochMilli()))
        return at
    }

    @Test fun aRefusedServiceRingsByANotificationWhileLocked() {
        val at = ringLocked(5)
        val n = ring
        assertNotNull("nothing rings", n)
        val channel = manager.getNotificationChannel(n.channelId)
        assertNotNull("the channel plays no sound", channel.sound)
        assertTrue(channel.shouldVibrate())
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertTrue("it rings once only", n.flags and Notification.FLAG_INSISTENT != 0)
        assertEquals(LockedWakeUpService.CAP_MS, n.timeoutAfter)
        assertEquals(app.getString(R.string.wakeup_stop), n.actions.single().title)
        assertTrue("Stop must not need a service", shadowOf(n.actions.single().actionIntent).isBroadcastIntent)
        assertEquals(LockedWakeUpActivity::class.java.name, shadowOf(n.contentIntent).savedIntent.component?.className)
        assertEquals(at, LockedWakeUp.rang(app))
        val lines = LockedWakeUp.drainLines(app)
        assertTrue("$lines", lines.any { "rings by a notification" in it })
        assertFalse("$lines", lines.any { "rings while the phone is locked" in it })
    }

    /** What the notification opens and calls must run before the first unlock. */
    @Test fun itsPageAndReceiverRunBeforeTheUnlock() {
        val pm = app.packageManager
        val flags = PackageManager.MATCH_DIRECT_BOOT_AWARE or PackageManager.MATCH_DIRECT_BOOT_UNAWARE
        assertTrue(pm.getActivityInfo(ComponentName(app, LockedWakeUpActivity::class.java), flags).directBootAware)
        assertTrue(pm.getReceiverInfo(ComponentName(app, WakeUpReceiver::class.java), flags).directBootAware)
    }

    @Test fun stoppedWhileLockedItDoesNotRingAgain() {
        val at = ringLocked(5)
        shadowOf(ring.actions.single().actionIntent).savedIntent.let { WakeUpReceiver().onReceive(app, it) }
        assertNull(ring)
        assertTrue(LockedWakeUp.wasStopped(app, at))
        assertTrue(LockedWakeUp.drainLines(app).any { it.endsWith("stopped") })
        locked(false)
        assertNull(LockedWakeUp.takeOverNotice(app))
        assertNull(ring)
    }

    /** Its time over: Android takes it away and sends the same broadcast. */
    @Test fun afterTenMinutesItIsOver() {
        val at = ringLocked(1)
        val later = Instant.now().plusMillis(LockedWakeUpService.CAP_MS + 1_000)
        assertEquals(at, LockedWakeUp.ringingByNotice(app))
        assertNull(LockedWakeUp.ringingByNotice(app, later))
        assertNull(LockedWakeUp.takeOverNotice(app, later))
        assertTrue(LockedWakeUp.wasStopped(app, at))
        assertTrue(LockedWakeUp.drainLines(app).any { "rang for 10 min" in it })
    }

    @Test fun unlockedWhileItRingsTheFullAlarmGoesOn() {
        val at = ringLocked(5)
        locked(false)
        assertEquals(at, LockedWakeUp.takeOverNotice(app))
        assertNull(ring)
        LockedWakeUp.goOn(app, at)
        assertEquals(at, WakeUpRuntime.controller(app).state.value.alarm)
        assertTrue(WakeUpRuntime.controller(app).state.value is WakeState.Ringing)
        assertNotNull(ring)
    }

    /** 35 min late, as on the emulator: it rang, so it is no missed alarm after the unlock. */
    @Test fun aLateRingIsNotToldAsMissed() {
        val at = ringLocked(35)
        locked(false)
        WakeUpStore(app).planned = at
        LockedWakeUp.takeOverNotice(app)?.let { LockedWakeUp.goOn(app, it) }
        WakeUpRuntime.replan(app, ZonedDateTime.now(), watch = false)
        assertNull("told as missed", shadowOf(manager).getNotification(WakeUpNotifications.ID_INFO))
        assertNull("it rings again", ring)
        val m = WakeUpStore(app).mornings().single { it.alarm.toEpochMilli() == at.toEpochMilli() }
        assertNotNull(WakeResults.rangOn(m))
        assertNull(WakeResults.missed(m))
    }

    @Test fun withoutNotificationsTheLogSaysNothingRang() {
        shadowOf(manager).setNotificationsEnabled(false)
        ringLocked(5)
        assertNull(LockedWakeUp.rang(app))
        val lines = LockedWakeUp.drainLines(app)
        assertTrue("$lines", lines.any { "could not ring" in it })
        assertFalse("$lines", lines.any { "rings" in it })
    }

    @Test fun thePageStopsIt() {
        val at = ringLocked(5)
        val page = Robolectric.buildActivity(LockedWakeUpActivity::class.java).setup()
        assertFalse(page.get().isFinishing)
        LockedWakeUp.noticeStopped(app, at)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
        assertTrue(page.get().isFinishing)
        assertTrue(Robolectric.buildActivity(LockedWakeUpActivity::class.java).create().get().isFinishing)
    }

    private fun kept(s: WakeState) { WakeUpStore(app).saveWake(Wake(s, s.alarm)); forget() }

    /** Unlocked: the snooze's end and the phone's loud ring after the watch's buzz, each a tick Android refuses the service for. */
    @Test fun aRefusedTickRingsUntilAnswered() {
        val at = ago(12)
        listOf(WakeState.Snoozed(at, ago(1), 1), WakeState.Buzzing(at, ago(6), phone = true), WakeState.Asking(at, ago(3), phone = true)).forEach { s ->
            manager.cancelAll()
            kept(s)
            WakeUpReceiver.deliver(app, WakeEvent.Tick)
            assertTrue("$s", WakeUpRuntime.controller(app).state.value is WakeState.Ringing)
            assertNotNull("$s", ring)
            assertNotNull("$s", manager.getNotificationChannel(ring.channelId).sound)
            assertTrue("$s", ring.flags and Notification.FLAG_INSISTENT != 0)
            // Turned off without the service: the sound does not go on.
            WakeUpRuntime.controller(app).handle(WakeEvent.TurnOff(remote = true))
            assertNull("$s", ring)
        }
    }

    /** The awake check's question shows without the service too, not only the alarm after it. */
    @Test fun aRefusedAwakeCheckStillAsks() {
        val at = ago(40)
        kept(WakeState.AwakeCheck(at, stopped = ago(38), until = Instant.now().plusSeconds(22 * 60), lastSign = ago(38)))
        WakeUpReceiver.deliver(app, WakeEvent.Tick)
        assertNotNull((WakeUpRuntime.controller(app).state.value as WakeState.AwakeCheck).asked)
        assertEquals(app.getString(R.string.wakeup_awake_ask), ring.extras.getString(Notification.EXTRA_TITLE))
    }

    @Test fun theUnlockedLogSaysWhenNothingCanRing() {
        shadowOf(manager).setNotificationsEnabled(false)
        kept(WakeState.Snoozed(ago(12), ago(1), 1))
        WakeUpReceiver.deliver(app, WakeEvent.Tick)
        assertTrue(AppLog.recentLines().any { "could not ring" in it })
    }

    /** Set inexact, Android's window is an hour: 60 min late it still rings, with its own time; set exact it is over after 30. */
    @Test fun anAlarmSetInexactStillRingsAnHourLate() {
        listOf(60L to true, 80L to false).forEach { (late, rings) ->
            val at = ago(late)
            LockedWakeUp.markInexact(app, at, true)
            kept(WakeState.Idle)
            WakeUpReceiver.deliver(app, WakeEvent.Fire(at))
            assertEquals("$late min", rings, WakeUpRuntime.controller(app).state.value is WakeState.Ringing)
            if (rings) assertEquals(app.getString(R.string.wakeup_ringing_title, WakeUpRuntime.clock(app, at)), ring.extras.getString(Notification.EXTRA_TITLE))
        }
        manager.cancelAll()
        val exact = ago(31)
        kept(WakeState.Idle)
        WakeUpReceiver.deliver(app, WakeEvent.Fire(exact))
        assertTrue(WakeUpRuntime.controller(app).state.value is WakeState.Idle)
        assertNull(ring)
    }

    @Test fun lockedItRingsAnHourLateAndThenNoMore() {
        val at = ago(60)
        LockedWakeUp.markInexact(app, at, true)
        ringLocked(at)
        assertTrue(ring.extras.getString(Notification.EXTRA_TITLE)!!.contains(WakeUpNotifications.lockedClock(app, at)))
        locked(false)
        LockedWakeUp.goOn(app, LockedWakeUp.takeOverNotice(app)!!)
        assertTrue(WakeUpRuntime.controller(app).state.value is WakeState.Ringing)
        manager.cancelAll()
        val old = ago(80)
        LockedWakeUp.markInexact(app, old, true)
        ringLocked(old)
        assertNull(ring)
        assertTrue(LockedWakeUp.drainLines(app).any { "not rung" in it })
    }

    /** A restart an hour after its time: the kept copy is still set. */
    @Test fun aRestartStillSetsAnOverdueInexactAlarm() {
        val at = ago(60)
        LockedWakeUp.save(app, BootCopy(at, "w", WakeLevel.WATCH_THEN_PHONE, null))
        assertNull(LockedWakeUp.rearm(app))
        LockedWakeUp.markInexact(app, at, true)
        assertNotNull(LockedWakeUp.rearm(app))
    }

    /** The alarm Android refuses as exact is known as inexact; taken as exact it is not. */
    @Test fun thePlanningKeepsHowTheAlarmWasSet() {
        val at = Instant.ofEpochMilli(Instant.now().plusSeconds(3_600).toEpochMilli())
        val refusing = mockk<AlarmManager>(relaxed = true)
        every { refusing.setAlarmClock(any(), any()) } throws SecurityException("needs to hold SCHEDULE_EXACT_ALARM")
        WakeUpRuntime.SchedulerPort(app, refusing).set(at, null, true, false)
        assertEquals(LockedWakeUp.LATE_INEXACT, LockedWakeUp.lateFor(app, at))
        WakeUpRuntime.SchedulerPort(app, mockk(relaxed = true)).set(at, null, true, true)
        assertEquals(WakeUpMachine.STALE, LockedWakeUp.lateFor(app, at))
    }

    private fun replanned() {
        WakeUpRuntime.replan(app, ZonedDateTime.now(), watch = false)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** A planning while Android still holds the alarm back sets the next one in its place: the held one rings now. */
    @Test fun aPlanningDoesNotLoseAnOverdueInexactAlarm() {
        val at = ago(40)
        WakeUpStore(app).planned = at
        LockedWakeUp.markInexact(app, at, true)
        replanned()
        assertEquals(at, WakeUpRuntime.controller(app).state.value.alarm)
        assertNotNull(ring)
    }

    @Test fun aPlanningDoesNotRingOneThatWasStoppedWhileLocked() {
        val at = ago(40)
        WakeUpStore(app).planned = at
        LockedWakeUp.markInexact(app, at, true)
        LockedWakeUp.stopped(app, at)
        replanned()
        assertNull(ring)
    }

    /** Likely up and over 30 min late: quiet. Sooner it rings, as before. */
    @Test fun lateItDoesNotRingForOneWhoIsUp() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val at = ago(45)
        WakeUpStore(app).saveSkips(listOf(SkipMark(at, at.minusSeconds(300))))
        assertTrue("${WakeUpRuntime.atTime(app, at, Instant.now(), emptySet())}", WakeUpRuntime.atTime(app, at, Instant.now(), emptySet()) is AtTime.Up)
        assertTrue(WakeUpRuntime.atTime(app, at, at.plusSeconds(60), emptySet()) is AtTime.Ring)
    }

    /** Stopped, then the phone restarts again before any unlock. */
    @Test fun aSecondRestartDoesNotRingAStoppedAlarmAgain() {
        val at = ago(5)
        LockedWakeUp.markInexact(app, at, true)
        ringLocked(at)
        LockedWakeUp.noticeStopped(app, at)
        assertNull(LockedWakeUp.rearm(app))
        ringLocked(at)
        assertNull(ring)
        // The one that was asking.
        LockedWakeUp.save(app, null)
        LockedWakeUp.saveAsking(app, WakeState.Asking(at, at, true), null)
        val manager = mockk<AlarmManager>(relaxed = true)
        LockedWakeUp.rearm(app, manager = manager)
        verify(exactly = 0) { manager.setAlarmClock(any(), any()) }
    }

    /** The zone changed: the alarm moved to its new local time, the old moment does not ring. */
    @Test fun aPlanningInAnotherZoneDoesNotRingTheOldMoment() {
        val at = ago(40)
        WakeUpStore(app).planned = at
        WakeUpStore(app).markPlannedFrom(at, PlannedFrom("Pacific/Kiritimati", "", "w"))
        LockedWakeUp.markInexact(app, at, true)
        replanned()
        assertNull(ring)
    }

    @Test fun theSummaryGoesWithTheRing() {
        kept(WakeState.Snoozed(ago(12), ago(1), 1))
        WakeUpReceiver.deliver(app, WakeEvent.Tick)
        assertNotNull(shadowOf(manager).getNotification(WakeUpNotifications.ID_ALERT_SUMMARY))
        WakeUpRuntime.controller(app).handle(WakeEvent.TurnOff(remote = true))
        assertNull(shadowOf(manager).getNotification(WakeUpNotifications.ID_ALERT_SUMMARY))
    }

    /** The watch could not be made to buzz; up before the phone's loud ring is due: it stays quiet. */
    @Test fun upBeforeTheLoudRingItStaysQuiet() {
        val at = ago(45)
        kept(WakeState.Buzzing(at, ago(6), phone = true))
        WakeUpStore(app).saveSkips(listOf(SkipMark(at, at.minusSeconds(300))))
        WakeUpReceiver.deliver(app, WakeEvent.Tick)
        assertTrue(WakeUpRuntime.controller(app).state.value is WakeState.Idle)
        assertNull(ring)
    }
}
