package io.github.excusemi.pulsesquared.tide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Offline the page shows the last data with its age; the source is asked at most every 30 minutes. */
class TideLoaderTest {
    private val raw = MarineRaw(TideFixtures.text("biarritz_marine.json"), TideFixtures.text("biarritz_wind.json"), 7.0)
    private var now = 1_000_000_000_000L
    private var calls = 0
    private var offline = false
    private val kv = MemStore()
    private fun loader() = TideLoader({ calls++; if (offline) throw MarineProblem.NoNetwork() else raw }, MarineCache(kv)) { now }

    @Test fun offlineShowsTheKeptDataWithItsAge() {
        loader().load(TideFixtures.BIARRITZ)
        offline = true
        now += 2 * 60 * 60 * 1000L
        val l = loader().load(TideFixtures.BIARRITZ)
        val data = requireNotNull(l.data)
        assertEquals(43.54, data.report.seaLat, 0.01)
        assertEquals(7.0, data.distanceKm, 0.0)
        assertEquals(Wind(39.7, 227.0, 49.7), data.report.wind)
        assertEquals(TideNotice.NoNetwork(Age(Age.Unit.HOURS, 2)), TideText.problem(l.problem!!, data, now))
    }

    @Test fun offlineWithoutKeptDataSaysSo() {
        offline = true
        val l = loader().load(TideFixtures.BIARRITZ)
        assertNull(l.data)
        assertEquals(TideNotice.NoNetwork(null), TideText.problem(l.problem!!, null, now))
    }

    @Test fun theSourceIsAskedAtMostEvery30Minutes() {
        val loader = loader()
        loader.load(TideFixtures.BIARRITZ)
        now += 29 * 60 * 1000L
        loader.load(TideFixtures.BIARRITZ)
        assertEquals(1, calls)
        now += 2 * 60 * 1000L
        loader.load(TideFixtures.BIARRITZ)
        assertEquals(2, calls)
    }

    @Test fun eachPlaceHasItsOwnKeptData() {
        val loader = loader()
        loader.load(TideFixtures.BIARRITZ)
        offline = true
        assertNull(loader.load(TideFixtures.MADRID).data)
        assertNotNull(loader.load(TideFixtures.BIARRITZ).data)
    }

    @Test fun aSourceDownLineKeepsTheReason() {
        val l = TideLoader({ throw MarineProblem.SourceDown("HTTP 503") }, MarineCache(kv)) { now }.load(TideFixtures.BIARRITZ)
        assertEquals(TideNotice.SourceDown("HTTP 503", null), TideText.problem(l.problem!!, null, now))
    }
}
