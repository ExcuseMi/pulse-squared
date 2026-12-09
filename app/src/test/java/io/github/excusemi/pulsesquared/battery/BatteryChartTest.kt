package io.github.excusemi.pulsesquared.battery

import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Battery page's numbers: the way to empty, the chart's slots, what the estimate is based on, the page states. */
class BatteryChartTest {
    private val day = BatteryHistoryStore.DAY_MS
    // 2026-11-27 12:00 UTC.
    private val now = 1_795_780_800_000L
    private fun r(daysAgo: Double, p: Int) = BatteryReading(now - (daysAgo * day).toLong(), p)

    /** An H5600 over two weeks: steps down, a charge a week ago, steps down again. */
    private val steps = listOf(r(13.5, 83), r(12.0, 67), r(9.0, 50), r(7.5, 100), r(6.0, 83), r(3.0, 67), r(0.2, 67))
    private val charging = listOf(r(9.0, 67), r(6.0, 50), r(3.0, 33), r(0.1, 67))

    // The projection

    @Test fun theProjectionEndsAsManyDaysFromNowAsTheEstimateSays() {
        assertEquals(BatteryProjection(now, 67, now + 12 * day), BatteryProjection.of(67, BatteryLife.Days(12), now))
        assertEquals(now + day, BatteryProjection.of(17, BatteryLife.Days(1), now)?.emptyAtMs)
    }

    @Test fun noProjectionWhileChargingOrWithoutADrain() {
        assertNull(BatteryProjection.of(67, BatteryLife.Charging, now))
        assertNull(BatteryProjection.of(83, BatteryLife.MoreThanAWeek, now))
        assertNull("too little data: no estimate", BatteryProjection.of(83, null, now))
        assertNull("no level, no way down", BatteryProjection.of(0, BatteryLife.Days(3), now))
    }

    @Test fun theProjectionFollowsTheEstimatedDrain() {
        val life = BatteryEstimate.life(steps, now)
        assertEquals("33 points in 6 days of falling: 67 % lasts 12 days", BatteryLife.Days(12), life)
        val p = BatteryProjection.of(67, life, now)!!
        assertEquals("Wed 9 Dec", "2026-12-09", java.time.Instant.ofEpochMilli(p.emptyAtMs).atZone(ZoneOffset.UTC).toLocalDate().toString())
        assertEquals(BatteryLife.Charging, BatteryEstimate.life(charging, now))
    }

    // The chart

    @Test fun theLevelIsHeldBetweenReadingsAndEndsNow() {
        val c = BatteryChart.of(steps, now, 14)!!
        assertEquals(BatteryChart.SLOTS, c.slots)
        assertEquals(BatteryChart.SLOTS - 1, c.nowSlot)
        assertEquals(now - 14 * day, c.startMs)
        assertEquals(now, c.endMs)
        assertNull("before the first reading", c.level.first())
        assertEquals(67f, c.level.last())
        assertEquals("only the levels the watch reported: steps, no slopes", setOf(50f, 67f, 83f, 100f), c.level.filterNotNull().toSet())
        assertTrue("no projection asked", c.projection.all { it == null })
        val at = { daysAgo: Double -> c.level[((14 - daysAgo) / 14 * (c.slots - 1)).toInt()] }
        assertEquals(50f, at(8.0))
        assertEquals("the charge shows as a rise", 100f, at(7.0))
        assertEquals(83f, at(5.0))
    }

    @Test fun theReadingBeforeTheWindowSaysWhereItStarts() {
        val c = BatteryChart.of(steps, now, 7)!!
        assertEquals("the charge to 100 % was read half a day before the week", 100f, c.level.first())
    }

    @Test fun theWayToEmptyRunsFromNowToTheLastSlot() {
        val p = BatteryProjection.of(67, BatteryLife.Days(12), now)!!
        val c = BatteryChart.of(steps, now, 14, p)!!
        assertEquals(now + 12 * day, c.endMs)
        assertEquals("14 of 26 days in", 129, c.nowSlot)
        assertEquals(67f, c.level[c.nowSlot])
        assertNull("nothing is read after now", c.level[c.nowSlot + 1])
        assertNull(c.projection[c.nowSlot - 1])
        assertEquals(67f, c.projection[c.nowSlot])
        assertEquals(0f, c.projection.last())
        val way = c.projection.filterNotNull()
        assertTrue("always down", way.zipWithNext().all { (a, b) -> b < a })
        assertEquals("a straight line: half way is half the level", 33.5f, way[way.size / 2], 0.5f)
    }

