package io.github.excusemi.pulsesquared.battery

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The use of a watch that gives its level in steps of 17 points: rather no average than a wrong one. */
class BatteryStepsTest {
    private val zone = ZoneOffset.UTC
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val start = LocalDate.of(2026, 11, 1)
    private val t0 = start.atStartOfDay(zone).toInstant().toEpochMilli()
    private fun r(d: Double, p: Int) = BatteryReading(t0 + (d * day).toLong(), p)
    private fun days(rs: List<BatteryReading>) = BatteryRollup.shown(BatteryRollup.build(rs, zone, steps = true), zone)
    private fun List<BatteryDay>.on(d: Int) = first { it.date == start.plusDays(d.toLong()).toString() }
    /** The average of the [n] days up to day [last]. */
    private fun List<BatteryDay>.perDay(last: Int, n: Int = 30) = BatteryRollup.perDay(this, start.plusDays(last + 1L - n), start.plusDays(last.toLong()))

    /** [rs] as the app reads: every six hours the level of the last one. */
    private fun read(rs: List<BatteryReading>) = rs.zipWithNext().flatMap { (a, b) -> (a.atMs until b.atMs step 6 * hour).map { BatteryReading(it, a.percent) } } + rs.last()

    /** A level that falls [use] points a day, read every six hours; [charge] to full at those days. Real points, as the watch rounds them. */
    private fun real(use: Double, days: Int, from: Double, charge: Set<Int>, step: (Double) -> Int): List<BatteryReading> {
        var level = from
        return (0 until days * 4).map { i ->
            if (i > 0) level -= use / 4
            if (i % 4 == 0 && i / 4 in charge) level = 100.0
            r(i / 4.0, BatteryScale.percent(step(level).coerceIn(1, 6)))
        }
    }

    /** Where the watch's steps have their edges is not known: whole steps, or rounded (then High is half a step). */
    private val edges = listOf<Pair<String, (Double) -> Int>>("whole" to { l -> kotlin.math.ceil(l / 100 * 6).toInt() }, "rounded" to { l -> Math.round(l / 100 * 6).toInt() })

    @Test fun upAStepAtNoonAndDownAgainHasNoAverage() {
        for (down in listOf(1.0, 0.75)) {
            val all = days(listOf(r(0.0, 67)) + (0..59).flatMap { listOf(r(it + 0.5, 83), r(it + down, 67)) })
            for (n in listOf(7, 30, 60)) assertNull("down at $down over $n days", all.perDay(59, n))
            assertTrue("each rise is a charge", (0..59).all { all.on(it).charged })
        }
    }

    /** Charged to full on the cable every few days, read every six hours. */
    @Test fun regularTopUpsAreRightOrHaveNoAverage() {
        for ((use, every) in listOf(4.0 to 7, 5.0 to 3, 6.0 to 2, 8.0 to 1, 16.0 to 1, 16.0 to 3)) for ((name, step) in edges) {
            val all = days((0 until 240).map { i -> r(i / 4.0, BatteryScale.percent(step(100 - use * ((i % (every * 4)) / 4.0)).coerceIn(1, 6))) })
            for (n in listOf(7, 30, 60)) all.perDay(59, n).let { assertTrue("$use% every $every days, $name, $n days: $it", it == null || it in use * 0.9..use * 1.1) }
        }
    }

    @Test fun aRealUseWithChargesIsAboutRight() {
        for (use in listOf(1.0, 1.5, 2.0, 6.0)) for (from in listOf(98.0, 91.0, 85.0)) for ((name, step) in edges) {
            val all = days(real(use, 60, from, if (use > 3) setOf(12, 25, 38, 51) else setOf(40), step))
            for (n in listOf(7, 30, 60)) all.perDay(59, n).let { assertTrue("$use from $from, $name, $n days: $it", it == null || it in use * 0.9..use * 1.1) }
            if (use >= 1.5) assertTrue("$use from $from, $name: something to say after two months", all.perDay(59, 60) != null)
        }
    }

