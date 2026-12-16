package io.github.excusemi.pulsesquared.wakeup

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Out of bed from the watch's step totals after the alarm ([OutOfBed]). */
class OutOfBedTest {
    private fun t(hhmmss: String): Instant = LocalDateTime.parse("2026-12-10T$hhmmss").toInstant(ZoneOffset.UTC)
    private fun clock(i: Instant) = i.atOffset(ZoneOffset.UTC).toLocalTime().toString().take(5)
    private fun r(hhmmss: String, steps: Int) = StepRead(t(hhmmss), steps)

    /**
     * A morning as the log had it: the watch buzzed 08:00, the phone rang 08:05, snoozed 08:08 and 08:20, turned off by
     * holding 08:34, the awake check counted the phone in use 08:39 as up. Step totals of the LifeLog reads below.
     */
    private val morning = Morning(t("08:00:00"), listOf(
        MorningStep(t("08:00:00"), MorningWhat.BUZZED),
        MorningStep(t("08:05:00"), MorningWhat.PHONE_RANG),
        MorningStep(t("08:08:46"), MorningWhat.SNOOZED),
        MorningStep(t("08:17:46"), MorningWhat.RANG_AGAIN),
        MorningStep(t("08:20:04"), MorningWhat.SNOOZED),
        MorningStep(t("08:29:04"), MorningWhat.RANG_AGAIN),
        MorningStep(t("08:34:19"), MorningWhat.TURNED_OFF),
        MorningStep(t("08:39:19"), MorningWhat.UP),
    ))
    private val reads = listOf(
        r("07:57:55", 49), r("08:09:35", 49), r("08:14:23", 49), r("08:21:21", 49), r("08:29:15", 49), r("08:35:52", 49),
        r("08:40:02", 107), r("08:51:56", 107), r("08:58:02", 178),
    )
    private val start = OutOfBed.startOf(morning)!!

    private fun assertMorning(out: Instant) {
        assertTrue("out of bed ${clock(out)} is in 08:52 to 08:58", out >= t("08:52:00") && out <= t("08:58:02"))
        assertNotEquals(t("08:34:19"), out)
        assertNotEquals(t("08:40:02"), out)
    }

    @Test fun theMorningsFactsWaitAtTheLastRead() {
        // The walk 08:52 to 08:58 has no read after it yet: not decided, and certainly not 08:34 or 08:40.
        val r = OutOfBed.decide(start, reads, t("08:58:10"))
        r as OutOfBed.Result.Waiting
        assertEquals(t("08:58:02"), r.walk!!.to.at)
    }

    @Test fun theMorningsFactsGiveOutOfBedAt0855ByTheCap() {
        val r = OutOfBed.decide(start, reads, t("10:00:00")) as OutOfBed.Result.Out
        assertMorning(r.walk.started)
        assertEquals("08:55", clock(r.walk.started))
        assertEquals(71, r.walk.steps)
        val day = OutOfBed.dayOf(morning, start, r)!!
        assertEquals(55L, day.minutes)
        assertEquals(2, day.snoozes)
        assertEquals(t("08:34:19"), day.off)
        assertEquals(
            "Out of bed: 08:55, 55 min after the alarm (alarm 08:00, 2 snoozes, off 08:34): 71 steps 08:51 to 08:58, no read after it within 2 h of the alarm",
            OutOfBed.line(day, r, ::clock),
        )
    }

    @Test fun theMorningsFactsWithTheNextReadDecideAtOnce() {
        val r = OutOfBed.decide(start, reads + r("09:02:05", 240), t("09:02:10")) as OutOfBed.Result.Out
        assertMorning(r.walk.started)
        assertEquals(62, r.more)
        assertEquals(
            "Out of bed: 08:55, 55 min after the alarm (alarm 08:00, 2 snoozes, off 08:34): 71 steps 08:51 to 08:58, 62 more by 09:02",
            OutOfBed.line(OutOfBed.dayOf(morning, start, r)!!, r, ::clock),
        )
    }

