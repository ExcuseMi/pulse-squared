package io.github.excusemi.pulsesquared.autolight

import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.StateNames
import io.github.excusemi.pulsesquared.utils.NightGuard
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A heart rate that stops is a watch taken off only while the watch was set to measure. Made-up values. */
class HrMeasuringTest {
    private val zone = ZoneId.of("UTC")
    private fun at(h: Int, m: Int = 0, day: Int = 5) = ZonedDateTime.of(2026, 3, day, h, m, 0, 0, zone).toInstant().toEpochMilli()

    /** Trusted heart rates every 5 min from [from] to [to]. */
    private fun run(from: Long, to: Long) = (from..to step 5 * 60_000L).map { it to 62 }

    /** The night hours 0:00 to 10:00; the watch measured on for a while after them and stopped by itself. */
    private val toTen = HrMeasuring("activities", at(8, day = 1), NightGuard.Span(0, 10 * 60), zone)

    /** Activity & night time with the night hours 23:30 to 10:30, kept since long. */
    private val nights = HrMeasuring("activities", at(8, day = 1), NightGuard.Span(23 * 60 + 30, 10 * 60 + 30), zone)
    private fun off(now: Long, hr: List<Pair<Long, Int>>, set: HrMeasuring) = AutoLightPlan.offWrist(now, hr, emptyList(), hr.map { it.first }, set)

    @Test fun aHeartRateThatStopsSomeTimeAfterTheNightHoursIsNoTakenOff() {
        val hr = run(at(7), at(10, 30)) + (at(10, 36) to 64)
        assertTrue("the rule without the setting took it for taken off", AutoLightPlan.offWrist(at(11, 11), hr, emptyList(), hr.map { it.first }))
        assertFalse(off(at(11, 11), hr, toTen))
        val before = WornMarks(wornAt = at(10, 40), steps = 850, hr = 64)
        val after = Worn.read(before, at(11, 11), 850, 64, off(at(11, 11), hr, toTen), 0L, AutoLightPlan.stopTells(at(11, 11), hr, toTen))
        assertEquals(0L, after.offAt)
        assertTrue(Worn.worn(after, at(11, 11)))
        // The same with the settings not known.
        assertFalse(off(at(11, 11), hr, HrMeasuring(null)))
    }

    @Test fun theEndOfTheNightHoursIsNoTakenOff() {
        val hr = run(at(6), at(10, 30))
        assertFalse(off(at(11, 11), hr, nights))
        assertTrue("worn: a heart rate 41 min ago", AutoLightPlan.worn(at(11, 11), hr, emptyList(), hr.map { it.first }, nights))
        assertEquals(at(10, 30), AutoLightPlan.lastHeartRate(at(11, 11), hr, emptyList(), hr.map { it.first }, nights))
        // The last value a little before the end: the half hour without one is not all inside.
        assertFalse(off(at(11, 11), run(at(6), at(10, 5)), nights))
    }

    @Test fun alwaysOnTellsAsBefore() {
        val hr = run(at(6), at(10, 30))
        assertFalse(off(at(10, 55), hr, HrMeasuring("always", at(8, day = 1))))
        assertTrue(off(at(11, 11), hr, HrMeasuring("always", at(8, day = 1))))
    }

    @Test fun insideTheNightItTellsAlsoPastMidnight() {
        assertTrue(off(at(4, 40), run(at(2), at(4)), nights))
        // Off since the evening before: the run before midnight, the time without after it; and still off in the morning.
        val late = run(at(23, 30, day = 4), at(0, 0))
        assertTrue(off(at(0, 35), late, nights))
        assertTrue(off(at(9, 0), late, nights))
        assertTrue(off(at(11, 30), late, nights))
        // The night begins inside the run: before it the watch did not have to measure.
        assertFalse(off(at(0, 25), run(at(23, 0, day = 4), at(23, 50, day = 4)), nights))
    }

    @Test fun aWorkoutsEndIsNoTakenOff() {
        assertFalse(off(at(16, 45), run(at(15), at(16)), nights))
        assertFalse(off(at(16, 45), run(at(15), at(16)), HrMeasuring("off", at(8, day = 1))))
    }

    @Test fun aSettingChangedInBetweenOrNotKnownTellsNothing() {
        val hr = run(at(12), at(14))
        assertFalse("Always only since 13:50", off(at(14, 45), hr, HrMeasuring("always", at(13, 50))))
        assertFalse("changed from Always at 14:00", off(at(14, 45), hr, nights.copy(sinceMs = at(14))))
        assertFalse(off(at(14, 45), hr, HrMeasuring(null)))
        assertFalse("night hours not known", off(at(4, 40), run(at(2), at(4)), nights.copy(night = null)))
    }