    /** The shape of a real watch with the heart rate sensor always on (made-up times): the hours at each level, one after the other. */
    @Test fun aWatchAsItIsWorn() {
        var at = 0.0
        val rs = listOf(100 to 8.0, 83 to 24.0, 67 to 27.0, 50 to 25.0, 33 to 14.0, 50 to 1 / 6.0, 67 to 0.6, 50 to 19.0, 33 to 33.0, 100 to 2.0).flatMap { (p, h) ->
            (0 until maxOf(1, (h * 4).toInt())).map { r((at + it / 4.0) / 24, p) }.also { at += h }
        }
        val all = days(rs)
        // Four whole steps in the 95 hours they took: 17 a day. The 47 hours of steps cut short by a charge change little.
        all.perDay(6)!!.let { assertTrue("$it", it in 15.5..17.5) }
        assertEquals("two charges", 2, all.count { it.charged })
    }

    @Test fun severalFlatWeeksHaveNoAverage() {
        fun flat(n: Int, p: Int = 83) = days((0..n * 4).map { r(it / 4.0, p) })
        // A little charge every day keeps a step as well as no use does.
        for (n in listOf(10, 28)) for (p in listOf(83, 100)) assertNull("$n days at $p", flat(n, p).perDay(n))
    }

    /** Charged to High again and again within High, then a step after three weeks: it says nothing. */
    @Test fun aLongFirstStepCountsNowhere() {
        val all = days((0..80).map { r(it / 4.0, 100) } + (81..100).map { r(it / 4.0, 83) })
        assertEquals(0.0, all.sumOf { it.drain }, 0.0)
        assertNull(all.perDay(25))
    }

    @Test fun flatTimeCountsOnceItIsLongerThanAStep() {
        // Two steps of 3 days (the first counts nowhere), then 3 flat ones and a charge: still 16 in 3 days.
        val rs = read(listOf(r(0.0, 100), r(3.0, 83), r(6.0, 67))) + (1..12).map { r(6 + it * 0.25, 67) }
        assertEquals(16 / 3.0, days(rs + r(9.1, 83)).perDay(9)!!, 0.01)
        // 5 flat ones: more may be hidden than was counted.
        assertNull(days(rs + (13..20).map { r(6 + it * 0.25, 67) } + r(11.1, 83)).perDay(11))
        // 15 flat ones: charged within the step or hardly used, which is not known. Also with many steps before.
        fun held(steps: Int, n: Int) = read((0..steps).map { r(it * 1.5, 100 - it * 17) }) + (1..n * 4).map { r(steps * 1.5 + it * 0.25, 100 - steps * 17) }
        for (n in listOf(5, 15, 26)) assertNull("$n days", days(held(3, n)).perDay(n + 4))
        assertEquals(17 / 1.5, days(held(4, 1)).perDay(6)!!, 0.4)
    }

    @Test fun partOfAFirstAndLastDay() {
        // First read at 18:00 inside a step that ends six hours later: what it took is not known, so it counts nowhere.
        val all = days(read(listOf(r(0.75, 83), r(1.0, 67), r(5.0, 50), r(9.0, 33), r(9.4, 33))))
        assertEquals(0L, all.on(0).measuredMs)
        assertEquals(34 / 8.0, all.perDay(9)!!, 0.05)
        assertEquals(9L, all.on(9).flatMs / hour)
        // Two steps at once: when the first of them ended is not known.
        assertEquals(0.0, days(read(listOf(r(0.75, 83), r(4.0, 50)))).sumOf { it.drain }, 0.0)
    }

