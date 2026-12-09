package io.github.excusemi.pulsesquared.battery

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import org.avmedia.gshockapi.io.WatchDataTap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The watch's temperature: read from a `0x28`, kept per watch, drawn over 24 hours, 7 or 30 days. */
class WatchTemperatureTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val day = TemperatureHistoryStore.DAY_MS
    private val minute = 60_000L
    private val now = 100 * day

    private fun frame(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    @Test fun theTemperatureIsByteTwoSignedInCelsius() {
        // As the watch sends them: battery step 5, 31 °C on the wrist; 22 °C on a table; 16 °C outdoors.
        assertEquals(31, WatchTemperatureFrame.celsius(frame(0x28, 0x05, 0x1F, 0x00, 0x00, 0xFA, 0x00, 0x00, 0x00, 0x00)))
        assertEquals(22, WatchTemperatureFrame.celsius(frame(0x28, 0x04, 0x16, 0x00, 0x00, 0xFA, 0x00, 0x00, 0x04, 0x00)))
        assertEquals(16, WatchTemperatureFrame.celsius(frame(0x28, 0x06, 0x10)))
        // Below zero: a signed byte.
        assertEquals(-5, WatchTemperatureFrame.celsius(frame(0x28, 0x03, 0xFB, 0x00)))
    }

    @Test fun anotherCodeAShortFrameOrAnImpossibleValueIsNone() {
        assertNull(WatchTemperatureFrame.celsius(null))
        assertNull(WatchTemperatureFrame.celsius(frame(0x28, 0x05)))
        assertNull(WatchTemperatureFrame.celsius(frame(0x3D, 0x30, 0x1F)))
        assertNull(WatchTemperatureFrame.celsius(frame(0x28, 0x05, 0x64)))
        assertNull(WatchTemperatureFrame.celsius(frame(0x28, 0x05, 0xC0)))
    }

    @Test fun onlyTheReadsOfA0x28CountAsTemperatures() {
        val raw = frame(0x28, 0x05, 0x1F, 0x00, 0x00, 0xFA, 0x00, 0x00, 0x00, 0x00)
        assertNotNull(WatchTemperature.conditionFrame(WatchDataTap.Read("condition", raw, null)))
        assertNotNull(WatchTemperature.conditionFrame(WatchDataTap.Read("notice", raw, null, code = 0x28)))
        assertNotNull(WatchTemperature.conditionFrame(WatchDataTap.Read("setting", raw, null, code = 0x28)))
        assertNull(WatchTemperature.conditionFrame(WatchDataTap.Read("setting", frame(0x13, 0x05, 0x1F), null, code = 0x13)))
        assertNull(WatchTemperature.conditionFrame(WatchDataTap.Read("lifelog", raw, null)))
    }

    @Test fun oneReadingPerQuarterHourPerWatch() {
        val store = TemperatureHistoryStore(WatchStore(Mem()))
        assertTrue(store.add("a", 30, now))
        assertFalse(store.add("a", 31, now + 5 * minute))
        assertTrue(store.add("a", 31, now + 15 * minute))
        assertTrue(store.add("b", 20, now + 5 * minute))
        assertEquals(listOf(TemperatureReading(now, 30), TemperatureReading(now + 15 * minute, 31)), store.readings("a"))
        assertEquals(listOf(TemperatureReading(now + 5 * minute, 20)), store.readings("b"))
        assertFalse(store.add("", 20, now))
        assertFalse(store.add("a", 120, now + day))
    }

    @Test fun readingsOlderThanTheBatteryHistoryAreDropped() {
        val store = TemperatureHistoryStore(WatchStore(Mem()))
        store.add("a", 25, now - 31 * day)
        store.add("a", 26, now - 2 * day)
        store.add("a", 27, now)
        assertEquals(listOf(26, 27), store.readings("a").map { it.celsius })
    }

    private val utc = java.time.ZoneOffset.UTC

    @Test fun theWeekAveragesEachHourAndKeepsTheLowestAndHighest() {
        val rs = listOf(
            TemperatureReading(now - 8 * day, 10),
            TemperatureReading(now - 7 * day + 10 * minute, 12),
            TemperatureReading(now - 3 * day, 18),
            TemperatureReading(now - 3 * day + 20 * minute, 22),
            TemperatureReading(now - 30 * minute, 33),
        )
        val c = TemperatureChart.of(rs, now, fahrenheit = false, TemperatureRange.WEEK, utc)!!
        assertEquals(7 * 24, c.slots)
        assertFalse(c.since)
        // The reading of 8 days ago is outside the week.
        assertEquals(TemperatureReading(now - 7 * day + 10 * minute, 12), c.low)
        assertEquals(33, c.high.celsius)
        assertEquals(listOf(12f, 20f, 33f), c.values.filterNotNull())
        assertEquals(33f, c.values.last())
    }

    @Test fun lessDataThanTheRangeStartsAtTheFirstReading() {
        // Readings since this morning only: 24 hours and 7 days start at the first one, not a sliver at the right.
        val rs = (0 until 12).map { TemperatureReading(now - 6 * 60 * minute + it * 30 * minute, 30 + it % 3) }
        val dayChart = TemperatureChart.of(rs, now, false, TemperatureRange.DAY, utc)!!
        assertTrue(dayChart.since)
        assertEquals(6 * 4 + 1, dayChart.slots)
        assertEquals(rs.first().atMs, dayChart.firstMs)
        assertEquals(rs.size, dayChart.values.count { it != null })
        val week = TemperatureChart.of(rs, now, false, TemperatureRange.WEEK, utc)!!
        assertTrue(week.since)
        assertEquals(7, week.slots)
        val month = TemperatureChart.of(rs, now, false, TemperatureRange.MONTH, utc)!!
        assertTrue(month.since)
        // Yesterday evening up to now, midnight: two days.
        assertEquals(2, month.slots)
        // Hours on the x-axis while the chart spans a few hours.
        assertTrue(dayChart.labels(utc, java.util.Locale.ENGLISH).filterNotNull().all { it.endsWith("h") })
    }

    @Test fun theMonthHasEachDaysLowHighAndAverage() {
        val rs = (0 until 40).flatMap { d -> listOf(TemperatureReading(now - d * day - 2 * 60 * minute, 20), TemperatureReading(now - d * day - 60 * minute, 30)) }
        // At noon: today has its two readings too.
        val c = TemperatureChart.of(rs.map { it.copy(atMs = it.atMs + day / 2) }, now + day / 2, false, TemperatureRange.MONTH, utc)!!
        assertEquals(30, c.slots)
        assertFalse(c.since)
        assertEquals(25f, c.values.last())
        assertEquals(20f, c.lows.last())
        assertEquals(30f, c.highs.last())
        assertTrue(c.labels(utc, java.util.Locale.ENGLISH).filterNotNull().size in 5..7)
    }

    @Test fun lowestAndHighestFollowTheRange() {
        val rs = listOf(TemperatureReading(now - 10 * day, 5), TemperatureReading(now - 3 * day, 40), TemperatureReading(now - 60 * minute, 30), TemperatureReading(now - 30 * minute, 31))
        val d = TemperatureChart.of(rs, now, false, TemperatureRange.DAY, utc)!!
        assertEquals(30 to 31, d.low.celsius to d.high.celsius)
        val w = TemperatureChart.of(rs, now, false, TemperatureRange.WEEK, utc)!!
        assertEquals(30 to 40, w.low.celsius to w.high.celsius)
        val m = TemperatureChart.of(rs, now, false, TemperatureRange.MONTH, utc)!!
        assertEquals(5 to 40, m.low.celsius to m.high.celsius)
    }

    @Test fun fahrenheitForAPhoneThatUsesIt() {
        val rs = listOf(TemperatureReading(now - day, 20), TemperatureReading(now - minute, 30))
        assertEquals(listOf(68f, 86f), TemperatureChart.of(rs, now, fahrenheit = true, TemperatureRange.WEEK)!!.values.filterNotNull())
        assertEquals("86 °F", TemperatureUnits.text(30, true))
        assertEquals("30 °C", TemperatureUnits.text(30, false))
    }

    @Test fun tooFewReadingsAreNoChart() {
        assertNull(TemperatureChart.of(listOf(TemperatureReading(now - day, 20)), now, false))
        assertNull(TemperatureChart.of(listOf(TemperatureReading(now - 9 * day, 20), TemperatureReading(now - 8 * day, 21)), now, false, TemperatureRange.WEEK))
    }
}
