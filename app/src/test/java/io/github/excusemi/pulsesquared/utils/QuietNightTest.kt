package io.github.excusemi.pulsesquared.utils

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The quiet night: its lines, when the person is up, the morning read. */
class QuietNightTest {
    private val lines = ArrayList<String>()
    private var woke: Long? = null

    private fun at(h: Int, m: Int = 0, day: Int = 4) {
        NightGuard.date = { LocalDate.of(2026, 12, day) }
        NightGuard.clock = { LocalTime.of(h, m) }
    }

    private fun ms(h: Int, m: Int, day: Int) = LocalDateTime.of(2026, 12, day, h, m).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Before fun setUp() {
        NightGuard.install { null }
        NightGuard.known = { mapOf("night_start" to "23:00", "night_end" to "07:00") }
        QuietNight.clear()
        QuietNight.log = { lines += it }
        QuietNight.wokeAt = { woke }
    }

    @After fun tearDown() {
        NightGuard.reset()
        QuietNight.clear()
        QuietNight.log = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }
        QuietNight.wokeAt = { null }
    }

    @Test fun onFromTheNightsStartOffAfterTheNightRead() {
        at(22, 0, day = 3)
        assertFalse(QuietNight.check("w", null).entered)
        assertNull(NightGuard.holdsNow("w"))
        at(23, 30, day = 3)
        assertTrue(QuietNight.check("w", null).entered)
        assertEquals("Quiet night: on from 23:00 (watch: night window), sleep-hours settings (0x13, heart rate measurement) held until the night is read (not changed during the night window 23:00 to 07:00, held until 09:00: it can cost the night's sleep record) [w]", lines.last())
        at(3, 0)
        assertFalse("said once", QuietNight.check("w", null).entered)
        // Read at 07:20: off.
        at(7, 22)
        val read = NightGuard.NightRead(LocalDateTime.of(2026, 12, 4, 7, 20), LocalDateTime.of(2026, 12, 4, 6, 55))
        NightGuard.nightReadAt = { read }
        assertTrue(QuietNight.check("w", read).left)
        assertEquals("Quiet night: off at 07:22 (watch: night read at 07:20, the night window over at 07:00), held settings go out [w]", lines.last())
    }

    @Test fun offTwoHoursAfterTheWindowWhenTheNightIsNotRead() {
        at(23, 30, day = 3)
        QuietNight.check("w", null)
        at(9, 1)
        assertTrue(QuietNight.check("w", null).left)
        assertEquals("Quiet night: off at 09:01 (watch: 2 h after the night window), the night was not read, held settings go out [w]", lines.last())
    }

    @Test fun aWriteJustAfterTheGuardEndedSaysTheQuietNightOffFirst() {
        // 12-21: window 22:00 to 09:00, the night not read; the guard holds until 11:00, a routine's 0x13 write at 11:01:10.
        NightGuard.known = { mapOf("night_start" to "22:00", "night_end" to "09:00") }
        NightGuard.catchUp = { if (QuietNight.endedUnsaid(it)) QuietNight.check(it!!, null) }
        at(23, 30, day = 3)
        QuietNight.check("w", null)
        at(11, 0)
        assertNotNull("still held at 11:00", NightGuard.refusalNow(setOf("auto_light"), "w"))
        assertFalse(QuietNight.endedUnsaid("w"))
        at(11, 1)
        assertTrue(QuietNight.endedUnsaid("w"))
        // The write is judged after the off line, not up to 2 minutes before it.
        assertNull(NightGuard.refusalNow(setOf("auto_light", "light_duration"), "w"))
        assertEquals("Quiet night: off at 11:01 (watch: 2 h after the night window), the night was not read, held settings go out [w]", lines.last())
        assertFalse(QuietNight.endedUnsaid("w"))
        // The 2-minute check after it says nothing more.
        val before = lines.size
        assertFalse(QuietNight.check("w", null).left)
        assertEquals(before, lines.size)
    }

    @Test fun upFromThePhonesSleepStopElseTheWindowsEnd() {
        at(3, 0)
        assertNull(QuietNight.wokeFrom("w"))
        woke = ms(6, 10, 4)
        at(6, 15)
        assertEquals(LocalDateTime.of(2026, 12, 4, 6, 10), QuietNight.wokeFrom("w"))
        woke = null
        at(6, 50)
        assertNull(QuietNight.wokeFrom("w"))
        at(7, 30)
        assertEquals(LocalDateTime.of(2026, 12, 4, 7, 1), QuietNight.wokeFrom("w"))
    }

    @Test fun oneMorningRead90MinutesAfterWaking() {
        woke = ms(6, 10, 4)
        at(7, 0)
        assertFalse(QuietNight.check("w", null).morningRead)
        at(7, 40)
        assertTrue(QuietNight.check("w", null).morningRead)
        assertTrue(lines.last().startsWith("Quiet night: the morning read, 90 min after waking at 06:10"))
        at(7, 50)
        assertFalse("once", QuietNight.check("w", null).morningRead)
    }

    @Test fun aPickupAtNightDoesNotUseUpTheMorningRead() {
        // The phone picked up at 02:00 (the night window 23:00 to 07:00): no read inside the quiet night, the morning's after 07:00.
        woke = ms(2, 0, 4)
        at(3, 31)
        assertFalse(QuietNight.check("w", null).morningRead)
        at(7, 30)
        assertEquals(LocalDateTime.of(2026, 12, 4, 7, 1), QuietNight.wokeFrom("w"))
        assertFalse(QuietNight.check("w", null).morningRead)
        at(8, 32)
        assertTrue("the morning's read, 90 min after the window", QuietNight.check("w", null).morningRead)
        assertTrue(lines.last().startsWith("Quiet night: the morning read, 90 min after waking at 07:01"))
        // Up at 06:30 by the phone: that is the morning's wake-up, one read.
        QuietNight.clear()
        woke = ms(6, 30, 4)
        at(8, 1)
        assertEquals(LocalDateTime.of(2026, 12, 4, 6, 30), QuietNight.wokeFrom("w"))
        assertTrue(QuietNight.check("w", null).morningRead)
        at(8, 40)
        assertFalse(QuietNight.check("w", null).morningRead)
    }

    @Test fun offAfterTheWindowIsNotCalledANightReadWhenTheReadWasOfLastNight() {
        at(23, 30, day = 3)
        QuietNight.check("w", null)
        // After a restart at 23:35 last night's record (it ended at 06:50 yesterday) looked new.
        val stale = NightGuard.NightRead(LocalDateTime.of(2026, 12, 3, 23, 35), LocalDateTime.of(2026, 12, 3, 6, 50))
        NightGuard.nightReadAt = { stale }
        at(3, 0)
        assertNotNull(NightGuard.holdsNow("w"))
        assertFalse(QuietNight.check("w", stale).left)
        at(9, 1)
        assertTrue(QuietNight.check("w", stale).left)
        assertEquals("Quiet night: off at 09:01 (watch: 2 h after the night window), the night was not read, held settings go out [w]", lines.last())
    }

    private var asleep: LocalDateTime? = null

    private fun phone() {
        NightGuard.phoneAsleepSince = { asleep }
        NightGuard.phoneWokeAt = { woke?.let { LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), ZoneId.systemDefault()) } }
    }

    @Test fun thePhonesAsleepStartsItBeforeTheWindow() {
        phone()
        at(21, 30, day = 3)
        assertNull(NightGuard.holdsNow("w"))
        asleep = LocalDateTime.of(2026, 12, 3, 21, 40)
        at(21, 45, day = 3)
        assertNotNull(NightGuard.holdsNow("w"))
        assertTrue(QuietNight.check("w", null).entered)
        assertTrue(lines.last(), lines.last().startsWith("Quiet night: on from 21:40 (phone: asleep), sleep-hours settings"))
        // The window comes: the same quiet night, said once.
        at(23, 30, day = 3)
        assertFalse(QuietNight.check("w", null).entered)
        assertEquals("2026-12-03", NightGuard.nightNow("w"))
        // The window's start is its own line, once.
        assertEquals("Quiet night: the night window 23:00 to 07:00 started at 23:00 (on since 21:40, phone: asleep) [w]", lines.last())
        at(23, 40, day = 3)
        QuietNight.check("w", null)
        assertEquals(1, lines.count { it.contains("night window 23:00 to 07:00 started") })
    }

    /** A short wake at 05:47 closes the watch's record, read at 05:56 while the person sleeps on until 06:20. */
    @Test fun aNightReadWhileStillAsleepKeepsTheQuietNightUntilThePhoneIsAwake30Min() {
        phone()
        asleep = LocalDateTime.of(2026, 12, 3, 23, 20)
        at(23, 30, day = 3)
        assertTrue(QuietNight.check("w", null).entered)
        val read = NightGuard.NightRead(LocalDateTime.of(2026, 12, 4, 5, 56), LocalDateTime.of(2026, 12, 4, 5, 47))
        NightGuard.nightReadAt = { read }
        at(5, 58)
        assertNotNull("still asleep: the read does not end it", NightGuard.holdsNow("w"))
        assertFalse(QuietNight.check("w", read).left)
        assertEquals("Quiet night: stays on after the night read at 05:56 (watch: night read, the record ends 05:47): the phone says asleep since 23:20; " +
            "it ends 30 min after the phone's wake-up or at the night window's end 07:00 [w]", lines.last())
        at(6, 10)
        QuietNight.check("w", read)
        assertEquals("said once per read", 1, lines.count { it.startsWith("Quiet night: stays on after") })
        // Awake at 06:20: still on 29 min later, off at 30.
        asleep = null
        woke = ms(6, 20, 4)
        at(6, 49)
        assertNotNull(NightGuard.holdsNow("w"))
        assertFalse(QuietNight.check("w", read).left)
        at(6, 50)
        assertNull(NightGuard.holdsNow("w"))
        assertTrue(QuietNight.check("w", read).left)
        assertEquals("Quiet night: off at 06:50 (watch: night read at 05:56, phone: awake since 06:20), held settings go out [w]", lines.last())
    }

    @Test fun aNightReadWithoutThePhonesWakeUpEndsItAtTheWindowsEnd() {
        phone()
        at(23, 30, day = 3)
        QuietNight.check("w", null)
        val read = NightGuard.NightRead(LocalDateTime.of(2026, 12, 4, 5, 56), LocalDateTime.of(2026, 12, 4, 5, 47))
        NightGuard.nightReadAt = { read }
        at(6, 0)
        assertFalse(QuietNight.check("w", read).left)
        assertTrue(lines.last(), lines.last().contains(": the phone saw no wake-up; it ends"))
        // A wake-up at 02:00 (before the read, asleep again since) does not count while the phone says asleep.
        asleep = LocalDateTime.of(2026, 12, 4, 2, 30)
        woke = ms(2, 0, 4)
        at(6, 50)
        assertNotNull(NightGuard.holdsNow("w"))
        asleep = null
        woke = null
        at(7, 0)
        assertNotNull("07:00 is still the window", NightGuard.holdsNow("w"))
        at(7, 1)
        assertTrue(QuietNight.check("w", read).left)
        assertEquals("Quiet night: off at 07:01 (watch: night read at 05:56, the night window over at 07:00), held settings go out [w]", lines.last())
    }

    /** The phone's asleep at 20:24 in the evening, awake at 20:41: no night window in it, so none is "over". */
    @Test fun anEveningAsleepEndedByWakingDoesNotCallTheWindowOver() {
        phone()
        asleep = LocalDateTime.of(2026, 12, 3, 20, 24)
        at(20, 30, day = 3)
        assertTrue(QuietNight.check("w", null).entered)
        // Before the window the asleep holds it, not the window.
        assertTrue(lines.last(), lines.last().contains("(not changed: asleep before the night window 23:00 to 07:00, so held until the night is read, at the latest 09:00: "))
        assertEquals("the screens still find the window in it", listOf(NightGuard.Span(23 * 60, 7 * 60)), NightGuard.parse(NightGuard.holdsNow("w")!!)?.second)
        asleep = null
        woke = ms(20, 41, 3)
        at(20, 41, day = 3)
        assertTrue(QuietNight.check("w", null).left)
        assertEquals("Quiet night: off at 20:41 (phone: awake at 20:41, outside the night window 23:00 to 07:00), held settings go out [w]", lines.last())
    }

    /** Asleep at 21:30 before the window 23:00 to 07:00: the asleep holds until the window starts, then the window does. */
    @Test fun anEveningAsleepSaysTheWindowOnlyOnceItStarted() {
        phone()
        asleep = LocalDateTime.of(2026, 12, 3, 21, 30)
        at(21, 40, day = 3)
        assertEquals("not changed: asleep before the night window 23:00 to 07:00, so held until the night is read, at the latest 09:00: it can cost the night's sleep record",
            NightGuard.holdsNow("w"))
        at(23, 5, day = 3)
        assertEquals("not changed during the night window 23:00 to 07:00, held until 09:00: it can cost the night's sleep record", NightGuard.holdsNow("w"))
    }

    /** An afternoon nap (16:14, the window 22:00 to 09:00): asleep, but no quiet night, routines go on. */
    @Test fun anAfternoonNapStartsNoQuietNight() {
        phone()
        NightGuard.known = { mapOf("night_start" to "22:00", "night_end" to "09:00") }
        asleep = LocalDateTime.of(2026, 12, 4, 16, 14)
        at(16, 14)
        assertNull(NightGuard.holdsNow("w"))
        assertFalse(QuietNight.routinesPaused("w"))
        assertNull(NightGuard.refusalNow(setOf("auto_light"), "w"))
        assertFalse(QuietNight.check("w", null).entered)
        assertEquals("Quiet night: stays off: the phone's asleep at 16:14 is outside the night window 22:00 to 09:00 and the 3 h before it (a nap), routines go on [w]", lines.last())
        at(16, 30)
        assertFalse(QuietNight.check("w", null).entered)
        assertEquals("said once", 1, lines.count { it.contains("(a nap)") })
        // Still asleep when the window starts: the watch's night starts it.
        at(22, 1)
        assertTrue(QuietNight.check("w", null).entered)
        assertEquals(NightGuard.Side.WATCH, NightGuard.quiet("w")?.by)
    }

    @Test fun asleepInTheEveningUpToThreeHoursBeforeTheWindowStartsIt() {
        phone()
        NightGuard.known = { mapOf("night_start" to "22:00", "night_end" to "09:00") }
        asleep = LocalDateTime.of(2026, 12, 4, 18, 59)
        at(19, 5)
        assertNull("3 h 1 min before: a nap", NightGuard.holdsNow("w"))
        asleep = LocalDateTime.of(2026, 12, 4, 19, 0)
        assertEquals(NightGuard.Side.PHONE, NightGuard.quiet("w")?.by)
        assertTrue(QuietNight.check("w", null).entered)
        assertTrue(lines.last(), lines.last().startsWith("Quiet night: on from 19:00 (phone: asleep)"))
    }

    @Test fun aMorningNapAfterTheGuardStartsNothing() {
        phone()
        asleep = LocalDateTime.of(2026, 12, 4, 10, 0)
        at(10, 30)
        assertNull(NightGuard.holdsNow("w"))
    }

    @Test fun withoutARecordItEndsAtTheLaterOfTheWindowsEndAndThePhonesWakeUp() {
        phone()
        at(23, 30, day = 3)
        QuietNight.check("w", null)
        // Up at 06:10 by the phone: the window still holds until its end (07:00).
        woke = ms(6, 10, 4)
        at(6, 30)
        assertNotNull(NightGuard.holdsNow("w"))
        at(7, 2)
        assertNull(NightGuard.holdsNow("w"))
        assertTrue(QuietNight.check("w", null).left)
        assertEquals("Quiet night: off at 07:02 (phone: awake at 06:10, the night window over at 07:00), the night was not read, held settings go out [w]", lines.last())
    }

    @Test fun thePhoneStillAsleepHoldsAtMostTwoHoursAfterTheWindow() {
        phone()
        asleep = LocalDateTime.of(2026, 12, 3, 23, 10)
        at(8, 30)
        assertNotNull(NightGuard.holdsNow("w"))
        at(9, 1)
        assertNull(NightGuard.holdsNow("w"))
    }

    @Test fun aTestIsNeverQuietByTheHourItRuns() {
        NightGuard.reset()
        at(3, 0)
        assertNull(NightGuard.holdsNow("w"))
        // The heart rate setting is still refused inside the window.
        assertNotNull(NightGuard.refusalNow(listOf("hr_measurement")))
    }

    /** The night window 22:00 to 09:30 (0x13 bytes 16 00 09 1E), the quiet night on from 22:00 on the 4th. */
    private fun morningOfTheFifth() {
        phone()
        NightGuard.known = { mapOf("night_start" to "22:00", "night_end" to "09:30") }
        at(22, 5, day = 4)
        assertTrue(QuietNight.check("w", null).entered)
    }

    @Test fun theNightReadAt0936EndsItAndThePhonesAsleepAt1024DoesNotStartItAgain() {
        morningOfTheFifth()
        // 09:35 the phone says awake, 09:36:30 the night's record (woke 09:20) is read.
        woke = ms(9, 35, 5)
        val read = NightGuard.NightRead(LocalDateTime.of(2026, 12, 5, 9, 36, 30), LocalDateTime.of(2026, 12, 5, 9, 20))
        NightGuard.nightReadAt = { read }
        at(9, 36, day = 5)
        assertTrue(QuietNight.check("w", read).left)
        assertEquals("Quiet night: off at 09:36 (watch: night read at 09:36, the night window over at 09:30), held settings go out [w]", lines.last())
        // 10:24 the phone says asleep (lying still) and no longer knows the wake-up.
        asleep = LocalDateTime.of(2026, 12, 5, 10, 24)
        woke = null
        at(10, 24, day = 5)
        assertNull(NightGuard.holdsNow("w"))
        assertFalse(QuietNight.routinesPaused("w"))
        assertFalse(QuietNight.check("w", read).entered)
        assertEquals("Quiet night: stays off: the night that ended at 09:30 is over (watch: night read at 09:36), the phone's asleep at 10:24 is the morning after it, not a new night [w]", lines.last())
        for (t in listOf(10 to 30, 10 to 35, 11 to 0, 11 to 35, 14 to 0)) {
            at(t.first, t.second, day = 5)
            assertNull("${t.first}:${t.second}", NightGuard.holdsNow("w"))
            assertFalse(QuietNight.check("w", read).entered)
        }
        assertEquals("said once", 1, lines.count { it.startsWith("Quiet night: stays off") })
        // The next night window starts it again.
        asleep = null
        at(22, 1, day = 5)
        assertNotNull(NightGuard.holdsNow("w"))
        assertTrue(QuietNight.check("w", read).entered)
    }

    @Test fun overWithoutARecordByThePhonesWakeUpStaysOverAfterARestart() {
        val kept = HashMap<String, String>()
        NightGuard.overStore = Pair({ k: String -> kept[k] }, { k: String, v: String -> kept[k] = v })
        morningOfTheFifth()
        woke = ms(9, 35, 5)
        at(9, 36, day = 5)
        assertTrue(QuietNight.check("w", null).left)
        assertEquals("Quiet night: off at 09:36 (phone: awake at 09:35, the night window over at 09:30), the night was not read, held settings go out [w]", lines.last())
        // The app starts again at 10:33; the phone says asleep since 10:24 and knows no wake-up.
        val store = NightGuard.overStore
        NightGuard.reset()
        NightGuard.install { null }
        NightGuard.known = { mapOf("night_start" to "22:00", "night_end" to "09:30") }
        NightGuard.overStore = store
        QuietNight.clear()
        phone()
        asleep = LocalDateTime.of(2026, 12, 5, 10, 24)
        woke = null
        at(10, 33, day = 5)
        assertNull(NightGuard.holdsNow("w"))
        assertFalse(QuietNight.check("w", null).entered)
        assertEquals("Quiet night: stays off: the night that ended at 09:30 is over (phone: awake at 09:35), the phone's asleep at 10:24 is the morning after it, not a new night [w]", lines.last())
    }

    private fun nightFrom2200() {
        phone()
        NightGuard.known = { mapOf("night_start" to "22:00", "night_end" to "09:00") }
    }

    /** Asleep 23:11, awake 23:17 for 6 min, asleep again 23:23: no morning read at 00:49, one after the real wake-up. */
    @Test fun aShortWakeAtNightGetsNoMorningRead() {
        nightFrom2200()
        asleep = LocalDateTime.of(2026, 12, 3, 23, 11)
        at(23, 15, day = 3)
        assertTrue(QuietNight.check("w", null).entered)
        asleep = null
        woke = ms(23, 17, 3)
        at(23, 20, day = 3)
        QuietNight.check("w", null)
        asleep = LocalDateTime.of(2026, 12, 3, 23, 23)
        var t = LocalDateTime.of(2026, 12, 3, 23, 24)
        while (t.isBefore(LocalDateTime.of(2026, 12, 4, 8, 30))) {
            at(t.hour, t.minute, day = t.dayOfMonth)
            assertFalse("$t", QuietNight.check("w", null).morningRead)
            t = t.plusMinutes(2)
        }
        assertFalse(lines.any { it.contains("the morning read") })
        // Up at 08:30: the quiet night is over at the window's end, the morning read at 10:00, once.
        asleep = null
        woke = ms(8, 30, 4)
        at(9, 1)
        assertTrue(QuietNight.check("w", null).left)
        at(9, 59)
        assertFalse(QuietNight.check("w", null).morningRead)
        at(10, 0)
        assertTrue(QuietNight.check("w", null).morningRead)
        assertEquals("Quiet night: the morning read, 90 min after waking at 08:30 [w]", lines.last())
        at(10, 10)
        assertFalse(QuietNight.check("w", null).morningRead)
    }

    /**
     * Window 22:00 to 09:00, up at 07:20 by the phone, the night read at 07:50: one morning read (08:50). Before, after
     * the window the wake-up became the window's end (07:20 is more than 90 min before it) and a second read ran at 10:32.
     */
    @Test fun oneMorningReadPerNightAlsoWhenTheWakeUpBecomesTheWindowsEnd() {
        nightFrom2200()
        asleep = LocalDateTime.of(2026, 12, 3, 23, 0)
        at(23, 5, day = 3)
        assertTrue(QuietNight.check("w", null).entered)
        asleep = null
        woke = ms(7, 20, 4)
        val read = NightGuard.NightRead(LocalDateTime.of(2026, 12, 4, 7, 50), LocalDateTime.of(2026, 12, 4, 7, 15))
        var t = LocalDateTime.of(2026, 12, 4, 7, 0)
        val reads = ArrayList<LocalDateTime>()
        while (!t.isAfter(LocalDateTime.of(2026, 12, 4, 12, 0))) {
            at(t.hour, t.minute, day = t.dayOfMonth)
            val r = read.takeIf { !t.isBefore(it.at) }
            NightGuard.nightReadAt = { r }
            if (QuietNight.check("w", r).morningRead) reads += t
            t = t.plusMinutes(2)
        }
        assertEquals(listOf(LocalDateTime.of(2026, 12, 4, 8, 50)), reads)
    }

    /**
     * A window from 00:30, the phone asleep from 23:40, awake 01:00, asleep again 01:10: the quiet night the phone
     * started is the same night once the window's start takes over, "on" once.
     */
    @Test fun aNightThePhoneStartedBeforeAWindowAfterMidnightIsOnOnce() {
        phone()
        NightGuard.known = { mapOf("night_start" to "00:30", "night_end" to "09:00") }
        asleep = LocalDateTime.of(2026, 12, 8, 23, 40)
        at(23, 45, day = 8)
        assertTrue(QuietNight.check("w", null).entered)
        at(0, 35, day = 9)
        QuietNight.check("w", null)
        asleep = null
        woke = ms(1, 0, 9)
        at(1, 2, day = 9)
        QuietNight.check("w", null)
        asleep = LocalDateTime.of(2026, 12, 9, 1, 10)
        at(1, 12, day = 9)
        QuietNight.check("w", null)
        assertEquals(lines.toString(), 1, lines.count { it.startsWith("Quiet night: on") })
        assertTrue(lines.none { it.startsWith("Quiet night: off") })
    }

    /** Up at 07:30, the night read at 07:45: the quiet night ends at 08:00, the morning read at 09:00; a nap after it reads nothing. */
    @Test fun aNormalMorningThenANap() {
        nightFrom2200()
        asleep = LocalDateTime.of(2026, 12, 3, 23, 0)
        at(23, 5, day = 3)
        assertTrue(QuietNight.check("w", null).entered)
        asleep = null
        woke = ms(7, 30, 4)
        val read = NightGuard.NightRead(LocalDateTime.of(2026, 12, 4, 7, 45), LocalDateTime.of(2026, 12, 4, 7, 28))
        NightGuard.nightReadAt = { read }
        at(7, 50)
        assertFalse(QuietNight.check("w", read).left)
        at(8, 0)
        assertTrue(QuietNight.check("w", read).left)
        at(8, 59)
        assertFalse(QuietNight.check("w", read).morningRead)
        at(9, 0)
        assertTrue("inside the window, the quiet night over", QuietNight.check("w", read).morningRead)
        assertEquals("Quiet night: the morning read, 90 min after waking at 07:30 [w]", lines.last())
        // A nap from 14:00 to 15:00: no read during it nor after it.
        asleep = LocalDateTime.of(2026, 12, 4, 14, 0)
        for (m in listOf(14 * 60 + 10, 14 * 60 + 50)) {
            at(m / 60, m % 60)
            assertFalse(QuietNight.check("w", read).morningRead)
        }
        asleep = null
        woke = ms(15, 0, 4)
        for (m in listOf(15 * 60 + 5, 16 * 60 + 30, 17 * 60, 20 * 60)) {
            at(m / 60, m % 60)
            assertFalse("${m / 60}:${m % 60}", QuietNight.check("w", read).morningRead)
        }
        assertEquals(1, lines.count { it.contains("the morning read") })
    }

    /** The times of the morning reads from 09:00 to 15:00, the phone asleep since 04:58 until [up]. */
    private fun readsAsleepUntil(up: LocalDateTime): List<LocalDateTime> {
        nightFrom2200()
        asleep = LocalDateTime.of(2026, 12, 4, 4, 58)
        var t = LocalDateTime.of(2026, 12, 4, 5, 0)
        val reads = ArrayList<LocalDateTime>()
        while (!t.isAfter(LocalDateTime.of(2026, 12, 4, 15, 0))) {
            at(t.hour, t.minute, day = t.dayOfMonth)
            if (!t.isBefore(up)) { asleep = null; woke = ms(up.hour, up.minute, 4) }
            if (QuietNight.check("w", null).morningRead) reads += t
            t = t.plusMinutes(2)
        }
        return reads
    }

    /** Asleep past the window's end (09:00): no read at 10:32, one 90 min after the wake-up inside the guard's hours. */
    @Test fun sleepingOnPastTheWindowWaitsForTheWakeUp() {
        assertEquals(listOf(LocalDateTime.of(2026, 12, 4, 12, 0)), readsAsleepUntil(LocalDateTime.of(2026, 12, 4, 10, 30)))
        assertEquals(listOf("Quiet night: the morning read, 90 min after waking at 10:30 [w]"), lines.filter { it.contains("the morning read") })
    }

    /** The same with the wake-up after the guard's hours (over at 11:00). */
    @Test fun sleepingOnPastTheGuardWaitsForTheWakeUp() {
        assertEquals(listOf(LocalDateTime.of(2026, 12, 4, 12, 36)), readsAsleepUntil(LocalDateTime.of(2026, 12, 4, 11, 6)))
        assertEquals(listOf("Quiet night: the morning read, 90 min after waking at 11:06 [w]"), lines.filter { it.contains("the morning read") })
    }
}
