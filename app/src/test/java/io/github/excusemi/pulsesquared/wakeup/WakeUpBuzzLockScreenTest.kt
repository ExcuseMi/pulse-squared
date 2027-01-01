package io.github.excusemi.pulsesquared.wakeup

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * emu480: the buzz was on the quiet channel (IMPORTANCE_LOW) and marked silent, so Android hid it on the lock screen
 * and Stop and "I'm awake" needed an unlock. It is on its own channel: shown there and, of high importance, full screen
 * or as a banner, with no sound or vibration of its own (the phone's ring has its own channel and sound), never
 * alerting again on an update.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WakeUpBuzzLockScreenTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val alarm = Instant.now().minusSeconds(60)

    @Test fun theBuzzIsShownOnTheLockScreenAndMakesNoSoundOfItsOwn() {
        for (s in listOf(WakeState.Buzzing(alarm, alarm, phone = true), WakeState.Buzzing(alarm, alarm, phone = false, awakeUntil = alarm.plusSeconds(3600)))) {
            val n = WakeUpNotifications.buzzBuilder(context, s).build()
            assertEquals(WakeUpNotifications.BUZZ, n.channelId)
            assertEquals(Notification.VISIBILITY_PUBLIC, n.visibility)
            assertFalse("not silent: a silent one is hidden on the lock screen", n.extras.getBoolean("android.silent", false))
            assertTrue("an update does not alert again", n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
            assertNull(n.sound)
            assertTrue("Stop on it", n.actions.orEmpty().any { it.title == context.getString(io.github.excusemi.pulsesquared.R.string.wakeup_stop) })
            assertEquals(n.channelId, WakeUpNotifications.service(context, s).channelId)
        }
        val again = WakeUpNotifications.buzzBuilder(context, WakeState.Buzzing(alarm, alarm, phone = false, awakeUntil = alarm.plusSeconds(3600))).build()
        assertTrue("I'm awake on the buzz again", again.actions.any { it.title == context.getString(io.github.excusemi.pulsesquared.R.string.wakeup_awake_yes) })

        val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel(WakeUpNotifications.BUZZ)
        assertEquals("full screen needs it", NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertNull("no sound of its own beside the ring", channel.sound)
        assertFalse(channel.shouldVibrate())
        assertEquals(Notification.VISIBILITY_PUBLIC, channel.lockscreenVisibility)
    }

    /** The channel before could not be raised: it goes. "Up already?" has one that shows no banner. */
    @Test fun theOldChannelGoesAndUpAlreadyStaysCalm() {
        val m = context.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(android.app.NotificationChannel(WakeUpNotifications.OLD_BUZZ, "old", NotificationManager.IMPORTANCE_DEFAULT))
        WakeUpNotifications.upNotice(context, Instant.now().plusSeconds(600), 600_000)
        assertNull(m.getNotificationChannel(WakeUpNotifications.OLD_BUZZ))
        val n = org.robolectric.Shadows.shadowOf(m).getNotification(WakeUpNotifications.ID_UP)
        assertEquals(WakeUpNotifications.UP, n.channelId)
        assertNull(n.fullScreenIntent)
        val channel = m.getNotificationChannel(WakeUpNotifications.UP)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
        assertNull(channel.sound)
        assertFalse(channel.shouldVibrate())
    }

    class Host : android.app.Service() { override fun onBind(intent: android.content.Intent?): android.os.IBinder? = null }

    /**
     * Fable review: on Android 16 an ungrouped buzz could be auto-grouped with a leftover gentle line and its Stop
     * collapsed. It has a group of its own with a summary while it shows; the ring keeps its own group.
     */
    @Test fun theBuzzHasItsOwnGroupWithASummaryWhileItShows() {
        val buzz = WakeState.Buzzing(alarm, alarm, phone = true)
        val n = WakeUpNotifications.buzzBuilder(context, buzz).build()
        assertEquals(WakeUpNotifications.GROUP_BUZZ, n.group)
        assertFalse(n.flags and Notification.FLAG_GROUP_SUMMARY != 0)
        val summary = WakeUpNotifications.buzzSummary(context)
        assertEquals(WakeUpNotifications.GROUP_BUZZ, summary.group)
        assertTrue(summary.flags and Notification.FLAG_GROUP_SUMMARY != 0)
        assertEquals("the summary never alerts", Notification.GROUP_ALERT_CHILDREN, summary.groupAlertBehavior)
        assertEquals(WakeUpNotifications.BUZZ, summary.channelId)
        assertFalse(summary.extras.getBoolean("android.silent", false))

        val manager = org.robolectric.Shadows.shadowOf(context.getSystemService(NotificationManager::class.java))
        val host = org.robolectric.Robolectric.buildService(Host::class.java).create().get()
        val slot = WakeUpNotifications.ServiceSlot()
        WakeUpNotifications.foreground(host, slot, buzz, 0)
        val shown = manager.activeNotifications.associateBy { it.id }
        assertEquals(setOf(slot.id, WakeUpNotifications.ID_BUZZ_SUMMARY), shown.keys)
        assertEquals(WakeUpNotifications.GROUP_BUZZ, shown.getValue(slot.id).notification.group)
        // The loud ring after it: the ring's own group and summary, the buzz's summary gone.
        WakeUpNotifications.foreground(host, slot, WakeState.Ringing(alarm, alarm, WakeUpProof.Upright(), snoozesLeft = 1), 0)
        val ringing = manager.activeNotifications.associateBy { it.id }
        assertEquals(setOf(slot.id, WakeUpNotifications.ID_ALERT_SUMMARY), ringing.keys)
        assertEquals(WakeUpNotifications.GROUP_ALERT, ringing.getValue(slot.id).notification.group)
    }
}
