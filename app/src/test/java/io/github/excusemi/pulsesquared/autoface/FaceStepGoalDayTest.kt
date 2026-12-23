package io.github.excusemi.pulsesquared.autoface

import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The step goal counts only steps read on the same local day: after midnight yesterday's count reaches no goal. */
class FaceStepGoalDayTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(day: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 5, day, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private val marks = 120 to 100
    private val base = ConditionsSnapshot(LocalDateTime.of(2026, 5, 1, 0, 0))

    private fun readAt(at: Long, steps: Long): AutoFaceState {
        val st = AutoFaceState(tick = at - 60_000, wornAt = at - 60_000, steps = 10, hr = 60, stepGoal = 6000)
        return FaceFacts.step(st, AutoFaceInput.Values(at, steps, 61, stepGoal = 6000), zone, marks)
    }

    @Test fun theGoalReachedInTheEveningHoldsThatDay() {
        val st = readAt(at(4, 22, 30), 7000)
        assertEquals(true, FaceFacts.snapshot(base, st, at(4, 23, 50), zone).stepGoal)
        assertTrue(FaceFacts.describe(st, WatchFace(), null, at(4, 23, 50), zone).contains("steps 7000 of 6000"))
    }

    @Test fun afterMidnightYesterdaysStepsReachNoGoalUntilTheFirstRead() {
        val st = readAt(at(4, 22, 30), 7000)
        val after = at(5, 0, 3)
        assertEquals(false, FaceFacts.snapshot(base, st, after, zone).stepGoal)
        assertTrue(FaceFacts.describe(st, WatchFace(), null, after, zone).contains("steps not read today of 6000"))
        // Today's first read counts again.
        val read = FaceFacts.step(st, AutoFaceInput.Values(at(5, 0, 5), 12, 61), zone, marks)
        assertEquals(12L, read.stepsOn(at(5, 0, 6), zone))
    }

    /** Read at 23:59:55, handled at 00:00:05 (the history's wait): the steps keep the read's day and reach no goal today. */
    @Test fun aReadJustBeforeMidnightHandledAfterItKeepsItsDay() {
        val st = AutoFaceState(tick = at(4, 23, 50), wornAt = at(4, 23, 50), steps = 10, hr = 60, stepGoal = 6000)
        val readAt = at(4, 23, 59) + 55_000
        val handled = FaceFacts.step(st, AutoFaceInput.Values(at(5, 0, 0) + 5_000, 7000, 61, stepGoal = 6000, stepsAt = readAt), zone, marks)
        assertEquals(readAt, handled.stepsAt)
        assertEquals(null, handled.stepsOn(at(5, 0, 1), zone))
        assertEquals(false, FaceFacts.snapshot(base, handled, at(5, 0, 1), zone).stepGoal)
    }

    @Test fun aStateKeptWithoutTheReadTimeCountsNoSteps() {
        val st = AutoFaceState(steps = 7000, stepGoal = 6000)
        assertEquals(false, FaceFacts.snapshot(base, st, at(4, 12), zone).stepGoal)
    }
}
