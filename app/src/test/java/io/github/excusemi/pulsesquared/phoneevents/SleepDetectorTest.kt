package io.github.excusemi.pulsesquared.phoneevents

import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Sleep API's callbacks (as the fakes give them) and the rule that combines them with the watch's heart rate. */
class SleepDetectorTest {
    private val got = ArrayList<Pair<EventKind, Map<String, EventField>>>()
    private var asleep = false
    private var lastStop: Long? = null
    private val d = SleepDetector(asleepNow = { asleep }, lastStopMs = { lastStop }) { k, f ->
        got += k to f
        asleep = k == EventKind.SLEEP_STARTED
        if (k == EventKind.SLEEP_STOPPED) lastStop = 5_000L
    }

    private fun read(confidence: Int, hr: HeartRateNow? = null, atMs: Long = 0) = d.onReading(PhoneSignals.sleepReading(confidence, atMs), hr)
    private fun kinds() = got.map { it.first }

    @Test fun asleepReadingsInARowStartSleepFromThePhoneAlone() {
        read(80)
        assertTrue("one reading is not enough", got.isEmpty())
        read(50)
        read(80)
        assertTrue("a doubtful reading starts the count again", got.isEmpty())
        read(90, atMs = 10 * 60_000L)
        assertTrue("in the night window the phone alone needs three readings over 20 min", got.isEmpty())
        read(90, atMs = 20 * 60_000L)
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
        assertEquals(SleepDetector.BASIS_PHONE, got[0].second[PhoneEventKinds.BASIS]?.value)
        assertEquals(90L, got[0].second[PhoneEventKinds.CONFIDENCE]?.value)
        assertNull("no heart rate field without one", got[0].second[PhoneEventKinds.HEART_RATE])
    }

    @Test fun aSleepingHeartRateConfirmsAtOnce() {
        // At night one reading needs the heart rate at or under resting: 58 over resting 55 would be held back.
        read(80, HeartRateNow(54, restingBpm = 55))
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
        assertEquals(SleepDetector.BASIS_HEART_RATE, got[0].second[PhoneEventKinds.BASIS]?.value)
        assertEquals(54L, got[0].second[PhoneEventKinds.HEART_RATE]?.value)
    }

    @Test fun aHeartRateThatIsNotSleepingHoldsTheStartBack() {
        repeat(5) { read(95, HeartRateNow(72, restingBpm = 55)) } // 17 over resting: in between
        repeat(5) { read(95, HeartRateNow(90)) } // awake
        assertTrue(got.isEmpty())
        read(95, atMs = 10 * 60_000L)
        assertTrue("the phone alone: readings over 20 min", got.isEmpty())
        read(95, atMs = 20 * 60_000L)
        assertEquals("without a recent heart rate the phone decides", listOf(EventKind.SLEEP_STARTED), kinds())
    }

    @Test fun anAwakeReadingOrAnAwakeHeartRateStopsSleep() {
        asleep = true
        read(60)
        read(85, HeartRateNow(95, restingBpm = 60))
        assertTrue("unsure reading, and a sure one beats the heart rate", got.isEmpty())
        read(60, HeartRateNow(95, restingBpm = 60))
        assertEquals(listOf(EventKind.SLEEP_STOPPED), kinds())
        // The App log says what decided it, as the Asleep line does.
        assertEquals("Awake (from: Android sleep detection, watch heart rate awake (95 bpm, resting 60, more than 20 over it) with confidence 60)",
            got[0].second[io.github.excusemi.pulsesquared.log.EventText.LOG]?.value)
        asleep = true
        read(20, atMs = 0)
        assertEquals("one awake reading alone is no awake", 1, got.size)
        read(20, atMs = 10 * 60_000L)
        assertEquals(listOf(EventKind.SLEEP_STOPPED, EventKind.SLEEP_STOPPED), kinds())
        assertEquals("Awake (from: Android sleep detection, confidence 20 (awake at 30 or less), 2 readings in a row over 10 min, no recent watch heart rate)",
            got[1].second[io.github.excusemi.pulsesquared.log.EventText.LOG]?.value)
    }

