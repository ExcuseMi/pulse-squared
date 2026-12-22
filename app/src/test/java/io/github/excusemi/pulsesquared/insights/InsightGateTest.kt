package io.github.excusemi.pulsesquared.insights

import io.github.excusemi.pulsesquared.insights.InsightTestData.MONDAY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightGateTest {
    private val morning = MONDAY.atTime(7, 15)
    private val cutoff = MONDAY.atTime(14, 0)
    private val score = ReadinessResult.Score(80, 450, 450)
    private val sent = ReadinessRow(MONDAY.toString(), 80, 450, sentAtMs = 1L)
    private val notSent = ReadinessRow(MONDAY.toString(), 80, 450)
    private val tooLittle = ReadinessRow(MONDAY.toString(), null, 450, nights = 2, needed = 5)

    @Test fun readinessGoesInTheMorningWithItsNightAndAfterTheAlarm() {
        assertNull(InsightGate.readiness(morning, cutoff, score, hold = null))
        assertEquals(InsightOutcome.Wait(InsightGate.NO_NIGHT), InsightGate.readiness(morning, cutoff, ReadinessResult.NoNight, null))
        assertEquals(InsightOutcome.Wait("the alarm"), InsightGate.readiness(morning, cutoff, score, "the alarm"))
        // The night not read is said before the alarm: it is the reason that lasts.
        assertEquals(InsightOutcome.Wait(InsightGate.NO_NIGHT), InsightGate.readiness(morning, cutoff, ReadinessResult.NoNight, "the alarm"))
    }

    @Test fun tooFewNightsIsFinalWhateverTheHour() {
        val r = ReadinessResult.NotEnough(450, nights = 3, needed = 5)
        val out = InsightGate.readiness(morning, cutoff, r, hold = "the alarm")
        assertEquals(InsightOutcome.Final("too few earlier nights to know what is usual: 3 of the 5 needed in the 14 days before"), out)
        assertEquals(out, InsightGate.readiness(MONDAY.atTime(15, 0), cutoff, r, null))
    }

    @Test fun afterTheCutOffItIsLate() {
        assertEquals(InsightOutcome.Late("14:00", null), InsightGate.readiness(cutoff, cutoff, score, null))
        assertEquals(InsightOutcome.Late("14:00", InsightGate.NO_NIGHT_LATE), InsightGate.readiness(cutoff, cutoff, ReadinessResult.NoNight, null))
    }

    @Test fun aPhoneNightStillToComeIsSaid() {
        val p = PhoneNight(MONDAY.atTime(4, 30), MONDAY.atTime(11, 5), MONDAY.atTime(11, 7))
        assertEquals(InsightOutcome.Wait("the watch has no night of this morning; the phone's sleep 04:30 to 11:05 stands in from 12:37 if the watch's does not come by then"),
            InsightGate.readiness(MONDAY.atTime(11, 30), cutoff, ReadinessResult.NoNight, null, p))
        // Its end known so late that the cut-off came first: the give-up line says so.
        assertEquals(InsightOutcome.Late("14:00", "no night of this morning was read (the watch kept none, or no read brought it), and the phone's sleep " +
            "04:30 to 11:05 came too late to stand in (from 12:37)"), InsightGate.readiness(cutoff, cutoff, ReadinessResult.NoNight, null, p))
    }

    @Test fun aLateWakeUpMovesTheCutOff() {
        assertEquals(MONDAY.atTime(14, 0), InsightGate.cutoff(MONDAY, null))
        assertEquals("an early morning keeps 14:00", MONDAY.atTime(14, 0), InsightGate.cutoff(MONDAY, MONDAY.atTime(7, 30)))
        assertEquals("up at 12:10: until 15:10", MONDAY.atTime(15, 10), InsightGate.cutoff(MONDAY, MONDAY.atTime(12, 10)))
        assertEquals("never past 17:00", MONDAY.atTime(17, 0), InsightGate.cutoff(MONDAY, MONDAY.atTime(15, 30)))
        assertEquals("a night of another day counts not", MONDAY.atTime(14, 0), InsightGate.cutoff(MONDAY, MONDAY.minusDays(1).atTime(13, 0)))
    }

    @Test fun theWakeUpHoldsReadinessBack() {
        assertEquals("the wake-up alarm of 08:00 still runs (Checking)", InsightGate.hold(morning, "Checking", MONDAY.atTime(8, 0), null))
        assertEquals("a wake-up alarm still rings at 10:00", InsightGate.hold(morning, null, null, MONDAY.atTime(10, 0)))
        assertNull("the next alarm is tomorrow", InsightGate.hold(morning, null, null, MONDAY.plusDays(1).atTime(8, 0)))
        assertNull("the next alarm is in the afternoon", InsightGate.hold(morning, null, null, MONDAY.atTime(15, 0)))
        assertNull(InsightGate.hold(morning, null, null, null))
    }

    @Test fun upAfterTheNightReadinessWaitsForNoLaterAlarm() {
        assertNull("up since 08:11, the alarm of 10:00 later", InsightGate.hold(MONDAY.atTime(8, 15), null, null, MONDAY.atTime(10, 0), up = true))
        assertNull("its window opened while up", InsightGate.hold(MONDAY.atTime(9, 31), "Early", MONDAY.atTime(10, 0), null, up = true))
        // Asleep again: the alarm is back on and readiness waits for it.
        assertEquals("the wake-up alarm of 10:00 still runs (Early)", InsightGate.hold(MONDAY.atTime(9, 31), "Early", MONDAY.atTime(10, 0), null, up = false))
    }

    @Test fun whyNoWatchTookTheText() {
        assertEquals("no watch connected", InsightGate.notSent(emptyList()))
        assertNull(InsightGate.notSent(listOf("GBX" to InsightGate.FEATURE_OFF, "GMW" to null)))
        assertEquals("insights are off for GBX in its options", InsightGate.notSent(listOf("GBX" to InsightGate.FEATURE_OFF)))
        assertEquals("GBX did not take it (Failed)", InsightGate.notSent(listOf("GBX" to "Failed")))
    }

    @Test fun theWeekGoesOnMondayAfterReadiness() {
        assertNull(InsightGate.week(morning, cutoff, readinessOn = true, readiness = sent, hold = null))
        assertNull("too little history for readiness", InsightGate.week(morning, cutoff, true, tooLittle, null))
        assertNull("readiness off", InsightGate.week(morning, cutoff, false, null, null))
        val waits = InsightOutcome.Wait(InsightGate.WAITS_FOR_READINESS)
        assertEquals("readiness still to come", waits, InsightGate.week(morning, cutoff, true, null, null))
        assertEquals("readiness not on the watch yet", waits, InsightGate.week(morning, cutoff, true, notSent, null))
        assertNull("no night by noon: the week goes alone", InsightGate.week(MONDAY.atTime(12, 5), cutoff, true, null, null))
        assertEquals(InsightOutcome.Wait("the alarm"), InsightGate.week(morning, cutoff, true, sent, "the alarm"))
        assertEquals(InsightOutcome.Late("14:00", null), InsightGate.week(cutoff, cutoff, true, sent, null))
    }

    @Test fun theWeeksResultSaysWhyNothingWent() {
        assertEquals(InsightOutcome.Final(InsightGate.WEEK_NOT_ENOUGH), InsightGate.weekResult(WeekResult.NotEnough, null))
        assertEquals(InsightOutcome.Final(InsightGate.WEEK_SAME), InsightGate.weekResult(WeekResult.Changes(emptyList()), null))
        assertNull(InsightGate.weekResult(WeekResult.Changes(listOf(WeekInsight.RestHr(4))), WatchText("Week insights", "x")))
    }

    @Test fun theWeekOfADayStartsOnTheRegionsFirstDay() {
        assertEquals(MONDAY, InsightGate.weekStartOf(MONDAY))
        assertEquals(MONDAY, InsightGate.weekStartOf(MONDAY.plusDays(6)))
        assertEquals(MONDAY.minusDays(7), InsightGate.weekStartOf(MONDAY.minusDays(1)))
        val sunday = MONDAY.minusDays(1)
        assertEquals(sunday, InsightGate.weekStartOf(sunday, java.time.DayOfWeek.SUNDAY))
        assertEquals(sunday, InsightGate.weekStartOf(MONDAY.plusDays(5), java.time.DayOfWeek.SUNDAY))
        assertEquals(sunday.plusDays(7), InsightGate.weekStartOf(MONDAY.plusDays(6), java.time.DayOfWeek.SUNDAY))
    }

    @Test fun anAlarmLaterThisMorningHoldsReadiness() {
        val now = java.time.LocalDateTime.of(2026, 11, 30, 6, 10)
        assertTrue(InsightGate.alarmAhead(now, now.withHour(7)))
        assertFalse(InsightGate.alarmAhead(now, now.withHour(5)))
        assertFalse(InsightGate.alarmAhead(now, now.plusDays(1)))
        assertFalse(InsightGate.alarmAhead(now, now.withHour(15)))
    }
}
