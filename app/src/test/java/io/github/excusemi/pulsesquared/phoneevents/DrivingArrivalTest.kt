package io.github.excusemi.pulsesquared.phoneevents

import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Arriving at one of the person's places ends the drive in the phone's own state, for everything that reads it. The
 * signals still on (the car link, in a vehicle not yet left) start nothing there; leaving the place or a newer
 * in-a-vehicle does.
 */
class DrivingArrivalTest {
    private val got = ArrayList<Pair<EventKind, Map<String, EventField>>>()
    private val lines = ArrayList<String>()
    private val scope = TestScope()
    private val minute = 60_000L
    private var clock = 10 * 3_600_000L
    private var lastStop: Long? = null
    private val record = { k: EventKind, f: Map<String, EventField> ->
        got += k to f
        if (k == EventKind.DRIVING_STOPPED) lastStop = clock
    }

    /** The areas by name, and their ids. */
    private val ids = mutableMapOf("Work" to "area:1", "Gym" to "area:2", "Shop" to "area:3", "Village" to "area:4")
    private var kept: (String) -> Boolean = { true }

    private fun detector(arrival: DrivingDetector.Arrival? = null, wasDriving: Boolean = false) = DrivingDetector(
        scope, post = record, wasDriving = { wasDriving }, lastStopAt = { lastStop }, log = { lines += it },
        atHome = { false }, lastArrival = { arrival }, now = { clock }, placeId = { ids[it] }, placeKept = { kept(it) },
    )

    private fun kinds() = got.map { it.first }

    /** The log of 7 Dec: arrived at 10:16 with the car still on; the phone said driving until 10:21. */
    @Test fun arrivingEndsTheDriveAtOnceAndTheSignalsStillOnStartNothing() {
        val d = detector()
        d.onCar(true)
        d.onActivity(PhoneActivity.IN_VEHICLE, true, clock)
        clock += 30 * minute
        d.onPlace("Work", home = false, inside = true)
        assertEquals(listOf(EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED), kinds())
        assertEquals("Work", got.last().second[PhoneEventKinds.ARRIVED]?.value)
        assertEquals("area:1", got.last().second[PhoneEventKinds.ARRIVED_ID]?.value)
        assertEquals("Phone events: driving true to false (arrived at Work)", lines.last())
        // The car link drops and comes back, the phone stays in the car for minutes: no new drive, no second stop.
        clock += minute
        d.onCar(false); d.onCar(true)
        scope.advanceTimeBy(10 * minute); scope.runCurrent()
        d.onCar(false)
        d.onActivity(PhoneActivity.WALKING, true, clock)
        scope.advanceTimeBy(10 * minute); scope.runCurrent()
        assertEquals(listOf(EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED), kinds())
    }

    @Test fun anInVehicleFromBeforeTheArrivalStartsNothing() {
        val d = detector()
        d.onActivity(PhoneActivity.IN_VEHICLE, true, clock)
        val arrived = clock + 20 * minute
        clock = arrived
        d.onPlace("Work", home = false, inside = true)
        // Android repeats the vehicle it saw before (the app registered again).
        assertFalse(d.onActivity(PhoneActivity.IN_VEHICLE, true, arrived - minute))
        assertEquals(listOf(EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED), kinds())
    }

    @Test fun aNewDriveAfterLeavingThePlaceStarts() {
        val d = detector()
        d.onCar(true)
        clock += 20 * minute
        d.onPlace("Work", home = false, inside = true)
        // Still in the car at the place: held.
        d.onCar(false); d.onCar(true)
        assertEquals(listOf(EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED), kinds())
        // Driven out of the place: a new drive.
        clock += 5 * minute
        d.onPlace("Work", home = false, inside = false)
        assertEquals(listOf(EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED, EventKind.DRIVING_STARTED), kinds())
        assertTrue(lines.any { it == "Phone events: the phone left Work, Android Auto" })
    }

    @Test fun aNewerInVehicleAtThePlaceStartsANewDrive() {
        val d = detector()
        d.onActivity(PhoneActivity.IN_VEHICLE, true, clock)
        clock += 20 * minute
        d.onPlace("Shop", home = false, inside = true)
        d.onActivity(PhoneActivity.WALKING, true, clock + minute)
        clock += 40 * minute
        assertTrue(d.onActivity(PhoneActivity.IN_VEHICLE, true, clock))
        assertEquals(listOf(EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED, EventKind.DRIVING_STARTED), kinds())
        assertTrue(lines.any { it == "Phone events: in a vehicle again after the arrival at Shop" })
    }

    @Test fun leavingAnotherPlaceWithoutASignalKeepsTheHold() {
        val d = detector()
        d.onCar(true)
        d.onPlace("Work", home = false, inside = true)
        d.onCar(false)
        d.onPlace("Gym", home = false, inside = false)
        d.onCar(true)
        assertEquals(listOf(EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED), kinds())
    }

