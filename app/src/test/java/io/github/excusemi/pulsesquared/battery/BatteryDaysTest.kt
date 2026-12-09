package io.github.excusemi.pulsesquared.battery

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The daily battery summaries: charges never count as drain, gaps share a drop, coarse steps spread over their days, per watch. */
class BatteryDaysTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val zone = ZoneOffset.UTC
    private val day = BatteryHistoryStore.DAY_MS
    private val hour = day / 24
    private val start = LocalDate.of(2026, 11, 1)
    private val t0 = start.atStartOfDay(zone).toInstant().toEpochMilli()
    /** A reading on day [d] (0 = 1 Nov) at hour [h]. */
    private fun r(d: Int, h: Int, p: Int) = BatteryReading(t0 + d * day + h * hour, p)
    private fun build(vararg rs: BatteryReading) = BatteryRollup.build(rs.toList(), zone)
    private fun BatteryDays.on(d: Int) = days.firstOrNull { it.date == start.plusDays(d.toLong()).toString() }
    private fun near(expected: Double, actual: Double) = assertEquals(expected, actual, 0.01)

    @Test fun aDayHasItsLevelsAndItsDrain() {
        val s = build(r(0, 6, 90), r(0, 12, 86), r(0, 18, 84), r(1, 0, 82))
        val d = s.on(0)!!
        assertEquals(listOf(90, 84, 84, 90, 3), listOf(d.first, d.last, d.min, d.max, d.readings))
        assertFalse(d.charged)
        // 6 points from 6:00 to 18:00, and 18:00 to midnight holds the next 2: all 8 on day 0.
        near(8.0, d.drain)
        assertEquals(18 * hour, d.drainMs)
    }

    @Test fun aChargeIsNeverDrain() {
        // Down 20 in the morning, charged at noon to 100, down 5 by the evening.
        val s = build(r(0, 0, 60), r(0, 10, 40), r(0, 12, 100), r(0, 22, 95))
        val d = s.on(0)!!
        assertTrue(d.charged)
        near(25.0, d.drain)
        // 10:00 to 12:00, while it charged, is not known.
        assertEquals(20 * hour, d.drainMs)
        assertEquals(40, d.min); assertEquals(100, d.max)
        assertTrue(s.days.all { it.drain >= 0 })
    }

    @Test fun aSmallRiseIsAWobbleNotACharge() {
        val s = build(r(0, 0, 80), r(0, 8, 78), r(0, 16, 79), r(1, 0, 76))
        assertFalse(s.on(0)!!.charged)
        // From 80 to 76: 4 points, the wobble neither adds nor takes away.
        near(4.0, s.days.sumOf { it.drain })
    }

    @Test fun aDropOverAGapIsSharedByTheDaysOfTheGap() {
        // Read at noon on day 0, next at noon on day 3: 30 points over 3 days.
        val s = build(r(0, 12, 90), r(3, 12, 60))
        near(5.0, s.on(0)!!.drain); near(10.0, s.on(1)!!.drain); near(10.0, s.on(2)!!.drain); near(5.0, s.on(3)!!.drain)
        assertEquals("a day of the gap has no reading of its own", 0, s.on(1)!!.readings)
        assertNull(s.on(1)!!.first)
    }

    @Test fun aGapThatEndsChargedCountsNowhere() {
        // 50 at noon, three days later 100: what fell before the charge is not known.
        val s = build(r(0, 12, 50), r(3, 12, 100), r(4, 12, 96))
        assertEquals(listOf(0.0, 0.0, 0.0), (0..2).map { s.on(it)?.drain ?: 0.0 })
        assertTrue(s.on(3)!!.charged)
        near(4.0, s.on(3)!!.drain + s.on(4)!!.drain)
        assertNull(BatteryRollup.perDay(s.days, start, start.plusDays(2)))
    }

    @Test fun coarseStepsSpreadOverTheDaysTheyTook() {
        // The H5600's steps: 83 for four days, read twice a day, then 67. The 16 points belong to the four days, not the last.
        val rs = (0..7).map { r(it / 2, (it % 2) * 12, 83) } + r(4, 0, 67)
        val s = BatteryRollup.build(rs, zone)
        (0..3).forEach { near(4.0, s.on(it)!!.drain) }
        assertEquals(8, (0..3).sumOf { s.on(it)!!.readings })
        near(4.0, BatteryRollup.perDay(s.days, start, start.plusDays(4))!!)
        // The days after the last drop wait for the next step: nothing measured yet, no bar of 0.
        val t = BatteryRollup.build(rs + r(4, 12, 67) + r(5, 0, 67), zone)
        assertEquals(0L, t.on(4)!!.drainMs)
        val chart = BatteryDrainChart.of(t.days, start.plusDays(5), 30, Locale.UK)!!
        assertNull(chart.bars.last()); assertNull(chart.bars[chart.bars.size - 2])
        assertEquals(4f, chart.bars[chart.bars.size - 3]!!, 0.01f)
    }

    @Test fun stepByStepIsTheSameAsBuildingAtOnce() {
        val rs = listOf(r(0, 3, 90), r(0, 20, 85), r(1, 4, 83), r(2, 9, 100), r(2, 15, 97), r(5, 1, 80), r(5, 2, 81), r(6, 8, 70))
        var s = BatteryDays()
        val closed = mutableListOf<String>()
        rs.forEach { s = BatteryRollup.step(s, it, zone).also { st -> st.closed?.let { d -> closed += d.date } }.days }
        assertEquals(BatteryRollup.build(rs, zone), s)
        // The first reading of each new day closes the day of the reading before: once per day.
        assertEquals(listOf("2026-11-01", "2026-11-02", "2026-11-03", "2026-11-06"), closed)
        // An older reading changes nothing.
        assertEquals(s, BatteryRollup.step(s, r(1, 0, 10), zone).days)
    }

    @Test fun eachWatchHasItsOwnDaysAndTheFirstIsBackfilled() {
        val ws = WatchStore(Mem())
        val history = BatteryHistoryStore(ws)
        val store = BatteryDaysStore(ws) { zone }
        // Watch a has readings from before the summaries.
        listOf(r(0, 12, 90), r(1, 12, 80)).forEach { history.add("a", it.percent, it.atMs) }
        assertNull(store.load("a"))
        val next = r(2, 12, 70)
        val readings = history.add("a", next.percent, next.atMs)
        store.add("a", next, readings)
        assertEquals("backfilled from the stored readings", 3, store.days("a").size)
        near(20.0, store.days("a").sumOf { it.drain })
        store.add("a", r(3, 12, 65), readings)
        near(25.0, store.days("a").sumOf { it.drain })
        store.add("b", r(2, 12, 50), listOf(r(2, 12, 50)))
        assertEquals(1, store.days("b").size)
        assertEquals(0.0, store.days("b").sumOf { it.drain }, 0.0)
        near(25.0, store.days("a").sumOf { it.drain })
        // A watch read before, never rolled up: built when the page asks.
        history.add("c", 90, t0); history.add("c", 85, t0 + day)
        assertEquals(2, store.daysOrBackfill("c", history.readings("c")).size)
        assertNotNull(store.load("c"))
    }

    @Test fun theTrendComparesWithTheMonthBefore() {
        val today = start.plusDays(60)
        // A point a day for the month before, charged on day 30, three a day since: up.
        val up = BatteryRollup.build((0..30).map { r(it, 0, 95 - it) } + r(30, 1, 100) + (31..60).map { r(it, 0, 100 - 3 * (it - 30)) }, zone)
        val t = BatteryTrend.of(up.days, today)!!
        assertEquals(3, BatteryTrend.whole(t.now)); assertEquals(1, BatteryTrend.whole(t.before!!))
        assertEquals(BatteryDirection.UP, t.direction)
        // The same, the other way round: down.
        val down = BatteryRollup.build((0..30).map { r(it, 0, 95 - 3 * it) } + r(30, 1, 100) + (31..60).map { r(it, 0, 100 - (it - 30)) }, zone)
        assertEquals(BatteryDirection.DOWN, BatteryTrend.of(down.days, today)!!.direction)
        // Within a point a day: about the same.
        val same = BatteryRollup.build((0..60).map { r(it, 0, 95 - it) }, zone)
        assertEquals(BatteryDirection.SAME, BatteryTrend.of(same.days, today)!!.direction)
        // Only this month: no comparison.
        val short = BatteryRollup.build((40..60).map { r(it, 0, 95 - 2 * (it - 40)) }, zone)
        assertNull(BatteryTrend.of(short.days, today)!!.direction)
        assertNull("too little measured", BatteryTrend.of(BatteryRollup.build(listOf(r(59, 0, 90), r(60, 0, 85)), zone).days, today))
    }

    @Test fun aYearIsDrawnAWeekABar() {
        val s = BatteryRollup.build((0..60).map { r(it, 0, 95 - it) }, zone)
        val c = BatteryDrainChart.of(s.days, start.plusDays(60), 365, Locale.UK)!!
        assertTrue(c.weekly)
        assertEquals(53, c.bars.size)
        assertEquals(1f, c.bars[c.bars.size - 2]!!, 0.01f)
        assertEquals(1f, c.average!!, 0.01f)
        assertNull("no bar before the first reading", c.bars.first())
        assertNull(BatteryDrainChart.of(emptyList(), start, 30, Locale.UK))
    }

    @Test fun theDayLineForTheLog() {
        val d = build(r(0, 0, 60), r(0, 10, 40), r(0, 12, 100), r(0, 22, 95)).on(0)!!
        assertEquals("2026-11-01: 60 to 95 % (low 40, high 100), 4 readings, drain about 25 % over 20 h, charged", BatteryDaysStore.line(d))
    }
}