    /** A made-up morning: asleep since 01:30, one awake reading at 07:10 with steps flat, then readings later. */
    @Test fun outsideAWakeUpAwakeNeedsTwoAwakeReadingsInARowOverSomeMinutes() {
        val lines = ArrayList<String>()
        val events = ArrayList<EventKind>()
        var sleeping = true
        val m = 60_000L
        val det = SleepDetector(asleepNow = { sleeping }, lastStopMs = { null }, log = { lines += it }) { k, _ -> events += k; sleeping = k == EventKind.SLEEP_STARTED }
        det.onReading(SleepReading(20, 100 * m), HeartRateNow(64, restingBpm = 58))
        assertTrue("one reading at confidence 20 keeps asleep", events.isEmpty())
        assertEquals(listOf("Sleep: one awake reading (confidence 20), still asleep: awake needs 2 in a row over 5 min, steps, PHONE FINDER on the watch or the phone in use"), lines)
        // A doubtful reading in between starts the count again.
        det.onReading(SleepReading(50, 110 * m), null)
        det.onReading(SleepReading(25, 120 * m), null)
        det.onReading(SleepReading(28, 122 * m), null)
        assertTrue("two readings 2 min apart are not over some minutes", events.isEmpty())
        det.onReading(SleepReading(15, 130 * m), null)
        assertEquals(listOf(EventKind.SLEEP_STOPPED), events)
    }

    /** The same morning while the wake-up's awake check runs: no reading says awake, only its proof or a sign of being up. */
    @Test fun whileTheWakeUpRunsNoReadingSaysAwake() {
        val lines = ArrayList<String>()
        val events = ArrayList<EventKind>()
        var hold: String? = "the wake-up alarm's awake check runs"
        val m = 60_000L
        val det = SleepDetector(asleepNow = { true }, lastStopMs = { null }, log = { lines += it }, wakeUpHold = { hold },
            wakeUpGoesOn = { hold?.let { "the wake-up alarm's awake check goes on until an answer, steps, PHONE FINDER on the watch or the phone in use" } }) { k, _ -> events += k }
        det.onReading(SleepReading(20, 100 * m), HeartRateNow(64, restingBpm = 58))
        det.onReading(SleepReading(10, 110 * m), HeartRateNow(95, restingBpm = 58))
        det.onReading(SleepReading(5, 120 * m), null)
        assertTrue("held: the wake-up decides", events.isEmpty())
        assertEquals(listOf("Sleep: awake reading (confidence 20) left out, still asleep: the wake-up alarm's awake check runs; " +
            "awake comes from its proof, an answer, steps, PHONE FINDER on the watch or the phone in use; the watch's night read or the Sleep API's night segment " +
            "end asleep but not the wake-up alarm's check"), lines)
        // The wake-up over: the readings count again, from a new run.
        hold = null
        det.onReading(SleepReading(20, 130 * m), null)
        assertTrue(events.isEmpty())
        det.onReading(SleepReading(20, 140 * m), null)
        assertEquals(listOf(EventKind.SLEEP_STOPPED), events)
    }

    @Test fun theNightsSegmentStopsSleepWithItsTimes() {
        asleep = true
        val h = 3_600_000L
        d.onSegment(PhoneSignals.sleepSegment(10 * h, 17 * h + 5 * 60_000, true), nowMs = 18 * h)
        assertEquals(listOf(EventKind.SLEEP_STOPPED), kinds())
        val f = got[0].second
        assertEquals(SleepDetector.BASIS_SEGMENT, f[PhoneEventKinds.BASIS]?.value)
        assertEquals(10 * h, f[PhoneEventKinds.ASLEEP_FROM]?.value)
        assertEquals(17 * h + 5 * 60_000, f[PhoneEventKinds.ASLEEP_UNTIL]?.value)
        assertEquals(425L, f[PhoneEventKinds.MINUTES]?.value)
    }

    /** The night's segment ends asleep while the awake check runs: the record closes, its line says the check goes on. */
    @Test fun theNightsSegmentDuringTheAwakeCheckSaysTheCheckGoesOn() {
        val h = 3_600_000L
        val goesOn = "the wake-up alarm's awake check goes on until an answer, steps, PHONE FINDER on the watch or the phone in use"
        val logs = ArrayList<String>()
        val det = SleepDetector(asleepNow = { true }, lastStopMs = { null }, wakeUpHold = { "the wake-up alarm's awake check runs" },
            wakeUpGoesOn = { goesOn }) { _, f -> logs += f[io.github.excusemi.pulsesquared.log.EventText.LOG]?.value as String }
        det.onSegment(PhoneSignals.sleepSegment(3 * h, 10 * h + 10 * 60_000, true), nowMs = 11 * h)
        assertEquals(1, logs.size)
        assertTrue(logs[0], logs[0].startsWith("Awake, slept 7 h 10 (from: Android sleep segment, asleep "))
        assertTrue(logs[0], logs[0].endsWith("); $goesOn"))
        // Without a running wake-up the line is as before.
        logs.clear()
        SleepDetector(asleepNow = { true }, lastStopMs = { null }) { _, f -> logs += f[io.github.excusemi.pulsesquared.log.EventText.LOG]?.value as String }
            .onSegment(PhoneSignals.sleepSegment(3 * h, 10 * h, true), nowMs = 11 * h)
        assertTrue(logs[0], logs[0].endsWith(")"))
    }

