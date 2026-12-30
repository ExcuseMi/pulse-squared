package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.ui.health.BackgroundHealthSync
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import io.github.excusemi.pulsesquared.ui.health.WakeWindowReads
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watchvalues.WatchCaps
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.model.H5600HealthData
import org.avmedia.gshockapi.model.StepCounterData
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The watch's own signs (steps in a read, PHONE FINDER) through the real [WakeUpService] and its [SignGate]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WakeUpWatchSignTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private var kept = Wake()
    private lateinit var controller: WakeUpController
    private val now = Instant.now()

    /** The awake check: stopped 6.5 min ago, the question open since 90 s. */
    private val stopped = now - Duration.ofSeconds(390)
    private val asked = WakeState.AwakeCheck(stopped - Duration.ofMinutes(5), stopped, stopped + WakeUpMachine.AWAKE_HOUR, stopped, asked = now - Duration.ofSeconds(90))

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
        WakeWindowReads.reset()
        controller = WakeUpController(noPort, object : WakeUpController.Memory {
            override fun load() = kept
            override fun save(w: Wake) { kept = w }
        }, machine = { WakeUpMachine(snoozes = 1, watchConnected = true, awakeCheck = true) { WakeUpProof.Sum(20, 22) } })
        shared(controller)
    }

    private var service: WakeUpService? = null

    @After fun tearDown() {
        service?.onDestroy()
        shared(null)
        PageHold.current = PageHold()
        WakeWindowReads.reset()
    }

    private fun start(s: WakeState) {
        kept = Wake(s)
        controller.reload()
        service = Robolectric.buildService(WakeUpService::class.java, Intent(context, WakeUpService::class.java).setAction(WakeUpService.ACTION_SHOW))
            .create().startCommand(0, 1).get()
        ShadowLooper.idleMainLooper()
        assertEquals(s, controller.state.value)
    }

    /** A read done [at] seconds after the stop (26 s long) that found [steps] new steps. */
    private fun read(at: Long, steps: Long, watch: String = "gshock-aa0000000031") {
        val done = stopped.toEpochMilli() + at * 1000
        Events.emit(EventKind.WATCH_HEALTH_READ_DONE, Actor.app("Health"), mapOf(EventText.STEPS_ADDED to EventField(steps, unit = "steps")),
            watch = watch, startedAt = done - 26_000, at = done)
        ShadowLooper.idleMainLooper()
    }

    private fun unlock() {
        context.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        ShadowLooper.idleMainLooper()
    }

    /** 6 steps before the read ahead of the question, 5 after it: 11 in one walk end the check. */
    @Test fun fewStepsSplitOverTwoReadsEndTheCheck() {
        start(asked)
        read(80, 0)
        read(206, 6)
        assertEquals("6 are too few", asked, controller.state.value)
        read(386, 5)
        assertEquals(WakeState.Idle, controller.state.value)
    }

    /** The same steps over more than one read of the 4 min reads covers: stray steps of a person in bed. */
    @Test fun theSameFewStepsSpreadTooWideDoNot() {
        start(asked)
        read(40, 0)
        read(206, 6)
        read(386, 5)
        assertEquals(asked, controller.state.value)
        // Each part counts once and for its own time only.
        read(560, 4)
        read(740, 5)
        assertEquals(asked, controller.state.value)
    }

    /** Steps that may be from before the stop (the first read after it) are not added up. */
    @Test fun stepsFromBeforeTheStopAreNotAddedUp() {
        start(asked)
        read(-100, 0)
        read(60, 6)
        read(240, 5)
        assertEquals("the first read spans the stop", asked, controller.state.value)
    }

    @Test fun aReadThatBeganBeforeTheStopIsNoStart() {
        start(asked)
        read(10, 0)
        read(150, 6)
        read(300, 5)
        assertEquals(asked, controller.state.value)
    }

    /** Two watches count the same walk: their steps are not added to each other. */
    @Test fun theStepsOfTwoWatchesAreNotAddedUp() {
        start(asked)
        for (w in listOf("gshock-aa0000000031", "gshock-aa0000000032")) { read(80, 0, w); read(206, 6, w) }
        assertEquals(asked, controller.state.value)
    }

    /** An unlock is no sign, and does not hide the steps of a read just after it. */
    @Test fun anUnlockJustBeforeDoesNotHideTheSteps() {
        start(asked)
        unlock()
        assertEquals("the unlock alone is no proof", asked, controller.state.value)
        read(386, 12)
        assertEquals(WakeState.Idle, controller.state.value)
    }

    @Test fun anUnlockJustBeforeDoesNotHidePhoneFinder() {
        val buzz = WakeState.Buzzing(now, now, phone = true)
        start(buzz)
        unlock()
        assertEquals("the unlock stops no buzz", buzz, controller.state.value)
        Events.emit(EventKind.WATCH_BUTTON_PRESSED, Actor.app("Watch"), watch = "gshock-aa0000000031")
        ShadowLooper.idleMainLooper()
        assertTrue("${controller.state.value}", controller.state.value is WakeState.AwakeCheck)
    }

    /** The whole way: the open question starts the read, its steps reach the service, the check ends. */
    @Test fun theReadDuringTheQuestionEndsTheCheckThroughTheService() {
        val watch = "AA:BB:CC:DD:EE:33"
        fun day(steps: Int) = StepCounterData(timestamp = LocalDateTime.now(), hourlySteps = emptyList(), dailyHistory = emptyList(),
            currentDaySteps = steps, h5600 = H5600HealthData())
        PerWatch.resetForTest()
        mockkObject(WatchCaps)
        try {
            every { WatchCaps.has(any(), any(), any()) } returns true
            val repo = mockk<GShockRepository>(relaxed = true)
            coEvery { repo.onWatch<Any?>(any(), any()) } coAnswers { secondArg<suspend () -> Any?>().invoke() }
            coEvery { repo.getStepCount() } returns day(112)
            runBlocking { H5600Session.store(day(100), WatchIds.of(watch)) }
            BackgroundHealthSync(context, repo, mockk(relaxed = true))
            PerWatch.linkUp(watch)
            val open = asked.copy(asked = Instant.ofEpochMilli(System.currentTimeMillis() - 61_000))
            WakeWindowReads.questionShown(open.asked!!.toEpochMilli())
            start(open)
            val end = System.currentTimeMillis() + 10_000
            while (controller.state.value !is WakeState.Idle && System.currentTimeMillis() < end) { Thread.sleep(20); ShadowLooper.idleMainLooper() }
            assertEquals(WakeState.Idle, controller.state.value)
        } finally {
            unmockkObject(WatchCaps)
            PerWatch.resetForTest()
            H5600Session.clear()
        }
    }
}
