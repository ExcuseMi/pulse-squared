package io.github.excusemi.pulsesquared.wakeup

import io.github.excusemi.pulsesquared.smartalarm.DayKind
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import io.github.excusemi.pulsesquared.notifications.WeekendWindow
import io.github.excusemi.pulsesquared.utils.NightGuard
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The morning's alarm when you are up already: likely up, skipped by the tap only, back on when asleep again, the switch keeps it. */
class AlarmSkipTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(hm: String, day: Int = 6): ZonedDateTime = ZonedDateTime.of(java.time.LocalDateTime.parse("2026-12-%02dT%s".format(day, hm)), zone)
    private fun i(hm: String, day: Int = 6): Instant = at(hm, day).toInstant()
    /** Sunday 10:00 with the window from 09:30. */
    private val alarm = WakeOccurrence("a", at("10:00"), WakeLevel.WATCH, 30, DayKind.WEEKEND, WakeWhy.FREE_DAY)

    private fun step(now: String, next: WakeOccurrence? = alarm, marks: List<SkipMark> = emptyList(), over: String? = "06:56", woke: String? = "08:11", asleep: String? = null, active: String? = null) =
        AlarmSkip.step(i(now), next, marks, over?.let { i(it) }, woke?.let { i(it) }, asleep?.let { i(it) }, zone, active?.let { i(it) })

    @Test fun upAfterTheNightIsLikelyUp() {
        assertEquals(SkipStep.Likely(i("10:00"), i("08:11")), step("08:12"))
        // Woke before the night was read: once it is.
        assertEquals(SkipStep.Likely(i("10:00"), i("06:30")), step("06:57", woke = "06:30"))
    }

    @Test fun notUpWithoutTheNightOverOrWhileAsleepOrFromTheAlarmOn() {
        assertEquals("the night not over", SkipStep.None, step("08:12", over = null))
        assertEquals("the night over yesterday", SkipStep.None, AlarmSkip.step(i("08:12"), alarm, emptyList(), i("07:00", 5), i("08:11"), null, zone))
        assertEquals("asleep now", SkipStep.None, step("08:12", asleep = "08:12"))
        assertEquals("no wake-up seen", SkipStep.None, step("08:12", woke = null))
        assertEquals("in the window too", SkipStep.Likely(i("10:00"), i("09:31")), step("09:31", woke = "09:31"))
        assertEquals("its time came", SkipStep.None, step("10:00", woke = "09:31"))
        assertEquals("up long before the alarm (02:00)", SkipStep.None, step("07:00", woke = "02:00"))
        assertEquals("tomorrow's alarm", SkipStep.None, step("20:00", next = alarm.copy(at = at("10:00", 7)), woke = "08:11"))
    }

    @Test fun alsoWhenImAlreadyUpKeepsTheAlarm() {
        assertEquals(SkipStep.None, step("08:12", next = alarm.copy(alsoWhenUp = true)))
        // The switch is kept with the alarm, off by default.
        val a = WakeAlarm("a", alsoWhenUp = true)
        assertTrue(WakeAlarmCodec.decode(WakeAlarmCodec.encode(listOf(a))).single().alsoWhenUp)
        assertFalse(WakeAlarmCodec.decode(WakeAlarmCodec.encode(listOf(WakeAlarm("b")))).single().alsoWhenUp)
        assertFalse(WakeAlarm("c").alsoWhenUp)
        val free = FreeDays(WeekendWindow())
        assertTrue(WakePlanner.next(at("08:00"), listOf(a.copy(time = LocalTime.of(10, 0))), emptyList(), free)!!.alsoWhenUp)
    }

    @Test fun asleepAgainBeforeTheAlarmPutsItBackOn() {
        val skipped = listOf(SkipMark(i("10:00"), i("08:11"), tapped = true))
        assertEquals(SkipStep.BackOn(i("10:00"), i("09:07")), step("09:27", next = null, marks = skipped, asleep = "09:07"))
        // Awake, or its time came: nothing changes, the alarm itself decides.
        assertEquals(SkipStep.None, step("09:08", next = null, marks = skipped))
        assertEquals(SkipStep.None, step("10:01", next = null, marks = skipped, asleep = "09:07"))
        assertEquals("at once", SkipStep.BackOn(i("10:00"), i("09:07")), step("09:08", next = null, marks = skipped, asleep = "09:07"))
        assertEquals("asleep before the tap", SkipStep.None, step("09:08", next = null, marks = skipped, asleep = "08:00"))
        // Back on: an up from before that asleep says nothing new, one after it does.
        val back = AlarmSkip.apply(skipped, SkipStep.BackOn(i("10:00"), i("09:07")), i("09:08"))
        assertEquals(emptySet<Instant>(), AlarmSkip.skipped(back))
        assertEquals(SkipStep.None, step("09:20", marks = back, woke = "09:05"))
        assertEquals(SkipStep.Likely(i("10:00"), i("09:15")), step("09:20", marks = back, woke = "09:15"))
    }

    @Test fun theMarksAreKeptAndPlannedAround() {
        val likely = AlarmSkip.apply(emptyList(), SkipStep.Likely(i("10:00"), i("08:11")), i("08:12"))
        assertEquals("likely up skips nothing", emptySet<Instant>(), AlarmSkip.skipped(likely))
        assertEquals(likely, AlarmSkip.decode(AlarmSkip.encode(likely)))
        assertEquals("said once", likely, AlarmSkip.apply(likely, SkipStep.Likely(i("10:00"), i("08:20")), i("08:21")))
        assertEquals("another alarm", likely, AlarmSkip.tap(likely, i("11:00"), i("08:13")))
        val marks = AlarmSkip.tap(likely, i("10:00"), i("08:13"))
        assertEquals(listOf(SkipMark(i("10:00"), i("08:13"), tapped = true)), marks)
        // Kept by the version before, which skipped by itself: likely up only.
        val old = AlarmSkip.decode("${i("10:00").toEpochMilli()},${i("08:11").toEpochMilli()},-").single()
        assertTrue(old.likely && !old.skipped)
        assertEquals(marks, AlarmSkip.decode(AlarmSkip.encode(marks)))
        assertEquals(setOf(i("10:00")), AlarmSkip.skipped(marks))
        // A day later the mark is gone.
        assertEquals(emptyList<SkipMark>(), AlarmSkip.apply(marks, SkipStep.None, i("10:01", 7)))
    }

    @Test fun upIsTodaysNightAndWakeUpWhileAwake() {
        assertTrue(AlarmSkip.up(i("08:12"), i("06:56"), i("08:11"), null, zone))
        assertFalse("asleep again", AlarmSkip.up(i("09:08"), i("06:56"), i("08:11"), i("09:07"), zone))
        assertFalse("the night of yesterday", AlarmSkip.up(i("05:00"), i("15:00", 5), i("04:00"), null, zone))
        assertFalse("not read yet", AlarmSkip.up(i("08:12"), null, i("08:11"), null, zone))
    }

    /**
     * Alarm 10:00, window 09:30. Woke 06:47, the night not read yet; phone in use again at 07:20: up for over 30 min,
     * likely up at 07:21. A short wake at 06:47 with nothing after it is not enough.
     */
    @Test fun upForAWhileIsLikelyUpWithoutTheNightRead() {
        assertEquals(SkipStep.Likely(i("10:00"), i("06:47")), step("07:21", over = null, woke = "06:47", active = "07:20"))
        assertEquals("active only right after waking", SkipStep.None, step("07:21", over = null, woke = "06:47", active = "06:50"))
        assertEquals("active long ago", SkipStep.None, step("08:30", over = null, woke = "06:47", active = "07:20"))
        assertEquals("no activity known", SkipStep.None, step("07:21", over = null, woke = "06:47"))
    }

    /** Moving after the asleep (the phone in a bed that is turned in) does not keep it from coming back. */
    @Test fun activityAfterTheAsleepBlocksNothing() {
        for (tapped in listOf(true, false)) assertEquals(SkipStep.BackOn(i("10:00"), i("09:07")),
            step("09:30", next = null, marks = listOf(SkipMark(i("10:00"), i("08:11"), tapped = tapped)), asleep = "09:07", active = "09:29"))
    }

    /** Only the night's own record is proof that it is over: not the phone's wake-up or the time that ended the quiet night. */
    @Test fun onlyANightReadCountsAsOver() {
        fun t(hm: String, day: Int = 6) = java.time.LocalDateTime.parse("2026-12-%02dT%s".format(day, hm))
        val today = t("00:00").toLocalDate()
        val start = t("22:00", 5)
        val read = NightGuard.NightRead(t("09:40"), t("08:50"))
        fun over(by: NightGuard.OverBy, day: Int = 6) = NightGuard.Over(t("09:00", day), by, t("09:20", day))
        for (by in listOf(NightGuard.OverBy.AWAKE, NightGuard.OverBy.LATE)) {
            assertEquals("$by, not read", null, AlarmSkip.nightReadAt(over(by), null, start, today))
            assertEquals("$by, read since", t("09:40"), AlarmSkip.nightReadAt(over(by), read, start, today))
            assertEquals("$by, an earlier night's record", null, AlarmSkip.nightReadAt(over(by), NightGuard.NightRead(t("09:40"), t("08:50", 5)), start, today))
        }
        assertEquals(t("09:20"), AlarmSkip.nightReadAt(over(NightGuard.OverBy.READ), null, start, today))
        assertEquals("this night's quiet night still holds", null, AlarmSkip.nightReadAt(over(NightGuard.OverBy.READ, 5), read, start, today))
        assertEquals("no quiet night known", t("09:40"), AlarmSkip.nightReadAt(null, read, start, today))
    }

    /** Asleep brings the skipped alarm back and skips none; activity that is no proof of being up skips none either. */
    @Test fun asleepBringsBackAndNeverSkips() {
        val skipped = listOf(SkipMark(i("10:00"), i("08:11"), tapped = true))
        assertTrue(AlarmSkip.ahead(skipped, i("09:59")))
        assertFalse(AlarmSkip.ahead(skipped, i("10:00")))
        assertFalse("not tapped", AlarmSkip.ahead(listOf(skipped.single().copy(tapped = false)), i("09:30")))
        assertFalse(AlarmSkip.ahead(listOf(skipped.single().copy(backOnAt = i("09:07"))), i("09:30")))
        fun look(now: String, marks: List<SkipMark>, next: WakeOccurrence?) =
            AlarmSkip.step(i(now), next, marks, i("08:20"), i("08:11"), i("09:07"), zone, i("08:11"))
        assertEquals(SkipStep.BackOn(i("10:00"), i("09:07")), look("09:27", skipped, null))
        assertEquals(SkipStep.None, look("09:27", emptyList(), alarm))
        fun active(up: String) = AlarmSkip.step(i("08:45"), alarm, emptyList(), null, i("08:11"), null, zone, i(up))
        assertEquals(SkipStep.None, active("08:11"))
        assertEquals(SkipStep.Likely(i("10:00"), i("08:11")), active("08:44"))
    }

    @Test fun withTwoWatchesTheNightOfTheWornWatchCounts() {
        fun t(hm: String, day: Int = 6) = java.time.LocalDateTime.parse("2026-12-%02dT%s".format(day, hm))
        fun read(at: String, ended: String, day: Int = 6) = io.github.excusemi.pulsesquared.utils.NightGuard.NightRead(t(at, day), t(ended, day))
        val now = t("08:20")
        assertEquals("the worn watch's record of this morning was read", "worn",
            AlarmSkip.nightWatch("table", mapOf("table" to read("08:00", "07:30", day = 5), "worn" to read("08:10", "08:05")), now))
        assertEquals("the watch on the table was never read", "worn",
            AlarmSkip.nightWatch("table", mapOf("table" to null, "worn" to read("08:10", "08:05")), now))
        assertEquals("no record of this morning yet: the shown watch", "table",
            AlarmSkip.nightWatch("table", mapOf("table" to null, "worn" to read("08:00", "07:30", day = 5)), now))
        assertEquals("both worn: the newest record", "b",
            AlarmSkip.nightWatch("a", mapOf("a" to read("07:10", "07:00"), "b" to read("08:10", "08:05")), now))
    }
}