    @Test fun aSegmentAlreadyStoppedNotANightOrNotYetOverGivesNothing() {
        lastStop = 20_000L
        d.onSegment(PhoneSignals.sleepSegment(10_000, 90_000, true), nowMs = 100_000)
        assertTrue("stopped by a reading during this night", got.isEmpty())
        lastStop = null
        d.onSegment(PhoneSignals.sleepSegment(10_000, 90_000, false), nowMs = 100_000)
        d.onSegment(PhoneSignals.sleepSegment(10_000, 90_000, false), nowMs = 100_000)
        d.onSegment(PhoneSignals.sleepSegment(10_000, 200_000, true), nowMs = 100_000)
        assertTrue(got.isEmpty())
        d.onSegment(PhoneSignals.sleepSegment(10_000, 90_000, true), nowMs = 100_000)
        assertEquals("a missed night still gives its stop", listOf(EventKind.SLEEP_STOPPED), kinds())
    }

    @Test fun theHeartRateBands() {
        assertEquals(SleepDetector.Heart.UNKNOWN, SleepDetector.heart(null))
        assertEquals(SleepDetector.Heart.SLEEPING, SleepDetector.heart(HeartRateNow(70)))
        assertEquals(SleepDetector.Heart.UNSURE, SleepDetector.heart(HeartRateNow(71)))
        assertEquals(SleepDetector.Heart.UNSURE, SleepDetector.heart(HeartRateNow(80)))
        assertEquals(SleepDetector.Heart.AWAKE, SleepDetector.heart(HeartRateNow(81)))
        assertEquals("the watch's resting rate moves the bands", SleepDetector.Heart.AWAKE, SleepDetector.heart(HeartRateNow(66, restingBpm = 45)))
    }

    @Test fun onlyRecentSlotsCount() {
        val now = LocalDateTime.of(2026, 11, 26, 0, 10)
        val slots = listOf(now.minusMinutes(40) to 90, now.minusMinutes(18) to 55, now.minusMinutes(4) to 60, now.minusMinutes(2) to 52, now.plusMinutes(2) to 99)
        assertEquals(55, SleepDetector.recent(slots, now))
        assertNull("nothing recent: no heart rate", SleepDetector.recent(slots.take(1), now))
    }

    @Test fun aReadingOutOfRangeIsKeptInRange() {
        assertEquals(100, PhoneSignals.sleepReading(140, 1).confidence)
        assertFalse(PhoneSignals.sleepSegment(1, 2, false).successful)
    }

    /** The morning after the alarm: Awake by the Sleep API at 08:26, one asleep reading with a sleeping heart rate 6 min later. */
    @Test fun oneReadingSoonAfterAnAwakeInTheMorningIsNoNewSleep() {
        val zone = java.time.ZoneId.of("Europe/Brussels")
        fun at(h: Int, m: Int) = java.time.ZonedDateTime.of(2026, 12, 8, h, m, 0, 0, zone).toInstant().toEpochMilli()
        val lines = ArrayList<String>()
        val events = ArrayList<EventKind>()
        var stopped: Long? = at(8, 26)
        val det = SleepDetector(asleepNow = { false }, lastStopMs = { stopped }, log = { lines += it }, zone = { zone },
            bedtime = { listOf(io.github.excusemi.pulsesquared.utils.NightGuard.Span(22 * 60, 9 * 60)) }) { k, _ -> events += k }
        val sleeping = HeartRateNow(54, restingBpm = 55)
        det.onReading(SleepReading(80, at(8, 32)), sleeping)
        assertTrue(events.isEmpty())
        assertTrue(lines.toString(), lines.single().startsWith("Sleep: asleep held back: awake 6 min ago in the morning"))
        // The next reading is awake: the count starts again, still no asleep.
        det.onReading(SleepReading(20, at(8, 38)), sleeping)
        det.onReading(SleepReading(80, at(8, 44)), sleeping)
        assertTrue(events.isEmpty())
        // Two asleep readings in a row after the awake: asleep again (dozing after the alarm is still sleep).
        det.onReading(SleepReading(85, at(8, 54)), sleeping)
        assertEquals(listOf(EventKind.SLEEP_STARTED), events)
        // At night one reading with a sleeping heart rate starts it soon after an awake, as before.
        events.clear(); stopped = at(3, 0)
        det.onActive()
        det.onReading(SleepReading(80, at(3, 6)), sleeping)
        assertEquals(listOf(EventKind.SLEEP_STARTED), events)
    }