    /** The day card: over the hours of the step only, and a day without one is no day without use. */
    @Test fun aDaySaysOnlyWhatIsKnown() {
        val all = days(read(listOf(r(0.0, 83), r(1.0, 67), r(4.5, 50), r(6.9, 50))))
        fun use(d: Int) = BatteryDayUse.of(start.plusDays(d.toLong()), all.firstOrNull { it.date == start.plusDays(d.toLong()).toString() }, DayUse(), emptyMap(), t0 + 8 * day, zone)
        use(4).let { assertEquals(12 * 60, it.measuredMin); assertFalse(it.whole); assertTrue(it.used!! > 0) }
        use(5).let { assertNull(it.used); assertEquals(24 * 60, it.measuredMin) }
        use(0).let { assertNull(it.used); assertEquals(0, it.measuredMin) }
    }

    /** Real 6% a day without readings for some days: seen late, or charged in between, it is never far off. */
    @Test fun aGapStartsOver() {
        for (gap in listOf(2, 3, 7)) for (at in 0..12) for (charge in listOf(false, true)) for ((name, step) in edges) {
            val from = 13.0 + at / 4.0
            var level = 96.0
            val rs = (0 until 160).mapNotNull { i ->
                val t = i / 4.0
                if (i > 0) level -= 1.5
                if (t == 12.0 || (charge && t == from + gap / 2.0) || level < 15) level = 100.0
                if (t > from && t < from + gap) null else r(t, BatteryScale.percent(step(level).coerceIn(1, 6)))
            }
            val all = days(rs)
            for (n in listOf(7, 14, 30)) for (last in listOf(24, 39)) all.perDay(last, n)?.let { assertTrue("$gap days at $from, charge $charge, $name, $n days: $it", it in 5.0..7.0) }
            assertTrue("something to say", all.perDay(39, 30) != null)
        }
        // The step seen late is no start: only what fell after the next one counts.
        val late = days(read(listOf(r(0.0, 100), r(0.5, 100))) + read(listOf(r(3.0, 83), r(4.0, 67), r(6.8, 50), r(7.0, 50))))
        assertEquals(17.0, late.sumOf { it.drain }, 0.01)
        assertEquals(0L, (1..3).sumOf { d -> late.firstOrNull { it.date == start.plusDays(d.toLong()).toString() }?.measuredMs ?: 0L })
        // A night of 12 hours and the reads around it are no gap.
        val night = days(listOf(r(0.0, 100), r(0.4, 83), r(0.95, 67), r(1.45, 50)))
        assertEquals(33.0, night.sumOf { it.drain }, 0.01)
    }

    /** CHG with the same level before and after: the step it is in counts nowhere, and nothing says the level rose. */
    @Test fun aChargeWithinAStepStartsOver() {
        val before = read(listOf(r(0.0, 100), r(1.0, 83), r(2.0, 67), r(2.5, 67)))
        val after = read(listOf(r(2.6, 67), r(4.0, 50), r(5.0, 33), r(5.2, 33)))
        fun fold(s: BatteryDays, rs: List<BatteryReading>) = rs.fold(s) { a, x -> BatteryRollup.step(a, x, zone).days }
        val open = fold(BatteryDays(steps = true), before)
        val charged = (0..4).fold(open) { a, i -> BatteryRollup.charging(a, r(2.52 + i * 0.01, 1).atMs, zone) }
        val all = BatteryRollup.shown(fold(charged, after), zone)
        assertEquals("83 to 67 and 50 to 33", 33.0, all.sumOf { it.drain }, 0.01)
        assertEquals("without CHG the long step counted", 50.0, BatteryRollup.shown(fold(open, after), zone).sumOf { it.drain }, 0.01)
        assertTrue(all.none { it.charged || it.rises != null })
        // Said again within half an hour nothing is stored again; before any reading, or by another kind of watch, never.
        assertTrue(BatteryRollup.charging(charged, r(2.565, 1).atMs, zone) === charged)
        assertEquals(BatteryDays(steps = true), BatteryRollup.charging(BatteryDays(steps = true), t0, zone))
        // A higher level after it is one rise, from the last reading before.
        val up = fold(charged, listOf(r(2.6, 83), r(2.62, 100)))
        assertEquals(listOf(BatteryRise(4, 6, r(2.5, 1).atMs, r(2.62, 1).atMs)), up.days.flatMap { it.rises.orEmpty() })
    }

