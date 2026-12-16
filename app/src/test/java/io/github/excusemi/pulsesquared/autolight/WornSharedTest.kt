package io.github.excusemi.pulsesquared.autolight

import io.github.excusemi.pulsesquared.autoface.AutoFaceInput
import io.github.excusemi.pulsesquared.autoface.AutoFaceState
import io.github.excusemi.pulsesquared.autoface.FaceFacts
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The face and the light and sound routines read one worn judgement ([Worn]). Made-up values. */
class WornSharedTest {
    private val zone = ZoneId.of("UTC")
    private fun at(h: Int, m: Int = 0) = ZonedDateTime.of(2026, 3, 4, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private fun face(st: AutoFaceState, input: AutoFaceInput) = FaceFacts.step(st, input, zone, 120 to 105)

    /** A run of trusted heart rates every 5 min from [from] to [to]. */
    private fun run(from: Long, to: Long) = (from..to step 5 * 60_000L).map { it to 80 }

    /** One read at [now], as the runner does it: the history's verdicts into the shared marks, those into the face. */
    private fun read(m: WornMarks, st: AutoFaceState, now: Long, steps: Long, hr: List<Pair<Long, Int>>, hours: List<Pair<Long, Int>>, anyHr: List<Long> = hr.map { it.first }): Pair<WornMarks, AutoFaceState> {
        val off = AutoLightPlan.offWrist(now, hr, hours, anyHr)
        val hrAt = AutoLightPlan.lastHeartRate(now, hr, hours, anyHr) ?: 0L
        val after = Worn.read(m, now, steps, 90, off, hrAt)
        return after to face(st, AutoFaceInput.Values(now, steps, 90, offWrist = off, hrAt = hrAt, worn = after))
    }

    @Test fun risingStepsWithAThinHeartRateAreWornForBoth() {
        // Heart rate all along to 22:10, then none: the history says taken off. The hour that started before the
        // last value holds the walk, so the history does not see it.
        val hr = run(at(21, 0), at(22, 10))
        val hours = listOf(at(21) to 300, at(22) to 400)
        var m = WornMarks(wornAt = at(22, 10), steps = 1000, hr = 90)
        var st = AutoFaceState(tick = at(22, 10), wornAt = at(22, 10), steps = 1000, hr = 90)
        assertTrue(AutoLightPlan.offWrist(at(22, 45), hr, hours))
        read(m, st, at(22, 45), 1250, hr, hours).let { (a, b) -> m = a; st = b }
        assertTrue(Worn.worn(m, at(22, 45)))
        assertTrue(FaceFacts.worn(st, at(22, 45)))
        // Later, in the next hour with no read yet: the light and sound routines say worn, as the face does.
        assertTrue(Worn.worn(m, at(23, 0)))
        assertTrue(FaceFacts.worn(st, at(23, 0)))
        assertEquals(m.wornAt, st.wornAt)
        assertTrue(Worn.describe(m, at(23, 0)), "250 steps since the read before" in Worn.describe(m, at(23, 0)))
        // The face's own rule (no kept marks given) comes to the same.
        val own = face(AutoFaceState(tick = at(22, 10), wornAt = at(22, 10), steps = 1000, hr = 90),
            AutoFaceInput.Values(at(22, 45), 1250, 90, offWrist = true))
        assertTrue(FaceFacts.worn(own, at(23, 0)))
    }

    @Test fun aRealTakeOffIsNotWornForBoth() {
        // Heart rate all along to 14:00, then none, and the steps stay put.
        val hr = run(at(13, 0), at(14, 0))
        val hours = listOf(at(13) to 200, at(14) to 0)
        var m = WornMarks(wornAt = at(14, 0), steps = 500, hr = 90)
        var st = AutoFaceState(tick = at(14, 0), wornAt = at(14, 0), steps = 500, hr = 90)
        read(m, st, at(14, 15), 500, hr, hours).let { (a, b) -> m = a; st = b }
        assertTrue(Worn.worn(m, at(14, 15)))
        read(m, st, at(14, 35), 500, hr, hours).let { (a, b) -> m = a; st = b }
        assertFalse(Worn.worn(m, at(14, 35)))
        assertFalse(FaceFacts.worn(st, at(14, 35)))
        assertEquals(at(14, 35), m.offAt)
        assertEquals(m.offAt, st.offAt)
        assertTrue(Worn.describe(m, at(14, 40)), Worn.describe(m, at(14, 40)).startsWith("taken off, seen 5 min ago"))
        assertTrue(Worn.describe(m, at(14, 40)), "no heart rate sample at all for 30 min" in Worn.describe(m, at(14, 40)))
        // A few steps from handling it do not put it back on.
        read(m, st, at(14, 50), 520, hr, hours).let { (a, b) -> m = a; st = b }
        assertFalse(Worn.worn(m, at(14, 50)))
        assertFalse(FaceFacts.worn(st, at(14, 50)))
    }

    @Test fun lowReliabilitySamplesAreNotAStoppedHeartRate() {
        // Trusted heart rate all along to 9:00, then only low reliability samples: the sensor still reads a wrist.
        val hr = run(at(8, 0), at(9, 0))
        val low = (at(9, 5)..at(9, 40) step 5 * 60_000L).toList()
        val hours = listOf(at(8) to 300, at(9) to 10)
        assertFalse(AutoLightPlan.offWrist(at(9, 45), hr, hours, hr.map { it.first } + low))
        var m = WornMarks(wornAt = at(9, 0), steps = 400, hr = 90)
        var st = AutoFaceState(tick = at(9, 0), wornAt = at(9, 0), steps = 400, hr = 90)
        read(m, st, at(9, 45), 400, hr, hours, hr.map { it.first } + low).let { (a, b) -> m = a; st = b }
        assertEquals(0L, m.offAt)
        assertTrue(Worn.worn(m, at(9, 45)))
        // Without those samples it is a take off.
        assertTrue(AutoLightPlan.offWrist(at(9, 45), hr, hours, hr.map { it.first }))
    }

    @Test fun aFewStepsKeepATrustedGapWorn() {
        // Trusted heart rate all along to 9:00, none after, but a few steps since the read before: not taken off.
        val hr = run(at(8, 0), at(9, 0))
        val hours = listOf(at(8) to 300, at(9) to 10)
        var m = WornMarks(wornAt = at(9, 0), steps = 400, hr = 90)
        var st = AutoFaceState(tick = at(9, 0), wornAt = at(9, 0), steps = 400, hr = 90)
        assertTrue(AutoLightPlan.offWrist(at(9, 45), hr, hours))
        read(m, st, at(9, 45), 410, hr, hours).let { (a, b) -> m = a; st = b }
        assertEquals(0L, m.offAt)
        assertTrue(Worn.worn(m, at(9, 45)))
        assertTrue(FaceFacts.worn(st, at(9, 45)))
    }
}
