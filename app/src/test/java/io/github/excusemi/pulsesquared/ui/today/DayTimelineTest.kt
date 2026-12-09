package io.github.excusemi.pulsesquared.ui.today

import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.NightRow
import java.time.LocalDate
import java.time.LocalDateTime
import org.avmedia.gshockapi.model.HeartRateSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The day chart's hours: steps of partial reads laid over the stored hours, the heart rate per hour, sleep cut at midnight. */
class DayTimelineTest {
    private val day = LocalDate.of(2026, 11, 29)
    private val now = day.atTime(15, 20)

    private fun of(live: List<Int?> = emptyList(), liveDay: LocalDate? = day, stored: List<HourRow> = emptyList(), slots: List<HeartRateSlot> = emptyList(), nights: List<NightRow> = emptyList()) =
        DayTimelineModel.of(day, now, live, liveDay, stored, slots, nights)

    @Test fun aPartialReadKeepsTheStoredHoursAndTheLargerValueWins() {
        // Stored: 9 to 13 from earlier reads; the newest read carries only 13 to 15.
        val stored = (9..13).map { HourRow(day.toString(), it, steps = 100 * it) }
        val live = List(24) { h -> if (h in 13..15) 1000 + h else null }
        val t = of(live, stored = stored)!!
        assertEquals(900, t.hours[9].steps)
        assertEquals(1300, t.hours[13].steps)
        assertEquals(1015, t.hours[15].steps)
        assertNull(t.hours[8].steps)
        assertNull(t.hours[16].steps)
        assertEquals(900 + 1000 + 1100 + 1200 + 1300 + 1014 + 1015, t.totalSteps)
        assertEquals(15 * 60 + 20, t.nowMin)
    }

    @Test fun aReadOfAnotherDayIsNotLaidOverToday() {
        val t = of(List(24) { 500 }, liveDay = day.minusDays(1), stored = listOf(HourRow(day.toString(), 10, steps = 42)))!!
        assertEquals(42, t.hours[10].steps)
        assertEquals(42, t.totalSteps)
    }

    @Test fun heartRatePerHourIsTheMeanWithItsLowAndHigh() {
        val slots = listOf(60, 70, 80).mapIndexed { i, b -> HeartRateSlot(day.atTime(7, 2 * i), b) } +
            HeartRateSlot(day.minusDays(1).atTime(7, 0), 150) + HeartRateSlot(day.atTime(16, 0), 150)
        val t = of(slots = slots)!!
        assertEquals(70, t.hours[7].hr)
        assertEquals(60, t.hours[7].hrLow)
        assertEquals(80, t.hours[7].hrHigh)
        // Yesterday's slot and one after now are left out.
        assertNull(t.hours[16].hr)
        assertEquals(listOf(7), t.hours.filter { it.hr != null }.map { it.hour })
    }

    @Test fun aStoredHourlyHeartRateFillsAnHourWithoutSlots() {
        val t = of(stored = listOf(HourRow(day.toString(), 11, steps = 300, hr = 88), HourRow(day.toString(), 18, hr = 90)))!!
        assertEquals(88, t.hours[11].hr)
        assertEquals(88, t.hours[11].hrLow)
        assertNull(t.hours[18].hr)
    }

    @Test fun aNightAcrossMidnightIsCutToTheDayAndAwakeIsLeftOut() {
        val night = NightRow(
            day.toString(), fellAsleep = "2026-11-28T23:30:00", wokeUp = "2026-11-29T07:00:00", totalMin = 420, lightMin = 390, awakeMin = 30,
            stages = listOf("2026-11-28T23:30:00,light", "2026-11-29T03:00:00,awake", "2026-11-29T03:30:00,light").joinToString("\n"),
        )
        val t = of(nights = listOf(night))!!
        assertEquals(listOf(SleepSpan(0, 180), SleepSpan(210, 420)), t.sleep)
        assertEquals(60, t.hours[0].sleepMin)
        assertEquals(30, t.hours[3].sleepMin)
        assertEquals(0, t.hours[7].sleepMin)
    }

    @Test fun aNightWithoutTimelineCountsFromFallingAsleepToWakingUpAndANapTodayToo() {
        val nights = listOf(
            NightRow(day.toString(), fellAsleep = "2026-11-28T22:00:00", wokeUp = "2026-11-29T06:15:00"),
            NightRow(day.plusDays(1).toString(), fellAsleep = "2026-11-29T13:00:00", wokeUp = "2026-11-29T13:40:00"),
            NightRow(day.minusDays(5).toString(), fellAsleep = "2026-11-24T22:00:00", wokeUp = "2026-11-25T06:00:00"),
        )
        assertEquals(listOf(SleepSpan(0, 375), SleepSpan(780, 820)), of(nights = nights)!!.sleep)
    }

    @Test fun sleepStopsAtNow() {
        val nap = NightRow(day.toString(), fellAsleep = "2026-11-29T15:00:00", wokeUp = "2026-11-29T16:00:00")
        assertEquals(listOf(SleepSpan(900, 920)), of(nights = listOf(nap))!!.sleep)
    }

    @Test fun nothingToDrawIsNoChart() {
        assertNull(of())
        assertNull(of(stored = listOf(HourRow(day.toString(), 3, steps = 0))))
    }

    @Test fun axesAreRound() {
        assertEquals(100, DayTimelineModel.stepsTop(40))
        assertEquals(250, DayTimelineModel.stepsTop(201))
        assertEquals(1000, DayTimelineModel.stepsTop(999))
        assertEquals(2500, DayTimelineModel.stepsTop(2400))
        assertEquals(50 to 130, DayTimelineModel.hrRange(58, 121))
        assertEquals(60 to 80, DayTimelineModel.hrRange(66, 70))
    }

    @Test fun theHoursLowAndHighComeFromItsSlotsAndOnlyValidOnes() {
        val slots = listOf(80, 92, 131, 78, 250, 20).mapIndexed { i, bpm -> HeartRateSlot(day.atTime(10, 2 * i), bpm) }
        val h = of(slots = slots)!!.hours[10]
        assertEquals(78, h.hrLow)
        assertEquals(131, h.hrHigh)
        assertEquals(95, h.hr)
    }

    @Test fun theStepRemindersUpToNowAreMarked() {
        val t = DayTimelineModel.of(day, now, emptyList(), day, listOf(HourRow(day.toString(), 9, steps = 300)), emptyList(), emptyList(),
            listOf(java.time.LocalTime.of(16, 0), java.time.LocalTime.of(9, 30), java.time.LocalTime.of(11, 5), java.time.LocalTime.of(9, 30)))!!
        assertEquals(listOf(570, 665), t.reminders)
        assertEquals(listOf(java.time.LocalTime.of(9, 30), java.time.LocalTime.of(14, 5)), DayTimelineModel.reminders("09:30, 14:05,x"))
        assertEquals(emptyList<java.time.LocalTime>(), DayTimelineModel.reminders(null))
    }
}
