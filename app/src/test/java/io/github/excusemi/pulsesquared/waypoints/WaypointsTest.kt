package io.github.excusemi.pulsesquared.waypoints

import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.services.PhoneFix
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Save waypoint" on the watch button: the saved and not saved paths, the name, the store, GPX and where the section shows. */
class WaypointsTest {
    private class Memory(var text: String? = null) : WaypointMemory {
        override fun load(): String? = text
        override fun save(text: String) { this.text = text }
    }

    private val work = Place("area:1", "Work", 52.0700, 4.3000, 300)
    private val desk = Place("area:2", "Desk", 52.0700, 4.3000, 100)

    private class Run {
        val buzzes = mutableListOf<Boolean>()
        val lines = mutableListOf<String>()
        var located = 0
    }

    private fun saver(store: WaypointStore, run: Run, granted: Boolean = true, fix: suspend () -> PhoneFix? = { PhoneFix(52.0701, 4.3001, 12.4f) },
        places: List<Place> = emptyList(), street: suspend (Double, Double) -> String? = { _, _ -> null }) = WaypointSaver(
        store, { granted }, { run.located++; fix() }, { places }, street, { run.buzzes += it }, { run.lines += it }, now = { 1_000L }, newId = { "w1" },
    )

    @Test fun aPressSavesThePositionBuzzesOnceAndLogsNoCoordinatesOrName() = runTest(timeout = 10.seconds) {
        val store = WaypointStore(Memory())
        val run = Run()
        val r = saver(store, run, places = listOf(work)).save()
        val w = Waypoint("w1", 1_000L, 52.0701, 4.3001, 12.4f, "Work")
        assertEquals(WaypointResult.Saved(w), r)
        assertEquals(listOf(w), store.all())
        assertEquals(listOf(true), run.buzzes)
        assertEquals(listOf("Waypoint saved (accuracy 12 m)"), run.lines)
        assertFalse(run.lines.single().contains("52.07") || run.lines.single().contains("Work"))
    }

    @Test fun withoutPermissionNothingIsAskedOrSavedAndTheWatchHearsTheFailure() = runTest(timeout = 10.seconds) {
        val store = WaypointStore(Memory())
        val run = Run()
        assertEquals(WaypointResult.NotSaved("the app may not use the location"), saver(store, run, granted = false).save())
        assertEquals(0, run.located)
        assertEquals(emptyList<Waypoint>(), store.all())
        assertEquals(listOf(false), run.buzzes)
        assertEquals(listOf("Waypoint not saved: the app may not use the location"), run.lines)
    }

    @Test fun noPositionIsAFailure() = runTest(timeout = 10.seconds) {
        val store = WaypointStore(Memory())
        val run = Run()
        assertEquals(WaypointResult.NotSaved("the position is not known"), saver(store, run, fix = { null }).save())
        assertEquals(listOf(false), run.buzzes)
        assertEquals(listOf("Waypoint not saved: the position is not known"), run.lines)
        // A lookup that fails or never answers is the same: the wait ends.
        assertEquals(WaypointResult.NotSaved("the position is not known"), saver(store, Run(), fix = { error("no provider") }).save())
        assertEquals(WaypointResult.NotSaved("the position is not known"), saver(store, Run(), fix = { awaitCancellation() }).save())
        assertEquals(emptyList<Waypoint>(), store.all())
    }

    @Test fun aGeocoderThatNeverAnswersStillSavesWithoutAName() = runTest(timeout = 10.seconds) {
        val store = WaypointStore(Memory())
        val run = Run()
        val r = saver(store, run, street = { _, _ -> awaitCancellation() }).save() as WaypointResult.Saved
        assertEquals("", r.waypoint.name)
        assertEquals(listOf(true), run.buzzes)
    }

