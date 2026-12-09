package io.github.excusemi.pulsesquared.ui.health.history

import io.github.excusemi.pulsesquared.history.WorkoutMapper
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutSampleRow
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutTextTest {
    /** The units are confirmed (km, kcal, steps per minute): no row and no note says otherwise; miles convert for display. */
    @Test fun noRowOrNoteSaysUnconfirmedAndMilesConvert() {
        val w = WorkoutMapper.map(WorkoutTestData.session(), 1L).workout
        assertTrue(WorkoutText.lines(w).none { it.second.contains("unconfirmed") || it.second.contains("unknown") })
        assertEquals("5:43 min/km", WorkoutText.pace(343))
        assertEquals("5.25 km", WorkoutText.lines(w).first { it.first == "Distance" }.second)
        assertEquals("3.26 mi", WorkoutText.lines(w, miles = true).first { it.first == "Distance" }.second)
        assertEquals("9:12 min/mi", WorkoutText.pace(343, miles = true))
    }

    /** A 25 s walk without GPS: no distance, so no distance, pace, speed, ascent, descent or cadence row and no note. */
    @Test fun aShortWorkoutWithoutDistanceShowsNoZeroRows() {
        val w = WorkoutRow(
            1, 9, "Walking", totalSec = 25, distance = 0.0, avgPace = 0, avgSpeed = 0.0, hrAvg = 125, hrMax = 131, hrMin = 123,
            ascent = 0, descent = 0, cadenceAvg = 0,
        )
        assertEquals(listOf("Duration", "Average heart rate", "Highest heart rate", "Lowest heart rate"), WorkoutText.lines(w).map { it.first })
    }

    /** Running sports show pace in full, every other sport with a distance speed: one helper per sport. */
    @Test fun speedOrPacePerSport() {
        val nl = java.util.Locale.forLanguageTag("nl")
        assertEquals("10:36 min/km", WorkoutText.speed(3600.0 / 636, 1, false, java.util.Locale.US))
        assertTrue(io.github.excusemi.pulsesquared.history.WorkoutChartModel.showsPace(2))
        assertTrue(io.github.excusemi.pulsesquared.history.WorkoutChartModel.showsPace(4))
        assertEquals("5,7 km/u", WorkoutText.speed(5.7, 5, false, nl))
        assertEquals("5.7 km/h", WorkoutText.speed(5.7, 5, false, java.util.Locale.US))
        assertEquals("12.4 mph", WorkoutText.speed(20.0, 8, true, java.util.Locale.US))
        assertEquals("17:03 min/mi", WorkoutText.speed(3600.0 / 636, 1, true, java.util.Locale.US))
        // A walk's summary says its speed, a run's its pace; never both.
        val walk = WorkoutRow(1, 5, "Walking", totalSec = 3600, distance = 5.7, avgPace = 632, avgSpeed = 5.7)
        assertEquals(listOf("Average speed" to "5.7 km/h"), WorkoutText.lines(walk, locale = java.util.Locale.US).filter { it.first.startsWith("Average s") || it.first.startsWith("Average p") })
        val run = walk.copy(sport = 1, sportName = "Running", avgPace = 343, avgSpeed = 10.5)
        assertEquals(listOf("Average pace" to "5:43 min/km"), WorkoutText.lines(run, locale = java.util.Locale.US).filter { it.first.startsWith("Average s") || it.first.startsWith("Average p") })
    }

    @Test fun durationAndGaps() {
        assertEquals("30:00", WorkoutText.duration(1800))
        assertEquals("1:05:09", WorkoutText.duration(3909))
        assertEquals("no data", WorkoutText.duration(null))
        assertEquals("no summary", WorkoutText.line(WorkoutRow(1, 1, "Running")))
    }

    @Test fun seriesIsBoundedAndKeepsGaps() {
        val samples = List(1000) { WorkoutSampleRow(1, 1, it, hr = if (it % 20 == 0) 100 else null) }
        val s = WorkoutText.series(samples, 100) { it.hr }
        assertEquals(100, s.size)
        assertEquals(100f, s[0])
        assertNull(s[1])
        assertTrue(WorkoutText.series(emptyList()) { it.hr }.isEmpty())
    }

    @Test fun theListLineHasEnergyAndBothHeartRates() {
        val line = WorkoutText.line(WorkoutMapper.map(WorkoutTestData.session(), 1L).workout)
        assertTrue(line, line.contains("410 kcal"))
        assertTrue(line, line.contains("avg 142 bpm"))
        assertTrue(line, line.contains("max 171 bpm"))
    }

    @Test fun aWorkoutOfTodayShowsOnlyItsTimeAnyOtherItsDayToo() {
        val zone = java.time.ZoneId.of("Europe/Brussels")
        val ms = java.time.ZonedDateTime.of(2026, 12, 3, 22, 56, 0, 0, zone).toInstant().toEpochMilli()
        val today = java.time.LocalDate.of(2026, 12, 3)
        assertEquals("22:56", WorkoutText.start(ms, zone, locale = java.util.Locale.UK, today = today))
        assertEquals("Thu 3 Dec 22:56", WorkoutText.start(ms, zone, locale = java.util.Locale.UK, today = today.plusDays(1)))
        assertEquals("Thu 3 Dec 22:56", WorkoutText.start(ms, zone, locale = java.util.Locale.UK))
    }
}
