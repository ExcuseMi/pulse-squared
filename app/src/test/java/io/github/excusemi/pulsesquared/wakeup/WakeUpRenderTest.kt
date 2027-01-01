package io.github.excusemi.pulsesquared.wakeup

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import java.time.Duration
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * Review 12-18: [WakeUpService]'s render wiring. Each transition that needs the person (the first ring, the loud ring,
 * the ring after a snooze, "Still in bed?", a heavy sleeper's next stretch, "Are you awake?") reaches the foreground
 * under a new id, so Android opens its full screen; updates inside a phase keep the id.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WakeUpRenderTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val manager get() = shadowOf(context.getSystemService(NotificationManager::class.java))
    private var kept = Wake()
    private lateinit var controller: WakeUpController
    private val now = Instant.now()
    private val alarm = now - Duration.ofMinutes(30)
    private fun at(min: Long) = alarm + Duration.ofMinutes(min)

    private val noPort = object : WakeUpController.Port {
        override fun keepRunning() = Unit
        override fun snoozeAlarm(at: Instant?) = Unit
        override fun backupAlarm(at: Instant?) = Unit
        override fun record(r: WakeUpRecord) = Unit
        override fun capped(alarm: Instant) = Unit
        override fun missed(alarm: Instant) = Unit
        override fun replan() = Unit
    }

    private fun shared(c: WakeUpController?) =
        WakeUpRuntime::class.java.getDeclaredField("shared").apply { isAccessible = true }.set(null, c)

    @Before fun setUp() {
        context.getSharedPreferences("wake_up", Context.MODE_PRIVATE).edit().clear().commit()
        PageHold.current = PageHold()
        controller = WakeUpController(noPort, object : WakeUpController.Memory {
            override fun load() = kept
            override fun save(w: Wake) { kept = w }
        }, machine = { WakeUpMachine(snoozes = 1) { WakeUpProof.Sum(20, 22) } })
        shared(controller)
    }

    @After fun tearDown() { shared(null); PageHold.current = PageHold(); io.github.excusemi.pulsesquared.ui.health.WakeWindowReads.reset() }

    private fun service(first: WakeState): WakeUpService {
        kept = Wake(first)
        controller.reload()
        val s = Robolectric.buildService(WakeUpService::class.java, Intent(context, WakeUpService::class.java).setAction(WakeUpService.ACTION_SHOW))
            .create().startCommand(0, 1).get()
        ShadowLooper.idleMainLooper()
        return s
    }

    /** The service renders [s]; the id its foreground notification is under, the only one of the service showing. */
    private fun render(service: WakeUpService, s: WakeState): Int {
        kept = Wake(s)
        controller.reload()
        ShadowLooper.idleMainLooper()
        val id = shadowOf(service).lastForegroundNotificationId
        assertEquals(listOf(id), manager.activeNotifications.map { it.id }.filter { it == WakeUpNotifications.ID_SERVICE || it == WakeUpNotifications.ID_ATTENTION })
        return id
    }

    private fun assertNew(before: Int, after: Int, what: String) {
        assertNotEquals("$what is a new post", before, after)
        val n = manager.getNotification(after)
        assertNotNull("$what opens full screen", n.fullScreenIntent)
    }

    @Test fun eachPhaseThatNeedsThePersonIsANewId() {
        // The quiet window, then the watch buzzing.
        val service = service(WakeState.Early(now + Duration.ofMinutes(10)))
        val quiet = shadowOf(service).lastForegroundNotificationId
        val buzz = render(service, WakeState.Buzzing(alarm, at(0), phone = true))
        assertNew(quiet, buzz, "the watch's buzz")

        // Not awake: the loud ring.
        val loud = WakeState.Ringing(alarm, at(5), WakeUpProof.Sum(20, 22), snoozesLeft = 0, loud = true)
        val loudId = render(service, loud)
        assertNew(buzz, loudId, "the loud ring")
        // A wrong sum shown: an update inside the phase keeps the id.
        assertEquals(loudId, render(service, loud.copy(proof = WakeUpProof.Sum(20, 22, wrong = true))))

        // A heavy sleeper's next stretch.
        val stretch = render(service, loud.copy(since = at(15), stretch = 1))
        assertNew(loudId, stretch, "the next stretch")

        // Stopped: the awake check, quiet, then "Are you awake?".
        val check = WakeState.AwakeCheck(alarm, at(16), at(76), at(16))
        assertEquals(stretch, render(service, check))
        val askId = render(service, check.copy(asked = at(21)))
        assertNew(stretch, askId, "the question")

        // Stopped again, the check after it, then "Still in bed?".
        val checking = render(service, WakeState.Checking(alarm, at(23), at(23)))
        assertEquals(askId, checking)
        val still = WakeState.Ringing(alarm, at(28), WakeUpProof.Sum(20, 22), snoozesLeft = 0, stillInBed = true, reRings = 1)
        val stillId = render(service, still)
        assertNew(checking, stillId, "Still in bed?")
        assertEquals(stillId, render(service, still.copy(proof = WakeUpProof.Sum(20, 22, wrong = true))))
    }

    /** The service passes on when it asks: no LifeLog read then, whose text to the watch would wait behind it. */
    @Test fun readsWaitJustBeforeAndDuringAreYouAwake() {
        val reads = io.github.excusemi.pulsesquared.ui.health.WakeWindowReads
        val service = service(WakeState.Early(now + Duration.ofMinutes(10)))
        val fresh = WakeState.AwakeCheck(alarm, now, now.plusSeconds(3600), now)
        render(service, fresh)
        assertEquals((now + WakeUpMachine.QUIET).toEpochMilli(), reads.asksAt)
        assertEquals(false, reads.paused())
        render(service, fresh.copy(lastSign = now - WakeUpMachine.QUIET + Duration.ofSeconds(30)))
        assertTrue("30 s before the question", reads.paused())
        render(service, fresh.copy(asked = now))
        assertEquals(0L, reads.asksAt)
        assertEquals(now.toEpochMilli(), reads.askedAt)
        assertEquals("the question is no ringing", false, reads.ringing)
        assertTrue("the question is open", reads.paused())
        render(service, fresh)
        assertEquals("answered", false, reads.paused())
    }

    /** The service's own question says when its text is on the watch: only then the one read during it may start. */
    @Test fun theQuestionsTextOnTheWatchIsPassedOn() {
        val reads = io.github.excusemi.pulsesquared.ui.health.WakeWindowReads
        val watch = "AA:BB:CC:DD:EE:31"
        val clock = reads.clock
        val hub = io.mockk.mockk<io.github.excusemi.pulsesquared.plugins.PluginHub>(relaxed = true)
        var arrives = false
        io.mockk.every { hub.context } returns context
        io.mockk.coEvery { hub.buzzWatch(any(), any(), any(), any(), any()) } answers { arrives }
        io.mockk.mockkObject(WakeUpRuntime)
        try {
            io.mockk.every { WakeUpRuntime.hub(any()) } returns hub
            io.github.excusemi.pulsesquared.watch.PerWatch.resetForTest()
            io.github.excusemi.pulsesquared.watch.PerWatch.linkUp(watch)
            io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(context)
                .put("${io.github.excusemi.pulsesquared.watch.WatchIds.of(watch)}/feature_on.wake_up_buzz", "on")
            for (ok in listOf(false, true)) {
                arrives = ok
                reads.reset()
                val service = service(WakeState.AwakeCheck(alarm, now, now.plusSeconds(3600), now))
                val asked = now.plusSeconds(if (ok) 1 else 0)
                render(service, WakeState.AwakeCheck(alarm, now, now.plusSeconds(3600), now, asked = asked))
                io.mockk.coVerify(atLeast = 1) { hub.buzzWatch(watch, any(), any(), any(), any()) }
                reads.clock = { asked.toEpochMilli() + reads.QUESTION_READ_MS }
                assertEquals("text on the watch: $ok", !ok, reads.paused())
                reads.clock = clock
                service.onDestroy()
            }
        } finally {
            reads.clock = clock
            io.mockk.unmockkObject(WakeUpRuntime)
            io.github.excusemi.pulsesquared.watch.PerWatch.resetForTest()
        }
    }

    /** Snoozed or done: no question is ahead and nothing rings, so no read waits. */
    @Test fun nothingHoldsReadsBackAfterASnoozeOrTheEnd() {
        val reads = io.github.excusemi.pulsesquared.ui.health.WakeWindowReads
        val soon = WakeState.AwakeCheck(alarm, now, now.plusSeconds(3600), now - WakeUpMachine.QUIET + Duration.ofSeconds(30))
        for (end in listOf(WakeState.Idle, WakeState.Snoozed(alarm, now.plusSeconds(540), 0))) {
            for (before in listOf(soon, soon.copy(asked = now))) {
                val service = service(before)
                assertTrue("$before", reads.paused())
                kept = Wake(end)
                controller.reload()
                ShadowLooper.idleMainLooper()
                assertEquals("$end", 0L, reads.asksAt)
                assertEquals("$end", 0L, reads.askedAt)
                assertEquals("$end", false, reads.ringing)
                assertEquals("$end", false, reads.paused())
                service.onDestroy()
            }
        }
    }

    @Test fun ringingAndTheQuestionAreShownAtOnce() {
        // Android 12+ may hold a new foreground notification back up to 10 s without it.
        val ring = WakeState.Ringing(alarm, at(0), WakeUpProof.Sum(20, 22), snoozesLeft = 1)
        assertEquals(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE,
            WakeUpNotifications.ringingBuilder(context, ring, WakeUpNotifications.RINGING).foregroundServiceBehavior)
        assertEquals(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE,
            WakeUpNotifications.ringingBuilder(context, ring.copy(stillInBed = true), WakeUpNotifications.RINGING).foregroundServiceBehavior)
        val ask = WakeState.AwakeCheck(alarm, at(1), at(61), at(1), asked = at(6))
        assertEquals(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE, WakeUpNotifications.askBuilder(context, ask, at(6)).foregroundServiceBehavior)
    }

    @Test fun theFirstRingAndTheRingAfterASnoozeAreNewPosts() {
        val service = service(WakeState.Early(now + Duration.ofMinutes(10)))
        val quiet = shadowOf(service).lastForegroundNotificationId
        val first = render(service, WakeState.Ringing(alarm, at(0), WakeUpProof.Sum(20, 22), snoozesLeft = 1))
        assertNew(quiet, first, "the first ring")
        // Snoozed: the service leaves the foreground with its notification and stops.
        kept = Wake(WakeState.Snoozed(alarm, at(9), 0))
        controller.reload()
        ShadowLooper.idleMainLooper()
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertTrue(manager.activeNotifications.none { it.id == WakeUpNotifications.ID_SERVICE || it.id == WakeUpNotifications.ID_ATTENTION })
        service.onDestroy()
        // The ring after the snooze starts the service again: a new post, full screen.
        val next = service(WakeState.Ringing(alarm, at(9), WakeUpProof.Sum(20, 22), snoozesLeft = 0))
        val id = shadowOf(next).lastForegroundNotificationId
        assertNotNull(manager.getNotification(id).fullScreenIntent)
        assertEquals(WakeUpNotifications.ID_ATTENTION, id)
    }

    /**
     * Without Alarms & reminders the service is not in the foreground: its timer ends the wake-up while the alarm's own
     * start is still on its way. It stops for the start it handled only, else Android ends the app; the late one is handled.
     */
    @Test fun theServiceDoesNotStopBesideAStartOnItsWay() {
        kept = Wake(WakeState.Early(now + Duration.ofMinutes(20)))
        controller.reload()
        val c = Robolectric.buildService(WakeUpService::class.java, Intent(context, WakeUpService::class.java).setAction(WakeUpService.ACTION_SHOW)).create().startCommand(0, 1)
        val s = c.get()
        ShadowLooper.idleMainLooper()
        assertEquals("runs", 0, shadowOf(s).stopSelfId)
        // Start 2 is asked for now; the timer is first.
        controller.handle(WakeEvent.TurnOff(remote = true))
        ShadowLooper.idleMainLooper()
        assertEquals("for the first start only: with a newer one Android keeps the service", 1, shadowOf(s).stopSelfId)
        // The alarm that was on its way: the same service rings.
        val due = Instant.now()
        s.onStartCommand(Intent(context, WakeUpService::class.java).setAction(WakeUpService.ACTION_EVENT)
            .putExtra("kind", WakeUpRuntime.ACTION_FIRE).putExtra(WakeUpRuntime.EXTRA_ALARM, due.toEpochMilli()).putExtra(WakeUpRuntime.EXTRA_PHONE, true), 0, 2)
        ShadowLooper.idleMainLooper()
        assertEquals(due.toEpochMilli(), controller.state.value.alarm?.toEpochMilli())
        assertTrue(controller.state.value.toString(), controller.state.value.needsService)
        assertEquals("not stopped for it", 1, shadowOf(s).stopSelfId)
        controller.handle(WakeEvent.TurnOff(remote = true))
        ShadowLooper.idleMainLooper()
        assertEquals(2, shadowOf(s).stopSelfId)
        c.destroy()
    }

    /**
     * Emulator round 3: the service runs outside the foreground (Alarms & reminders off) and the alarm's own start ends
     * the wake-up (it came too late, or you were up already). The state goes idle inside handle(): the service may stop
     * for that start only after its startForeground, else Android ends the app.
     */
    @Test fun aStartThatEndsTheWakeUpGoesToTheForegroundBeforeItStops() {
        var service: WakeUpService? = null
        val during = ArrayList<Int>()
        val port = object : WakeUpController.Port by noPort {
            // Called inside handle(), after the state was told.
            override fun missed(alarm: Instant) { during += shadowOf(service!!).stopSelfId }
        }
        controller = WakeUpController(port, object : WakeUpController.Memory {
            override fun load() = kept
            override fun save(w: Wake) { kept = w }
        }, machine = { WakeUpMachine(snoozes = 1) { WakeUpProof.Sum(20, 22) } })
        shared(controller)
        // Whole milliseconds, as the alarm's broadcast carries them.
        val late = Instant.ofEpochMilli((now - Duration.ofHours(5)).toEpochMilli())
        kept = Wake(WakeState.Early(late))
        controller.reload()
        val c = Robolectric.buildService(WakeUpService::class.java, Intent(context, WakeUpService::class.java).setAction(WakeUpService.ACTION_SHOW)).create()
        val s = c.get()
        service = s
        c.startCommand(0, 1)
        assertEquals(0, shadowOf(s).stopSelfId)
        s.onStartCommand(Intent(context, WakeUpService::class.java).setAction(WakeUpService.ACTION_EVENT)
            .putExtra("kind", WakeUpRuntime.ACTION_FIRE).putExtra(WakeUpRuntime.EXTRA_ALARM, late.toEpochMilli()).putExtra(WakeUpRuntime.EXTRA_PHONE, true), 0, 2)
        assertEquals(WakeState.Idle, controller.state.value)
        assertEquals("not stopped before startForeground", listOf(0), during)
        assertEquals("stopped for it afterwards", 2, shadowOf(s).stopSelfId)
        c.destroy()
    }
}