    /**
     * Made-up evening: night window 22:00 to 09:00, the person last active at 22:55, then sitting still awake in the
     * dark. The Sleep API is sure of sleep from 23:09 on; the watch is linked and read (0 steps) but gives no recent
     * heart rate. The phone alone does not start asleep before 40 min without activity and three readings over 20 min.
     */
    @Test fun sittingStillAwakeInTheEveningWithoutAWatchHeartRateIsNoSleep() {
        val lines = ArrayList<String>()
        val events = ArrayList<EventKind>()
        var active: Long? = night(22, 55)
        val det = SleepDetector(asleepNow = { false }, lastStopMs = { null }, log = { lines += it }, zone = { java.time.ZoneOffset.UTC },
            lastActiveMs = { active }, bedtime = { listOf(io.github.excusemi.pulsesquared.utils.NightGuard.Span(22 * 60, 9 * 60)) },
            lastRead = { WatchRead(night(23, 6), steps = 0, hr = null) }) { k, _ -> events += k }
        det.onReading(SleepReading(93, night(23, 9)), null)
        det.onReading(SleepReading(95, night(23, 19)), null)
        assertTrue("two readings, active 24 min ago: held", events.isEmpty())
        assertEquals(lines.toString(), "Sleep: asleep held back: active 24 min ago, in the night window the phone alone (no recent watch heart rate) " +
            "needs 40 min without phone use, steps or moving and 3 asleep readings in a row over 20 min", lines.single())
        det.onReading(SleepReading(95, night(23, 29)), null)
        assertTrue("three readings over 20 min, active 34 min ago: still held", events.isEmpty())
        assertEquals("the same rule is logged once", 1, lines.size)
        // The person picks up the phone: the count starts again.
        active = night(23, 31); det.onActive()
        det.onReading(SleepReading(95, night(23, 39)), null)
        det.onReading(SleepReading(95, night(23, 49)), null)
        assertTrue(events.isEmpty())
    }

    /**
     * Made-up real night: active at 23:30, the Sleep API sure of sleep from 23:40, no recent watch heart rate. Asleep
     * once still for 40 min with three readings over 20 min, at 00:10.
     */
    @Test fun aRealNightFromThePhoneAloneIsStillFound() {
        val events = ArrayList<Pair<EventKind, Map<String, EventField>>>()
        val det = SleepDetector(asleepNow = { false }, lastStopMs = { null }, zone = { java.time.ZoneOffset.UTC },
            lastActiveMs = { night(23, 30) }, bedtime = { listOf(io.github.excusemi.pulsesquared.utils.NightGuard.Span(22 * 60, 9 * 60)) },
            lastRead = { WatchRead(night(23, 52), steps = 0, hr = null) }) { k, f -> events += k to f }
        det.onReading(SleepReading(82, night(23, 40)), null)
        det.onReading(SleepReading(86, night(23, 50)), null)
        det.onReading(SleepReading(88, night(24, 0)), null)
        assertTrue("still 30 min: not yet", events.isEmpty())
        det.onReading(SleepReading(90, night(24, 10)), null)
        assertEquals(listOf(EventKind.SLEEP_STARTED), events.map { it.first })
        assertEquals("Asleep (from: Android sleep detection, confidence 90, 4 readings in a row, no recent watch heart rate, last activity 40 min ago, " +
            "last watch read at 23:52: 0 steps, in the night window, night window 22:00 to 09:00)", events[0].second[io.github.excusemi.pulsesquared.log.EventText.LOG]?.value)
    }

    /**
     * Made-up night: awake at the PC with the phone lying still, active 26:16 (02:16), the Sleep API sure of sleep from
     * 26:30 every 7 min, no recent watch heart rate now. [read] is the watch's last read; returns the start lines and
     * the log lines after the reading at 26:58 (42 min still, 5 readings over 28 min).
     */
    private fun phoneAloneNight(read: WatchRead): Pair<List<String>, List<String>> {
        val lines = ArrayList<String>(); val starts = ArrayList<String>()
        val det = SleepDetector(asleepNow = { starts.isNotEmpty() }, lastStopMs = { null }, zone = { java.time.ZoneOffset.UTC },
            log = { lines += it }, lastActiveMs = { night(26, 16) }, bedtime = { listOf(io.github.excusemi.pulsesquared.utils.NightGuard.Span(22 * 60, 9 * 60)) },
            lastRead = { read }) { _, f -> starts += f[io.github.excusemi.pulsesquared.log.EventText.LOG]?.value as String }
        readEvery7(det, null, 26, 30, 26, 58)
        return starts to lines
    }

    /** A 20 min old watch read at 97 bpm (resting 79), over the sleep band, holds the phone alone back. */
    @Test fun aRecentWatchReadOverTheSleepBandHoldsThePhoneAloneBack() {
        val (starts, lines) = phoneAloneNight(WatchRead(night(26, 38), steps = 0, hr = HeartRateNow(97, restingBpm = 79)))
        assertTrue(starts.toString(), starts.isEmpty())
        assertTrue(lines.toString(), "Sleep: asleep held back: the watch's read at 02:38 had 97 bpm, over the sleep band (resting 79, at most 89): " +
            "in the night window the phone alone does not start asleep within 30 min of it" in lines)
    }

