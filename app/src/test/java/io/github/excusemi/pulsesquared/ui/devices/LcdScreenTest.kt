package io.github.excusemi.pulsesquared.ui.devices

import io.github.excusemi.pulsesquared.tide.Level
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The dot matrix screens: what goes where from the time and the data, and that nothing runs off the 144 x 91 dots. */
class LcdScreenTest {
    /** 30 June 2026, 22:58:50: the guide's "P 10:58", "6/30 TUE". */
    private val evening = LcdTime.of(LocalDateTime.of(2026, 6, 30, 22, 58, 50), twentyFour = false)
    private val morning24 = LcdTime.of(LocalDateTime.of(2026, 6, 30, 9, 5, 7), twentyFour = true)
    private val none = LcdInfo()

    @Test fun nothingRunsOffTheScreen() {
        for (layout in LcdLayout.entries) for (t in listOf(evening, morning24, LcdTime.Sample)) for (info in listOf(LcdInfo.Sample, none, LcdInfo.Sample.copy(dayFirst = true, battery = 10))) {
            assertEquals("$layout $t", 0, LcdScreens.full(layout, t, info).dropped)
            LcdScreens.seconds(layout, t)?.let { assertEquals(0, it.dropped) }
            assertEquals(0, LcdScreens.time(t).dropped)
        }
    }

    @Test fun eachFamilyHasItsFace() {
        assertEquals(LcdLayout.TIDE, LcdLayout.of("GBX-H5600"))
        assertEquals(LcdLayout.TIDE, LcdLayout.of(null))
        listOf("DW-H5600", "DW-GH5600", "GM-H5600").forEach { assertEquals(it, LcdLayout.PLAIN, LcdLayout.of(it)) }
        // Only the plain face shows seconds.
        assertNull(LcdScreens.seconds(LcdLayout.TIDE, evening))
        val s = LcdScreens.seconds(LcdLayout.PLAIN, evening)!!
        assertTrue(s.lit() > 0)
        assertEquals(s.lit(), s.litIn(110, 70, 143, 90))
    }

    @Test fun thePMarkShowsAfterNoonInTheTwelveHourClock() {
        assertTrue(evening.pm)
        val am = evening.copy(pm = false)
        assertTrue(LcdScreens.full(LcdLayout.TIDE, evening, none).litIn(2, 55, 7, 61) > 0)
        assertEquals(0, LcdScreens.full(LcdLayout.TIDE, am, none).litIn(2, 55, 7, 61))
        assertTrue(LcdScreens.time(evening).litIn(0, 0, 7, 23) > 0)
        assertEquals(0, LcdScreens.time(am).litIn(0, 0, 7, 23))
        assertTrue(LcdScreens.full(LcdLayout.PLAIN, evening, none).litIn(2, 34, 7, 40) > 0)
        assertEquals(0, LcdScreens.full(LcdLayout.PLAIN, am, none).litIn(2, 34, 7, 40))
    }

    @Test fun weekdayInThreeLetters() {
        assertEquals("TUE", evening.weekday3)
        assertEquals("SAT", LcdTime.Sample.weekday3)
    }

    @Test fun batteryGaugeHasTheWatchsSixLevels() {
        // The H5600's steps as kept: HIGH 100, 4 bars 83 .. 1 bar 33, LOW 17, CHG 0 (shown as LOW).
        assertEquals(listOf(0, 0, 1, 2, 3, 4, 5, 5), listOf(null, 100, 83, 67, 50, 33, 17, 0).map { LcdScreens.batteryLevel(it) })
        // A battery never read is the empty frame, not HIGH.
        assertEquals(LcdFont.BAT, LcdScreens.batteryMark(null))
        assertEquals(LcdFont.BATTERY[0], LcdScreens.batteryMark(100))
    }