    /** An area around home: the drive ends at its edge; the next morning's drive out of home starts the drive. */
    @Test fun leavingAnyPlaceWithASignalOnEndsTheHold() {
        val d = detector()
        d.onCar(true)
        d.onPlace("Village", home = false, inside = true)
        d.onHome(true)
        d.onCar(false)
        clock += 10 * 3_600_000L
        d.onCar(true)
        assertEquals("the car link in the driveway is held", listOf(EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED), kinds())
        d.onHome(false)
        assertEquals(listOf(EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED, EventKind.DRIVING_STARTED), kinds())
        assertTrue(lines.any { it == "Phone events: the phone left home, Android Auto" })
    }

    @Test fun aRenamedPlaceEndsItsHoldOnLeaving() {
        val d = detector()
        d.onCar(true)
        d.onPlace("Work", home = false, inside = true)
        d.onCar(false)
        ids.remove("Work"); ids["Office"] = "area:1"
        d.onPlace("Office", home = false, inside = false)
        d.onCar(true)
        assertEquals(listOf(EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED, EventKind.DRIVING_STARTED), kinds())
    }

    @Test fun aRemovedPlaceOrHomeOffEndsTheHold() {
        val d = detector()
        d.onCar(true)
        d.onPlace("Work", home = false, inside = true)
        d.onCar(false); d.onCar(true)
        assertEquals(2, got.size)
        kept = { it != "area:1" }
        d.onCar(false); d.onCar(true)
        assertEquals(listOf(EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED, EventKind.DRIVING_STARTED), kinds())
        assertTrue(lines.toString(), lines.any { it == "Phone events: hold ended (the place is gone or off): the arrival at Work" })
    }

    @Test fun theHoldEndsAfterItsLongest() {
        val d = detector()
        d.onCar(true)
        d.onHome(true)
        d.onCar(false)
        clock += DrivingDetector.PARK_MAX_MS - minute
        d.onCar(true); d.onCar(false)
        assertEquals(2, got.size)
        clock += 2 * minute
        d.onCar(true)
        assertEquals(listOf(EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED, EventKind.DRIVING_STARTED), kinds())
        assertTrue(lines.toString(), lines.any { it == "Phone events: hold ended (12 h after it): the arrival at home" })
    }

    /** 9 Dec: the hold's end was said again after every app update, hours after it ended. */
    @Test fun aHoldThatEndedIsNotEndedAgainAfterARestart() {
        val arrival = DrivingDetector.Arrival(PhonePlaces.HOME_ID, "home", true, clock)
        clock += DrivingDetector.PARK_MAX_MS + 3 * 3_600_000L
        val d = detector(arrival)
        d.onCar(true)
        assertTrue(lines.toString(), lines.none { it.startsWith("Phone events: hold ended") })
        assertEquals(listOf(EventKind.DRIVING_STARTED), kinds())
        // An arrival still within its hold is restored and holds.
        lines.clear(); got.clear()
        val fresh = DrivingDetector.Arrival(PhonePlaces.HOME_ID, "home", true, clock - minute)
        val e = detector(fresh)
        e.onCar(true)
        assertTrue(got.isEmpty())
        assertTrue(lines.toString(), lines.any { it.contains("the drive ended at the arrival at home") })
    }

    @Test fun aStopWaitingWhenTheArrivalEndsTheDriveIsNotPostedTwice() {
        val d = detector()
        d.onCar(true)
        d.onCar(false)
        d.onPlace("Work", home = false, inside = true)
        scope.advanceTimeBy(10 * minute); scope.runCurrent()
        assertEquals(listOf(EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED), kinds())
    }

    @Test fun arrivingHomeEndsTheDriveToo() {
        val d = detector()
        d.onVehicle(true)
        d.onHome(true)
        assertEquals(listOf(EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED), kinds())
        assertEquals("Phone events: driving true to false (arrived at home)", lines.last())
    }

    @Test fun arrivingWithoutADriveChangesNothing() {
        val d = detector()
        d.onPlace("Work", home = false, inside = true)
        d.onCar(true)
        assertEquals(listOf(EventKind.DRIVING_STARTED), kinds())
    }

    /** A new process (an update) while parked: the kept arrival holds the car link that is still on. */
    @Test fun theArrivalHoldsOverARestart() {
        val d = detector(DrivingDetector.Arrival("area:1", "Work", false, clock - minute))
        d.onCar(true)
        assertEquals(emptyList<EventKind>(), kinds())
        d.onPlace("Work", home = false, inside = false)
        assertEquals(listOf(EventKind.DRIVING_STARTED), kinds())
    }
}
