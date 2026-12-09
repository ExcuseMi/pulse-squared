package io.github.excusemi.pulsesquared.tide

import io.github.excusemi.pulsesquared.watch.WatchStore
import org.avmedia.gshockapi.io.TideSettingCodec
import org.avmedia.gshockapi.io.TideStations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The nearest spot is the station nearest by distance (built in or the person's own); the watch's port is named from
 * what this app sent and confirmed by the setting; a differing port is offered; Automatic follows at most once a day.
 */
class WatchPortTest {
    private val stations = TideStations.ALL
    private fun station(name: String) = stations.first { it.name == name }
    private val oostende = station("Oostende")
    private val zeebrugge = station("Zeebrugge")
    private val nowMs = 1_795_599_900_000L
    private fun appPort(id: Int = 1) = TideSettingCodec.Setting(TideSettingCodec.SOURCE_APP_PORT, 0, id, false)
    private fun sent(name: String, auto: Boolean = false, ageH: Long = 1) =
        SentPort(name, TidePorts.hash(station(name)), 1, nowMs - ageH * 3_600_000, auto)

    @Test fun theNearestStationIsPickedByDistance() {
        // A beach a few km west of Oostende.
        val near = TidePorts.nearest(51.20, 2.84, stations)!!
        assertEquals("Oostende", near.station.name)
        assertEquals(Nearest.Station("Oostende", near.km.toInt()), TidePorts.nearestLine(near, 51.28, 3.0))
        assertEquals("Zeebrugge", TidePorts.nearest(51.33, 3.18, stations)!!.station.name)
        assertEquals("Dover", TidePorts.nearest(51.12, 1.31, stations)!!.station.name)
    }

    @Test fun ownConstantsAreStationsToo() {
        val kv = MemStore()
        val custom = CustomStations(kv)
        custom.add("name My jetty\nlat 51.30\nlon 3.10\nutc 1\nM2 170 10\nS2 50 60\nK1 6 -10\nO1 9 170")
        assertEquals("My jetty", TidePorts.nearest(51.30, 3.10, stations + custom.all())!!.station.name)
        custom.add("name My jetty\nlat 51.31\nlon 3.11\nutc 1\nM2 170 10\nS2 50 60\nK1 6 -10\nO1 9 170")
        assertEquals("the same name replaces the old one", 1, custom.all().size)
    }

    @Test fun beyondFiftyKilometresTheSeaPointIsNamed() {
        val far = TidePorts.nearest(43.48, -1.56, stations)
        assertTrue(far!!.km > TidePorts.USABLE_KM)
        assertNull(TidePorts.usable(43.48, -1.56, stations))
        assertEquals(Nearest.SeaPoint(43.5, -1.6, 50), TidePorts.nearestLine(far, 43.5, -1.6))
        assertFalse("nothing to send that far", WatchPortRules.offerSet(null, null, far))
    }

    @Test fun aDifferingPortOffersTheNearest() {
        val near = NearPort(oostende, 4.0)
        assertTrue("watch on Zeebrugge", WatchPortRules.offerSet(appPort(), sent("Zeebrugge"), near))
        assertFalse("watch already on Oostende", WatchPortRules.offerSet(appPort(), sent("Oostende"), near))
        assertTrue("watch on its preset", WatchPortRules.offerSet(TideSettingCodec.Setting(0, 17, 1, false), sent("Oostende"), near))
        assertTrue("a port another app sent", WatchPortRules.offerSet(appPort(), null, near))
        assertTrue("another id than this app sent", WatchPortRules.offerSet(appPort(2405), sent("Oostende"), near))
    }

    @Test fun whatTheWatchShowsInWords() {
        val s = sent("Oostende")
        assertEquals(OnWatch(OnWatch.Shown.Named("Oostende"), OnWatch.From.ThisApp, s.atMs, true), WatchPortRules.onWatch(appPort(), s, emptyList()))
        assertEquals(OnWatch(OnWatch.Shown.Unknown, OnWatch.From.OtherApp, null, false), WatchPortRules.onWatch(appPort(), null, emptyList()))
        assertEquals(OnWatch(OnWatch.Shown.Named("Oostende"), OnWatch.From.SentNotRead, s.atMs, true), WatchPortRules.onWatch(null, s, emptyList()))
        assertEquals(OnWatch(OnWatch.Shown.PresetPort(17), OnWatch.From.Stored, null, false), WatchPortRules.onWatch(TideSettingCodec.Setting(0, 17, 1, false), s, emptyList()))
        assertEquals(OnWatch(OnWatch.Shown.Named("Pier"), OnWatch.From.OwnPoint(2), null, false), WatchPortRules.onWatch(TideSettingCodec.Setting(2, 0, 1, false), s, listOf("", "Pier", "")))
    }

    @Test fun theMethodFollowsTheWatch() {
        assertEquals(PortMethod.AUTOMATIC, WatchPortRules.method(appPort(), sent("Oostende", auto = true)))
        assertEquals(PortMethod.CHOSEN, WatchPortRules.method(appPort(), sent("Oostende")))
        assertEquals(PortMethod.CHOSEN, WatchPortRules.method(appPort(), null))
        assertEquals(PortMethod.PRESET, WatchPortRules.method(TideSettingCodec.Setting(0, 3, 1, false), sent("Oostende", auto = true)))
        assertEquals(PortMethod.OWN, WatchPortRules.method(TideSettingCodec.Setting(3, 3, 1, false), null))
        assertNull(WatchPortRules.method(null, sent("Oostende")))
    }

    @Test fun automaticFollowsThePhoneAtMostDaily() {
        val near = NearPort(oostende, 4.0)
        assertTrue(WatchPortRules.autoSendDue(appPort(), sent("Zeebrugge", auto = true, ageH = 25), near, nowMs))
        assertFalse("sent 2 h ago", WatchPortRules.autoSendDue(appPort(), sent("Zeebrugge", auto = true, ageH = 2), near, nowMs))
        assertFalse("same station", WatchPortRules.autoSendDue(appPort(), sent("Oostende", auto = true, ageH = 48), near, nowMs))
        assertFalse("chosen, not automatic", WatchPortRules.autoSendDue(appPort(), sent("Zeebrugge", ageH = 48), near, nowMs))
        assertFalse("the watch moved to its preset", WatchPortRules.autoSendDue(TideSettingCodec.Setting(0, 3, 1, false), sent("Zeebrugge", auto = true, ageH = 48), near, nowMs))
        assertFalse("not read", WatchPortRules.autoSendDue(null, sent("Zeebrugge", auto = true, ageH = 48), near, nowMs))
    }

    @Test fun whatWasSentIsKeptPerWatch() {
        val store = SentPortStore(WatchStore(MemStore()))
        val s = sent("Oostende", auto = true)
        store.set("gshock-aa", s)
        assertEquals(s, store.get("gshock-aa"))
        assertNull(store.get("gshock-bb"))
        assertTrue("an edited station is another port", TidePorts.hash(oostende) != TidePorts.hash(oostende.copy(z0Cm = 250.0)))
        assertEquals(TidePorts.hash(oostende), TidePorts.hash(oostende.copy()))
        assertFalse(TidePorts.hash(oostende) == TidePorts.hash(zeebrugge))
    }
}
