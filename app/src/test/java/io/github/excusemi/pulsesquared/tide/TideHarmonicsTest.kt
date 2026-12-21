package io.github.excusemi.pulsesquared.tide

import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.abs
import org.avmedia.gshockapi.io.TideStations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The harmonic prediction against published tide times for Oostende (tide-forecast, 28 and 29 Nov 2026, CET):
 * low 22:40, high 04:25, low 11:01, high 16:57, range about 4.1 m. Another source (Meteoconsult) gives 04:10, 10:50
 * and 16:41 for the same day, so the sources themselves differ by about 15 minutes.
 */
class TideHarmonicsTest {
    private val oostende = TideStations.ALL.first { it.name == "Oostende" }
    private val cet = ZoneOffset.ofHours(1)
    private fun at(d: Int, h: Int, m: Int) = ZonedDateTime.of(2026, 11, d, h, m, 0, 0, cet).toEpochSecond()

    private val extremes = TideCurve.extremes(TideHarmonics.levels(oostende, at(28, 18, 0), at(29, 20, 0)))

    private fun near(atSec: Long, high: Boolean, minutes: Int) {
        val e = extremes.filter { it.high == high }.minByOrNull { abs(it.atSec - atSec) }!!
        val off = (e.atSec - atSec) / 60
        assertTrue("${if (high) "high" else "low"} off by $off min", abs(off) <= minutes)
    }

    @Test fun oostendeTimesMatchThePublishedTable() {
        near(at(28, 22, 40), high = false, minutes = 25)
        near(at(29, 4, 25), high = true, minutes = 15)
        near(at(29, 11, 1), high = false, minutes = 25)
        near(at(29, 16, 57), high = true, minutes = 15)
        assertEquals("two highs and two lows", 4, extremes.size)
    }

    @Test fun oostendeRangeIsAboutFourMetres() {
        val hi = extremes.filter { it.high }.maxOf { it.m }
        val lo = extremes.filter { !it.high }.minOf { it.m }
        assertEquals(4.1, hi - lo, 0.35)
        assertTrue("high water above mean sea level by about 2 m", hi in 1.8..2.6)
    }

    @Test fun everyWatchConstituentIsKnown() {
        org.avmedia.gshockapi.io.TideConstituents.ORDER.forEach { assertTrue(it, TideHarmonics.knows(it)) }
    }

    private fun data(place: Place) = TideData(place, MarineReport(place.lat, place.lon + 0.2, 3600, null, null, null, null,
        listOf(Level(0, 0.1), Level(3600, 0.2), Level(7200, 0.1))), 16.0, 0)

    @Test fun aStationWithinFiftyKilometresGivesTheSeaLevel() {
        val now = at(29, 4, 25)
        val (d, from) = TideSeaLevel.apply(data(Place("Beach", 51.20, 2.84)), TideStations.ALL, now)
        assertEquals("Oostende", (from as LevelFrom.Station).name)
        assertTrue(from.km in 5.0..13.0)
        assertTrue("a curve from a day back to two days ahead", d.report.levels.size > 400)
        assertEquals(TideHarmonics.levelM(oostende, now), d.report.currentM!!, 1e-9)
        assertTrue("near high water", TideCurve.levelAt(d.report.levels, now)!! > 1.8)
    }

    @Test fun withoutAStationTheMarineCurveStays() {
        val d0 = data(TideFixtures.BIARRITZ)
        val (d, from) = TideSeaLevel.apply(d0, TideStations.ALL, at(29, 4, 25))
        assertEquals(LevelFrom.OpenSea, from)
        assertEquals(d0, d)
    }
}
