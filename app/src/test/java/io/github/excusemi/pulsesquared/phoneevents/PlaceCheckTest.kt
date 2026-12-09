package io.github.excusemi.pulsesquared.phoneevents

import io.github.excusemi.pulsesquared.events.EventKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One position against the places: a place added while standing in it is entered at once. */
class PlaceCheckTest {
    private val work = Place("area:1", "Werk", 52.0, 5.0, 500)
    private val home = Place(PhonePlaces.HOME_ID, "Home", 52.1, 5.0, 150)
    /** About 300 m north of [work]. */
    private val near = 52.0 + 300.0 / 111_195

    @Test fun distanceIsInMetres() {
        assertEquals(111_195.0, PlaceCheck.distanceM(52.0, 5.0, 53.0, 5.0), 50.0)
    }

    @Test fun aNewAreaYouStandInIsEntered() {
        assertEquals(listOf(work to true), PlaceCheck.changes(listOf(work, home), near, 5.0, 20.0) { null })
        assertEquals(EventKind.AREA_ENTERED, PhoneSignals.place(work, true).first)
    }

    @Test fun anAreaAlreadyEnteredIsNotEnteredAgain() {
        assertTrue(PlaceCheck.changes(listOf(work), near, 5.0, 20.0) { true }.isEmpty())
    }

    @Test fun leftOnlyWhenClearlyOutsideOneThatWasEntered() {
        assertEquals(listOf(home to false), PlaceCheck.changes(listOf(home), near, 5.0, 50.0) { true })
        assertTrue("never entered", PlaceCheck.changes(listOf(home), near, 5.0, 50.0) { null }.isEmpty())
        val edge = 52.0 + 520.0 / 111_195
        assertTrue("within the accuracy", PlaceCheck.changes(listOf(work), edge, 5.0, 50.0) { true }.isEmpty())
        assertEquals(EventKind.HOME_LEFT, PhoneSignals.place(home, false).first)
    }
}