    /** A 20 min old watch read at or under resting does not hold the phone alone back. */
    @Test fun aRecentWatchReadAtRestingDoesNotHoldThePhoneAloneBack() {
        val (starts, _) = phoneAloneNight(WatchRead(night(26, 38), steps = 0, hr = HeartRateNow(79, restingBpm = 79)))
        assertEquals(1, starts.size)
    }

    /** A watch read over the sleep band older than 30 min (02:20 at 02:58) no longer holds the phone alone back. */
    @Test fun anOldWatchReadOverTheSleepBandDoesNotHoldThePhoneAloneBack() {
        val (starts, _) = phoneAloneNight(WatchRead(night(26, 20), steps = 0, hr = HeartRateNow(97, restingBpm = 79)))
        assertEquals(1, starts.size)
        assertTrue(starts[0], "no recent watch heart rate, last activity 42 min ago" in starts[0])
    }

    /** Made-up real night with the watch's heart rate at sleep level: asleep at the first reading after the still time. */
    @Test fun aSleepingWatchHeartRateInTheNightStillStartsAtOnce() {
        val events = ArrayList<EventKind>()
        val det = SleepDetector(asleepNow = { false }, lastStopMs = { null }, zone = { java.time.ZoneOffset.UTC },
            lastActiveMs = { night(28, 10) }, bedtime = { listOf(io.github.excusemi.pulsesquared.utils.NightGuard.Span(22 * 60, 9 * 60)) },
            lastRead = { WatchRead(night(28, 33), steps = 0, hr = HeartRateNow(66, restingBpm = 64)) }) { k, _ -> events += k }
        det.onReading(SleepReading(88, night(28, 35)), HeartRateNow(64, restingBpm = 64, slots = 8))
        assertEquals(listOf(EventKind.SLEEP_STARTED), events)
    }

    /** Made-up nap by day: last active 11:06, three readings, the watch's heart rate clearly at sleep level: asleep. */
    @Test fun aNapWithASleepingWatchHeartRateIsStillFound() {
        val events = ArrayList<EventKind>()
        val hr = HeartRateNow(61, restingBpm = 74, nightBpm = 62, slots = 6)
        val det = SleepDetector(asleepNow = { false }, lastStopMs = { night(10, 10) },
            zone = { java.time.ZoneOffset.UTC }, lastActiveMs = { night(11, 6) },
            bedtime = { listOf(io.github.excusemi.pulsesquared.utils.NightGuard.Span(22 * 60, 9 * 60)) },
            lastRead = { WatchRead(night(11, 30), steps = 0, hr = hr) }) { k, _ -> events += k }
        det.onReading(SleepReading(90, night(11, 20)), hr)
        det.onReading(SleepReading(93, night(11, 30)), hr)
        det.onReading(SleepReading(95, night(11, 40)), hr)
        det.onReading(SleepReading(95, night(12, 0)), hr)
        assertTrue("outside the bedtime hours: 60 min without activity first", events.isEmpty())
        det.onReading(SleepReading(95, night(12, 10)), hr)
        assertEquals(listOf(EventKind.SLEEP_STARTED), events)
    }

    /** The same nap while a skipped wake-up alarm is still ahead (12:00): 30 min without activity is enough, so it comes back in time. */
    @Test fun aSkippedAlarmAheadNeedsTheShorterStillTime() {
        val starts = ArrayList<Long>()
        val hr = HeartRateNow(61, restingBpm = 74, nightBpm = 62, slots = 6)
        var at = 0L
        val det = SleepDetector(asleepNow = { starts.isNotEmpty() }, lastStopMs = { night(10, 10) },
            zone = { java.time.ZoneOffset.UTC }, lastActiveMs = { night(11, 6) },
            bedtime = { listOf(io.github.excusemi.pulsesquared.utils.NightGuard.Span(22 * 60, 9 * 60)) },
            skippedAhead = { it < night(12, 0) }) { _, _ -> starts += at }
        for (m in listOf(15, 25, 35, 40)) { at = night(11, m); det.onReading(SleepReading(93, at), hr) }
        assertEquals("29 min is too short, 34 min is enough", listOf(night(11, 40)), starts)
    }

