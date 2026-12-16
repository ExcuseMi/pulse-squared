package io.github.excusemi.pulsesquared.battery

import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The status of a watch that light keeps charged and its level chart. */
class SolarBatteryTest {
    private val day = BatteryHistoryStore.DAY_MS
    // 2026-11-27 12:00 UTC.
    private val now = 1_795_780_800_000L
    private val today = LocalDate.of(2026, 11, 27)
    private fun r(daysAgo: Double, p: Int) = BatteryReading(now - (daysAgo * day).toLong(), p)
    private fun status(vararg rs: BatteryReading, low: Int = 30) = SolarBattery.status(rs.toList(), now, low)

    @Test fun steadyWhenLightKeepsItUp() {
        // An H5600 swinging a step with the light each day.
        val rs = (0..13).flatMap { listOf(r(it + 0.7, 100), r(it + 0.2, 83)) }
        assertEquals(SolarStatus.STEADY, status(*rs.toTypedArray()))
        assertEquals(SolarStatus.STEADY, status(r(13.0, 70), r(6.0, 68), r(0.1, 66)))
    }

    @Test fun trendingDownOverTwoWeeks() {
        assertEquals(SolarStatus.TRENDING_DOWN, status(r(13.0, 80), r(12.0, 80), r(8.0, 72), r(4.0, 66), r(2.0, 64), r(0.1, 62)))
        assertEquals(SolarStatus.TRENDING_DOWN, status(r(13.0, 100), r(10.0, 100), r(6.0, 83), r(3.0, 83), r(0.5, 83)))
    }

    @Test fun aRiseBackIsNotATrend() {
        assertEquals(SolarStatus.STEADY, status(r(13.0, 80), r(8.0, 72), r(4.0, 60), r(0.1, 80)))
    }

    @Test fun tooShortToTell() {
        assertEquals(SolarStatus.STEADY, status(r(5.0, 90), r(0.1, 50)))
    }

    @Test fun lowAtTheWatchsOwnMark() {
        assertEquals(SolarStatus.LOW, status(r(13.0, 83), r(0.1, 17), low = SolarBattery.lowMark(17)))
        assertEquals(SolarStatus.LOW, status(r(0.1, 25)))
        assertEquals(30, SolarBattery.lowMark(null))
        assertNull(status())
    }

    @Test fun theLevelChartHoldsEachDaysLevel() {
        val rs = listOf(r(20.0, 100), r(10.0, 50), r(9.95, 100), r(0.1, 83))
        val days = BatteryRollup.build(rs, ZoneOffset.UTC).days
        val c = BatteryLevelChart.of(days, today, 30, Locale.ENGLISH)!!
        assertEquals(30, c.level.size)
        assertNull("before the first reading", c.level[0])
        assertEquals(100f, c.level[19])
        assertEquals("held over a day without a reading", 100f, c.level[28])
        assertEquals(83f, c.level[29])
        assertNull(BatteryLevelChart.of(emptyList(), today, 30, Locale.ENGLISH))
    }

    @Test fun theH5600sLevelChartIsInItsOwnSteps() {
        val rs = listOf(r(20.0, 100), r(10.0, 50), r(9.95, 100), r(0.1, 83))
        val c = BatteryLevelChart.of(BatteryRollup.build(rs, ZoneOffset.UTC).days, today, 30, Locale.ENGLISH, steps = true)!!
        assertEquals(6f, c.level[19])
        assertEquals(5f, c.level[29])
    }
}
