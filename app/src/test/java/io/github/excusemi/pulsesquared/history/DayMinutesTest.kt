package io.github.excusemi.pulsesquared.history

import java.time.LocalDateTime
import org.avmedia.gshockapi.model.MinuteState
import org.junit.Assert.assertEquals
import org.junit.Test

/** Still or moving per minute of a day, kept as runs; made-up minutes. */
class DayMinutesTest {
    private fun state(day: Int, h: Int, m: Int, code: Int) = MinuteState(LocalDateTime.of(2026, 12, day, h, m), code)

    @Test fun aReadsMinutesGoToTheirOwnDays() {
        val codes = DayMinutes.codes(listOf(state(3, 23, 59, 0x10), state(4, 0, 0, 0x20), state(4, 0, 1, 0x37)))
        assertEquals(listOf(DayMinutes.Code("2026-12-03", 1439, 0x10), DayMinutes.Code("2026-12-04", 0, 0x20), DayMinutes.Code("2026-12-04", 1, 0x37)), codes)
    }

    @Test fun aDayIsRunsFromMidnightAndACodeThatIsNotKnownIsKept() {
        val fresh = (420 until 455).map { DayMinutes.Code("2026-12-04", it, MinuteState.STILL) } +
            (455 until 458).map { DayMinutes.Code("2026-12-04", it, MinuteState.MOVING) } + DayMinutes.Code("2026-12-04", 458, 0x37)
        val runs = DayMinutes.lay(null, fresh)
        assertEquals("-*420,10*35,20*3,37*1,-*981", runs)
        val day = DayMinutes.decode(runs)
        assertEquals(DayMinutes.MINUTES, day.size)
        assertEquals(listOf(DayMinutes.NONE, 0x10, 0x20, 0x37, DayMinutes.NONE), listOf(day[419], day[420], day[457], day[458], day[459]))
        assertEquals(runs, DayMinutes.encode(day))
    }

    @Test fun theNewestReadWinsAMinuteAndTheOthersStay() {
        val stored = DayMinutes.lay(null, (600 until 610).map { DayMinutes.Code("2026-12-04", it, MinuteState.STILL) })
        val next = DayMinutes.lay(stored, (608 until 612).map { DayMinutes.Code("2026-12-04", it, MinuteState.MOVING) })
        assertEquals("-*600,10*8,20*4,-*828", next)
        // Another copy of the day (a backup's) fills what is missing and wins where it has a record.
        assertEquals("-*598,10*10,20*4,-*828", DayMinutes.merge(next, "-*598,10*4,-*838"))
    }

    @Test fun aTextThatIsNoRunsIsADayWithoutRecords() {
        for (bad in listOf(null, "", "nonsense", "zz*5", "10*-3")) assertEquals("$bad", "-*1440", DayMinutes.encode(DayMinutes.decode(bad)))
        assertEquals("a run past midnight is cut", "10*1440", DayMinutes.encode(DayMinutes.decode("10*2000")))
    }

    @Test fun sixtyDaysAreKept() {
        assertEquals("2026-11-02", DayMinutes.keepFrom("2026-12-31"))
        assertEquals(null, DayMinutes.keepFrom("no date"))
    }
}
