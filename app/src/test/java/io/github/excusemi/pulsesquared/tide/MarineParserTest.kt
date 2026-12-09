package io.github.excusemi.pulsesquared.tide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The recorded Open-Meteo answers parse into the page's numbers; high and low water come out of the hourly curve. */
class MarineParserTest {
    private val biarritz = requireNotNull(MarineParser.parse(TideFixtures.text("biarritz_marine.json"), TideFixtures.text("biarritz_wind.json")))

    @Test fun theCoastalAnswerHasTheSeaPointWavesSwellWindAndCurve() {
        assertEquals(43.54, biarritz.seaLat, 0.01)
        assertEquals(-1.54, biarritz.seaLon, 0.01)
        assertEquals(3600, biarritz.utcOffsetSeconds)
        assertEquals(72, biarritz.levels.size)
        assertEquals(Waves(2.76, 9.65, 296.0), biarritz.waves)
        assertEquals(Waves(2.52, 7.45, 298.0), biarritz.swell)
        assertEquals(Wind(39.7, 227.0, 49.7), biarritz.wind)
        assertTrue(biarritz.hasSea)
    }

    @Test fun theTideNowIsFallingWithTheNextHighAndLowAfterIt() {
        val now = requireNotNull(TideCurve.now(biarritz.levels, TideFixtures.NOW_SEC))
        // 10:45 is just after the 10:00 low: rising towards the 16:00 high.
        assertTrue(now.rising)
        val high = requireNotNull(now.nextHigh)
        val low = requireNotNull(now.nextLow)
        assertEquals("16", TideText.clock(high.atSec, 3600).take(2))
        assertEquals(1.72, high.m, 0.05)
        assertEquals("22", TideText.clock(low.atSec, 3600).take(2))
        assertEquals(-1.96, low.m, 0.05)
    }

    @Test fun highAndLowWaterAlternate() {
        val e = TideCurve.extremes(biarritz.levels)
        assertEquals(11, e.size)
        e.zipWithNext().forEach { (a, b) -> assertTrue("two ${if (a.high) "highs" else "lows"} in a row", a.high != b.high) }
    }

    @Test fun theInlandAnswerHasNoSea() {
        val madrid = requireNotNull(MarineParser.parse(TideFixtures.text("madrid_marine.json")))
        assertFalse(madrid.hasSea)
        assertNull(madrid.waves)
    }

    @Test fun aProbeOfTwoPointsGivesTwoReports() {
        val many = MarineParser.parseMany(TideFixtures.text("probe_two.json"))
        assertEquals(2, many.size)
        many.forEach { assertNotNull(it); assertFalse(it!!.hasSea) }
    }

    @Test fun somethingElseIsNoReport() {
        assertNull(MarineParser.parse("<html>502</html>"))
        assertNull(MarineParser.parse("{\"error\":true,\"reason\":\"bad\"}"))
    }
}
