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

    @Test fun twoAsleepReadingsInARowStartSleepFromThePhoneAlone() {
        read(80)
        assertTrue("one reading is not enough", got.isEmpty())
        read(50)
        read(80)
        assertTrue("a doubtful reading starts the count again", got.isEmpty())
        read(90)
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
        assertEquals(SleepDetector.BASIS_PHONE, got[0].second[PhoneEventKinds.BASIS]?.value)
        assertEquals(90L, got[0].second[PhoneEventKinds.CONFIDENCE]?.value)
        assertNull("no heart rate field without one", got[0].second[PhoneEventKinds.HEART_RATE])
    }

    @Test fun aSleepingHeartRateConfirmsAtOnce() {
        read(80, HeartRateNow(58, restingBpm = 55))
        assertEquals(listOf(EventKind.SLEEP_STARTED), kinds())
        assertEquals(SleepDetector.BASIS_HEART_RATE, got[0].second[PhoneEventKinds.BASIS]?.value)
        assertEquals(58L, got[0].second[PhoneEventKinds.HEART_RATE]?.value)
    }

    @Test fun aHeartRateThatIsNotSleepingHoldsTheStartBack() {
        repeat(5) { read(95, HeartRateNow(72, restingBpm = 55)) } // 17 over resting: in between
        repeat(5) { read(95, HeartRateNow(90)) } // awake
        assertTrue(got.isEmpty())
        read(95)
        read(95)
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
        assertEquals(listOf("Sleep: one awake reading (confidence 20), still asleep: awake needs 2 in a row over 5 min, steps, a watch button or the phone in use"), lines)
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
            wakeUpGoesOn = { hold?.let { "the wake-up alarm's awake check goes on until an answer, steps, a watch button or the phone in use" } }) { k, _ -> events += k }
        det.onReading(SleepReading(20, 100 * m), HeartRateNow(64, restingBpm = 58))
        det.onReading(SleepReading(10, 110 * m), HeartRateNow(95, restingBpm = 58))
        det.onReading(SleepReading(5, 120 * m), null)
        assertTrue("held: the wake-up decides", events.isEmpty())
        assertEquals(listOf("Sleep: awake reading (confidence 20) left out, still asleep: the wake-up alarm's awake check runs; " +
            "awake comes from its proof, an answer, steps, a watch button or the phone in use; the watch's night read or the Sleep API's night segment " +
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
        val goesOn = "the wake-up alarm's awake check goes on until an answer, steps, a watch button or the phone in use"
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
        val sleeping = HeartRateNow(56, restingBpm = 55)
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
}