    /** While the wake-up alarm's check goes on, asleep again keeps the rule it had: two readings, the phone alone. */
    @Test fun theWakeUpsCheckKeepsItsAsleepAgain() {
        val events = ArrayList<EventKind>()
        val det = SleepDetector(asleepNow = { false }, lastStopMs = { null }, zone = { java.time.ZoneOffset.UTC },
            lastActiveMs = { night(30, 2) }, bedtime = { listOf(io.github.excusemi.pulsesquared.utils.NightGuard.Span(22 * 60, 9 * 60)) },
            wakeUpGoesOn = { "the check after the wake-up alarm goes on" }) { k, _ -> events += k }
        det.onReading(SleepReading(85, night(30, 5)), null)
        det.onReading(SleepReading(88, night(30, 12)), null)
        assertEquals(listOf(EventKind.SLEEP_STARTED), events)
    }

    /** A detector for the made-up cases below: night window 22:00 to 09:00 (UTC), the starts' log lines in [starts]. */
    private fun detector(
        lines: MutableList<String>, starts: MutableList<String>, lastActive: Long?, lastStop: Long? = null, goesOn: String? = null,
    ) = SleepDetector(asleepNow = { starts.isNotEmpty() }, lastStopMs = { lastStop }, zone = { java.time.ZoneOffset.UTC },
        log = { lines += it }, lastActiveMs = { lastActive },
        bedtime = { listOf(io.github.excusemi.pulsesquared.utils.NightGuard.Span(22 * 60, 9 * 60)) },
        wakeUpGoesOn = { goesOn }) { _, f -> starts += f[io.github.excusemi.pulsesquared.log.EventText.LOG]?.value as String }

    /** Readings of confidence 90 every 7 min from [h]:[m] until [untilH]:[untilM]. */
    private fun readEvery7(det: SleepDetector, hr: HeartRateNow?, h: Int, m: Int, untilH: Int, untilM: Int) {
        var t = night(h, m)
        while (t <= night(untilH, untilM)) { det.onReading(SleepReading(90, t), hr); t += 7 * 60_000L }
    }

    /**
     * Made-up morning after the alarm: awake 11:06, last steps 11:10, then lying in bed awake with a low heart rate
     * (66, resting 77, night 73) and the Sleep API sure of sleep from 11:13. By day that is no sleep before 60 min still.
     */
    @Test fun lyingInBedAfterTheAlarmIsNoNap() {
        val lines = ArrayList<String>(); val starts = ArrayList<String>()
        val det = detector(lines, starts, lastActive = night(11, 10), lastStop = night(11, 6))
        readEvery7(det, HeartRateNow(66, restingBpm = 77, nightBpm = 73), 11, 13, 12, 9)
        assertTrue(starts.toString(), starts.isEmpty())
        assertTrue(lines.toString(), lines.any { it.endsWith("asleep needs 60 min still (no phone use, steps or moving): active 10 min ago") })
    }

    /** The same morning, a real nap (63 bpm): asleep at the first reading after 60 min still (12:16). */
    @Test fun aNapAfterTheAlarmStartsAfterAnHourStill() {
        val lines = ArrayList<String>(); val starts = ArrayList<String>()
        val det = detector(lines, starts, lastActive = night(11, 10), lastStop = night(11, 6))
        readEvery7(det, HeartRateNow(63, restingBpm = 77, nightBpm = 73), 11, 13, 12, 9)
        assertTrue(starts.isEmpty())
        det.onReading(SleepReading(90, night(12, 16)), HeartRateNow(63, restingBpm = 77, nightBpm = 73))
        assertEquals(1, starts.size)
        assertTrue(starts[0], "last activity 66 min ago" in starts[0])
    }

    /** At night a heart rate at the sleep band's edge (87, resting 77) needs two readings in a row; the reason is logged. */
    @Test fun atNightOneReadingAtTheBandsEdgeIsNotEnough() {
        val lines = ArrayList<String>(); val starts = ArrayList<String>()
        val det = detector(lines, starts, lastActive = night(1, 40))
        val edge = HeartRateNow(87, restingBpm = 77, nightBpm = 73, slots = 6, lowBpm = 84, highBpm = 90)
        det.onReading(SleepReading(88, night(27, 21)), edge)
        assertTrue(starts.isEmpty())
        assertEquals(lines.toString(), listOf("Sleep: asleep held back: 1 asleep reading with heart rate 87 bpm over the resting rate in the sleep band " +
            "(resting 77, at most 87): one reading starts asleep only at most the resting rate 77 or the usual night's 73 + 5, otherwise it needs 2 in a row"), lines)
        det.onReading(SleepReading(90, night(27, 27), motion = 1, light = 2), edge)
        assertEquals(1, starts.size)
        assertTrue(starts[0], starts[0].startsWith("Asleep (from: Android sleep detection, confidence 90, motion 1, light 2, 2 readings in a row, " +
            "watch heart rate 87 bpm sleeping (6 slots, 84 to 90) (resting 77, at most 87)"))
    }

