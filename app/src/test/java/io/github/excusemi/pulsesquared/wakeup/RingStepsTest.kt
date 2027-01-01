package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import java.time.Duration
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.SensorEventBuilder
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSensor
import org.robolectric.shadows.ShadowSystemClock

/** Ten steps in a row with the phone stop the watch's buzz and count in the checks after it, not the one of picking the phone up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RingStepsTest {
    private val start = 1_000_000L

    @Test fun tenDetectedStepsStopIt() {
        val r = RingSteps(start)
        assertEquals(9, (0 until 20).indexOfFirst { r.detector(start + it * 600L, start + it * 600L) })
        assertEquals(10L, r.count)
    }

    @Test fun tenStepsOfTheCounterStopIt() {
        val r = RingSteps(start)
        assertFalse(r.counter(start, start, 500))
        assertEquals(10, (1..20).first { r.counter(start + it * 600L, start + it * 600L, 500L + it) })
    }

    @Test fun theTwoSensorsAreNotAdded() {
        val r = RingSteps(start)
        r.counter(start, start, 500)
        repeat(9) { i -> val t = start + 600L * (i + 1); assertFalse(r.detector(t, t)); assertFalse(r.counter(t, t, 501L + i)) }
        assertEquals(9L, r.count)
    }

    @Test fun looseStepsDoNotAddUp() {
        val r = RingSteps(start)
        repeat(30) { i -> val t = start + i * (RingSteps.GAP_MS + 1); assertFalse(r.detector(t, t)) }
    }

    @Test fun aLateBatchFromBeforeDoesNotCount() {
        val r = RingSteps(start)
        r.counter(start, start - 30_000, 500)
        // Stamped before the buzz.
        assertFalse(r.counter(start + 100, start - 200, 540))
        assertFalse(r.detector(start + 100, start - 200))
        // Stamped after it by its last step, but it holds the steps before.
        assertFalse(r.counter(start + 2_000, start + 1_900, 560))
        assertEquals(0L, r.count)
        assertFalse(r.counter(start + 6_000, start + 6_000, 569))
        assertTrue(r.counter(start + 7_000, start + 7_000, 570))
    }

    @Test fun aSlowWalkToldInBatchesGetsThere() {
        val r = RingSteps(start)
        r.counter(start, start, 500)
        // Four steps every 10 s; the first batch may hold steps from before.
        assertEquals(4, (1..10).first { val t = start + it * 10_000L; r.counter(t, t, 500L + it * 4) })
    }

    @Test fun aSensorWithAnotherClockStillCounts() {
        val r = RingSteps(50_000_000L)
        assertEquals(9, (0 until 20).indexOfFirst { r.detector(50_000_000L + it * 600L, 1_000L + it * 600L) })
    }

    // ---- The running service --------------------------------------------------------------------------------------

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val sensors get() = shadowOf(context.getSystemService(SensorManager::class.java))
    private val detector by lazy { ShadowSensor.newInstance(Sensor.TYPE_STEP_DETECTOR) }
    private var kept = Wake()
    private lateinit var controller: WakeUpController
    private val events = mutableListOf<String>()

    private fun shared(c: WakeUpController?) =
        WakeUpRuntime::class.java.getDeclaredField("shared").apply { isAccessible = true }.set(null, c)

    @Before fun setUp() {
        context.getSharedPreferences("wake_up", Context.MODE_PRIVATE).edit().clear().commit()
        sensors.addSensor(detector)
        controller = WakeUpController(object : WakeUpController.Port {
            override fun keepRunning() = Unit
            override fun snoozeAlarm(at: Instant?) = Unit
            override fun backupAlarm(at: Instant?) = Unit
            override fun record(r: WakeUpRecord) = Unit
            override fun capped(alarm: Instant) = Unit
            override fun missed(alarm: Instant) = Unit
            override fun replan() = Unit
            override fun log(line: (clock: (Instant) -> String) -> String?) { line { "07:00" }?.let { events += it } }
        }, object : WakeUpController.Memory {
            override fun load() = kept
            override fun save(w: Wake) { kept = w }
        }, machine = { WakeUpMachine(snoozes = 1, awakeCheck = true) { WakeUpProof.Sum(20, 22) } })
        shared(controller)
    }

    @After fun tearDown() = shared(null)

    private fun set(s: WakeState) { kept = Wake(s); controller.reload(); ShadowLooper.idleMainLooper() }

    private fun steps(n: Int, everyMs: Long = 500) = repeat(n) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(everyMs))
        sensors.sendSensorEventToListeners(SensorEventBuilder.newBuilder().setSensor(detector)
            .setTimestamp(SystemClock.elapsedRealtimeNanos()).setValues(floatArrayOf(1f)).build())
        ShadowLooper.idleMainLooper()
    }

    private fun service(s: WakeState): WakeUpService {
        set(s)
        return Robolectric.buildService(WakeUpService::class.java, Intent(context, WakeUpService::class.java).setAction(WakeUpService.ACTION_SHOW))
            .create().startCommand(0, 1).get().also { ShadowLooper.idleMainLooper() }
    }

    /** Settled: stopped 3 min ago, no sign since. */
    private fun check() = Instant.now().let { WakeState.AwakeCheck(it.minusSeconds(300), it.minusSeconds(180), it.plusSeconds(3_000), it.minusSeconds(180)) }

    @Test fun tenStepsEndTheQuietAwakeCheckNineOrLooseOnesDoNot() {
        val check = check()
        val service = service(check)
        steps(12, everyMs = RingSteps.GAP_MS + 1_000)
        assertEquals("loose steps", check, controller.state.value)
        // An unlock just before is no sign and holds no walk back.
        context.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        ShadowSystemClock.advanceBy(Duration.ofMillis(RingSteps.GAP_MS + 1))
        steps(9)
        assertEquals(check, controller.state.value)
        steps(1)
        assertEquals(WakeState.Idle, controller.state.value)
        assertTrue("$events", events.any { "phone steps: 10" in it })
        service.onDestroy()
    }

    /** The question opening in the middle of a walk does not start the count again. */
    @Test fun tenStepsAnswerTheOpenQuestion() {
        val check = check()
        val service = service(check)
        steps(5)
        val asked = check.copy(asked = Instant.now())
        set(asked)
        steps(4)
        assertEquals(asked, controller.state.value)
        ShadowSystemClock.advanceBy(Duration.ofMillis(RingSteps.GAP_MS + 1))
        steps(1)
        assertEquals("a pause starts anew", asked, controller.state.value)
        ShadowSystemClock.advanceBy(Duration.ofMillis(RingSteps.GAP_MS + 1))
        steps(5)
        set(asked.copy(asked = asked.asked!!.plusMillis(1)))
        steps(5)
        assertEquals(WakeState.Idle, controller.state.value)
        service.onDestroy()
    }

    /** Stopped by steps and walking on: the check's first minute only restarts the quiet time, the same walk ends it after. */
    @Test fun aWalkThatGoesOnEndsTheCheckOnceSettled() {
        val now = Instant.now()
        val fresh = WakeState.AwakeCheck(now, now, now.plusSeconds(3_600), now)
        val service = service(fresh)
        steps(10)
        val restarted = controller.state.value as WakeState.AwakeCheck
        assertTrue(restarted.lastSign > now)
        // A minute later, still the same walk.
        set(restarted.copy(stopped = now.minusSeconds(61)))
        steps(41)
        assertEquals(WakeState.Idle, controller.state.value)
        service.onDestroy()
    }

    @Test fun tenStepsRestartTheQuietTimeAfterAStoppedBuzz() {
        val at = Instant.now().minusSeconds(120)
        val check = WakeState.Checking(at, at, at, firstSign = at, afterBuzz = true)
        val service = service(check)
        steps(12, everyMs = RingSteps.GAP_MS + 1_000)
        ShadowSystemClock.advanceBy(Duration.ofMillis(RingSteps.GAP_MS + 1))
        steps(9)
        assertEquals(check, controller.state.value)
        steps(1)
        assertTrue((controller.state.value as WakeState.Checking).lastSign > at)
        service.onDestroy()
    }

    /** After a done proof "Still in bed?" rings without asking and the watch is read seldom: one step still does. */
    @Test fun oneStepStillCountsAfterADoneProof() {
        val at = Instant.now().minusSeconds(120)
        val service = service(WakeState.Checking(at, at, at))
        steps(1)
        assertTrue((controller.state.value as WakeState.Checking).lastSign > at)
        service.onDestroy()
    }

    @Test fun nineStepsDoNotStopTheBuzzTenDoAndTheNextBuzzCountsAnew() {
        val now = Instant.now()
        set(WakeState.Buzzing(now, now, phone = true))
        val service = Robolectric.buildService(WakeUpService::class.java, Intent(context, WakeUpService::class.java).setAction(WakeUpService.ACTION_SHOW))
            .create().startCommand(0, 1).get()
        ShadowLooper.idleMainLooper()
        steps(9)
        assertTrue(controller.state.value is WakeState.Buzzing)
        steps(1)
        val check = controller.state.value as WakeState.AwakeCheck
        assertTrue("$events", events.any { "phone steps: 10" in it })
        // No answer: it buzzes again.
        set(WakeState.Buzzing(now, now.plusSeconds(1), phone = true, awakeUntil = check.until))
        steps(9)
        assertTrue(controller.state.value is WakeState.Buzzing)
        steps(1)
        assertTrue(controller.state.value is WakeState.AwakeCheck)
        service.onDestroy()
    }
}
