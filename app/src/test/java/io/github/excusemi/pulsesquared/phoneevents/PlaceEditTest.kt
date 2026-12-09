package io.github.excusemi.pulsesquared.phoneevents

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A place's page: the radius on its steps and in range, the middle moved on the map, the name kept, each saved by id. */
class PlaceEditTest {
    private val work = Place("area:1", "Work", 52.0, 4.3, 300)

    @Test fun radiusSnapsToStepsWithinRange() {
        assertEquals(PhonePlaces.MIN_RADIUS, PlaceEdit.radius(10))
        assertEquals(PhonePlaces.MAX_RADIUS, PlaceEdit.radius(99_999))
        assertEquals(150, PlaceEdit.radius(160))
        assertEquals(200, PlaceEdit.radius(176))
        assertEquals(500, PlaceEdit.radius(500))
    }

    @Test fun sliderUsesASquareRootScaleOnTheSteps() {
        assertEquals(0f, PlaceEdit.sliderOf(PhonePlaces.MIN_RADIUS), 1e-6f)
        assertEquals(1f, PlaceEdit.sliderOf(PhonePlaces.MAX_RADIUS), 1e-6f)
        assertTrue("150 m in the first tenth or so", PlaceEdit.sliderOf(150) < 0.11f)
        assertEquals(PhonePlaces.MIN_RADIUS, PlaceEdit.radiusAt(-1f))
        assertEquals(PhonePlaces.MAX_RADIUS, PlaceEdit.radiusAt(2f))
        listOf(100, 150, 500, 1000, 2500, 5000).forEach { assertEquals("round trip $it", it, PlaceEdit.radiusAt(PlaceEdit.sliderOf(it))) }
        (0..100).map { PlaceEdit.radiusAt(it / 100f) }.forEach { assertEquals("on the steps", 0, (it - PhonePlaces.MIN_RADIUS) % PlaceEdit.STEP) }
    }

    @Test fun moveSetsTheMiddleWithinTheMap() {
        val p = PlaceEdit.move(work, 52.1, 4.4)
        assertEquals(52.1, p.lat, 1e-9); assertEquals(4.4, p.lon, 1e-9)
        assertEquals("name and radius kept", work.copy(lat = 52.1, lon = 4.4), p)
        assertEquals(85.0, PlaceEdit.move(work, 89.9, 0.0).lat, 1e-9)
        assertEquals(-170.0, PlaceEdit.move(work, 0.0, 190.0).lon, 1e-9)
        assertEquals("not a number: no move", work, PlaceEdit.move(work, Double.NaN, 1.0))
    }

    @Test fun renameTrimsAndKeepsTheOldNameWhenBlank() {
        assertEquals("Office", PlaceEdit.rename(work, "  Office ").name)
        assertEquals("Work", PlaceEdit.rename(work, "   ").name)
        assertEquals(PhonePlaces.MAX_NAME, PlaceEdit.rename(work, "x".repeat(99)).name.length)
        val home = Place(PhonePlaces.HOME_ID, "Home", 0.0, 0.0, 150)
        assertEquals("home keeps its name", home, PlaceEdit.rename(home, "Castle"))
    }

    @Test fun updateSavesByIdInBoundsAndKeepsTheOthers() {
        val f = File.createTempFile("places", ".json").apply { delete(); deleteOnExit() }
        val places = PhonePlaces(f)
        places.setHome(52.0, 4.0)
        assertTrue(places.addArea("Work", work.lat, work.lon, work.radiusM, id = work.id))
        assertTrue(places.update(work.copy(lat = 52.2, radiusM = 9_000, name = "Office")))
        val saved = PhonePlaces(f).areas().single()
        assertEquals(Place(work.id, "Office", 52.2, 4.3, PhonePlaces.MAX_RADIUS), saved)
        assertEquals("home untouched", 52.0, PhonePlaces(f).home()!!.lat, 1e-9)
    }

    @Test fun updateRefusesAnUnknownPlaceOrABlankName() {
        val f = File.createTempFile("places", ".json").apply { delete(); deleteOnExit() }
        val places = PhonePlaces(f)
        assertFalse("removed meanwhile", places.update(work))
        places.addArea("Work", work.lat, work.lon, work.radiusM, id = work.id)
        assertFalse(places.update(work.copy(name = " ")))
        assertEquals("Work", places.areas().single().name)
    }
}