    @Test fun aTripWithNoStepsAfterItIsNotOutOfBed() {
        // 70 steps by 08:40 (to the toilet), then nothing at 08:51: a trip; the walk from 08:52 is out of bed.
        val trip = reads.map { if (it.at >= t("08:40:00")) it.copy(steps = it.steps + 12) else it }
        val r = OutOfBed.decide(start, trip + r("09:02:05", 252), t("09:02:10")) as OutOfBed.Result.Out
        assertMorning(r.walk.started)
        assertEquals(1, r.trips.size)
        assertEquals(70, r.trips.single().steps)
        assertTrue(OutOfBed.line(OutOfBed.dayOf(morning, start, r)!!, r, ::clock)
            .endsWith("; not counted (no steps after them for 10 min): 70 steps 08:35 to 08:40"))
    }

    @Test fun aTripStillWaitsForItsFollowRead() {
        val trip = listOf(r("07:57:55", 49), r("08:35:52", 49), r("08:40:02", 130))
        assertTrue(OutOfBed.decide(start, trip + r("08:44:00", 131), t("08:44:10")) is OutOfBed.Result.Waiting)
        assertTrue(OutOfBed.decide(start, trip + r("08:44:00", 131) + r("08:50:30", 140), t("08:50:40")) is OutOfBed.Result.Waiting)
        // 10 min after it, fewer than 15 more steps: a trip, nothing else yet.
        val r = OutOfBed.decide(start, trip + r("08:44:00", 131) + r("08:50:30", 140), t("10:01:00"))
        assertTrue(r is OutOfBed.Result.NotSeen)
    }

    @Test fun stepsBeforeTheAlarmDoNotCount() {
        val r = OutOfBed.decide(start, listOf(r("07:40:00", 0), r("07:50:00", 200), r("07:58:00", 400), r("08:10:00", 400)), t("10:00:00"))
        assertTrue(r is OutOfBed.Result.NotSeen)
    }

    @Test fun noReadsNotSeenAtTheCap() {
        assertTrue(OutOfBed.decide(start, emptyList(), t("09:00:00")) is OutOfBed.Result.Waiting)
        val r = OutOfBed.decide(start, emptyList(), t("10:00:00"))
        r as OutOfBed.Result.NotSeen
        val day = OutOfBed.dayOf(morning, start, r)!!
        assertNull(day.out)
        assertEquals(
            "Out of bed: not seen within 2 h of the alarm (alarm 08:00, 2 snoozes, off 08:34): no 60 steps within 15 min followed by more",
            OutOfBed.line(day, r, ::clock),
        )
    }

    @Test fun aLongGapBetweenReadsStartsTheWalkAtMost5MinBefore() {
        val r = OutOfBed.decide(start, listOf(r("07:57:00", 0), r("08:10:00", 0), r("08:24:00", 300), r("08:28:00", 400)), t("08:28:10")) as OutOfBed.Result.Out
        assertEquals("08:19", clock(r.walk.started))
    }

    @Test fun recordsAndReadsRoundTrip() {
        val d = OutOfBedDay(t("08:00:00"), t("08:00:00"), 2, t("08:34:19"), t("08:54:59"), 71)
        val none = OutOfBedDay(t("07:00:00").minusSeconds(86_400), t("07:00:00").minusSeconds(86_400), 0, null, null)
        assertEquals(listOf(d, none), OutOfBed.decode(OutOfBed.encode(listOf(d, none))))
        assertEquals(reads, OutOfBed.decodeReads(OutOfBed.encodeReads(reads)))
        val many = (1..40).map { d.copy(alarm = d.alarm.minusSeconds(86_400L * it)) }
        assertEquals(OutOfBed.KEEP, OutOfBed.add(many, d).size)
        assertEquals(d, OutOfBed.add(many, d).first())
    }
}
