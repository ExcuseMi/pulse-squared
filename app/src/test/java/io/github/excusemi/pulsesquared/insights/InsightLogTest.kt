package io.github.excusemi.pulsesquared.insights

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InsightLogTest {
    private class Mem : KeyValueStore {
        val map = mutableMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun delete(key: String) { map.remove(key) }
    }

    private val kv = Mem()
    private val log = InsightLog(kv, InsightLog.READINESS_KEY, "Readiness")
    private val day = "2026-12-05"
    private val alarm = InsightOutcome.Wait("the wake-up alarm of 10:00 still runs (Checking)")

    @Test fun aReasonThatMayChangeIsSaidOncePerDay() {
        assertEquals("Readiness of $day: not sent yet: the night of this morning is not read yet", log.line(day, InsightOutcome.Wait(InsightGate.NO_NIGHT)))
        assertNull("each read asks again: said once", log.line(day, InsightOutcome.Wait(InsightGate.NO_NIGHT)))
        assertEquals("Readiness of $day: not sent yet: the wake-up alarm of 10:00 still runs (Checking)", log.line(day, alarm))
        assertNull(log.line(day, alarm))
        assertNull("a reason said before comes back: not again", log.line(day, InsightOutcome.Wait(InsightGate.NO_NIGHT)))
    }

    @Test fun sentIsSaidOnceAndEndsTheDay() {
        log.line(day, alarm)
        assertEquals("Readiness of $day: sent (score 71, pattern normal: Slept 7 h 39)", log.line(day, InsightOutcome.Sent("score 71, pattern normal: Slept 7 h 39")))
        assertNull(log.line(day, InsightOutcome.Sent("again")))
        assertNull(log.line(day, InsightOutcome.Late("14:00", null)))
        assertNull(log.closeBefore("2026-12-06"))
    }

    @Test fun tooFewNightsIsSaidOnce() {
        val r = InsightOutcome.Final(InsightGate.notEnough(ReadinessResult.NotEnough(459, 3, 5)))
        assertEquals("Readiness of $day: not sent: too few earlier nights to know what is usual: 3 of the 5 needed in the 14 days before", log.line(day, r))
        assertNull(log.line(day, r))
        assertNull("final: no wait or late line after it", log.line(day, alarm))
        assertNull(log.line(day, InsightOutcome.Late("14:00", null)))
    }

    @Test fun theFirstRunAfterTheCutOffSaysNotSentTodayWithTheLastReason() {
        log.line(day, InsightOutcome.Wait(InsightGate.NO_NIGHT))
        log.line(day, InsightOutcome.Wait("no watch connected"))
        assertEquals("Readiness of $day: not sent today (cut-off 14:00): no watch connected", log.line(day, InsightOutcome.Late("14:00", null)))
        assertNull(log.line(day, InsightOutcome.Late("14:00", null)))
    }

    @Test fun lateWithAReasonOfItsOwn() {
        log.line(day, InsightOutcome.Wait(InsightGate.NO_NIGHT))
        assertEquals("Readiness of $day: not sent today (cut-off 14:00): ${InsightGate.NO_NIGHT_LATE}", log.line(day, InsightOutcome.Late("14:00", InsightGate.NO_NIGHT_LATE)))
    }

    @Test fun aMorningWithoutAnyRunIsSaidAtTheFirstRunAfter() {
        assertEquals("Readiness of $day: not sent today (cut-off 14:00): no run before 14:00 (no watch read this morning)", log.line(day, InsightOutcome.Late("14:00", null)))
    }

    @Test fun aDayLeftOpenIsClosedTheNextDay() {
        log.line(day, alarm)
        assertNull("the same day: still open", log.closeBefore(day))
        assertEquals("Readiness of $day: not sent: the wake-up alarm of 10:00 still runs (Checking) (no run after the cut-off that day)", log.closeBefore("2026-12-06"))
        assertNull(log.closeBefore("2026-12-06"))
        // The new day starts afresh.
        assertEquals("Readiness of 2026-12-06: not sent yet: ${alarm.reason}", log.line("2026-12-06", alarm))
    }

    @Test fun aSentAfterAFinalReasonIsStillSaid() {
        log.line(day, InsightOutcome.Final(InsightGate.NO_NIGHT_LATE))
        assertEquals("Readiness of $day: sent (score 60)", log.line(day, InsightOutcome.Sent("score 60")))
    }

    @Test fun theWeekKeepsItsOwnState() {
        val week = InsightLog(kv, InsightLog.WEEK_KEY, "Week insights")
        log.line(day, alarm)
        assertEquals("Week insights of 2026-11-30: not sent: ${InsightGate.WEEK_SAME}", week.line("2026-11-30", InsightOutcome.Final(InsightGate.WEEK_SAME)))
        assertNull("readiness's reason is its own", log.line(day, alarm))
    }

    /** A read without the night at 09:34, the night at 09:36 with 3 earlier nights, then a read every 15 min: two lines. */
    @Test fun aMorningWithTooFewNights() {
        val few = InsightOutcome.Final(InsightGate.notEnough(ReadinessResult.NotEnough(459, 3, 5)))
        val lines = (listOf(InsightOutcome.Wait(InsightGate.NO_NIGHT)) + List(16) { few } + InsightOutcome.Late("14:00", null))
            .mapNotNull { log.line(day, it) }
        assertEquals(listOf("Readiness of $day: not sent yet: ${InsightGate.NO_NIGHT}", "Readiness of $day: not sent: ${few.reason}"), lines)
    }
}
