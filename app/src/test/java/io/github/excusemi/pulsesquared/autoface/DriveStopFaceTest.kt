package io.github.excusemi.pulsesquared.autoface

import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.phoneevents.DrivingDetector
import io.github.excusemi.pulsesquared.phoneevents.PhoneActivity
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone's signals, stepped through time, to the face writes: the drive's end is decided once, by the stop window
 * and the grace after it, and the face follows at once; a stop shorter than both never reaches the face.
 */
class DriveStopFaceTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(h: Int, m: Int, s: Int = 0) = ZonedDateTime.of(2026, 12, 7, h, m, s, 0, zone).toInstant().toEpochMilli()

    private val driveFace = Face(Face.TIME_ONLY)
    private val rules = ValueRules(listOf(ValueRule(driveFace, Rule(listOf(Condition.Driving())))), Face.CUSTOM_STEPS)
    private val start = at(16, 30)
    private val scope = TestScope()
    /** Wall clock time that passed while the phone slept: the in-app timer (uptime) stood still. */
    private var slept = 0L
    private fun now() = start + scope.testScheduler.currentTime + slept
    /** The phone alarm the detector asked for (null: none or cancelled). */
    private var alarm: Long? = null
    private var st = AutoFaceState(tick = start, hrMode = "always", wornAt = start, steps = 3000, hr = 70, stepGoal = 8000)
    /** Each face written, with its time. */
    private val writes = ArrayList<Pair<Long, Face>>()
    private val log = ArrayList<String>()
    private val detector = DrivingDetector(
        scope, post = { k, _ -> face(AutoFaceInput.Driving(now(), k == EventKind.DRIVING_STARTED)) },
        wasDriving = { false }, lastStopAt = { null }, log = { log += it }, atHome = { false }, lastArrival = { null }, now = ::now,
        wake = { alarm = it },
    )

    private fun face(input: AutoFaceInput) {
        val d = FaceRulesPlan.step(rules, st, input, zone, ConditionsSnapshot(LocalDateTime.now()), false)
        st = d.state
        d.show?.let { writes += input.at to it }
    }

    /** Runs the clock to [t], with the face's minute tick on the way. */
    private fun until(t: Long) {
        while (now() < t) {
            scope.advanceTimeBy(minOf(60_000L, t - now())); scope.runCurrent()
            face(AutoFaceInput.Tick(now()))
        }
    }

    private fun vehicle(on: Boolean) = detector.onActivity(if (on) PhoneActivity.IN_VEHICLE else PhoneActivity.STILL, true, now())

    @Test fun theFaceChangesWhenTheStopWindowEndsTheDrive() {
        face(AutoFaceInput.Tick(start))
        until(at(16, 40)); vehicle(true)
        until(at(17, 0, 18)); vehicle(false)
        until(at(17, 10))
        // Driving at 16:40, the day face the moment the 2 min stop window and its 60 s grace end, nothing later.
        assertEquals(listOf(at(16, 40) to driveFace, at(17, 3, 18) to Face.CUSTOM_STEPS), writes)
        val ended = log.filter { "drive ended" in it }
        assertEquals(ended.toString(), 1, ended.size)
        assertTrue(ended[0], ended[0].startsWith("Phone events: drive ended: stopped 2 min (no vehicle signal since "))
    }

    @Test fun aShortStopNeverReachesTheFace() {
        face(AutoFaceInput.Tick(start))
        until(at(16, 40)); vehicle(true)
        // A red light: still for 90 s, then on again.
        until(at(17, 0, 18)); vehicle(false)
        until(at(17, 1, 48)); vehicle(true)
        until(at(17, 20))
        assertEquals(listOf(at(16, 40) to driveFace), writes)
        assertTrue(log.toString(), log.any { it.startsWith("Phone events: short stop, still driving") && "after 90 s" in it })
        assertTrue(log.none { "drive ended" in it })
    }

    @Test fun thePhoneAlarmEndsTheDriveOnTimeWhileThePhoneSleeps() {
        face(AutoFaceInput.Tick(start))
        until(at(16, 40)); vehicle(true)
        until(at(17, 14, 32)); vehicle(false)
        assertEquals(at(17, 17, 32), alarm)
        // Deep sleep in a pocket: the wall clock goes on, the timer does not; the alarm wakes the phone on time.
        slept += at(17, 17, 32) - now()
        detector.checkStop()
        assertEquals(listOf(at(16, 40) to driveFace, at(17, 17, 32) to Face.CUSTOM_STEPS), writes)
        assertEquals(null, alarm)
        val ended = log.single { "drive ended" in it }
        assertTrue(ended, ended.endsWith("by the phone alarm, 0 s after the grace"))
        // The timer that comes later ends nothing more.
        until(at(17, 30))
        assertEquals(2, writes.size)
    }

    @Test fun walkingJustOverTheWindowThenDrivingAgainIsTheSameDrive() {
        face(AutoFaceInput.Tick(start))
        until(at(16, 40)); vehicle(true)
        // Slow traffic taken as walking for 2 min 11 s, then in a vehicle again: one drive, no face write in between.
        until(at(17, 5)); detector.onActivity(PhoneActivity.WALKING, true, now())
        until(at(17, 7, 11)); vehicle(true)
        until(at(17, 20))
        assertEquals(listOf(at(16, 40) to driveFace), writes)
        assertTrue(log.none { "drive ended" in it })
        assertTrue(log.toString(), log.any { it.startsWith("Phone events: the same drive goes on") && "after 131 s" in it })
        assertEquals(null, alarm)
    }

    @Test fun anAlarmBeforeTheWindowEndsNothing() {
        face(AutoFaceInput.Tick(start))
        until(at(16, 40)); vehicle(true)
        until(at(17, 0)); vehicle(false)
        slept += 60_000
        detector.checkStop()
        assertEquals(listOf(at(16, 40) to driveFace), writes)
        assertTrue(log.none { "drive ended" in it })
    }

    @Test fun withoutTheAlarmTheNextSignalEndsTheDriveAtOnceAndSaysHowLate() {
        face(AutoFaceInput.Tick(start))
        until(at(16, 40)); vehicle(true)
        until(at(17, 14, 32)); detector.onActivity(PhoneActivity.WALKING, true, now())
        // No alarm came (Android dropped it): asleep 6.5 min, then a signal.
        slept += 6 * 60_000L + 30_000
        detector.onActivity(PhoneActivity.STILL, true, now())
        assertEquals(listOf(at(16, 40) to driveFace, at(17, 21, 2) to Face.CUSTOM_STEPS), writes)
        val ended = log.single { "drive ended" in it }
        assertTrue(ended, ended.endsWith("by the next signal, 210 s after the grace"))
        until(at(17, 30))
        assertEquals(2, writes.size)
    }
}
