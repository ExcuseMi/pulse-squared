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

/** Driving starts on the first signal and stops only after both have been off for two minutes. */
class DrivingDetectorTest {
    private val got = ArrayList<EventKind>()
    private val scope = TestScope()
    private val record = { k: EventKind, _: Map<String, EventField> -> got += k; Unit }
    private val d = DrivingDetector(scope, post = record, wasDriving = { false }, lastStopAt = { null })
    private val minute = 60_000L

    @Test fun aShortStopIsNoStop() {
        d.onVehicle(true)
        d.onVehicle(false)
        scope.advanceTimeBy(minute + 30_000); scope.runCurrent()
        d.onVehicle(true)
        scope.advanceTimeBy(10 * minute); scope.runCurrent()
        assertEquals(listOf(EventKind.DRIVING_STARTED), got)
    }

    @Test fun twoMinutesWithoutASignalAndTheGraceIsAStop() {
        d.onCar(true)
        d.onCar(false)
        scope.advanceTimeBy((DrivingDetector.STOP_AFTER_MS + DrivingDetector.RESUME_GRACE_MS) - 1); scope.runCurrent()
        assertEquals(listOf(EventKind.DRIVING_STARTED), got)
        scope.advanceTimeBy(2); scope.runCurrent()
        assertEquals(listOf(EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED), got)
    }

    @Test fun bothSignalsMustEnd() {
        d.onCar(true)
        d.onVehicle(true)
        d.onCar(false)
        scope.advanceTimeBy(10 * minute); scope.runCurrent()
        assertEquals("still in a vehicle", listOf(EventKind.DRIVING_STARTED), got)
        d.onVehicle(false)
        scope.advanceTimeBy((DrivingDetector.STOP_AFTER_MS + DrivingDetector.RESUME_GRACE_MS) + 1); scope.runCurrent()
        assertEquals(listOf(EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED), got)
    }

    @Test fun aSecondSignalWhileDrivingStartsNothingNew() {
        d.onVehicle(true)
        d.onCar(true)
        assertEquals(listOf(EventKind.DRIVING_STARTED), got)
    }

    @Test fun walkingAfterADriveEndsIt() {
        d.onActivity(PhoneActivity.IN_VEHICLE, true, null)
        d.onActivity(PhoneActivity.WALKING, true, null)
        scope.advanceTimeBy((DrivingDetector.STOP_AFTER_MS + DrivingDetector.RESUME_GRACE_MS) + 1); scope.runCurrent()
        assertEquals(listOf(EventKind.DRIVING_STARTED, EventKind.DRIVING_STOPPED), got)
    }

    @Test fun anotherActivityDoesNotEndAndroidAuto() {
        d.onCar(true)
        d.onActivity(PhoneActivity.STILL, true, null)
        scope.advanceTimeBy(10 * minute); scope.runCurrent()
        assertEquals(listOf(EventKind.DRIVING_STARTED), got)
    }

    /** 30 Nov: the app updated during a drive, the new process knew nothing of it and "still" ended nothing. */
    @Test fun aDriveFromBeforeTheRestartEndsOnTheNextActivity() {
        val after = DrivingDetector(scope, post = record, wasDriving = { true }, lastStopAt = { null })
        after.onCar(false)
        scope.advanceTimeBy(10 * minute); scope.runCurrent()
        assertEquals("no activity yet: still driving", emptyList<EventKind>(), got)
        after.onActivity(PhoneActivity.STILL, true, null)
        scope.advanceTimeBy((DrivingDetector.STOP_AFTER_MS + DrivingDetector.RESUME_GRACE_MS) + 1); scope.runCurrent()
        assertEquals(listOf(EventKind.DRIVING_STOPPED), got)
    }

    @Test fun anInVehicleFromBeforeTheLastStopStartsNothing() {
        val after = DrivingDetector(scope, post = record, wasDriving = { false }, lastStopAt = { 1_000L })
        assertFalse(after.onActivity(PhoneActivity.IN_VEHICLE, true, 900L))
        assertEquals(emptyList<EventKind>(), got)
        after.onActivity(PhoneActivity.IN_VEHICLE, true, 2_000L)
        assertEquals(listOf(EventKind.DRIVING_STARTED), got)
    }