    @Test fun tooFewReadingsAreNoChart() {
        assertNull(BatteryChart.of(emptyList(), now, 14))
        assertNull(BatteryChart.of(listOf(r(0.0, 83)), now, 14))
        assertNull("one reading in the window, one before it", BatteryChart.of(listOf(r(20.0, 100), r(1.0, 83)), now, 14))
        assertNotNull(BatteryChart.of(listOf(r(2.0, 100), r(1.0, 83)), now, 14))
        assertNull("a reading that is no level is no reading", BatteryChart.of(listOf(r(2.0, 0), r(1.0, 83)), now, 14))
    }

    @Test fun theDatesUnderTheChartCountFromToday() {
        val c = BatteryChart.of(steps, now, 14, BatteryProjection.of(67, BatteryLife.Days(12), now))!!
        assertEquals(listOf("15 Nov", "21 Nov", "27 Nov", "3 Dec", "9 Dec"), c.dayLabels(ZoneOffset.UTC, Locale.UK).filterNotNull())
        assertEquals(listOf("15 nov", "21 nov", "27 nov", "3 dec", "9 dec"), c.dayLabels(ZoneOffset.UTC, Locale("nl")).filterNotNull())
        val week = BatteryChart.of(steps, now, 7)!!
        assertEquals(listOf("21 Nov", "23 Nov", "25 Nov", "27 Nov"), week.dayLabels(ZoneOffset.UTC, Locale.UK).filterNotNull())
    }

    // What the estimate is based on

    @Test fun theBasisIsTheDaysOfReadingsAndWhetherAChargeWasLeftOut() {
        assertEquals(BatteryBasis(14, true), BatteryEstimate.basis(steps, now))
        assertEquals(BatteryBasis(9, false), BatteryEstimate.basis(listOf(r(9.0, 100), r(6.0, 83), r(3.0, 67)), now))
        assertEquals("older readings are outside the estimate", BatteryBasis(3, false), BatteryEstimate.basis(listOf(r(20.0, 100), r(3.0, 83), r(1.0, 67)), now))
        assertEquals("never less than a day", BatteryBasis(1, false), BatteryEstimate.basis(listOf(r(0.1, 83)), now))
        assertNull(BatteryEstimate.basis(emptyList(), now))
    }

    // The page

    private fun nowOf(rs: List<BatteryReading>) = rs.last().let { BatteryNow("w", it.percent, it.atMs, BatteryEstimate.life(rs, now)) }

    @Test fun aDrainShowsTheChartItsWayToEmptyAndTheBasis() {
        val page = BatteryPage.of(nowOf(steps), steps, now)
        assertNotNull(page.chart)
        assertEquals(now + 12 * day, page.projection?.emptyAtMs)
        assertEquals(BatteryBasis(14, true), page.basis)
    }

    @Test fun chargingShowsTheChartWithoutAWayToEmpty() {
        val page = BatteryPage.of(nowOf(charging), charging, now)
        assertNotNull(page.chart)
        assertEquals("the chart ends now", now, page.chart?.endMs)
        assertNull(page.projection)
        assertNull("no estimate, nothing to base it on", page.basis)
    }

    @Test fun moreThanAWeekShowsTheChartAndTheBasisOnly() {
        val flat = listOf(r(5.0, 83), r(3.0, 83), r(1.0, 83))
        val page = BatteryPage.of(nowOf(flat), flat, now)
        assertNotNull(page.chart)
        assertNull(page.projection)
        assertEquals(BatteryBasis(5, false), page.basis)
    }

    @Test fun tooLittleDataIsTheEmptyState() {
        assertEquals(BatteryPage(null, null, null), BatteryPage.of(null, emptyList(), now))
        val one = listOf(r(0.1, 83))
        assertEquals(BatteryPage(null, null, null), BatteryPage.of(nowOf(one), one, now))
    }
}
