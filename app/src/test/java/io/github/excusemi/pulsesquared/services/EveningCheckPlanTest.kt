package io.github.excusemi.pulsesquared.services

import io.github.excusemi.pulsesquared.battery.BatteryLevel
import io.github.excusemi.pulsesquared.battery.BatteryLife
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The evening check: an hour before the usual bedtime and at 23:00, the evening before the alarm, once a night. */
class EveningCheckPlanTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(day: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 11, day, h, m, 0, 0, zone)
    private val alarm = at(29, 7)

    @Test
    fun anHourBeforeBedtimeAndAgainAtElevenTheEveningBefore() {
        assertEquals(listOf(at(28, 21, 30), at(28, 23)), EveningCheckPlan.checks(alarm, 22 * 60 + 30))
        assertEquals("no bedtime known: 23:00, so 22:00 and 23:00", listOf(at(28, 22), at(28, 23)), EveningCheckPlan.checks(alarm, null))
        assertEquals("a late sleeper: an hour apart", listOf(at(28, 23, 30), at(29, 0, 30)), EveningCheckPlan.checks(alarm, 30))
    }

    @Test
    fun aBedtimeOutsideTheNightIsNotTakenAsOne() {
        assertEquals(EveningCheckPlan.checks(alarm, null), EveningCheckPlan.checks(alarm, 14 * 60))
        assertEquals(EveningCheckPlan.checks(alarm, null), EveningCheckPlan.checks(alarm, 9 * 60))
    }

    @Test
    fun anAfternoonAlarmIsCheckedTheEveningBeforeAndAVeryEarlyOneOnlyUpToAnHourBefore() {
        assertEquals(listOf(at(28, 22), at(28, 23)), EveningCheckPlan.checks(at(29, 13), null))
        assertEquals("00:30: both are an hour before or more", listOf(at(28, 22), at(28, 23)), EveningCheckPlan.checks(at(29, 0, 30), null))
        assertEquals("23:30: only the first", listOf(at(28, 22)), EveningCheckPlan.checks(at(28, 23, 30), null))
        assertEquals(emptyList<ZonedDateTime>(), EveningCheckPlan.checks(at(28, 22, 30), null))
    }

    @Test
    fun theNextCheckAfterNow() {
        assertEquals(at(28, 22), EveningCheckPlan.next(at(28, 18), alarm, null))
        assertEquals(at(28, 23), EveningCheckPlan.next(at(28, 22), alarm, null))
        assertNull("both done", EveningCheckPlan.next(at(28, 23, 1), alarm, null))
        assertNull("no alarm", EveningCheckPlan.next(at(28, 18), null, null))
    }

    @Test
    fun itTellsOnceANightOnlyForAKeptWatchThatIsNotConnected() {
        fun tells(now: ZonedDateTime = at(28, 22), kept: Boolean = true, connected: Boolean = false, told: java.time.Instant? = null) =
            EveningCheckPlan.tells(now, alarm, null, kept, connected, told)
        assertTrue(tells())
        assertTrue("a few minutes early", tells(now = at(28, 21, 57)))
        assertTrue("planned late (a restart at 23:30)", tells(now = at(28, 23, 30)))
        assertFalse(tells(connected = true))
        assertFalse(tells(kept = false))
        assertFalse("told already for this alarm", tells(told = alarm.toInstant()))
        assertTrue("told for last night's alarm", tells(told = at(28, 7).toInstant()))
        assertFalse("too early in the evening", tells(now = at(28, 19)))
        assertFalse("under an hour before the alarm", tells(now = at(29, 6, 30)))
    }

    @Test
    fun itNeverTellsInTheNightOrTheMorning() {
        val late = at(29, 10)
        fun tells(now: ZonedDateTime) = EveningCheckPlan.tells(now, late, 23 * 60 + 14, kept = true, connected = false, toldFor = null)
        assertTrue("the evening before", tells(at(28, 22, 20)))
        assertTrue("an hour after the last check", tells(at(29, 0, 14)))
        assertFalse("in the night", tells(at(29, 3)))
        assertFalse("the morning after an app update", tells(at(29, 8, 17)))
    }

    @Test
    fun afterTheAppStartsTheLinkHasAGracePeriod() {
        assertEquals(java.time.Duration.ofSeconds(113), EveningCheckPlan.graceLeft(java.time.Duration.ofSeconds(7)))
        assertNull(EveningCheckPlan.graceLeft(EveningCheckPlan.START_GRACE))
        assertNull(EveningCheckPlan.graceLeft(java.time.Duration.ofHours(3)))
    }

    @Test
    fun aLowWatchBatteryIsToldOnceAnEveningWhenTheReadingIsFresh() {
        val read = at(28, 20).toInstant()
        fun short(level: BatteryLevel = BatteryLevel.CRITICAL, life: BatteryLife? = null, readAt: java.time.Instant = read) =
            EveningCheckPlan.batteryShort(at(28, 22), level, life, readAt)
        assertTrue("at or below the red line", short())
        assertTrue("about one day left", short(level = BatteryLevel.LOW, life = BatteryLife.Days(1)))
        assertFalse("low but two days left", short(level = BatteryLevel.LOW, life = BatteryLife.Days(2)))
        assertFalse("a solar watch above the red line has no estimate", short(level = BatteryLevel.LOW))
        assertTrue("solar and cable at 1 bar: by its level", EveningCheckPlan.batteryShort(at(28, 22), BatteryLevel.NORMAL, null, read, almostEmpty = true))
        assertFalse("read two days ago: it may have charged since", short(readAt = at(26, 20).toInstant()))

        fun tells(now: ZonedDateTime = at(28, 22), short: Boolean = true, told: java.time.Instant? = null) =
            EveningCheckPlan.tellsBattery(now, alarm, null, short, told)
        assertTrue(tells())
        assertFalse(tells(short = false))
        assertFalse("told already for this alarm", tells(told = alarm.toInstant()))
        assertFalse("not in the morning", tells(now = at(29, 6, 30)))
        assertFalse("not in the afternoon", tells(now = at(28, 15)))
    }

    @Test fun totalSilenceWithoutAWatchIsToldOnceInTheEvening() {
        val alarm = at(29, 7)
        fun tells(now: ZonedDateTime = at(28, 22), silent: Boolean = true, away: Boolean = true, told: java.time.Instant? = null) =
            EveningCheckPlan.tellsSilence(now, alarm, null, silent, away, told)
        assertTrue(tells())
        assertFalse("not at total silence", tells(silent = false))
        assertFalse("a watch takes the wake-up", tells(away = false))
        assertFalse("told already for this alarm", tells(told = alarm.toInstant()))
        assertFalse("not in the morning", tells(now = at(29, 6, 30)))
        assertFalse("not in the afternoon", tells(now = at(28, 15)))
    }

    @Test
    fun aWakeUpWriteTheWatchDidNotTakeIsToldThirtyMinutesBeforeTheAlarmOnce() {
        fun tells(now: ZonedDateTime = at(29, 6, 30), unwritten: Boolean = true, told: java.time.Instant? = null) =
            EveningCheckPlan.tellsUnwritten(now, alarm, unwritten, told)
        assertTrue(tells())
        assertTrue("a check a few minutes early", tells(now = at(29, 6, 27)))
        assertTrue("found later, still before the alarm", tells(now = at(29, 6, 50)))
        assertFalse("written", tells(unwritten = false))
        assertFalse("too early", tells(now = at(29, 6)))
        assertFalse("the alarm passed", tells(now = at(29, 7, 1)))
        assertFalse("told already for this alarm", tells(told = alarm.toInstant()))
        assertFalse("no alarm", EveningCheckPlan.tellsUnwritten(at(29, 6, 30), null, true, null))
    }

    @Test
    fun theUnwrittenCheckIsPlannedThirtyMinutesBeforeTheAlarm() {
        assertEquals(at(29, 6, 30), EveningCheckPlan.unwrittenCheck(at(28, 23), alarm, true))
        assertNull("written", EveningCheckPlan.unwrittenCheck(at(28, 23), alarm, false))
        assertNull("passed", EveningCheckPlan.unwrittenCheck(at(29, 6, 40), alarm, true))
        assertEquals(at(28, 23), EveningCheckPlan.earliest(null, at(29, 6, 30), at(28, 23)))
        assertNull(EveningCheckPlan.earliest(null, null))
    }

    @Test
    fun asleepPostsSilently() {
        // A late sleeper: the evening runs past 01:00, so a drop then is told, but without a sound.
        val late = at(29, 10)
        assertTrue(EveningCheckPlan.tells(at(29, 1, 20), late, 30, kept = true, connected = false, toldFor = null))
        assertEquals("asleep", EveningCheckPlan.silentWhy(asleep = true, quietNight = false))
        assertEquals("asleep wins over the quiet night", "asleep", EveningCheckPlan.silentWhy(asleep = true, quietNight = true))
        assertEquals("told, posted silently (asleep)", EveningCheckPlan.told(EveningCheckPlan.silentWhy(asleep = true, quietNight = false)))
    }

    @Test
    fun aQuietNightPostsSilently() {
        assertEquals("quiet night", EveningCheckPlan.silentWhy(asleep = false, quietNight = true))
        assertEquals("told, posted silently (quiet night)", EveningCheckPlan.told(EveningCheckPlan.silentWhy(asleep = false, quietNight = true)))
    }

    @Test
    fun awakeInTheEveningIsAsBefore() {
        assertTrue(EveningCheckPlan.tells(at(28, 22), alarm, null, kept = true, connected = false, toldFor = null))
        assertNull(EveningCheckPlan.silentWhy(asleep = false, quietNight = false))
        assertEquals("told", EveningCheckPlan.told(null))
    }
}
