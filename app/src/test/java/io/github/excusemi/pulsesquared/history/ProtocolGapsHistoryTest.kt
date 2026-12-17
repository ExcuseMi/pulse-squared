package io.github.excusemi.pulsesquared.history

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.avmedia.gshockapi.model.BodyReadings
import org.avmedia.gshockapi.model.BreathingSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Breathing exercises kept per day, the night's length over a clock change and the one-minute laps (made-up values). */
class ProtocolGapsHistoryTest {
    private val brussels = ZoneId.of("Europe/Brussels")

    private fun withBreathing(vararg s: BreathingSession) = HistoryTestData.transfer().let { d ->
        d.copy(h5600 = d.h5600!!.copy(body = BodyReadings(breathingSessions = s.toList())))
    }

    @Test fun theLatestBreathingExerciseOfEachDayIsStored() {
        val b = HistoryMapper.map(
            withBreathing(
                BreathingSession(LocalDateTime.of(2026, 11, 19, 21, 5), 120, 30, 40, 50),
                BreathingSession(LocalDateTime.of(2026, 11, 20, 7, 0), 60, 10, 20, 30),
                BreathingSession(LocalDateTime.of(2026, 11, 20, 22, 15), 180, 70, 50, 40),
            ),
        )
        val day = b.days.filter { it.date == "2026-11-20" }.fold(null as DayRow?) { acc, r -> r.over(acc) }!!
        assertEquals("2026-11-20T22:15:00", day.breathingAt)
        assertEquals(180, day.breathingSec)
        assertEquals(70, day.breathingOptimalSec)
        assertEquals(50, day.breathingVeryGoodSec)
        assertEquals(40, day.breathingGoodSec)
        assertEquals("2026-11-19T21:05:00", b.days.single { it.date == "2026-11-19" }.breathingAt)
    }

    @Test fun aLaterReadKeepsTheBreathingExerciseAndANewerOneWins() {
        val old = DayRow("2026-11-20", breathingAt = "2026-11-20T07:00:00", breathingSec = 60, breathingOptimalSec = 10)
        val gap = DayRow("2026-11-20", steps = 900)
        assertEquals(60, gap.over(old).breathingSec)
        val newer = DayRow("2026-11-20", breathingAt = "2026-11-20T21:00:00", breathingSec = 180)
        val merged = newer.over(old)
        assertEquals(180, merged.breathingSec)
        assertNull(merged.breathingOptimalSec)
        // An older read sent again does not replace the newer one.
        assertEquals("2026-11-20T21:00:00", old.over(merged).breathingAt)
    }

    @Test fun theNewestBreathingExerciseIsTheStoredOrTheReadOne() {
        val days = listOf(DayRow("2026-11-19", breathingAt = "2026-11-19T21:05:00", breathingSec = 120))
        assertEquals(LocalDateTime.of(2026, 11, 19, 21, 5), BreathingShown.newest(days)!!.at)
        val live = BreathingSession(LocalDateTime.of(2026, 11, 20, 8, 0), 90, null, null, null)
        assertEquals(90, BreathingShown.newest(days, listOf(live))!!.totalSec)
        assertNull(BreathingShown.newest(listOf(DayRow("2026-11-19"))))
        assertEquals("3:05", BreathingShown.minutes(185, java.util.Locale.ROOT))
        assertEquals("?", BreathingShown.minutes(null))
    }

    @Test fun theNightLengthIsTheWatchCountElseTimePassedInTheZone() {
        // Autumn clock change: 22:30 summer time to 05:30 winter time is 8 hours, not 7.
        val n = NightRow("2027-10-31", fellAsleep = "2027-10-30T22:30:00", wokeUp = "2027-10-31T05:30:00")
        assertEquals(480, n.inBedMinutes(brussels))
        assertEquals(475, n.copy(inBedMin = 475).inBedMinutes(brussels))
        // Spring: 23:00 to 07:00 local is 7 hours.
        assertEquals(420, NightRow("2027-03-28", fellAsleep = "2027-03-27T23:00:00", wokeUp = "2027-03-28T07:00:00").inBedMinutes(brussels))
        assertNull(NightRow("2027-03-28", fellAsleep = "2027-03-27T23:00:00").inBedMinutes(brussels))
    }

    @Test fun theNightKeepsTheWatchCountAndANewReadWithoutItKeepsTheOld() {
        val d = HistoryTestData.transfer()
        val night = HistoryTestData.night().copy(inBedMinutes = 420)
        val b = HistoryMapper.map(d.copy(h5600 = d.h5600!!.copy(sleep = d.h5600!!.sleep!!.copy(night = night, nights = listOf(night)))))
        assertEquals(420, b.nights.single().inBedMin)
        assertEquals(420, NightRow(b.nights.single().date).over(b.nights.single()).inBedMin)
    }

    @Test fun minuteLapsAreStoredAfterTheLaps() {
        val lap = org.avmedia.gshockapi.model.WorkoutLap(index = 0, atSeconds = 60, lapSeconds = 60, manual = false, distance = 80.0, pace = 750, cadence = 110)
        val s = WorkoutTestData.session(sport = 5, laps = 2).copy(minuteLaps = listOf(lap, lap.copy(index = 1, atSeconds = 120)))
        val batch = WorkoutMapper.map(s, 1L)
        assertEquals(listOf(0, 1, WorkoutLapRow.MINUTE_IDX_BASE, WorkoutLapRow.MINUTE_IDX_BASE + 1), batch.laps.map { it.idx })
        assertEquals(2, batch.workout.lapCount)
    }
}
