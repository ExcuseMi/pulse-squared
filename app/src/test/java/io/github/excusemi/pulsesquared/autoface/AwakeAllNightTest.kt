package io.github.excusemi.pulsesquared.autoface

import io.github.excusemi.pulsesquared.autolight.Place
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ThisNight
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.conditions.Wake
import io.github.excusemi.pulsesquared.utils.NightGuard
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Awake all night, on a fake clock: the 05:00 rollover starts the next night, and a health read with new steps at 05:12
 * is no waking up (the face's position path and values path agree, and the routines' "after waking up" too). The last
 * sleep began 2026-12-18 03:00, so the night of 2026-12-18 (ending 2026-12-19 05:00) had none.
 */
class AwakeAllNightTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(day: Int, h: Int, m: Int = 0, s: Int = 0) = ZonedDateTime.of(2026, 12, day, h, m, s, 0, zone).toInstant().toEpochMilli()
    private val marks = 120 to 100
    private val scoreFace = Face(Face.CUSTOM, "sleep_score_and_level")
    private val rules = ValueRules(listOf(ValueRule(scoreFace, Rule(listOf(Condition.AfterWaking(60))))), Face.CUSTOM_STEPS)

    /** At 04:33 on the 19th: woke up on the 18th, the last record the night to the morning of the 17th. */
    private fun before() = AutoFaceState(tick = at(19, 4, 33, 54), steps = 258, hr = 70, wornAt = at(19, 4, 33), hrMode = "always",
        sleepDate = "2026-12-17", sleepBefore = "2026-12-17", wokeUpAt = at(18, 12, 0),
        winner = FaceRules.encode(Face.CUSTOM_STEPS), winnerRule = -1)

    private fun step(st: AutoFaceState, input: AutoFaceInput, slept: Boolean = false) =
        FaceRulesPlan.step(rules, st, input, zone, ConditionsSnapshot(LocalDateTime.now()), false, marks, slept = slept)

    @Test fun theNightNowRollsOverAt5() {
        assertEquals(LocalDate.of(2026, 12, 17), ThisNight.evening(at(19, 4, 33), zone))
        assertEquals(LocalDate.of(2026, 12, 18), ThisNight.evening(at(19, 5, 12), zone))
        assertEquals(at(18, 12), ThisNight.sleepFrom(at(19, 5, 12), zone))
        assertFalse(ThisNight.sleptIn(at(18, 3), at(19, 5, 12), zone))
        assertTrue(ThisNight.sleptIn(at(18, 23), at(19, 5, 12), zone))
        assertFalse(ThisNight.recordOf("2026-12-18", at(19, 5, 12), zone))
        assertTrue(ThisNight.recordOf("2026-12-19", at(19, 5, 12), zone))
    }

    @Test fun aValuesReadAt0512AfterTheRolloverIsNoWakingUp() {
        // 05:02: the position path rolls over, woke up false.
        val rolled = step(before(), AutoFaceInput.Position(at(19, 5, 2, 13), Place.Unknown, emptyList())).state
        assertEquals(0L, rolled.wokeUpAt)
        assertEquals("2026-12-17", rolled.sleepBefore)
        // 05:12: steps 258 to 269, no sleep this night: still not woken up, the face stays.
        val d = step(rolled, AutoFaceInput.Values(at(19, 5, 12, 33), 269, 72, sleepDate = "2026-12-17"))
        assertEquals(0L, d.state.wokeUpAt)
        assertNull(d.show)
        assertEquals(-1, d.pick?.index)
    }

    @Test fun theValuesReadAloneRollsOverToo() {
        // No tick in between: the values path itself rolls over and agrees.
        val d = step(before(), AutoFaceInput.Values(at(19, 5, 12, 33), 269, 72, sleepDate = "2026-12-17"))
        assertEquals(0L, d.state.wokeUpAt)
        assertEquals("2026-12-17", d.state.sleepBefore)
    }

    @Test fun aSleepOfThisNightMakesTheMorningStepsWakingUp() {
        val rolled = step(before(), AutoFaceInput.Position(at(19, 5, 2), Place.Unknown, emptyList())).state
        // The phone's sleep began this night (ended before 05:00): the first steps are waking up.
        assertEquals(at(19, 5, 12), step(rolled, AutoFaceInput.Values(at(19, 5, 12), 269, 72), slept = true).state.wokeUpAt)
        // This night's record came in: a sleep end of this night.
        assertEquals(at(19, 5, 12), step(rolled, AutoFaceInput.Values(at(19, 5, 12), 269, 72, sleepDate = "2026-12-19")).state.wokeUpAt)
        // An older night's record arriving late is not this night's.
        assertEquals(0L, step(rolled, AutoFaceInput.Values(at(19, 5, 12), 269, 72, sleepDate = "2026-12-18")).state.wokeUpAt)
    }

    @Test fun aMorningDriveEndAfterNoSleepIsNoWakingUp() {
        val driving = before().copy(driving = true, drivingSince = at(19, 4, 50))
        assertEquals(0L, step(driving, AutoFaceInput.Driving(at(19, 5, 30), false)).state.wokeUpAt)
        assertEquals(at(19, 5, 30), step(driving, AutoFaceInput.Driving(at(19, 5, 30), false), slept = true).state.wokeUpAt)
    }

    @Test fun routinesAfterWakingAgree() {
        val window = listOf(NightGuard.Span(23 * 60, 7 * 60))
        // Asleep 03:00 to 12:00 on the 18th, then awake all night.
        val events = listOf(true to at(18, 3), false to at(18, 12))
        assertEquals(at(18, 12), Wake.of(events, false, window, at(19, 4, 33), zone).at)
        assertNull(Wake.of(events, false, window, at(19, 5, 12), zone).at)
        // A night's sleep from 23:00 to 04:30: still woken up after 05:00.
        val night = events + listOf(true to at(18, 23), false to at(19, 4, 30))
        assertEquals(at(19, 4, 30), Wake.of(night, false, window, at(19, 5, 12), zone).at)
    }

    private val window = listOf(NightGuard.Span(23 * 60, 7 * 60))
    private fun rolled() = step(before(), AutoFaceInput.Position(at(19, 5, 2), Place.Unknown, emptyList())).state

    @Test fun aRecordAfter11IsWakingUp() {
        val st = rolled()
        // Steps after 11:00 alone are outside the morning's window.
        assertEquals(0L, step(st, AutoFaceInput.Values(at(19, 11, 30), 300, 72, sleepDate = "2026-12-17"), slept = true).state.wokeUpAt)
        // This night's record at 11:30, no new steps: the night has ended, woken up.
        val d = step(st, AutoFaceInput.Values(at(19, 11, 30), 258, 72, sleepDate = "2026-12-19", sleepScore = 70))
        assertEquals(at(19, 11, 30), d.state.wokeUpAt)
        // Asleep when it comes: not yet.
        assertEquals(0L, step(st.copy(asleep = true), AutoFaceInput.Values(at(19, 11, 30), 258, 72, sleepDate = "2026-12-19")).state.wokeUpAt)
    }

    @Test fun theAlarmStoppedWithoutARecordIsASleepOfThisNight() {
        // No sleep events, no record: the wake-up alarm stopped at 07:00 says a night was slept.
        assertTrue(ThisNight.slept(emptyList(), listOf(at(19, 7)), window, at(19, 7, 5), zone))
        assertTrue(ThisNight.slept(emptyList(), listOf(at(19, 7)), window, at(19, 13), zone))
        // Yesterday's alarm is no proof for this night.
        assertFalse(ThisNight.slept(emptyList(), listOf(at(18, 7)), window, at(19, 5, 12), zone))
        assertEquals(at(19, 7, 5), step(rolled(), AutoFaceInput.Values(at(19, 7, 5), 269, 72), slept = true).state.wokeUpAt)
    }

    @Test fun aSegmentEndWithoutAStartIsASleepOfThisNight() {
        // The Sleep API's segment 23:30 to 07:10, handed at 07:30; the readings never said asleep.
        val sleep = ThisNight.sleepEvents(listOf(Triple(false, at(19, 7, 30), at(18, 23, 30))))
        assertTrue(ThisNight.slept(sleep, emptyList(), window, at(19, 7, 40), zone))
        assertEquals(at(19, 7, 30), Wake.of(sleep, false, window, at(19, 7, 40), zone).at)
        // A segment with its own start gets no second one.
        assertEquals(2, ThisNight.sleepEvents(listOf(Triple(true, at(18, 23, 40), null), Triple(false, at(19, 7, 30), at(18, 23, 30)))).size)
        // A segment of the night before is not this night's.
        assertFalse(ThisNight.slept(ThisNight.sleepEvents(listOf(Triple(false, at(18, 9), at(18, 3)))), emptyList(), window, at(19, 5, 12), zone))
    }

    @Test fun aNapFollowedByNoSleepIsNoNight() {
        // Asleep 03:00 to 12:00 on the 18th, a nap 14:00 to 15:00, then awake all night.
        val events = listOf(true to at(18, 3), false to at(18, 12), true to at(18, 14), false to at(18, 15))
        assertFalse(ThisNight.slept(events, emptyList(), window, at(19, 5, 12), zone))
        assertNull(Wake.of(events, false, window, at(19, 5, 12), zone).at)
        // A long sleep by day (shift work) is a night's sleep.
        val shift = listOf(true to at(18, 14), false to at(18, 22))
        assertTrue(ThisNight.slept(shift, emptyList(), window, at(19, 5, 12), zone))
        assertEquals(at(18, 22), Wake.of(shift, false, window, at(19, 5, 12), zone).at)
        // A night-time sleep after older starts: found (the noon rule, not none).
        val later = events + listOf(true to at(18, 23, 30), false to at(19, 6, 30))
        assertEquals(at(19, 6, 30), Wake.of(later, false, window, at(19, 6, 40), zone).at)
    }
}