    @Test fun theNameIsThePlaceItIsInElseTheStreetElseEmpty() = runTest(timeout = 10.seconds) {
        // Inside two places: the smaller one; the geocoder is not asked then.
        var asked = 0
        val street: suspend (Double, Double) -> String? = { _, _ -> asked++; "Lange Voorhout" }
        assertEquals("Desk", WaypointName.of(52.0700, 4.3000, listOf(work, desk), street))
        assertEquals(0, asked)
        assertEquals("Lange Voorhout", WaypointName.of(52.1, 4.4, listOf(work), street))
        assertEquals("", WaypointName.of(52.1, 4.4, listOf(work)) { _, _ -> null })
        assertEquals("", WaypointName.of(52.1, 4.4, emptyList()) { _, _ -> error("no Geocoder") })
        assertEquals(WaypointName.MAX, WaypointName.of(52.1, 4.4, emptyList()) { _, _ -> "x".repeat(80) }.length)
    }

    @Test fun theStoreKeepsNewestFirstDeletesAndCapsTheList() {
        val m = Memory()
        val store = WaypointStore(m)
        store.add(Waypoint("a", 10, 1.0, 2.0))
        store.add(Waypoint("b", 30, 3.0, 4.0, 5f, "Park"))
        store.add(Waypoint("c", 20, 5.0, 6.0))
        assertEquals(listOf("b", "c", "a"), store.all().map { it.id })
        store.remove("c")
        assertEquals(listOf("b", "a"), WaypointStore(m).all().map { it.id })
        assertEquals(Waypoint("b", 30, 3.0, 4.0, 5f, "Park"), WaypointStore(m).all().first())
        (1..WaypointStore.MAX + 5).forEach { store.add(Waypoint("n$it", 100L + it, 1.0, 1.0)) }
        assertEquals(WaypointStore.MAX, store.count())
        assertEquals("n${WaypointStore.MAX + 5}", store.all().first().id)
        // Damaged text reads as none, never a crash.
        assertEquals(emptyList<Waypoint>(), WaypointStore(Memory("{not json")).all())
    }

    @Test fun gpxHoldsEveryWaypointOldestFirstWithTimeAndAnEscapedName() {
        val gpx = WaypointText.gpx(listOf(
            Waypoint("b", 1_765_000_000_000L, 52.07012345, 4.3, 8f, "Bram & <Co>"),
            Waypoint("a", 1_764_000_000_000L, -33.9, 18.4),
        ), fallback = "Waypoint")
        assertTrue(gpx.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\""))
        assertTrue(gpx.contains("xmlns=\"http://www.topografix.com/GPX/1/1\""))
        assertTrue(gpx.contains("<wpt lat=\"52.070123\" lon=\"4.300000\">"))
        assertTrue(gpx.contains("<name>Bram &amp; &lt;Co&gt;</name>"))
        assertTrue(gpx.contains("<time>2025-12-06T05:46:40Z</time>"))
        assertTrue(gpx.contains("<desc>accuracy 8 m</desc>"))
        assertTrue(gpx.indexOf("lat=\"-33.900000\"") < gpx.indexOf("lat=\"52.070123\""))
        assertTrue(gpx.contains("<name>Waypoint</name>"))
        assertEquals(2, Regex("<wpt ").findAll(gpx).count())
        assertTrue(gpx.trimEnd().endsWith("</gpx>"))
        // Parses as XML.
        javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(gpx.byteInputStream())
    }

    @Test fun mapLinkAndShareText() {
        val w = Waypoint("a", 0, 52.07, 4.3, name = "Café Noord")
        assertEquals("geo:52.070000,4.300000?q=52.070000,4.300000(Caf%C3%A9%20Noord)", WaypointText.geoUri(w, "Waypoint"))
        assertEquals("geo:52.070000,4.300000?q=52.070000,4.300000(Waypoint)", WaypointText.geoUri(w.copy(name = ""), "Waypoint"))
        assertEquals("Café Noord\nhttps://www.openstreetmap.org/?mlat=52.07000&mlon=4.30000#map=17/52.07000/4.30000", WaypointText.share(w, "Waypoint"))
        assertEquals("52.07000, 4.30000", WaypointText.coordinates(w))
    }

    @Test fun theSectionShowsOnlyForSomeoneWhoUsesWaypoints() {
        assertFalse(WaypointsSection.visible(0, onButton = false))
        assertTrue(WaypointsSection.visible(0, onButton = true))
        assertTrue(WaypointsSection.visible(3, onButton = false))
    }
}
