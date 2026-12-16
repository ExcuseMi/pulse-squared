package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.utils.NightGuard
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RT6: "after waking up" for routines is the morning's wake-up: not a short wake at night (asleep again), not a nap's
 * end, and kept past midnight until the next night; never while asleep. The night window is 23:00 to 07:00.
 */
class AfterWakingTest {
    private val zone: ZoneId = ZoneOffset.UTC
    private val window = listOf(NightGuard.Span(23 * 60, 7 * 60))
    private fun ms(day: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, day, h, m).atZone(zone).toInstant().toEpochMilli()
    private fun asleep(at: Long) = true to at
    private fun awake(at: Long) = false to at

    private fun holds(c: Condition, events: List<Pair<Boolean, Long>>, now: Long, asleepNow: Boolean? = null): Boolean? {
        val wake = Wake.of(events, asleepNow, window, now, zone)
        val s = ConditionsSnapshot(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), zone), asleep = asleepNow, nowMs = now, wake = wake)
        return c.holds(s)
    }

    @Test fun aShortWakeAtNightIsNoWakeUp() {
        val night = listOf(asleep(ms(8, 23, 10)), awake(ms(9, 2, 0)), asleep(ms(9, 2, 6)))
        // 03:00, asleep again: neither "after waking" nor "within 120 min after waking".
        assertFalse(holds(Condition.AfterWaking(0), night, ms(9, 3, 0), asleepNow = true)!!)
        assertFalse(holds(Condition.AfterWaking(120), night, ms(9, 3, 0), asleepNow = true)!!)
        // The phone's asleep not known yet, the events say it: still no.
        assertFalse(holds(Condition.AfterWaking(120), night, ms(9, 3, 0))!!)
        // Up at 07:00: the wake-up is 07:00, not 02:00.
        val morning = night + awake(ms(9, 7, 0))
        assertEquals(ms(9, 7, 0), Wake.of(morning, false, window, ms(9, 7, 30), zone).at)
        assertTrue(holds(Condition.AfterWaking(60), morning, ms(9, 7, 30), asleepNow = false)!!)
    }

    @Test fun aNapDoesNotStartANewMorning() {
        val day = listOf(asleep(ms(8, 23, 10)), awake(ms(9, 7, 0)), asleep(ms(9, 14, 0)), awake(ms(9, 15, 0)))
        assertEquals(ms(9, 7, 0), Wake.of(day, false, window, ms(9, 15, 10), zone).at)
        assertFalse(holds(Condition.AfterWaking(60), day, ms(9, 15, 10), asleepNow = false)!!)
        // During the nap: never "after waking".
        assertFalse(holds(Condition.AfterWaking(0), day.dropLast(1), ms(9, 14, 30), asleepNow = true)!!)
    }

    @Test fun aWakeUpBeforeMidnightHoldsPastMidnight() {
        // Shift work: asleep 15:00 to 23:40.
        val shift = listOf(asleep(ms(8, 15, 0)), awake(ms(8, 23, 40)))
        assertTrue(holds(Condition.AfterWaking(60), shift, ms(9, 0, 20), asleepNow = false)!!)
        assertTrue(holds(Condition.AfterWaking(0), shift, ms(9, 0, 20), asleepNow = false)!!)
        assertFalse(holds(Condition.AfterWaking(60), shift, ms(9, 0, 41), asleepNow = false)!!)
        // Kept until the next night, at most 20 h.
        assertNull(Wake.of(shift, false, window, ms(9, 19, 40), zone).at)
    }

    /**
     * With "Last night's record read" in the same case the minutes count from the read when it came after waking, within
     * [Wake.NIGHT_LATE_MIN]; alone, "after waking up" keeps counting from waking up.
     */
    @Test fun withTheNightReadTheMinutesCountFromALateRead() {
        val events = listOf(asleep(ms(8, 23, 10)), awake(ms(9, 7, 40)))
        fun snap(now: Long, nightIn: Long?) = ConditionsSnapshot(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), zone), asleep = false, nowMs = now,
            wake = Wake.of(events, false, window, now, zone), nightRead = true, nightInMs = nightIn)
        val both = listOf(Condition.AfterWaking(60), Condition.NightRead())
        // Read at 08:07, 27 min after waking: at 08:50 the hour after waking is over, the hour after the read is not.
        assertTrue(When.group(both, snap(ms(9, 8, 50), ms(9, 8, 7))).value)
        assertFalse(When.group(both, snap(ms(9, 9, 8), ms(9, 8, 7))).value)
        assertFalse(When.group(listOf(Condition.AfterWaking(60)), snap(ms(9, 8, 50), ms(9, 8, 7))).value)
        // Read before waking: from waking.
        assertFalse(When.group(both, snap(ms(9, 8, 50), ms(9, 6, 30))).value)
        // Read more than 2 h after waking: no shift.
        assertFalse(When.group(both, snap(ms(9, 9, 50), ms(9, 9, 45))).value)
    }

    @Test fun theNextNightEndsIt() {
        val two = listOf(asleep(ms(8, 23, 0)), awake(ms(9, 7, 0)), asleep(ms(9, 23, 30)))
        assertNull(Wake.of(two, true, window, ms(10, 1, 0), zone).at)
        assertEquals(ms(10, 6, 45), Wake.of(two + awake(ms(10, 6, 45)), false, window, ms(10, 7, 0), zone).at)
    }
}