    @Test fun sunTimesAsTheTopRowWritesThem() {
        assertEquals(" 8:30" to true, LcdScreens.sunText(LocalTime.of(20, 30), twelveHour = true))
        assertEquals(" 5:28" to false, LcdScreens.sunText(LocalTime.of(5, 28), twelveHour = true))
        assertEquals("12:05" to true, LcdScreens.sunText(LocalTime.of(12, 5), twelveHour = true))
        assertEquals("20:30" to false, LcdScreens.sunText(LocalTime.of(20, 30), twelveHour = false))
        // No place: the icons only.
        val icons = LcdScreens.full(LcdLayout.TIDE, evening, none).litIn(0, 0, 143, 12)
        assertTrue(LcdScreens.full(LcdLayout.TIDE, evening, LcdInfo.Sample).litIn(0, 0, 143, 12) > icons)
    }

    @Test fun dateOrderFollowsThePhone() {
        // Month first: " 6/30", its first slot blank; day first: "30/ 6".
        assertEquals(0, LcdScreens.full(LcdLayout.TIDE, evening, none).litIn(80, 48, 89, 62))
        assertTrue(LcdScreens.full(LcdLayout.TIDE, evening, none.copy(dayFirst = true)).litIn(80, 48, 89, 62) > 0)
    }

    @Test fun tideGraphWithNowMarkerAndEmptyWithoutData() {
        val band = { f: DotFrame -> f.litIn(0, LcdScreens.GRAPH_TOP, 143, LcdScreens.GRAPH_BOTTOM) }
        assertEquals(0, band(LcdScreens.full(LcdLayout.TIDE, evening, none)))
        val t = evening.copy(epochSec = 1_000_000L)
        val f = LcdScreens.full(LcdLayout.TIDE, t, none.copy(tide = LcdInfo.sampleTide(t.epochSec, highHoursAgo = 0.0)))
        assertTrue(band(f) > 300)
        // High water now: the marker runs from the top of the graph to its bottom, solid.
        (LcdScreens.GRAPH_TOP..LcdScreens.GRAPH_BOTTOM).forEach { y -> assertTrue("now at $y", f[LcdScreens.GRAPH_NOW, y]) }
        // Six hours on (36 columns) the water is low: only the lowest rows.
        assertEquals(0, f.litIn(LcdScreens.GRAPH_NOW + 37, LcdScreens.GRAPH_TOP, LcdScreens.GRAPH_NOW + 37, 37))
    }

    @Test fun tideWindowIsScaledToItsOwnLowAndHigh() {
        val now = 100L * 86_400L + 1800L
        val levels = (-20..20).map { h -> Level(now - 1800L + h * 3600L, 1.0 + h % 4) }
        val w = LcdTide.window(levels, now)!!
        assertEquals(28, w.levels.size)
        assertEquals(0f, w.levels.min(), 1e-6f)
        assertEquals(1f, w.levels.max(), 1e-6f)
        assertEquals(now - 1800L - 13 * 3600L, w.startSec)
        // An old curve does not reach today.
        assertNull(LcdTide.window(levels, now + 20 * 3600L))
    }

    @Test fun sunriseAndSunsetFromTheSunsHeight() {
        val ams = ZoneId.of("Europe/Amsterdam")
        val (rise, set) = LcdSun.times(LocalDate.of(2026, 6, 21), 52.37, 4.90, ams)!!
        assertTrue("$rise", kotlin.math.abs(rise.toSecondOfDay() - LocalTime.of(5, 18).toSecondOfDay()) <= 5 * 60)
        assertTrue("$set", kotlin.math.abs(set.toSecondOfDay() - LocalTime.of(22, 6).toSecondOfDay()) <= 5 * 60)
        // Midsummer on Svalbard: the sun never sets.
        assertNull(LcdSun.times(LocalDate.of(2026, 6, 21), 78.2, 15.6, ZoneId.of("Arctic/Longyearbyen")))
        assertNotNull(LcdSun.times(LocalDate.of(2026, 12, 21), 52.37, 4.90, ams))
    }

    @Test fun twelveHourClockLeavesTheLeadingDigitBlank() {
        val nine = LcdTime.of(LocalDateTime.of(2026, 6, 30, 21, 5, 0), twentyFour = false)
        // The first hour digit (right edge 15) is empty; only the P mark is left of x 16.
        assertEquals(LcdScreens.full(LcdLayout.TIDE, nine, none).litIn(0, 47, 15, 72), LcdScreens.full(LcdLayout.TIDE, nine, none).litIn(2, 55, 7, 61))
    }
}
