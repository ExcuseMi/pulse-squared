package io.github.excusemi.pulsesquared.history

import java.time.LocalDate
import io.github.excusemi.pulsesquared.zones.HeartZones
import io.github.excusemi.pulsesquared.zones.MaxSource
import io.github.excusemi.pulsesquared.zones.ZoneMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatsTest {
    private val today = LocalDate.of(2026, 11, 24)
    private fun day(back: Int, steps: Int? = null, hrRest: Int? = null) = DayRow(today.minusDays(back.toLong()).toString(), steps = steps, hrRest = hrRest)

    // Trends

    @Test fun trendComparesFullDaysAndLeavesTodayOut() {
        val rows = listOf(day(0, 100_000)) + (1..7).map { day(it, 8000) } + (8..14).map { day(it, 4000) }
        val t = Trends.days(rows, today, 7) { it.steps }
        assertEquals(8000.0, t.now!!.average, 0.0)
        assertEquals(7, t.now!!.count)
        assertEquals(4000.0, t.before!!.average, 0.0)
        assertEquals(100, t.percent)
        assertEquals(4000.0, t.difference!!, 0.0)
    }

    @Test fun aMissingDayIsLeftOutOfTheMeanNeverCountedAsZero() {
        val rows = listOf(day(1, 6000), day(2, null), day(3, 8000), day(5, 7000), day(6, 7000))
        val t = Trends.days(rows, today, 7) { it.steps }
        assertEquals(7000.0, t.now!!.average, 0.0)
        assertEquals(4, t.now!!.count)
    }

    @Test fun underHalfThePeriodThereIsNoValue() {
        val t = Trends.days(listOf(day(1, 6000), day(2, 6000), day(3, 6000)), today, 7) { it.steps }
        assertNull(t.now)
        assertNull(t.percent)
        assertNull(t.difference)
        assertEquals(4, Trends.minCount(7))
        assertEquals(15, Trends.minCount(30))
    }

    @Test fun noPeriodBeforeGivesAValueWithoutAChange() {
        val t = Trends.days((1..7).map { day(it, 5000) }, today, 7) { it.steps }
        assertEquals(5000.0, t.now!!.average, 0.0)
        assertNull(t.before)
        assertNull(t.percent)
    }

    @Test fun aPeriodBeforeOfZeroHasNoPercent() {
        val t = Trends.days((1..7).map { day(it, 5000) } + (8..14).map { day(it, 0) }, today, 7) { it.steps }
        assertNull(t.percent)
        assertEquals(5000.0, t.difference!!, 0.0)
    }

    @Test fun onlyTodayIsNoTrend() = assertNull(Trends.days(listOf(day(0, 9000)), today, 7) { it.steps }.now)

    @Test fun restingHeartRateDifferenceIsInBeats() {
        val rows = (1..7).map { day(it, hrRest = 52) } + (8..14).map { day(it, hrRest = 55) }
        assertEquals(-3.0, Trends.days(rows, today, 7) { it.hrRest }.difference!!, 0.0)
    }

    @Test fun nightsCountTheNightThatEndedToday() {
        val nights = (0..6).map { NightRow(today.minusDays(it.toLong()).toString(), totalMin = 420) } + (7..13).map { NightRow(today.minusDays(it.toLong()).toString(), totalMin = 400) }
        val t = Trends.nights(nights, today, 7) { it.totalMin }
        assertEquals(420.0, t.now!!.average, 0.0)
        assertEquals(20.0, t.difference!!, 0.0)
    }

    // Step goal

    @Test fun currentRunCountsBackFromYesterdayWhileTodayIsNotThere() {
        val r = StepStreaks.of(listOf(day(0, 2000), day(1, 9000), day(2, 8000), day(3, 7999), day(4, 12000)), today, 8000)!!
        assertEquals(2, r.current)
        assertEquals(2, r.longest)
        assertEquals(today.minusDays(4), r.bestDate)
        assertEquals(12000, r.bestSteps)
        assertEquals(3, r.reached)
        assertEquals(4, r.counted)
    }

    @Test fun todayCountsOnceItReachedTheGoal() =
        assertEquals(3, StepStreaks.of(listOf(day(0, 8000), day(1, 9000), day(2, 8000)), today, 8000)!!.current)

    @Test fun aDayWithoutACountEndsARun() {
        val r = StepStreaks.of(listOf(day(1, 9000), day(2, null), day(3, 9000), day(4, 9000), day(5, 9000)), today, 8000)!!
        assertEquals(1, r.current)
        assertEquals(3, r.longest)
    }

    @Test fun aRunCrossesTheMonthAndTheClockChange() {
        // 25 October 2026 is the end of summer time in Europe; the days are dates, so the run goes on.
        val end = LocalDate.of(2026, 11, 2)
        val rows = (0..9).map { DayRow(end.minusDays(it.toLong()).toString(), steps = 9000) }
        assertEquals(10, StepStreaks.of(rows, end, 8000)!!.current)
    }

    @Test fun oneDayIsARecordOfItsOwn() {
        val r = StepStreaks.of(listOf(day(0, 500)), today, 8000)!!
        assertEquals(0, r.current)
        assertEquals(0, r.longest)
        assertEquals(500, r.bestSteps)
        assertEquals(0, r.counted)
    }

    @Test fun noStepsOrNoGoalIsNoRecord() {
        assertNull(StepStreaks.of(listOf(day(1, hrRest = 50)), today, 8000))
        assertNull(StepStreaks.of(listOf(day(1, 9000)), today, 0))
        assertNull(StepStreaks.of(emptyList(), today, 8000))
    }

    /** A past day is held to the goal it had; today and a day stored without one to the goal now. */
    @Test fun aPastDayKeepsItsOwnGoal() {
        val rows = listOf(day(0, 9000), day(1, 7000).copy(stepGoal = 6000), day(2, 7000), day(3, 9000).copy(stepGoal = 10000))
        val r = StepStreaks.of(rows, today, 8000)!!
        assertEquals(2, r.current)
        assertEquals(1, r.reached)
        assertEquals(3, r.counted)
        // Today's own stored goal does not replace the goal now.
        assertEquals(0, StepStreaks.of(listOf(day(0, 7000).copy(stepGoal = 6000)), today, 8000)!!.current)
    }

    @Test fun theEarlierOfTwoEqualBestDaysWins() =
        assertEquals(today.minusDays(3), StepStreaks.of(listOf(day(1, 9000), day(3, 9000)), today, 8000)!!.bestDate)

    // Hours

    private fun hour(back: Int, hour: Int, steps: Int?) = HourRow(today.minusDays(back.toLong()).toString(), hour, steps)

    @Test fun hoursAreAveragedOverTheDaysThatHaveThatHour() {
        val p = HourProfiles.of(listOf(hour(1, 8, 600), hour(2, 8, 400), hour(3, 17, 900), hour(3, 8, null)), today, 7)!!
        assertEquals(500f, p.average[8])
        assertEquals(900f, p.average[17])
        assertNull(p.average[9])
        assertEquals(17, p.peakHour)
        assertEquals(3, p.days)
    }

    @Test fun todayAndOlderDaysAreNotInTheProfile() {
        val rows = listOf(hour(0, 8, 9999), hour(8, 8, 9999), hour(1, 8, 100), hour(2, 8, 100), hour(3, 8, 100))
        assertEquals(100f, HourProfiles.of(rows, today, 7)!!.average[8])
    }

    @Test fun underThreeDaysThereIsNoProfile() = assertNull(HourProfiles.of(listOf(hour(1, 8, 600), hour(2, 8, 400)), today, 7))

    @Test fun aProfileOfZeroStepsHasNoPeak() =
        assertNull(HourProfiles.of(listOf(hour(1, 3, 0), hour(2, 3, 0), hour(3, 3, 0)), today, 7)!!.peakHour)

    // Sleep rhythm

    @Test fun theMiddleOfClockTimesGoesRoundMidnight() {
        assertEquals(0, SleepRhythms.mean(listOf(23 * 60 + 30, 30)))
        assertEquals(23 * 60 + 40, SleepRhythms.mean(listOf(23 * 60 + 20, 0)))
        assertEquals(7 * 60, SleepRhythms.mean(listOf(6 * 60 + 30, 7 * 60 + 30)))
        assertNull(SleepRhythms.mean(listOf(0, 6 * 60, 12 * 60, 18 * 60)))
        assertNull(SleepRhythms.mean(emptyList()))
    }

    @Test fun timesApartTakeTheShortWay() {
        assertEquals(60, SleepRhythms.apart(23 * 60 + 30, 30))
        assertEquals(720, SleepRhythms.apart(0, 720))
        assertEquals(0, SleepRhythms.apart(100, 100))
    }

    private fun night(back: Int, bed: String?, wake: String?) = today.minusDays(back.toLong()).let { d ->
        NightRow(d.toString(), fellAsleep = bed?.let { "${d.minusDays(1)}T$it:00" }, wokeUp = wake?.let { "${d}T$it:00" })
    }

    @Test fun rhythmOfAWeek() {
        val nights = listOf(night(0, "23:00", "07:00"), night(1, "23:30", "07:10"), night(2, "00:30", "06:50"), night(3, "23:00", "07:00"), night(4, "00:00", "07:00"))
        val r = SleepRhythms.of(nights, today, 7)!!
        assertEquals(5, r.nights)
        assertEquals(23 * 60 + 36, r.bedtime)
        assertEquals(31, r.bedtimeSpread)
        assertEquals(7 * 60, r.wakeTime)
        assertEquals(4, r.wakeSpread)
    }

    @Test fun underFiveNightsThereIsNoRhythm() =
        assertNull(SleepRhythms.of((0..3).map { night(it, "23:00", "07:00") } + night(4, null, "07:00"), today, 7))

    @Test fun nightsOutsideThePeriodDoNotCount() =
        assertNull(SleepRhythms.of((3..9).map { night(it, "23:00", "07:00") }, today, 7))

    @Test fun aNightWithoutAWakeTimeStillGivesABedtime() {
        val r = SleepRhythms.of((0..4).map { night(it, "22:45", null) }, today, 7)!!
        assertEquals(22 * 60 + 45, r.bedtime)
        assertEquals(0, r.bedtimeSpread)
        assertNull(r.wakeTime)
        assertNull(r.wakeSpread)
    }

    @Test fun theClockChangeDoesNotMoveTheUsualTime() {
        // The nights around 25 October 2026 (clocks back one hour): the watch's local clock time is what counts.
        val end = LocalDate.of(2026, 10, 27)
        val nights = (0..4).map { b -> end.minusDays(b.toLong()).let { d -> NightRow(d.toString(), fellAsleep = "${d.minusDays(1)}T23:15:00", wokeUp = "${d}T07:00:00") } }
        val r = SleepRhythms.of(nights, end, 7)!!
        assertEquals(23 * 60 + 15, r.bedtime)
        assertEquals(0, r.bedtimeSpread)
    }

    @Test fun aTimeThatCannotBeReadIsNoTime() {
        assertNull(SleepRhythms.clock("nonsense"))
        assertNull(SleepRhythms.clock(null))
        assertEquals(65, SleepRhythms.clock("2026-11-24T01:05:30"))
    }

    // Workouts

    private val dayMs = 86_400_000L
    private val now = 1_764_000_000_000L
    private fun workout(daysAgo: Int, sport: Int = 1, sec: Int? = 1800, km: Double? = 5.0, pace: Int? = 360, hrMax: Int? = 170) =
        WorkoutRow(now - daysAgo * dayMs, sport, org.avmedia.gshockapi.model.WorkoutSports.name(sport), totalSec = sec, distance = km, avgPace = pace, hrMax = hrMax)

    @Test fun totalsPerSportLeaveGapsOut() {
        val t = WorkoutStats.totals(listOf(workout(1), workout(2, km = null), workout(3, sec = null, km = 0.0), workout(4, sport = 11, km = null)))
        assertEquals(listOf(1, 11), t.map { it.sport })
        assertEquals(3, t[0].count)
        assertEquals(3600, t[0].seconds)
        assertEquals(5.0, t[0].km!!, 0.0)
        assertNull(t[1].km)
        assertEquals(1800, t[1].seconds)
    }

    @Test fun recentCountsTheLastThirtyDaysAndTheThirtyBefore() {
        val list = listOf(workout(1), workout(29), workout(31), workout(59), workout(61), WorkoutRow(-4, 1, "Running"))
        assertEquals(2 to 2, WorkoutStats.recent(list, now))
    }

    private fun lap(i: Int, pace: Int?) = WorkoutLapRow(1, 1, i, pace = pace)

    @Test fun fastestLapNeedsTwoLapsWithAPace() {
        assertEquals(2, WorkoutStats.fastestLap(listOf(lap(0, 340), lap(1, 0), lap(2, 320), lap(3, null))))
        assertNull(WorkoutStats.fastestLap(listOf(lap(0, 340), lap(1, null))))
        assertNull(WorkoutStats.fastestLap(emptyList()))
        // Two laps with the same best pace: neither is "the fastest".
        assertNull(WorkoutStats.fastestLap(listOf(lap(0, 340), lap(1, 340), lap(2, 350))))
    }

    private fun sample(i: Int, at: Int?, hr: Int?, paused: Boolean = false) = WorkoutSampleRow(1, 1, i, elapsedSec = at, paused = paused, hr = hr)

    private fun pct(max: Int) = HeartZones.zones(max, MaxSource.WATCH, ZoneMethod.PERCENT_MAX, null)

    @Test fun zoneLimitsAreSharesOfTheHighestHeartRate() = assertEquals(listOf(95, 114, 133, 152, 171), pct(190).lower)

    @Test fun workoutRangesAreTheZonesOfTheZonesPage() {
        // Heart rate reserve with a resting 70 and a highest 190: zone 1 starts at 130, as on the zones page.
        val zones = HeartZones.zones(190, MaxSource.OWN, ZoneMethod.RESERVE, 70)
        val r = WorkoutStats.heartRanges(List(12) { sample(it, it * 10, if (it < 6) 120 else 135) }, zones)!!
        assertEquals(zones.lower, r.ranges.drop(1).map { it.from })
        assertEquals(130, r.ranges[1].from)
        assertEquals(zones.range(1).last + 1, r.ranges[1].to)
        assertEquals(listOf(60, 60, 0, 0, 0, 0), r.ranges.map { it.seconds })
    }

    @Test fun heartRangesAsZonesOfTheWatchSetting() {
        // 10 s steps: 3 samples under zone 1, 4 in zone 2 (114 to 132), 5 in zone 5.
        val hrs = List(3) { 90 } + List(4) { 120 } + List(5) { 180 }
        val r = WorkoutStats.heartRanges(hrs.mapIndexed { i, hr -> sample(i, i * 10, hr) }, pct(190))!!
        assertEquals(190, r.highest)
        assertEquals(listOf(30, 0, 40, 0, 0, 50), r.ranges.map { it.seconds })
        assertEquals(listOf(null to 95, 95 to 114, 114 to 133, 133 to 152, 152 to 171, 171 to null), r.ranges.map { it.from to it.to })
        assertEquals(120, r.totalSeconds)
    }

    @Test fun heartRangesFixedWithoutTheSetting() {
        val r = WorkoutStats.heartRanges(List(12) { sample(it, it * 10, if (it < 6) 99 else 160) }, null)!!
        assertNull(r.highest)
        assertEquals(listOf(60, 0, 0, 0, 60), r.ranges.map { it.seconds })
    }

    @Test fun pausesHolesAndMissingHeartRatesCountForNothing() {
        val samples = listOf(
            sample(0, 0, 130), sample(1, 10, 130), sample(2, 20, null), sample(3, 30, 130, paused = true), sample(4, 40, 0),
            // A hole of ten minutes: the sample before it counts for one usual step, not for the hole.
            sample(5, 50, 130), sample(6, 650, 130), sample(7, 660, 130), sample(8, 670, 130), sample(9, 680, 130),
        )
        val r = WorkoutStats.heartRanges(samples, null)!!
        assertEquals(70, r.totalSeconds)
        assertEquals(70, r.ranges[2].seconds)
    }

    @Test fun tooLittleHeartRateIsNoRanges() {
        assertNull(WorkoutStats.heartRanges(List(5) { sample(it, it * 10, 130) }, pct(190)))
        assertNull(WorkoutStats.heartRanges(listOf(sample(0, 0, 130)), pct(190)))
        assertNull(WorkoutStats.heartRanges(emptyList(), null))
        assertNull(WorkoutStats.heartRanges(List(20) { sample(it, null, 130) }, null))
    }
}
