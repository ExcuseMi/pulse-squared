package io.github.excusemi.pulsesquared.insights

import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.insights.InsightTestData.MONDAY
import io.github.excusemi.pulsesquared.insights.InsightTestData.before
import io.github.excusemi.pulsesquared.insights.InsightTestData.day
import io.github.excusemi.pulsesquared.insights.InsightTestData.night
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadinessTest {
    private val today = MONDAY

    private fun score(nights: List<NightRow>, days: List<io.github.excusemi.pulsesquared.history.DayRow> = emptyList()) =
        Readiness.compute(nights, days, today) as ReadinessResult.Score

    @Test fun aUsualNightScoresHighAndSaysSo() {
        val r = score(before(today) + night(today, total = 446, hr = 56))
        // 35 x 98 (446 of 450) + 25 x 100 + 15 x 100 (deep + REM 40 %) + 15 x 80 (watch score) + 10 x 100 (10 min awake) = 96.3
        assertEquals(96, r.score)
        assertEquals(1, r.hrDelta)
        assertEquals(HrSource.NIGHT, r.hrSource)
        assertNull(r.drag)
        assertEquals("Slept 7 h 26, resting HR normal.", InsightText().readinessWhy(r))
        assertEquals(WatchText("Readiness 96", "Slept 7 h 26, resting HR normal."), InsightText().readinessWatch(r))
    }

    @Test fun aShortNightScoresLowerAndNamesTheUsual() {
        val r = score(before(today) + night(today, total = 300))
        assertEquals(33, Readiness.sleepPart(300, 450))
        assertTrue(r.score < 80)
        assertEquals("Slept 5 h 00 (usual 7 h 30), resting HR normal.", InsightText().readinessWhy(r))
    }

    @Test fun aHigherRestingHeartRateLowersTheScore() {
        val r = score(before(today) + night(today, hr = 63))
        assertEquals(8, r.hrDelta)
        assertEquals(30, Readiness.hrPart(8))
        assertEquals("Slept 7 h 30, resting HR 8 above usual.", InsightText().readinessWhy(r))
    }

    @Test fun withoutHeartRateTheOtherPartsShareItsWeight() {
        val r = score(before(today, hr = null) + night(today, hr = null))
        assertNull(r.hrDelta)
        // (35 x 100 + 15 x 100 + 15 x 80 + 10 x 100) / 75 = 96
        assertEquals(96, r.score)
        assertEquals("Slept 7 h 30, no resting HR baseline yet.", InsightText().readinessWhy(r))
    }

    @Test fun withoutTheNightsHeartRateTheDaysRestingValueIsUsed() {
        val days = (1..14).map { day(today.minusDays(it.toLong()), hrRest = 55) } + day(today, hrRest = 61)
        val r = score(before(today, hr = null) + night(today, hr = null), days)
        assertEquals(6, r.hrDelta)
        assertEquals(HrSource.DAY, r.hrSource)
    }

    @Test fun tooFewHeartRateDaysGiveNoBaseline() {
        val prior = before(today, hr = null).mapIndexed { i, n -> if (i < 3) n.copy(hr = 50) else n }
        val r = score(prior + night(today, hr = 60))
        assertNull(r.hrDelta)
    }

    @Test fun theFirstNightsGiveNoNumber() {
        val r = Readiness.compute(before(today, n = 3) + night(today), emptyList(), today)
        assertEquals(ReadinessResult.NotEnough(450, 3, 5), r)
        assertEquals("Readiness needs 5 nights to know your usual sleep: 3 so far.", InsightText().notEnough(r as ReadinessResult.NotEnough))
    }

    @Test fun noNightReadThisMorningIsNoNight() {
        assertEquals(ReadinessResult.NoNight, Readiness.compute(before(today), emptyList(), today))
        assertEquals(ReadinessResult.NoNight, Readiness.compute(emptyList(), emptyList(), today))
    }

    @Test fun aNapIsNotANight() {
        val nap = NightRow(today.toString(), fellAsleep = today.atTime(14, 0).toString(), wokeUp = today.atTime(15, 0).toString(), totalMin = 60)
        assertTrue(Readiness.isNap(nap))
        assertEquals(ReadinessResult.NoNight, Readiness.compute(before(today) + nap, emptyList(), today))
        // With the night stored too, the night counts and the nap is left out.
        assertEquals(450, score(before(today) + nap + night(today)).asleepMin)
    }

    @Test fun aNightWithoutTimesCountsOnItsDate() {
        val n = NightRow(today.toString(), totalMin = 420)
        assertEquals(today, Readiness.morningOf(n))
    }

    @Test fun muchTimeAwakeIsTheWhy() {
        val r = score(before(today) + night(today, awake = 60))
        assertEquals(25, Readiness.awakePart(60))
        assertEquals(Drag.AWAKE, r.drag)
        assertEquals("Slept 7 h 30, resting HR normal, awake 60 min.", InsightText().readinessWhy(r))
    }

    @Test fun aLowScoreAboveTheUsualIsNotNamed() {
        // Earlier scores around 45: a 57 is under 60 but above the usual, so not called low.
        val prior = before(today).mapIndexed { i, n -> n.copy(score = 40 + i % 3 * 5) }
        assertNull(score(prior + night(today, score = 57)).drag)
    }

    @Test fun aLowScoreBelowTheUsualIsNamed() {
        // Earlier scores 80: a 57 is low and below the usual.
        assertEquals(Drag.SLEEP_SCORE, score(before(today) + night(today, score = 57)).drag)
    }

    @Test fun muchTimeAwakeButLessThanUsualIsNotNamed() {
        val prior = before(today).map { it.copy(awakeMin = 70) }
        assertNull(score(prior + night(today, awake = 60)).drag)
    }

    @Test fun muchTimeAwakeEqualToUsualIsNotNamed() {
        val prior = before(today).map { it.copy(awakeMin = 60) }
        assertNull(score(prior + night(today, awake = 60)).drag)
    }

    @Test fun aHeavyDayBeforeTakesOffPoints() {
        val plain = score(before(today) + night(today))
        val heavy = score(before(today) + night(today), listOf(day(today.minusDays(1), cardioRatio = 1.7f)))
        assertEquals(10, Readiness.loadPenalty(1.7f))
        assertEquals(0, Readiness.loadPenalty(1.2f))
        assertEquals(plain.score - 10, heavy.score)
        assertEquals(Drag.HEAVY_DAY, heavy.drag)
    }

    @Test fun theUsualShownIsTheOwnMedianTheScoreKeepsItWithinSixToNineHours() {
        // 5 h every night: the why line says 5 h, the score measures against 6 h (asleep 5 h is below it).
        val short = score(before(today, total = 300) + night(today, total = 300))
        assertEquals(300, short.usualMin)
        val sixHours = score(before(today, total = 360) + night(today, total = 300))
        assertEquals(360, sixHours.usualMin)
        assertEquals(sixHours.score, short.score)
        assertEquals(450, Readiness.median(listOf(400, 450, 500)))
        assertEquals(425, Readiness.median(listOf(400, 450)))
    }

    @Test fun nightsOlderThanTwoWeeksDoNotCount() {
        val old = (15..30).map { night(today.minusDays(it.toLong())) }
        assertTrue(Readiness.compute(old + night(today), emptyList(), today) is ReadinessResult.NotEnough)
    }

    @Test fun theScoreStaysWithin0And100() {
        val r = score(before(today) + night(today, total = 100, deep = 0, rem = 0, awake = 120, score = 0, hr = 90), listOf(day(today.minusDays(1), cardioRatio = 3f)))
        assertEquals(0, r.score)
    }

    @Test fun withoutTheWatchsNightThePhonesSleepStandsInAndTheTextSaysSo() {
        // The watch kept no night this morning; the phone saw 04:20 to 10:50 (6 h 30).
        val phone = PhoneNight(today.atTime(4, 20), today.atTime(10, 50), today.atTime(10, 52))
        val days = (1..14).map { day(today.minusDays(it.toLong()), hrRest = 55) } + day(today, hrRest = 56)
        val r = Readiness.compute(before(today), days, today, phone) as ReadinessResult.Score
        assertTrue(r.phoneSleep)
        assertEquals(390, r.asleepMin)
        assertEquals(HrSource.DAY, r.hrSource)
        // Time asleep and the day's resting heart rate only: (35 x 73 + 25 x 100) / 60 = 84
        assertEquals(84, r.score)
        assertEquals("Slept 6 h 30 by the phone (usual 7 h 30), resting HR normal.", InsightText().readinessWhy(r))
        // The watch's night, when there is one, wins over the phone's.
        val w = Readiness.compute(before(today) + night(today), days, today, phone) as ReadinessResult.Score
        assertEquals(false, w.phoneSleep)
        assertEquals(450, w.asleepMin)
        assertEquals(ReadinessResult.NoNight, Readiness.compute(before(today), days, today, null))
    }
}
