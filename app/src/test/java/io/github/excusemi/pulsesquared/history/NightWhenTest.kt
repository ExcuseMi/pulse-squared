package io.github.excusemi.pulsesquared.history

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The "When" view of the nights: one span per evening on a shared clock axis; made-up nights. */
class NightWhenTest {
    private val today = LocalDate.of(2026, 12, 10)
    private fun night(day: Int, asleep: String, woke: String, month: Int = 12) =
        NightRow(LocalDate.of(2026, month, day).toString(), fellAsleep = asleep, wokeUp = woke, totalMin = 420)

    @Test fun everyEveningHasARowAndAMissingNightIsEmptyNotZero() {
        val nights = listOf(
            night(10, "2026-12-09T23:10:00", "2026-12-10T07:05:00"),
            night(9, "2026-12-09T00:40:00", "2026-12-09T08:00:00"), // after midnight: the evening of the 8th
            night(7, "2026-12-06T22:30:00", "2026-12-07T06:30:00"),
        )
        val w = NightWhenModel.of(nights, today, 7)!!
        assertEquals((9 downTo 3).map { LocalDate.of(2026, 12, it) }, w.rows.map { it.evening })
        // 23:10 is 670 after noon, 07:05 is 1145; 00:40 is 760: later on the axis than 23:10, although the clock says less.
        assertEquals(listOf(670 to 1145, 760 to 1200, null to null, 630 to 1110, null to null, null to null, null to null), w.rows.map { it.from to it.to })
        assertEquals(listOf("2026-12-10", "2026-12-09", null, "2026-12-07"), w.rows.take(4).map { it.date })
        // Whole hours around the earliest start (22:30) and the latest end (08:00).
        assertEquals(600 to 1200, w.axisFrom to w.axisTo)
        // The usual times: the medians, 23:10 and 07:05.
        assertEquals(670 to 1145, w.usualFrom to w.usualTo)
        assertEquals(23 to 10, NightWhenModel.time(670))
        assertEquals(7 to 5, NightWhenModel.time(1145))
        assertEquals(0.5f, NightWhenModel.at(w, 900), 0.001f)
    }

    @Test fun fewNightsHaveNoUsualMarkAndNoneIsNothing() {
        val two = listOf(night(10, "2026-12-09T23:10:00", "2026-12-10T07:05:00"), night(9, "2026-12-08T23:00:00", "2026-12-09T07:00:00"))
        val w = NightWhenModel.of(two, today, 7)!!
        assertNull(w.usualFrom)
        assertNull(w.usualTo)
        assertNull(NightWhenModel.of(emptyList(), today, 7))
        // A night without its times is an empty row with its key, so it can still be opened; alone it is nothing to draw.
        assertNull(NightWhenModel.of(listOf(NightRow("2026-12-10", totalMin = 400)), today, 7))
        assertEquals("2026-12-08", NightWhenModel.of(two + NightRow("2026-12-08", totalMin = 400), today, 7)!!.rows[2].date)
    }

    @Test fun aNightThatEndsAfterNoonStaysOneSpan() {
        val w = NightWhenModel.of(listOf(night(10, "2026-12-10T05:30:00", "2026-12-10T13:10:00")), today, 7)!!
        assertEquals(1050 to 1510, w.rows.first().from to w.rows.first().to)
        assertEquals(1020 to 1560, w.axisFrom to w.axisTo)
        assertEquals(13 to 10, NightWhenModel.time(1510))
    }

    /** The clocks go back at 03:00 on 25 October: the bar lies where the night's own times say, 23:30 to 07:00. */
    @Test fun aNightAcrossAClockChangeLiesByItsClockTimes() {
        val w = NightWhenModel.of(listOf(night(25, "2026-10-24T23:30:00", "2026-10-25T07:00:00", month = 10)), LocalDate.of(2026, 10, 25), 7)!!
        assertEquals(690 to 1140, w.rows.first().from to w.rows.first().to)
    }
}
