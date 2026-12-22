package io.github.excusemi.pulsesquared.insights

import io.github.excusemi.pulsesquared.insights.InsightTestData.MONDAY
import io.github.excusemi.pulsesquared.insights.PhoneNight.Companion.Mark
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneNightTest {
    private val zone = ZoneOffset.UTC
    private fun ms(t: LocalDateTime) = t.toInstant(zone).toEpochMilli()
    private fun at(h: Int, m: Int = 0, day: Long = 0) = MONDAY.plusDays(day).atTime(h, m)

    @Test fun aSleepApiSegmentGivesItsOwnSpanAndWhenItWasKnown() {
        // Asleep by the readings at 03:40, the Sleep API's segment 03:35 to 10:05 handed at 10:20.
        val marks = listOf(Mark(true, ms(at(3, 40))), Mark(false, ms(at(10, 20)), from = ms(at(3, 35)), until = ms(at(10, 5))))
        val p = PhoneNight.of(marks, MONDAY, zone)!!
        assertEquals(PhoneNight(at(3, 35), at(10, 5), at(10, 20)), p)
        assertEquals(390, p.minutes)
        assertEquals("waits 90 min after it was known", at(11, 50), p.usableAt)
    }

    @Test fun readingsAloneCloseTheSleepSinceTheFirstStart() {
        val marks = listOf(Mark(true, ms(at(23, 10, -1))), Mark(true, ms(at(1, 0))), Mark(false, ms(at(6, 40))))
        assertEquals(PhoneNight(at(23, 10, -1), at(6, 40), at(6, 40)), PhoneNight.of(marks, MONDAY, zone))
    }

    @Test fun theLongestNightOfTheMorningCounts() {
        // Asleep 23:00 to 01:00, up for 2 h, then 03:00 to 08:00: two nights, the longer one counts.
        val marks = listOf(Mark(true, ms(at(23, 0, -1))), Mark(false, ms(at(1, 0))), Mark(true, ms(at(3, 0))), Mark(false, ms(at(8, 0))))
        val p = PhoneNight.of(marks, MONDAY, zone)!!
        assertEquals(at(3, 0), p.from)
        assertEquals(300, p.minutes)
    }

    @Test fun aShortWakeAtNightKeepsOneNightAndItsTimeAsleepAddsUp() {
        // Asleep 23:00, a look at the phone 06:00, asleep again 06:20, up 09:00: one night, 9 h 40 asleep, from the last end.
        val marks = listOf(Mark(true, ms(at(23, 0, -1))), Mark(false, ms(at(6, 0))), Mark(true, ms(at(6, 20))), Mark(false, ms(at(9, 0))))
        val p = PhoneNight.of(marks, MONDAY, zone)!!
        assertEquals(PhoneNight(at(23, 0, -1), at(9, 0), at(9, 0), 580), p)
        assertEquals(at(10, 30), p.usableAt)
        // A Sleep API segment over the first sleep, handed at 09:10, counts its time once and moves when it was known.
        val withSegment = marks + Mark(false, ms(at(9, 10)), from = ms(at(23, 5, -1)), until = ms(at(5, 55)))
        assertEquals(PhoneNight(at(23, 0, -1), at(9, 0), at(9, 10), 580), PhoneNight.of(withSegment, MONDAY, zone))
    }

    @Test fun asleepAgainNowIsNoNightYet() {
        val marks = listOf(Mark(true, ms(at(23, 0, -1))), Mark(false, ms(at(6, 0))), Mark(true, ms(at(6, 20))))
        assertNull(PhoneNight.of(marks, MONDAY, zone))
    }

    @Test fun theMinutesCountTheTimeThatPassedOnAClockChangeNight() {
        // 2026-10-25 in Brussels: 03:00 back to 02:00. 00:00 to 07:00 on the clock is 8 h asleep.
        val brussels = java.time.ZoneId.of("Europe/Brussels")
        val day = java.time.LocalDate.of(2026, 10, 25)
        fun bms(h: Int) = day.atTime(h, 0).atZone(brussels).toInstant().toEpochMilli()
        val p = PhoneNight.of(listOf(Mark(true, bms(0)), Mark(false, bms(7))), day, brussels)!!
        assertEquals(480, p.minutes)
    }

    @Test fun shortSleepsNapsAndOtherMorningsAreNoNight() {
        assertNull("under 3 h", PhoneNight.of(listOf(Mark(true, ms(at(5, 0))), Mark(false, ms(at(7, 30)))), MONDAY, zone))
        assertNull("ended the day before", PhoneNight.of(listOf(Mark(true, ms(at(1, 0, -1))), Mark(false, ms(at(8, 0, -1)))), MONDAY, zone))
        assertNull("still asleep", PhoneNight.of(listOf(Mark(true, ms(at(1, 0)))), MONDAY, zone))
        assertNull("no events", PhoneNight.of(emptyList(), MONDAY, zone))
    }
}