    /** At night a heart rate at or under resting (77, resting 77) starts asleep on one reading, and the line says why. */
    @Test fun atNightOneReadingAtOrUnderRestingStartsIt() {
        val lines = ArrayList<String>(); val starts = ArrayList<String>()
        val det = detector(lines, starts, lastActive = night(1, 40))
        det.onReading(SleepReading(88, night(28, 40)), HeartRateNow(77, restingBpm = 77))
        assertEquals(1, starts.size)
        assertTrue(starts[0], "1 reading, watch heart rate 77 bpm sleeping (resting 77, at most 87), one reading: at most the resting rate 77," in starts[0])
        val det2 = detector(lines, starts.also { it.clear() }, lastActive = night(1, 40))
        det2.onReading(SleepReading(88, night(28, 40)), HeartRateNow(70, restingBpm = 77))
        assertEquals("under resting", 1, starts.size)
    }

    /** At night a heart rate near the usual night's (78, night 73) starts asleep on one reading, though over resting 70. */
    @Test fun atNightOneReadingNearTheUsualNightsStartsIt() {
        val lines = ArrayList<String>(); val starts = ArrayList<String>()
        val det = detector(lines, starts, lastActive = night(1, 40))
        det.onReading(SleepReading(88, night(28, 40)), HeartRateNow(78, restingBpm = 70, nightBpm = 73))
        assertEquals(1, starts.size)
        assertTrue(starts[0], "one reading: at most the usual night's 73 + 5," in starts[0])
    }

    /**
     * Made-up night: lying awake and still in bed, heart rate 75 at resting 70 + 5 and no usual night's rate. One
     * reading is no proof of sleep; the second in a row starts it.
     */
    @Test fun atNightOneReadingJustOverRestingIsHeldBack() {
        val lines = ArrayList<String>(); val starts = ArrayList<String>()
        val det = detector(lines, starts, lastActive = night(25, 10))
        val hr = HeartRateNow(75, restingBpm = 70)
        det.onReading(SleepReading(80, night(25, 37), motion = 4, light = 1), hr)
        assertTrue(starts.toString(), starts.isEmpty())
        assertEquals(lines.toString(), listOf("Sleep: asleep held back: 1 asleep reading with heart rate 75 bpm over the resting rate in the sleep band " +
            "(resting 70, at most 80): one reading starts asleep only at most the resting rate 70, otherwise it needs 2 in a row"), lines)
        det.onReading(SleepReading(85, night(25, 43)), hr)
        assertEquals(1, starts.size)
        assertTrue(starts[0], "2 readings in a row, watch heart rate 75 bpm sleeping (resting 70, at most 80), last activity" in starts[0])
    }

    /**
     * Made-up night, resting 70, no usual night's rate: an asleep reading at 92 bpm (awake), then one at 74 (just over
     * resting). Two asleep readings in a row, but only one with its heart rate in the band: held back.
     */
    @Test fun atNightAnAwakeHeartRateThenOneJustOverRestingIsHeldBack() {
        val lines = ArrayList<String>(); val starts = ArrayList<String>()
        val det = detector(lines, starts, lastActive = night(23, 0))
        det.onReading(SleepReading(80, night(23, 30)), HeartRateNow(92, restingBpm = 70))
        det.onReading(SleepReading(80, night(23, 40)), HeartRateNow(74, restingBpm = 70))
        assertTrue(starts.toString(), starts.isEmpty())
        assertEquals(lines.toString(), listOf("Sleep: asleep held back: 1 asleep reading with heart rate 74 bpm over the resting rate in the sleep band " +
            "(resting 70, at most 80): one reading starts asleep only at most the resting rate 70, otherwise it needs 2 in a row"), lines)
    }

    /** Made-up night: two asleep readings in a row both just over resting (74, 76 at resting 70) start asleep. */
    @Test fun atNightTwoInBandReadingsJustOverRestingStartIt() {
        val lines = ArrayList<String>(); val starts = ArrayList<String>()
        val det = detector(lines, starts, lastActive = night(23, 0))
        det.onReading(SleepReading(80, night(23, 30)), HeartRateNow(74, restingBpm = 70))
        assertTrue(starts.toString(), starts.isEmpty())
        det.onReading(SleepReading(80, night(23, 40)), HeartRateNow(76, restingBpm = 70))
        assertEquals(1, starts.size)
        assertTrue(starts[0], "2 readings in a row, watch heart rate 76 bpm sleeping" in starts[0])
    }

