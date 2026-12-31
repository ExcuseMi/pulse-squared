package io.github.excusemi.pulsesquared.battery

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the level of a watch in steps went up: each charge once, at the day it was first seen. */
class BatteryRisesTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun ms(at: String) = LocalDateTime.parse(at).atZone(zone).toInstant().toEpochMilli()
    private fun r(at: String, step: Int) = BatteryReading(ms(at), BatteryScale.percent(step))
    private fun rise(from: Int, to: Int, a: String, b: String) = BatteryRise(from, to, ms(a), ms(b))
    private fun build(vararg rs: BatteryReading) = BatteryRollup.build(rs.toList(), zone, steps = true)
    private fun BatteryDays.rises() = days.filter { it.rises != null }.associate { it.date to it.rises }

    @Test fun oneChargeOfTwoSteps() {
        val s = build(r("2026-11-03T08:00", 4), r("2026-11-03T15:29", 4), r("2026-11-03T15:45", 5), r("2026-11-03T18:03", 6), r("2026-11-03T19:00", 6))
        assertEquals(mapOf("2026-11-03" to listOf(rise(4, 6, "2026-11-03T15:29", "2026-11-03T18:03"))), s.rises())
    }

    @Test fun twoOnOneDay() {
        val s = build(r("2026-11-03T08:00", 3), r("2026-11-03T08:20", 4), r("2026-11-03T14:00", 3), r("2026-11-03T16:00", 5))
        assertEquals(mapOf("2026-11-03" to listOf(rise(3, 4, "2026-11-03T08:00", "2026-11-03T08:20"), rise(3, 5, "2026-11-03T14:00", "2026-11-03T16:00"))), s.rises())
        // Without a fall in between, but hours apart: two as well.
        val apart = build(r("2026-11-03T08:00", 3), r("2026-11-03T08:20", 4), r("2026-11-03T18:00", 4), r("2026-11-03T18:20", 5))
        assertEquals(2, apart.rises().getValue("2026-11-03")!!.size)
    }

    @Test fun overMidnightIsKeptOnceAndBothDaysAreMarked() {
        val s = build(r("2026-11-03T23:30", 3), r("2026-11-03T23:45", 4), r("2026-11-04T00:10", 5), r("2026-11-04T09:00", 5))
        assertEquals(mapOf("2026-11-03" to listOf(rise(3, 5, "2026-11-03T23:30", "2026-11-04T00:10"))), s.rises())
        assertEquals(listOf(true, true), s.days.map { it.charged })
        // First seen after midnight: that day's.
        val late = build(r("2026-11-03T23:50", 3), r("2026-11-04T00:05", 4))
        assertEquals(mapOf("2026-11-04" to listOf(rise(3, 4, "2026-11-03T23:50", "2026-11-04T00:05"))), late.rises())
        assertEquals(listOf(false, true), late.days.map { it.charged })
    }

    @Test fun theFirstReadingEverIsNoRise() {
        assertEquals(emptyMap<String, Any>(), build(r("2026-11-03T08:00", 6)).rises())
        assertFalse(build(r("2026-11-03T08:00", 6)).days.single().charged)
    }

    @Test fun aGapInTheReadingsSaysOnlyWhatIsKnown() {
        val s = build(r("2026-11-03T08:00", 3), r("2026-11-06T09:00", 5))
        assertEquals(mapOf("2026-11-06" to listOf(rise(3, 5, "2026-11-03T08:00", "2026-11-06T09:00"))), s.rises())
    }

    @Test fun theDayTheClockGoesForward() {
        // 02:00 to 03:00 does not exist on 29 March 2026.
        val s = build(r("2026-03-29T01:50", 3), r("2026-03-29T03:05", 4), r("2026-03-29T03:20", 5))
        val one = s.rises().getValue("2026-03-29")!!.single()
        assertEquals(rise(3, 5, "2026-03-29T01:50", "2026-03-29T03:20"), one)
        assertEquals(30, (one.toMs - one.fromMs) / 60_000)
    }

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    @Test fun eachWatchHasItsOwnAndTheyAreKept() {
        val mem = Mem()
        fun store() = BatteryDaysStore(WatchStore(mem)) { zone }
        // Another watch with a higher level in between is no rise of either.
        store().add("a", r("2026-11-03T08:00", 3), emptyList(), steps = true)
        store().add("b", r("2026-11-03T09:00", 6), emptyList(), steps = true)
        store().add("a", r("2026-11-03T10:00", 3), emptyList(), steps = true)
        store().add("b", r("2026-11-03T11:00", 6), emptyList(), steps = true)
        assertTrue((store().days("a") + store().days("b")).all { it.rises == null && !it.charged })
        store().add("a", r("2026-11-03T12:00", 4), emptyList(), steps = true)
        store().add("a", r("2026-11-03T12:15", 5), emptyList(), steps = true)
        assertEquals(listOf(rise(3, 5, "2026-11-03T10:00", "2026-11-03T12:15")), store().days("a").single().rises)
        assertNull(store().days("b").single().rises)
    }

    /** Days of an earlier version: the times from the kept readings, before those only that it was charged. */
    @Test fun olderDaysHaveNoTimes() {
        val rs = arrayOf(r("2026-11-01T08:00", 3), r("2026-11-01T09:00", 6), r("2026-11-05T09:00", 5), r("2026-11-09T09:00", 4), r("2026-11-09T10:00", 5))
        val old = BatteryRollup.build(rs.toList(), zone)
        val now = BatteryRollup.inSteps(old, rs.filter { it.atMs >= ms("2026-11-05T00:00") }, zone)
        assertEquals(mapOf("2026-11-09" to listOf(rise(4, 5, "2026-11-09T09:00", "2026-11-09T10:00"))), now.rises())
        assertTrue(now.days.first { it.date == "2026-11-01" }.charged)
    }
}
