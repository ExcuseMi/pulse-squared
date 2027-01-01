package io.github.excusemi.pulsesquared.wakeup

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.utils.AppForeground
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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

/**
 * Emulator 12-18: with the screen off "Still in bed?" only showed as a notification while the watch buzzed. The
 * service updated the notification already showing, and Android opens a full-screen intent only for a new one. Each
 * phase that needs the person (the watch's buzz, the loud ring, "Are you awake?", "Still in bed?", the ring after a snooze) is now a new
 * post that carries the full-screen intent, and the page it opens shows that phase; updates inside a phase are not.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WakeUpFullScreenTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val manager get() = shadowOf(context.getSystemService(NotificationManager::class.java))
    private val alarm = Instant.now().minusSeconds(20 * 60).truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
    private fun at(min: Long) = alarm.plusSeconds(min * 60)

    /** A plain service to hold the foreground, as [WakeUpService] does. */
    class Host : Service() { override fun onBind(intent: Intent?): IBinder? = null }

    @Before fun clear() {
        context.getSharedPreferences("wake_up", Context.MODE_PRIVATE).edit().clear().commit()
        WakeUpRuntime::class.java.getDeclaredField("shared").apply { isAccessible = true }.set(null, null)
    }

    /** The service's notifications (the group summaries of the alert and of the buzz are not). */
    private fun active(): List<Int> = manager.activeNotifications.map { it.id }
        .filter { it != WakeUpNotifications.ID_ALERT_SUMMARY && it != WakeUpNotifications.ID_BUZZ_SUMMARY }

    /** Posts [s] as the service does; returns the id and whether it was a new post (no notification under it before). */
    private fun post(host: Service, slot: WakeUpNotifications.ServiceSlot, s: WakeState): Pair<Int, Boolean> {
        val before = active()
        WakeUpNotifications.foreground(host, slot, s, 0)
        val id = slot.id
        // One notification of the service at a time.
        assertEquals(listOf(id), active())
        return id to (id !in before)
    }

    private fun assertFullScreen(id: Int): Notification {
        val n = manager.getNotification(id)
        assertNotNull("full-screen intent", n.fullScreenIntent)
        val target = shadowOf(n.fullScreenIntent).savedIntent
        assertEquals(WakeUpActivity::class.java.name, target.component?.className)
        assertTrue(shadowOf(n.fullScreenIntent).isActivityIntent)
        assertEquals(Notification.CATEGORY_ALARM, n.category)
        return n
    }

    /** The page the full-screen intent opens, with the controller in [s]: it stays open (it closes when nothing needs you). */
    private fun assertPageShows(s: WakeState, n: Notification) {
        WakeUpStore(context).saveWake(Wake(s))
        WakeUpRuntime::class.java.getDeclaredField("shared").apply { isAccessible = true }.set(null, null)
        assertEquals(s, WakeUpRuntime.controller(context).state.value)
        n.fullScreenIntent.send()
        val started = shadowOf(context as android.app.Application).nextStartedActivity
        assertEquals(WakeUpActivity::class.java.name, started.component?.className)
        val page = Robolectric.buildActivity(WakeUpActivity::class.java, started).setup().get()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertFalse(page.isFinishing)
    }

    @Test fun eachAttentionPhaseIsANewFullScreenPost() {
        val host = Robolectric.buildService(Host::class.java).create().get()
        val slot = WakeUpNotifications.ServiceSlot()

        // The quiet window, then the watch buzzes: the page opens at once.
        val (early, _) = post(host, slot, WakeState.Early(alarm))
        assertNull(manager.getNotification(early).fullScreenIntent)
        val buzzing = WakeState.Buzzing(alarm, alarm, phone = true)
        val (buzz, buzzNew) = post(host, slot, buzzing)
        assertTrue("the buzz is a new post", buzzNew)
        assertPageShows(buzzing, assertFullScreen(buzz))
        // An update in the phase opens nothing again; the buzz after an unanswered question does.
        assertFalse(post(host, slot, buzzing).second)
        val buzzAgain = WakeState.Buzzing(alarm, at(4), phone = true, awakeUntil = at(60))
        assertTrue(post(host, slot, buzzAgain).second)
        assertPageShows(buzzAgain, assertFullScreen(slot.id))

        // Not awake after the buzz: the loud ring.
        val loud = WakeState.Ringing(alarm, at(5), WakeUpProof.Upright(), snoozesLeft = 1, loud = true)
        val (loudId, loudNew) = post(host, slot, loud)
        assertTrue("the loud ring is a new post", loudNew)
        assertPageShows(loud, assertFullScreen(loudId))

        // The proof counting up: the same post, no new alert.
        val (proofId, proofNew) = post(host, slot, loud.copy(proof = WakeUpProof.Upright(heldMs = 3000)))
        assertEquals(loudId, proofId)
        assertFalse(proofNew)

        // Stopped, then the check: quiet updates.
        assertFalse(post(host, slot, WakeState.Checking(alarm, at(7), at(7))).second)
        assertFalse(post(host, slot, WakeState.AwakeCheck(alarm, at(7), at(67), at(7))).second)

        // "Are you awake?"
        val ask = WakeState.AwakeCheck(alarm, at(7), at(67), at(7), asked = at(15))
        val (askId, askNew) = post(host, slot, ask)
        assertTrue("the question is a new post", askNew)
        assertPageShows(ask, assertFullScreen(askId))

        // No answer: "Still in bed?" (the defect: an update of the question's or the check's notification).
        val still = WakeState.Ringing(alarm, at(18), WakeUpProof.Upright(), snoozesLeft = 0, stillInBed = true)
        val (stillId, stillNew) = post(host, slot, still)
        assertTrue("Still in bed? is a new post", stillNew)
        assertNotEquals(askId, stillId)
        assertEquals(context.getString(io.github.excusemi.pulsesquared.R.string.wakeup_still_in_bed),
            assertFullScreen(stillId).extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertPageShows(still, assertFullScreen(stillId))

        // "Still in bed?" straight from the quiet check after the buzz (Checking, afterBuzz): also a new post.
        assertFalse(post(host, slot, WakeState.Checking(alarm, at(19), at(19), afterBuzz = true)).second)
        val again = still.copy(since = at(20), afterBuzz = true)
        assertTrue(post(host, slot, again).second)
        assertFullScreen(slot.id)
    }

    @Test fun theRingAfterASnoozeIsANewFullScreenPost() {
        val host = Robolectric.buildService(Host::class.java).create().get()
        val first = WakeState.Ringing(alarm, alarm, WakeUpProof.Upright(), snoozesLeft = 1)
        assertTrue(post(host, WakeUpNotifications.ServiceSlot(), first).second)
        // Snoozed: the service leaves the foreground and stops; its next start is a new service.
        ServiceCompat.stopForeground(host, ServiceCompat.STOP_FOREGROUND_REMOVE)
        assertEquals(emptyList<Int>(), active())
        val next = Robolectric.buildService(Host::class.java).create().get()
        val ring2 = first.copy(since = at(9), snoozesLeft = 0)
        val (id, fresh) = post(next, WakeUpNotifications.ServiceSlot(), ring2)
        assertTrue(fresh)
        assertPageShows(ring2, assertFullScreen(id))
    }

    /** On a phone in use Android shows only the banner: with the app itself in front the page opens, once a phase. */
    @Test fun withTheAppInFrontTheBuzzOpensThePageOnce() {
        val app = shadowOf(context as android.app.Application)
        val host = Robolectric.buildService(Host::class.java).create().get()
        val slot = WakeUpNotifications.ServiceSlot()
        val buzzing = WakeState.Buzzing(alarm, alarm, phone = true)
        WakeUpNotifications.foreground(host, WakeUpNotifications.ServiceSlot(), buzzing, 0)
        assertNull("the app is not in front", app.nextStartedActivity)
        AppForeground.activityStarted()
        try {
            WakeUpNotifications.foreground(host, slot, buzzing, 0)
            assertEquals(WakeUpActivity::class.java.name, app.nextStartedActivity?.component?.className)
            WakeUpNotifications.foreground(host, slot, buzzing, 0)
            assertNull("left by the person, it stays away", app.nextStartedActivity)
        } finally { AppForeground.activityStopped() }
    }

    @Test @Config(sdk = [34]) fun withoutThePermissionTheBuzzIsANotificationThatOpensThePage() {
        assertFalse("not allowed in this test", WakeUpNotifications.canFullScreen(context))
        val n = WakeUpNotifications.service(context, WakeState.Buzzing(alarm, alarm, phone = true))
        assertNull(n.fullScreenIntent)
        assertEquals(WakeUpActivity::class.java.name, shadowOf(n.contentIntent).savedIntent.component?.className)
    }

    @Test fun theSameRingTwiceIsNotPostedAgain() {
        val slot = WakeUpNotifications.ServiceSlot()
        val r = WakeState.Ringing(alarm, alarm, WakeUpProof.Upright(), snoozesLeft = 1)
        val a = slot.next(r)
        assertEquals(a, slot.next(r))
        assertEquals(a, slot.next(WakeState.Checking(alarm, at(1), at(1))))
        assertNotEquals(a, slot.next(r.copy(since = at(2))))
    }
}
