package io.github.excusemi.pulsesquared.tide

import java.io.File
import org.avmedia.gshockapi.io.TideStations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The TICON-4 asset: it loads, the eight library stations read back unchanged (same port hash), and lookups stay fast. */
class StationAssetTest {
    private val file = File("src/main/assets/tide/${StationAsset.PATH.substringAfter('/')}")
    private val all = StationAsset.all { file.inputStream() }

    @Test fun theAssetLoadsThousandsOfGauges() {
        assertTrue("${file.length()} bytes", file.length() in 100_000..1_000_000)
        assertTrue("${all.size} stations", all.size > 3000)
        assertTrue(all.all { it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 && it.zoneQuarterHours in -48..56 })
        assertTrue(all.all { TideHarmonics.canPredict(it) && it.constants.keys.all(TideHarmonics::knows) })
        assertEquals("names are unique", all.size, all.map { it.name }.toSet().size)
        assertSame("read once", all, StationAsset.all { error("read again") })
    }

    @Test fun theLibraryStationsMatch() {
        TideStations.ALL.forEach { old ->
            val new = all.single { it.name == old.name }
            assertEquals(old, new)
            assertEquals(TidePorts.hash(old), TidePorts.hash(new))
        }
    }

    @Test fun nearestIsFast() {
        val t0 = System.nanoTime()
        repeat(100) { TidePorts.nearest(51.27 + it * 0.001, 3.03, all) }
        val ms = (System.nanoTime() - t0) / 1e6 / 100
        assertTrue("$ms ms per lookup", ms < 20)
        assertEquals("Oostende", TidePorts.nearest(51.235, 2.93, all)!!.station.name)
        assertEquals("Oostende", TideSeaLevel.pick(51.235, 2.93, all)!!.station.name)
    }

    @Test fun thePortListIsTheNearestFew() {
        val here = Place("", 51.235, 2.93)
        val own = TideStations.ALL.first().copy(name = "My jetty")
        val list = TidePorts.pickList(here, all, listOf(own))
        assertEquals(TidePorts.PICK + 1, list.size)
        assertEquals("Oostende", list.first().name)
        assertEquals(TideStations.ALL + own, TidePorts.pickList(null, all, listOf(own)))
    }
}