    @Test fun aFalseTakenOffKeptFromBeforeGoesAtTheNextRead() {
        val hr = run(at(6), at(10, 30))
        val kept = WornMarks(wornAt = at(10, 30), offAt = at(11, 11), steps = 300, hr = 62, why = "no heart rate sample")
        fun read(set: HrMeasuring) = Worn.read(kept, at(11, 40), 300, 62, off(at(11, 40), hr, set),
            AutoLightPlan.lastHeartRate(at(11, 40), hr, emptyList(), hr.map { it.first }, set) ?: 0L, AutoLightPlan.stopTells(at(11, 40), hr, set))
        assertFalse(Worn.worn(kept, at(11, 40)))
        val after = read(nights)
        assertEquals(0L, after.offAt)
        assertTrue(Worn.worn(after, at(11, 40)))
        assertTrue(after.why, "not set to measure" in after.why)
        // Left on the table since: the 2 hours without steps or heart rate end it.
        assertFalse(Worn.worn(after, at(12, 31)))
        // Always on: still taken off.
        assertFalse(Worn.worn(read(HrMeasuring("always", at(8, day = 1))), at(11, 40)))
    }

    /** Taken off with Always, seen at 22:20; the setting changed at 22:30: still taken off. */
    @Test fun aTakenOffSeenBeforeTheSettingChangedStays() {
        val hr = run(at(20), at(21, 45))
        val kept = WornMarks(wornAt = at(21, 45), offAt = at(22, 20), steps = 300, hr = 62)
        val changed = nights.copy(sinceMs = at(22, 30))
        fun read(m: WornMarks, now: Long, steps: Long) = Worn.read(m, now, steps, 62, off(now, hr, changed),
            AutoLightPlan.lastHeartRate(now, hr, emptyList(), hr.map { it.first }, changed) ?: 0L, AutoLightPlan.stopTells(now, hr, changed, m.offAt))
        val after = read(kept, at(22, 50), 300)
        assertEquals(at(22, 20), after.offAt)
        assertFalse(Worn.worn(after, at(22, 50)))
        assertTrue("put on again", Worn.worn(read(after, at(23, 10), 400), at(23, 10)))
        // Seen after the change: judged by a setting that tells nothing.
        assertEquals(0L, read(kept.copy(offAt = at(22, 40)), at(22, 50), 300).offAt)
    }

    @Test fun theSettingsComeFromWhatTheAppKeepsPerWatch() {
        fun set(at: Long, watch: String, vararg f: Pair<String, String>) =
            Event("e$at$watch", EventKind.WATCH_SETTING_CHANGED, Actor.watch(watch), at, "UTC", watch = watch, fields = f.associate { (k, v) -> k to EventField(v) })
        val state = StateNames.replay(listOf(
            set(1_000, "W1", "hr_measurement" to "activities", "night_start" to "23:30", "night_end" to "10:30"),
            set(2_000, "W2", "hr_measurement" to "always"), set(3_000, "W1", "night_end" to "09:45"), set(4_000, "W3", "hr_measurement" to "activities")))
        assertEquals(HrMeasuring("activities", 3_000, NightGuard.Span(23 * 60 + 30, 9 * 60 + 45), zone), HrMeasuring.of(state, "W1", zone))
        // They are kept over an app start, before anything is read from the watch.
        val file = java.io.File.createTempFile("context", ".json").apply { delete(); deleteOnExit() }
        val store = io.github.excusemi.pulsesquared.events.ContextStore(file)
        listOf(set(1_000, "W1", "hr_measurement" to "activities", "night_start" to "00:00", "night_end" to "10:00")).forEach { store.apply(it) }
        store.save(store.snapshotText())
        val next = io.github.excusemi.pulsesquared.events.ContextStore(file).apply { load() }.current
        assertEquals(HrMeasuring("activities", 1_000, NightGuard.Span(0, 10 * 60), zone), HrMeasuring.of(next, "W1", zone))
        assertEquals("always", HrMeasuring.of(state, "W2").mode)
        assertEquals(2_000, HrMeasuring.of(state, "W2").sinceMs)
        assertNull(HrMeasuring.of(state, "W3").night)
        assertNull(HrMeasuring.of(state, "W4").mode)
    }

    @Test fun everyCallerGivesTheSetting() {
        val main = java.io.File("src/main/java")
        val plan = Regex("""AutoLightPlan\.(offWrist|worn|lastHeartRate)\(.*""")
        val calls = main.walkTopDown().filter { it.extension == "kt" }.flatMap { f -> f.readLines().mapNotNull { plan.find(it)?.value } }.toList()
        assertTrue(calls.size >= 4)
        assertEquals(emptyList<String>(), calls.filterNot { "measuring" in it })
    }
}