    private var home: Boolean? = true
    private val lines = ArrayList<String>()
    private fun atHome() = DrivingDetector(scope, post = record, wasDriving = { false }, lastStopAt = { null }, log = { lines += it }, atHome = { home })

    /** 2 Dec: the car's Bluetooth link came up while it was driven off; the phone lay at home: Android said in a vehicle. */
    @Test fun carBluetoothWithThePhoneStillAtHomeIsNoDrive() {
        val h = atHome()
        h.onActivity(PhoneActivity.IN_VEHICLE, true, null)
        h.onCar(true)
        scope.advanceTimeBy(10 * minute); scope.runCurrent()
        assertEquals(emptyList<EventKind>(), got)
        assertTrue(lines.joinToString(), lines.any { it.contains("but the phone is at home") })
        h.onCar(false)
        h.onActivity(PhoneActivity.STILL, true, null)
        scope.advanceTimeBy(10 * minute); scope.runCurrent()
        assertEquals("no stop of a drive that never started", emptyList<EventKind>(), got)
    }

    /** 8 Dec 04:06: in a vehicle for 10 min while asleep at home: not the activity, the drive is still refused. */
    @Test fun inAVehicleAtHomeIsNotTheActivity() {
        val h = atHome()
        assertFalse(h.onActivity(PhoneActivity.IN_VEHICLE, true, null))
        assertTrue(lines.joinToString(), lines.last() == "Phone events: in a vehicle not taken as the activity: the phone is at home and no drive started")
        assertEquals(emptyList<EventKind>(), got)
        home = false
        assertTrue("away from home it is", atHome().onActivity(PhoneActivity.IN_VEHICLE, true, null))
    }

    @Test fun leavingHomeInAVehicleStartsTheDrive() {
        val h = atHome()
        h.onActivity(PhoneActivity.IN_VEHICLE, true, null)
        home = false
        h.onHome(false)
        assertEquals(listOf(EventKind.DRIVING_STARTED), got)
        assertTrue(lines.last(), lines.last().contains("in a vehicle (activity recognition), the phone is away from home"))
    }

    /**
     * A drive that starts with Home on but no crossing of it seen yet, inside an area whose exit Android has not sent:
     * the line says so, never "a place not known (Home is off)".
     */
    @Test fun aDriveStartSaysWhereThePhoneIsKnownToBe() {
        var on = true
        val h = DrivingDetector(scope, post = record, wasDriving = { false }, lastStopAt = { null }, log = { lines += it }, atHome = { null },
            homeOn = { on }, insideAreas = { listOf("area:3f2a9c1d") })
        h.onActivity(PhoneActivity.IN_VEHICLE, true, null)
        assertEquals("Phone events: driving: in a vehicle (activity recognition), the phone is not known at home, inside area:3f2a9c1d (its exit not seen yet)", lines.last())
        on = false
        val off = DrivingDetector(scope, post = record, wasDriving = { false }, lastStopAt = { null }, log = { lines += it }, atHome = { null },
            homeOn = { on }, insideAreas = { emptyList() })
        off.onActivity(PhoneActivity.IN_VEHICLE, true, null)
        assertEquals("Phone events: driving: in a vehicle (activity recognition), the phone's place is not known (Home and areas are off)", lines.last())
    }

    @Test fun androidAutoAloneWhileThePhoneIsStillIsNoDrive() {
        home = false
        val h = atHome()
        h.onActivity(PhoneActivity.STILL, true, null)
        h.onCar(true)
        assertEquals(emptyList<EventKind>(), got)
        assertTrue(lines.single(), lines.single().contains("but the phone is still"))
        h.onActivity(PhoneActivity.IN_VEHICLE, true, null)
        assertEquals("moving in a vehicle away from home", listOf(EventKind.DRIVING_STARTED), got)
    }
}
