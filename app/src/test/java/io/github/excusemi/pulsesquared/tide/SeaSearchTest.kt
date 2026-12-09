package io.github.excusemi.pulsesquared.tide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** An inland place gets the nearest sea point with its distance; with no sea in reach, a clear problem. */
class SeaSearchTest {
    private val coast = TideFixtures.text("biarritz_marine.json")
    private val land = TideFixtures.text("madrid_marine.json")

    /** A probe answer: every point land, except [seaAt] (index) which answers as a sea cell at ([lat], [lon]). */
    private fun probe(n: Int, seaAt: Int?, lat: Double, lon: Double) = (0 until n).joinToString(",", "[", "]") { i ->
        if (i == seaAt) """{"latitude":$lat,"longitude":$lon,"current":{"time":1,"sea_level_height_msl":0.4,"wave_height":1.1}}"""
        else """{"latitude":40.4,"longitude":-3.7,"current":{"time":1,"sea_level_height_msl":null,"wave_height":null}}"""
    }

    @Test fun anInlandPlaceGetsTheNearestSeaPointAndItsDistance() {
        val asked = mutableListOf<String>()
        val http = HttpGet { url ->
            asked += url
            when {
                url.startsWith(OpenMeteo.MARINE) && url.contains("latitude=40.42&") -> land
                url.contains("latitude=") && url.contains(",") && url.contains("current=sea_level_height_msl,wave_height") ->
                    // The first two rings are land; the third has sea at one point.
                    if (asked.count { it.contains("current=sea_level_height_msl,wave_height") } < 3) probe(12, null, 0.0, 0.0) else probe(12, 3, 43.54, -1.54)
                url.startsWith(OpenMeteo.MARINE) -> coast
                else -> TideFixtures.text("biarritz_wind.json")
            }
        }
        val raw = OpenMeteo(http).fetch(TideFixtures.MADRID)
        val report = requireNotNull(MarineParser.parse(raw.marine, raw.wind))
        assertTrue(report.hasSea)
        assertEquals(SeaPoint.distanceKm(40.42, -3.70, report.seaLat, report.seaLon), raw.distanceKm, 0.01)
        assertTrue("an inland place is far: ${raw.distanceKm}", raw.distanceKm > TideText.INLAND_KM)
        assertTrue(TideText.inland(TideData(TideFixtures.MADRID, report, raw.distanceKm, 0)))
    }

    @Test fun noSeaInReachIsAProblemNotAnEmptyPage() {
        val http = HttpGet { url -> if (url.contains("current=sea_level_height_msl,wave_height")) probe(12, null, 0.0, 0.0) else land }
        try {
            OpenMeteo(http).fetch(TideFixtures.MADRID)
            fail("no sea, no data")
        } catch (p: MarineProblem.NoSeaNearby) {
            assertEquals(400, p.km)
            assertEquals(TideNotice.NoSeaNearby(400), TideText.problem(p, null, 0))
        }
    }

    @Test fun aCoastalPlaceIsNotInland() {
        val http = HttpGet { url -> if (url.startsWith(OpenMeteo.MARINE)) coast else TideFixtures.text("biarritz_wind.json") }
        val raw = OpenMeteo(http).fetch(TideFixtures.BIARRITZ)
        assertTrue(raw.distanceKm < TideText.INLAND_KM)
        assertTrue(raw.wind != null)
    }

    @Test fun windFailingKeepsTheSea() {
        val http = HttpGet { url -> if (url.startsWith(OpenMeteo.MARINE)) coast else throw MarineProblem.SourceDown("HTTP 503") }
        val raw = OpenMeteo(http).fetch(TideFixtures.BIARRITZ)
        assertEquals(null, raw.wind)
    }
}
