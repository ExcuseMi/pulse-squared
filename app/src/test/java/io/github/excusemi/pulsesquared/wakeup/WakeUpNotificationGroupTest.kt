package io.github.excusemi.pulsesquared.wakeup

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.test.core.app.ApplicationProvider
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * emu479: the ring did not open full screen. Android grouped it, ungrouped, with a leftover "missed" line into its
 * aggregate group and SystemUI suppressed the full screen as a silent notification. The ring and the question are in
 * their own app group and alert by themselves; the gentle lines have another group; a new ring clears the leftover line.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WakeUpNotificationGroupTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val manager get() = shadowOf(context.getSystemService(NotificationManager::class.java))
    private val alarm = Instant.now().minusSeconds(5 * 60)

    class Host : Service() { override fun onBind(intent: Intent?): IBinder? = null }

    @Before fun clear() {
        context.getSharedPreferences("wake_up", Context.MODE_PRIVATE).edit().clear().commit()
        WakeUpRuntime::class.java.getDeclaredField("shared").apply { isAccessible = true }.set(null, null)
    }

    private fun assertAlerting(n: Notification) {
        assertEquals(WakeUpNotifications.GROUP_ALERT, n.group)
        assertEquals(Notification.GROUP_ALERT_ALL, n.groupAlertBehavior)
        assertFalse("not a summary", n.flags and Notification.FLAG_GROUP_SUMMARY != 0)
        assertFalse("never silenced by its group", n.flags and 0x00020000 != 0)
        assertFalse(n.extras.getBoolean("android.silent", false))
    }

    @Test fun theRingAndTheQuestionHaveTheirOwnAlertingGroup() {
        val ring = WakeState.Ringing(alarm, alarm, WakeUpProof.Upright(), snoozesLeft = 1)
        assertAlerting(WakeUpNotifications.ringingBuilder(context, ring, WakeUpNotifications.RINGING).build())
        assertAlerting(WakeUpNotifications.ringingBuilder(context, ring.copy(stillInBed = true), WakeUpNotifications.RINGING).build())
        val ask = WakeState.AwakeCheck(alarm, alarm, alarm.plusSeconds(3600), alarm, asked = alarm)
        assertAlerting(WakeUpNotifications.askBuilder(context, ask, alarm).build())
        assertAlerting(WakeUpNotifications.service(context, ring))
    }

    @Test fun theGentleLineHasAGroupOfItsOwn() {
        val n = WakeUpNotifications.infoBuilder(context, "Missed", "07:00").build()
        assertEquals(WakeUpNotifications.GROUP_INFO, n.group)
        assertNotEquals(WakeUpNotifications.GROUP_ALERT, n.group)
        assertEquals(WakeUpNotifications.INFO, n.channelId)
    }

    @Test fun aNewRingClearsTheLeftoverLine() {
        WakeUpNotifications.info(context, "Missed", "07:00", leftover = true)
        assertTrue(WakeUpNotifications.ID_INFO in manager.activeNotifications.map { it.id })
        val host = Robolectric.buildService(Host::class.java).create().get()
        val slot = WakeUpNotifications.ServiceSlot()
        // A quiet phase keeps it.
        WakeUpNotifications.foreground(host, slot, WakeState.Early(alarm), 0)
        assertTrue(WakeUpNotifications.ID_INFO in manager.activeNotifications.map { it.id })
        WakeUpNotifications.foreground(host, slot, WakeState.Ringing(alarm, alarm, WakeUpProof.Upright(), snoozesLeft = 1), 0)
        assertEquals(setOf(slot.id, WakeUpNotifications.ID_ALERT_SUMMARY), manager.activeNotifications.map { it.id }.toSet())
    }

    /** Fable review: "up in the window" of this morning is no leftover; it stays when a ring starts. */
    @Test fun aRingKeepsTheUpInTheWindowLine() {
        WakeUpNotifications.info(context, "Up in the window", "06:40")
        val host = Robolectric.buildService(Host::class.java).create().get()
        WakeUpNotifications.foreground(host, WakeUpNotifications.ServiceSlot(), WakeState.Ringing(alarm, alarm, WakeUpProof.Upright(), snoozesLeft = 1), 0)
        assertTrue(WakeUpNotifications.ID_INFO in manager.activeNotifications.map { it.id })
    }

    /**
     * Fable review: the alert group has a real summary, silent and on the quiet channel, up before its child; a quiet
     * phase takes it away again.
     */
    @Test fun theAlertGroupHasASilentSummaryWhileItShows() {
        val summary = WakeUpNotifications.alertSummary(context)
        assertEquals(WakeUpNotifications.GROUP_ALERT, summary.group)
        assertTrue("a summary", summary.flags and Notification.FLAG_GROUP_SUMMARY != 0)
        assertEquals("its children alert, it does not", Notification.GROUP_ALERT_CHILDREN, summary.groupAlertBehavior)
        assertEquals(null, summary.fullScreenIntent)
        val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel(summary.channelId)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)

        val host = Robolectric.buildService(Host::class.java).create().get()
        val slot = WakeUpNotifications.ServiceSlot()
        WakeUpNotifications.foreground(host, slot, WakeState.Ringing(alarm, alarm, WakeUpProof.Upright(), snoozesLeft = 1), 0)
        val shown = manager.activeNotifications.associateBy { it.id }
        assertEquals(WakeUpNotifications.GROUP_ALERT, shown.getValue(WakeUpNotifications.ID_ALERT_SUMMARY).notification.group)
        assertEquals(WakeUpNotifications.GROUP_ALERT, shown.getValue(slot.id).notification.group)
        // "Are you awake?" later, under the other id: still a child of a group with its summary.
        WakeUpNotifications.foreground(host, slot, WakeState.AwakeCheck(alarm, alarm, alarm.plusSeconds(3600), alarm, asked = alarm), 0)
        assertEquals(setOf(slot.id, WakeUpNotifications.ID_ALERT_SUMMARY), manager.activeNotifications.map { it.id }.toSet())
        // A quiet phase: the summary goes with the group's last child.
        WakeUpNotifications.foreground(host, slot, WakeState.Checking(alarm, alarm, alarm), 0)
        assertEquals(listOf(slot.id), manager.activeNotifications.map { it.id })
    }

    @Test fun theFallbackRingClearsTheLeftoverLineToo() {
        WakeUpNotifications.info(context, "Stopped", "07:00", leftover = true)
        WakeUpNotifications.fallback(context, WakeState.Ringing(alarm, alarm, WakeUpProof.Upright(), snoozesLeft = 0))
        assertEquals(setOf(WakeUpNotifications.ID_FALLBACK, WakeUpNotifications.ID_ALERT_SUMMARY), manager.activeNotifications.map { it.id }.toSet())
        assertAlerting(manager.getNotification(WakeUpNotifications.ID_FALLBACK))
    }
}
