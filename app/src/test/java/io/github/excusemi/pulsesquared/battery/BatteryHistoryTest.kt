package io.github.excusemi.pulsesquared.battery

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchKeys
import io.github.excusemi.pulsesquared.watch.WatchStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The battery history, the days-left estimate, the colour steps and the once-per-discharge notification. */
class BatteryHistoryTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val day = BatteryHistoryStore.DAY_MS
    private val hour = day / 24
    private val now = 100 * day
    private fun r(daysAgo: Double, p: Int) = BatteryReading(now - (daysAgo * day).toLong(), p)

    // The estimate

    private fun life(rs: List<BatteryReading>, lowAt: Int = BatteryLevel.CRITICAL_AT) = BatteryEstimate.life(rs, now, lowAt)

    @Test fun tooLittleDataIsMoreThanAWeek() {
        assertNull("no reading, no words", life(emptyList()))
        assertNull("a reading older than the window is no reading", life(listOf(r(20.0, 90))))
        assertEquals(BatteryLife.MoreThanAWeek, life(listOf(r(0.0, 80))))
        assertEquals("three readings within an hour are no trend", BatteryLife.MoreThanAWeek, life(listOf(r(0.04, 90), r(0.02, 89), r(0.0, 88))))
        assertEquals("a level that does not fall", BatteryLife.MoreThanAWeek, life((0..6).map { r(6.0 - it, 67) }))
        assertNull("no promise for a low battery without a history", life(listOf(r(0.0, 12))))
        assertNull("the H5600's LOW step is its red line", life(listOf(r(0.0, 17)), lowAt = 17))
    }

    @Test fun aSteadyDrainGivesTheDays() {
        // 5 points a day for a week, at 65 % now: 13 days.
        assertEquals(BatteryLife.Days(13), life((0..7).map { r(7.0 - it, 100 - 5 * it) }))
        // 40 points a day, at 20 % now: half a day, said as a whole one.
        assertEquals("never finer than a day", BatteryLife.Days(1), life(listOf(r(2.0, 100), r(1.0, 60), r(0.0, 20))))
    }

    @Test fun aSlowDrainIsMoreThanAWeekAndNeverOverSixtyDays() {
        // 1 point a day at 93 %: 93 days, more than anyone can tell from two weeks.
        assertEquals(BatteryLife.MoreThanAWeek, life((0..7).map { r(7.0 - it, 100 - it) }))
        // 1 point a day at 60 %: the most it says.
        assertEquals(BatteryLife.Days(60), life((0..7).map { r(7.0 - it, 67 - it) }))
    }

    @Test fun readingsOlderThanTwoWeeksDoNotCount() {
        // A fast fall three weeks ago, a slow one since: the slow one counts (2 a day, at 46 %: 23 days).
        val rs = listOf(r(21.0, 100), r(20.0, 60)) + (0..7).map { r(7.0 - it, 60 - 2 * it) }
        assertEquals(BatteryLife.Days(23), life(rs))
    }

    @Test fun solarBumpsAreLeftOut() {
        // Falling 4 a day, the light lifts it 10 points twice: the drain is still 4 a day, at 62 % now: 16 days.
        val rs = listOf(r(9.0, 70), r(8.0, 66), r(7.0, 62), r(6.0, 72), r(5.0, 68), r(4.0, 64), r(3.0, 74), r(2.0, 70), r(1.0, 66), r(0.0, 62))
        assertEquals(BatteryLife.Days(16), life(rs))
        // A straight line through all of it would fall 0.9 a day and say 70 days.
        // A reading that wobbles a point up is no rise: one stretch, 2 a day at 70 %.
        assertEquals(BatteryLife.Days(35), life(listOf(r(5.0, 80), r(4.0, 78), r(3.0, 79), r(2.0, 74), r(1.0, 72), r(0.0, 70))))
    }

    @Test fun aRiseInTheLastHoursIsCharging() {
        val falling = listOf(r(6.0, 60), r(5.0, 50), r(4.0, 40), r(3.0, 30))
        assertEquals(BatteryLife.Charging, life(falling + r(0.1, 55)))
        assertEquals("still charging at the next read", BatteryLife.Charging, life(falling + r(0.1, 55) + r(0.05, 70) + r(0.0, 70)))
        // Charged yesterday: no longer charging, and the fall before it still counts (22 points in 3 days, at 98 %: 13 days).
        assertEquals(BatteryLife.Days(13), life(falling + r(1.0, 100) + r(0.0, 98)))
        // Charged an hour ago and already falling fast again: not charging.
        assertEquals(BatteryLife.Days(6), life(falling + r(0.1, 100) + r(0.0, 90)))
    }

    @Test fun coarseStepsCountTheTimeBetweenTheDrops() {
        // The H5600 reads 0 to 6, shown as 100, 83, 67, 50, 33, 17: read twice a day, a step down every 4 days.
        val steps = (22 downTo 17).map { r(it / 2.0, 83) } + (16 downTo 9).map { r(it / 2.0, 67) } + (8 downTo 1).map { r(it / 2.0, 50) } + r(0.0, 33)
        // From the drop to 67 to the drop to 33: two steps in 8 days, two steps left: 8 days. (First to last reading would say 7.)
        assertEquals(BatteryLife.Days(8), life(steps, lowAt = 17))
        // One drop only: that step over the whole stretch (16 points in 6 days, at 67 %: 25 days).
        val one = (12 downTo 5).map { r(it / 2.0, 83) } + (4 downTo 0).map { r(it / 2.0, 67) }
        assertEquals(BatteryLife.Days(25), life(one, lowAt = 17))
        // The light lifts it a step, then it falls again: both falls count, the rise does not.
        val solar = listOf(r(8.0, 83), r(6.0, 83), r(5.0, 67), r(4.0, 83), r(2.0, 83), r(1.0, 67), r(0.0, 67))
        assertEquals(BatteryLife.Days(15), life(solar, lowAt = 17))
        assertEquals("up a step this morning", BatteryLife.Charging, life(solar + r(0.0, 83), lowAt = 17))
    }

    @Test fun theSoonEmptyNotificationFiresOncePerCharge() {
        var alerted = false
        fun step(l: BatteryLife?): Boolean = SoonEmptyAlert.step(alerted, l).also { alerted = it.alerted }.fire
        assertFalse(step(BatteryLife.Days(5)))
        assertFalse("two days is not under two", step(BatteryLife.Days(2)))
        assertTrue(step(BatteryLife.Days(1)))
        assertFalse(step(BatteryLife.Days(1)))
        assertFalse("an estimate that wobbles back up is no charge", step(BatteryLife.Days(3)))
        assertFalse(step(BatteryLife.Days(1)))
        assertFalse(step(null))
        assertFalse(step(BatteryLife.Charging))
        assertFalse(step(BatteryLife.MoreThanAWeek))
        assertTrue("charged, then almost empty again", step(BatteryLife.Days(1)))
    }

    // The colour steps

    @Test fun theLevelsHaveTheirThresholds() {
        assertEquals(BatteryLevel.NORMAL, BatteryLevel.of(31))
        assertEquals(BatteryLevel.LOW, BatteryLevel.of(30))
        assertEquals(BatteryLevel.LOW, BatteryLevel.of(16))
        assertEquals(BatteryLevel.CRITICAL, BatteryLevel.of(15))
        assertEquals(BatteryLevel.CRITICAL, BatteryLevel.of(1))
        // The H5600's LOW step is 17 %: its own LOW mark is red.
        assertEquals(BatteryLevel.CRITICAL, BatteryLevel.of(17, watchLow = 17))
        assertEquals(BatteryLevel.NORMAL, BatteryLevel.of(33, watchLow = 17))
        assertEquals("a LOW mark below 15 % never lowers the red line", BatteryLevel.CRITICAL, BatteryLevel.of(15, watchLow = 10))
    }

    // The notification

    private fun run(levels: List<Int>, criticalAt: Int = 15): List<Int> {
        var alerted = false
        val fired = mutableListOf<Int>()
        for (p in levels) {
            val s = LowBatteryAlert.step(alerted, p, criticalAt)
            if (s.fire) fired += p
            alerted = s.alerted
        }
        return fired
    }

    @Test fun theNotificationFiresOncePerDischarge() {
        assertEquals(listOf(15), run(listOf(40, 30, 20, 15, 14, 12, 15, 13, 10, 5)))
        // A small rise above the line (a reading that wobbles) is no charge.
        assertEquals(listOf(14), run(listOf(20, 14, 18, 13, 22, 12)))
        // Charged, then down again: a new discharge tells again.
        assertEquals(listOf(14, 15), run(listOf(20, 14, 10, 100, 80, 40, 15, 12)))
        // The H5600 in steps, its red line at 17 %.
        assertEquals(listOf(17, 17), run(listOf(33, 17, 17, 50, 33, 17, 17), criticalAt = 17))
        assertEquals("one step up and down again, read every few minutes, tells once", listOf(17), run(listOf(33, 17, 33, 17, 33, 17), criticalAt = 17))
        assertEquals("no reading (0, out of range) changes nothing", listOf(14), run(listOf(20, 14, 0, 101, 13)))
    }

    /** "Watch battery low" on the H5600 scale: at 1 bar, before LOW ends Bluetooth, once per discharge. */
    @Test fun anH5600TellsAtOneBarOncePerDischarge() {
        val line = LowBatteryAlert.lineOf(steps = true, watchLow = 17)
        assertEquals(33, line)
        assertEquals("1 bar tells, LOW after it not", listOf(33), run(listOf(67, 50, 33, 33, 17), line))
        assertEquals("1 bar never read: LOW tells", listOf(17), run(listOf(50, 17, 17), line))
        assertEquals("a level that swings one step tells once", listOf(33), run(listOf(50, 33, 50, 33, 50, 33), line))
        assertEquals("charged to 3 bars, then a new discharge", listOf(33, 33), run(listOf(50, 33, 17, 67, 50, 33), line))
        // Another watch keeps its red line.
        assertEquals(17, LowBatteryAlert.lineOf(steps = false, watchLow = 17))
        assertEquals(15, LowBatteryAlert.lineOf(steps = false, watchLow = null))
    }

    @Test fun lightIsNamedOnlyWhereItKeptTheLevel() {
        fun kept(vararg rs: BatteryReading) = SolarBattery.keptByLight(rs.toList(), now)
        assertTrue("the same all week", kept(r(8.0, 67), r(4.0, 67), r(0.1, 67)))
        assertTrue("a step down and back up", kept(r(8.0, 67), r(4.0, 50), r(2.0, 67), r(0.1, 67)))
        assertFalse("High", kept(r(8.0, 100), r(0.1, 100)))
        assertFalse("High this week, by the cable", kept(r(8.0, 67), r(5.0, 100), r(3.0, 67), r(1.0, 83)))
        assertFalse("two steps at once", kept(r(8.0, 50), r(1.0, 83), r(0.1, 83)))
        assertFalse("two steps within a day", kept(r(8.0, 50), r(1.0, 50), r(0.9, 67), r(0.8, 83)))
        assertFalse("going down", kept(r(8.0, 67), r(4.0, 83), r(1.0, 67)))
        assertFalse("lower than a week ago", kept(r(8.0, 83), r(4.0, 50), r(1.0, 67)))
        assertFalse("too few days", kept(r(3.0, 67), r(0.1, 67)))
        assertFalse(kept())
    }

    @Test fun theChartsTonesAreTheGlyphs() {
        assertEquals(listOf(2.5f to BatteryTone.CRITICAL, 3.5f to BatteryTone.WARNING, Float.POSITIVE_INFINITY to BatteryTone.GOOD), BatteryTone.ranges(steps = true))
        assertEquals(listOf(15.5f to BatteryTone.CRITICAL, 30.5f to BatteryTone.WARNING, Float.POSITIVE_INFINITY to BatteryTone.GOOD), BatteryTone.ranges(steps = false))
        for (p in 1..100) assertEquals("$p %", BatteryTone.of(p, false, 20), BatteryTone.ranges(false, 20).first { p <= it.first }.second)
    }

    @Test fun aSolarWatchThatSwingsOneStepIsToldOnce() {
        var alerted = false
        fun step(p: Int) = SoonEmptyAlert.byLevel(alerted, p).also { alerted = it.alerted }.fire
        assertEquals(listOf(false, true, false, false, false), listOf(50, 33, 50, 33, 17).map(::step))
        assertFalse("charged", step(67))
        assertTrue(step(33))
    }

    // The store

    /** A sync every 15 minutes for 30 days: every day stays, the first reading of each level too, well under the most kept. */
    @Test fun equalReadingsAllDayNeverPushTheOldOnesOut() {
        var t = now
        val store = BatteryHistoryStore(WatchStore(Mem(), clock = { t }), clock = { t })
        val a = WatchKeys.of("AA:AA:AA:AA:AA:01")
        val firsts = mutableListOf<Long>()
        val levels = listOf(100, 83, 67, 50, 33)
        for (i in 0 until 29 * 96) {
            t = now + i * 15 * 60_000L
            val level = levels[i / (6 * 96)]
            if (i % (6 * 96) == 0) firsts += t
            val rs = store.add(a, level)
            assertTrue("the newest reading is at most half an hour old", t - rs.last().atMs < BatteryHistoryStore.SAME_MS)
        }
        val rs = store.readings(a)
        assertTrue("${rs.size} readings", rs.size < BatteryHistoryStore.MAX / 2)
        assertEquals(now, rs.first().atMs)
        assertTrue(rs.map { it.atMs }.containsAll(firsts))
        assertTrue("no gap over 6 h", rs.zipWithNext().all { (x, y) -> y.atMs - x.atMs < BatteryHistoryStore.SPARSE_MS })
        assertEquals("every day has a reading", 29, rs.map { (it.atMs - now) / day }.distinct().size)
        // One step in six days: the same days left as from every reading.
        assertEquals(BatteryLife.Days(12), BatteryEstimate.life(rs, t))
    }

    @Test fun theStoreKeepsReadingsPerWatchWithoutRepeats() {
        var t = now
        val store = BatteryHistoryStore(WatchStore(Mem(), clock = { t }), clock = { t })
        val a = WatchKeys.of("AA:AA:AA:AA:AA:01")
        val b = WatchKeys.of("BB:BB:BB:BB:BB:02")
        store.add(a, 83)
        t += 5 * 60 * 1000L
        store.add(a, 83)
        assertEquals("the same level read again at once adds nothing", 1, store.readings(a).size)
        t += hour
        store.add(a, 83)
        store.add(a, 0)
        store.add(a, 101)
        assertEquals(listOf(83, 83), store.readings(a).map { it.percent })
        assertTrue(store.readings(b).isEmpty())
        t += 40 * day
        store.add(a, 67)
        assertEquals("readings older than a month are dropped", listOf(67), store.readings(a).map { it.percent })
        assertFalse(store.readings(a).isEmpty())
    }
}
