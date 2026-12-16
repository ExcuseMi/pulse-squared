package io.github.excusemi.pulsesquared.phoneevents

import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.routine.live.RoutineEvents
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** An area removed or renamed while the phone is in it: no longer "inside" under its old name, and no routine fires. */
class PlaceEditEventsTest {
    private lateinit var dir: File
    private lateinit var places: PhonePlaces
    private val gym = Place("area:2", "Gym", 52.0, 4.0, 200)

    @Before fun setUp() {
        Events.clear()
        dir = Files.createTempDirectory("places").toFile()
        places = PhonePlaces(File(dir, "phone_places.json"))
        assertTrue(places.addArea(gym.name, gym.lat, gym.lon, gym.radiusM, gym.id))
        PhoneSignals.place(gym, true).let { (k, f) -> PhoneFacts.post(k, f) }
        assertEquals(listOf("Gym"), PhoneStatus.of(Events.events.value).areas)
    }

    @After fun tearDown() { Events.clear(); dir.deleteRecursively() }

    @Test fun removedWhileInsideIsLeftWithoutADeparture() {
        places.remove(gym.id)
        assertEquals(emptyList<String>(), PhoneStatus.of(Events.events.value).areas)
        val left = Events.events.value.first()
        assertEquals(EventKind.AREA_LEFT, left.kind)
        assertEquals(PhoneFacts.PLACE_EDITED, left.reason)
        assertNull("no routine fires", RoutineEvents.of(left, { null }))
        assertEquals(false, PhoneFacts.inside(false, "Gym"))
    }

    @Test fun renamedWhileInsideMovesTheStateWithoutAnArrival() {
        assertTrue(places.update(gym.copy(name = "Sport")))
        assertEquals(listOf("Sport"), PhoneStatus.of(Events.events.value).areas)
        val entered = Events.events.value.first()
        assertEquals(EventKind.AREA_ENTERED, entered.kind)
        assertNull(RoutineEvents.of(entered, { null }))
        // A real arrival still fires.
        assertNotNull(RoutineEvents.of(entered.copy(reason = null), { gym.id }))
        // The geofence's own entry of the new name later is a repeat, not a second arrival.
        assertFalse(PhoneSignals.place(gym.copy(name = "Sport"), true).let { (k, f) -> PhoneFacts.post(k, f) })
    }

    @Test fun aMoveOrRadiusChangeIsNoEdit() {
        assertTrue(places.update(gym.copy(radiusM = 400)))
        assertEquals(EventKind.AREA_ENTERED, Events.events.value.first().kind)
        assertEquals(1, Events.events.value.size)
    }

    /** Areas are told apart by name (events, rules, routines): a second of one name gets a number. */
    @Test fun twoAreasNeverShareAName() {
        assertTrue(places.addArea("gym", 51.0, 4.0, 200, "area:3"))
        assertEquals("gym 2", places.name("area:3"))
        assertTrue(places.addArea("Shop", 51.0, 4.0, 200, "area:4"))
        assertTrue(places.update(places.all().first { it.id == "area:4" }.copy(name = "GYM")))
        assertEquals("GYM 3", places.name("area:4"))
        // Its own name kept on an edit.
        assertTrue(places.update(gym.copy(radiusM = 300)))
        assertEquals("Gym", places.name(gym.id))
        assertEquals("x".repeat(PhonePlaces.MAX_NAME - 2) + " 2", PhonePlaces.uniqueName("x".repeat(PhonePlaces.MAX_NAME), listOf(gym.copy(name = "x".repeat(PhonePlaces.MAX_NAME)))))
    }
}
