package io.github.excusemi.pulsesquared.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HistoryRowsTest {
    @Test fun aLaterSmallerCounterDoesNotLowerTheDay() {
        val old = DayRow("2026-11-20", steps = 6000, kcal = 300, hrMax = 130, hrMin = 50)
        val partial = DayRow("2026-11-20", steps = 4000, kcal = 250, hrMax = 120, hrMin = 55)
        val m = partial.over(old)
        assertEquals(6000, m.steps)
        assertEquals(300, m.kcal)
        assertEquals(130, m.hrMax)
        assertEquals(50, m.hrMin)
    }

    @Test fun aGapInTheNewRowKeepsTheOldValueAndStaysNullWhenNeverRead() {
        val old = DayRow("2026-11-20", steps = 100, hrRest = 58)
        val m = DayRow("2026-11-20", steps = 150).over(old)
        assertEquals(150, m.steps)
        assertEquals(58, m.hrRest)
        assertNull(m.kcal)
        assertNull(DayRow("2026-11-21").over(null).steps)
    }

    @Test fun nightFieldsTakeTheNewestAndKeepEarlierOnesForGaps() {
        val old = NightRow("2026-11-20", score = 70, stages = "a,deep", totalMin = 400)
        val m = NightRow("2026-11-20", score = 82, stages = null).over(old)
        assertEquals(82, m.score)
        assertEquals("a,deep", m.stages)
        assertEquals(400, m.totalMin)
    }

    private val whole = NightRow("2026-11-20", score = 70, rechargeStatus = 4, rechargeLevel = 60, fellAsleep = "2026-11-20T00:10:00", wokeUp = "2026-11-20T04:30:00",
        totalMin = 240, hr = 55, hrv = 40, stages = "2026-11-20T00:10:00,light", inBedMin = 260)

    /** Two records of the watch for one date: the recharge and the stages of the first are not those of the second. */
    @Test fun aSecondRecordOfADateTakesNothingFromTheFirst() {
        val second = NightRow("2026-11-20", score = 64, fellAsleep = "2026-11-20T05:00:00", wokeUp = "2026-11-20T09:20:00", totalMin = 233, inBedMin = 260)
        assertEquals(second, second.over(whole))
    }

    @Test fun aPartOfTheSameRecordSentAgainErasesNothing() {
        assertEquals(whole.copy(score = 71), NightRow("2026-11-20", score = 71, fellAsleep = whole.fellAsleep, wokeUp = whole.wokeUp, inBedMin = 260).over(whole))
        assertEquals(whole.copy(totalMin = 241), NightRow("2026-11-20", totalMin = 241).over(whole))
        // The stages came first, alone.
        assertEquals(whole, whole.copy(stages = null).over(NightRow("2026-11-20", stages = whole.stages)))
    }

    @Test fun hourStepsOnlyGrowAndHeartRateKeepsEarlier() {
        val m = HourRow("2026-11-20", 9, steps = 100).over(HourRow("2026-11-20", 9, steps = 300, hr = 70))
        assertEquals(300, m.steps)
        assertEquals(70, m.hr)
    }
}