    /** Days of an earlier version from before the kept readings: a charge ends the stretch also when the day ends as it began. */
    @Test fun anOlderDayWithAChargeStartsOver() {
        fun old(charged: Boolean) = listOf(100, 83, 67, 67, 50, 33).mapIndexed { i, p ->
            BatteryDay(start.plusDays(i.toLong()).toString(), p, p, p, p, 5, charged = charged && i == 3)
        }.let { BatteryDays(it, lastMs = t0 + 6 * day - 1) }
        assertEquals("83 to 67, 67 to 50 and 50 to 33", 50.0, BatteryRollup.inSteps(old(false), emptyList(), zone).days.sumOf { it.drain }, 0.1)
        val now = BatteryRollup.inSteps(old(true), emptyList(), zone)
        assertEquals("67 to 50 is after the charge", 33.0, now.days.sumOf { it.drain }, 0.1)
        assertEquals(listOf(false, false, false, true, false, false), now.days.map { it.charged })
        // A week without readings in between.
        val gap = old(false).let { o -> o.copy(days = o.days.map { d -> if (d.date >= "2026-11-04") d.copy(date = LocalDate.parse(d.date).plusDays(7).toString()) else d }, lastMs = t0 + 13 * day - 1) }
        assertEquals(33.0, BatteryRollup.inSteps(gap, emptyList(), zone).days.sumOf { it.drain }, 0.1)
    }

    /** A change that hidden use could explain is not said. */
    @Test fun aChangeThatMayBeHiddenIsNotSaid() {
        fun k(low: Double, high: Double) = BatteryRollup.Known(low, high)
        assertEquals(BatteryDirection.UP, k(6.0, 6.0).against(k(4.0, 4.0)))
        assertNull(k(6.0, 6.0).against(k(4.5, 5.3)))
        assertNull(k(4.5, 5.3).against(k(6.0, 6.0)))
        assertEquals(BatteryDirection.SAME, k(5.0, 5.2).against(k(5.0, 5.0)))
    }

    @Test fun stepByStepIsTheSameAsAtOnce() {
        val rs = real(2.0, 60, 91.0, setOf(20, 45), edges[0].second)
        val s = rs.fold(BatteryDays(steps = true)) { a, x -> BatteryRollup.step(a, x, zone).days }
        assertEquals(BatteryRollup.build(rs, zone, steps = true), s)
    }

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    /** What an earlier version kept (a first part of a step as a whole one) is worked out again, also from before the kept readings; the levels stay. */
    @Test fun keptDaysOfAnEarlierVersionAreWorkedOutAgain() {
        val store = BatteryDaysStore(WatchStore(Mem())) { zone }
        val rs = listOf(r(0.0, 67)) + (0..59).flatMap { listOf(r(it + 0.5, 83), r(it + 0.9, 67)) }
        rs.fold(emptyList<BatteryReading>()) { _, x -> store.add("w", x, listOf(x)); emptyList() }
        val old = store.days("w")
        assertTrue("as it was: ${old.perDay(59)}", old.perDay(59)!! > 30)
        val kept = rs.filter { it.atMs > t0 + 30 * day }
        val now = store.daysOrBackfill("w", kept, steps = true)
        assertEquals(0.0, now.sumOf { it.drain }, 0.0)
        assertNull(now.perDay(59)); assertNull(now.perDay(29))
        assertEquals("charged stays known", old.map { it.charged }, now.map { it.charged })
        fun levels(l: List<BatteryDay>) = l.map { listOf(it.date, it.first, it.last, it.min, it.max, it.readings) }
        assertEquals(levels(old), levels(now))
        // The next reading keeps them so.
        store.add("w", r(60.5, 50), kept + r(60.5, 50), steps = true)
        assertTrue(store.load("w")!!.steps)
        assertEquals(61, store.days("w").size)
    }
}