    /** Made-up night: in band (74), out of band (85), in band (74), all asleep readings: the out-of-band one resets the count. */
    @Test fun atNightAnOutOfBandReadingResetsTheInBandCount() {
        val lines = ArrayList<String>(); val starts = ArrayList<String>()
        val det = detector(lines, starts, lastActive = night(23, 0))
        det.onReading(SleepReading(80, night(23, 30)), HeartRateNow(74, restingBpm = 70))
        det.onReading(SleepReading(80, night(23, 40)), HeartRateNow(85, restingBpm = 70))
        det.onReading(SleepReading(80, night(23, 50)), HeartRateNow(74, restingBpm = 70))
        assertTrue(starts.toString(), starts.isEmpty())
        det.onReading(SleepReading(80, night(24, 0)), HeartRateNow(74, restingBpm = 70))
        assertEquals("the second in-band reading in a row starts it", 1, starts.size)
    }

    /** Made-up night, resting 70: active 01:35, readings just over resting from 01:40 to 01:54 hold back; 20 min still starts it. */
    @Test fun atNightAHeartRateJustOverRestingSoonAfterActivityIsHeldBack() {
        val lines = ArrayList<String>(); val starts = ArrayList<String>()
        val det = detector(lines, starts, lastActive = night(25, 35))
        val hr = HeartRateNow(74, restingBpm = 70)
        listOf(40, 46, 52, 54).forEach { det.onReading(SleepReading(85, night(25, it)), hr) }
        assertTrue(starts.toString(), starts.isEmpty())
        assertEquals(lines.toString(), "Sleep: asleep held back: active 11 min ago, in the night window asleep needs 20 min without phone use, " +
            "steps or moving, whatever the heart rate (74 bpm, resting 70)", lines.last())
        det.onReading(SleepReading(85, night(25, 55)), hr)
        assertEquals(1, starts.size)
    }

    /** The still time counts at night whatever the heart rate; the morning, the wake-up alarm going on and a skipped alarm ahead need none. */
    @Test fun theNightsStillTimeLeavesTheMorningAndTheAlarmAlone() {
        fun starts(h: Int, bpm: Int, goesOn: String? = null, skipped: Boolean = false, usual: Int? = null): Int {
            var n = 0
            val det = SleepDetector(asleepNow = { n > 0 }, lastStopMs = { null }, zone = { java.time.ZoneOffset.UTC }, lastActiveMs = { night(h, 30) },
                bedtime = { listOf(io.github.excusemi.pulsesquared.utils.NightGuard.Span(22 * 60, 9 * 60)) },
                wakeUpGoesOn = { goesOn }, skippedAhead = { skipped }) { _, _ -> n++ }
            listOf(34, 40).forEach { det.onReading(SleepReading(85, night(h, it)), HeartRateNow(bpm, restingBpm = 70, nightBpm = usual)) }
            return n
        }
        assertEquals("the rule itself", 0, starts(26, 74))
        assertEquals("near the usual night's but over resting", 0, starts(26, 72, usual = 68))
        assertEquals("under resting", 0, starts(26, 62))
        assertEquals("in the morning", 1, starts(29, 74))
        assertEquals("in the morning, under resting", 1, starts(29, 62))
        assertEquals("the wake-up alarm goes on", 1, starts(26, 74, goesOn = "the check goes on"))
        assertEquals("a skipped alarm ahead", 1, starts(26, 74, skipped = true))
        assertEquals("the alarm goes on, under resting", 1, starts(26, 62, goesOn = "the check goes on"))
        assertEquals("a skipped alarm ahead, under resting", 1, starts(26, 62, skipped = true))
    }

    /** While the wake-up alarm's check goes on, the old rules hold: 30 min still by day, one reading at the band's edge at night. */
    @Test fun theWakeUpsCheckKeepsTheOldStillSpellAndOneReading() {
        val lines = ArrayList<String>(); val starts = ArrayList<String>()
        val goesOn = "the check after the wake-up alarm goes on"
        val day = detector(lines, starts, lastActive = night(11, 10), goesOn = goesOn)
        day.onReading(SleepReading(90, night(11, 42)), HeartRateNow(66, restingBpm = 77, nightBpm = 73))
        day.onReading(SleepReading(90, night(11, 47)), HeartRateNow(66, restingBpm = 77, nightBpm = 73))
        assertEquals("by day after 37 min still", 1, starts.size)
        starts.clear()
        val night = detector(lines, starts, lastActive = night(1, 40), goesOn = goesOn)
        night.onReading(SleepReading(88, night(27, 21)), HeartRateNow(87, restingBpm = 77, nightBpm = 73))
        assertEquals("at night on one reading", 1, starts.size)
    }

    /** [h]:[m] on a made-up evening (UTC); hours past 23 are the next day. */
    private fun night(h: Int, m: Int): Long = LocalDateTime.of(2026, 3, 10, 0, 0).plusHours(h.toLong()).plusMinutes(m.toLong())
        .toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
}
