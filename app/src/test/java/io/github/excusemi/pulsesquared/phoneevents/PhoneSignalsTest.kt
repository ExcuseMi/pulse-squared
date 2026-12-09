package io.github.excusemi.pulsesquared.phoneevents

import android.app.NotificationManager
import android.os.BatteryManager
import io.github.excusemi.pulsesquared.events.ActorType
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import java.util.concurrent.Executor
import kotlinx.coroutines.test.TestScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Each source's Android callback (as the fakes give it) maps to the right phone event. */
class PhoneSignalsTest {
    private val got = ArrayList<Pair<EventKind, Map<String, EventField>>>()
    private val post: (EventKind, Map<String, EventField>) -> Unit = { k, f -> got += k to f }
    private val enter = true
    private val exit = false

    @Before fun setUp() { Events.install(null, Executor { it.run() }); Events.clear(); Events.sink = {} }
    @After fun reset() { Events.clear(); Events.sink = { io.github.excusemi.pulsesquared.log.AppLog.eventLine(it) } }

    @Test fun anActivityEnteredIsAnActivityChangedAnExitIsNothing() {
        PhoneSignals.onTransition(PhoneActivity.WALKING, enter, null, post = post)
        PhoneSignals.onTransition(PhoneActivity.RUNNING, exit, null, post = post)
        assertEquals(listOf(EventKind.PHONE_ACTIVITY_CHANGED to mapOf(PhoneEventKinds.ACTIVITY to EventField("WALKING"))), got)
    }

    @Test fun inAVehicleDrivesTheDrivingDetector() {
        val d = DrivingDetector(TestScope(), post = post)
        PhoneSignals.onTransition(PhoneActivity.IN_VEHICLE, enter, d, post = post)
        assertEquals(listOf(EventKind.DRIVING_STARTED, EventKind.PHONE_ACTIVITY_CHANGED), got.map { it.first })
        assertEquals(DrivingDetector.VIA_ACTIVITY, got[0].second[PhoneEventKinds.VIA]?.value)
    }

    @Test fun homeAndAreaTransitionsAreNamedNeverWithCoordinates() {
        val names = mapOf("area:1" to "Work")::get
        assertEquals(EventKind.HOME_ENTERED to mapOf(PhoneEventKinds.AT_HOME to EventField(true)),
            PhoneSignals.geofence(PhonePlaces.HOME_ID, true, names))
        assertEquals(EventKind.HOME_LEFT to mapOf(PhoneEventKinds.AT_HOME to EventField(false)),
            PhoneSignals.geofence(PhonePlaces.HOME_ID, false, names))
        assertEquals(EventKind.AREA_ENTERED to mapOf(PhoneEventKinds.AREA to EventField("Work"), PhoneEventKinds.INSIDE to EventField(true)),
            PhoneSignals.geofence("area:1", true, names))
        assertEquals(EventKind.AREA_LEFT, PhoneSignals.geofence("area:1", false, names)?.first)
        assertNull("an area that was removed", PhoneSignals.geofence("area:2", true, names))
    }

    @Test fun aGeofenceExitAfterAStartIsALeaveOnlyForAPlaceKnownAsInside() {
        val names = mapOf("area:1" to "Work", "area:2" to "Gym")::get
        val lines = ArrayList<String>()
        fun exit(id: String) = PhoneSignals.crossing(id, false, names, PhoneFacts::inside) { lines += it }
        // Kept state: at home, left Work earlier, Gym never entered (Android's first check reports both as exits).
        PhoneFacts.post(EventKind.HOME_ENTERED, mapOf(PhoneEventKinds.AT_HOME to EventField(true)))
        PhoneFacts.post(EventKind.AREA_ENTERED, mapOf(PhoneEventKinds.AREA to EventField("Work"), PhoneEventKinds.INSIDE to EventField(true)))
        PhoneFacts.post(EventKind.AREA_LEFT, mapOf(PhoneEventKinds.AREA to EventField("Work"), PhoneEventKinds.INSIDE to EventField(false)))
        assertNull(exit("area:1"))
        assertNull(exit("area:2"))
        assertTrue(lines[0], lines[0].endsWith("ignored: the phone was already outside (Android's check of the watched places)"))
        assertTrue(lines[1], lines[1].contains("ignored: the phone was not known as inside"))
        assertFalse("no place name in the log", lines.any { "Work" in it || "Gym" in it })
        // A real exit: Home is known inside.
        assertEquals(EventKind.HOME_LEFT, exit(PhonePlaces.HOME_ID)?.first)
        assertEquals("Phone events: geofence exit of home: the phone was inside, left", lines.last())
        // An entry is posted as before (the post skips one that repeats the kept state).
        assertEquals(EventKind.AREA_ENTERED, PhoneSignals.crossing("area:2", true, names, PhoneFacts::inside) { lines += it }?.first)
    }

    @Test fun theInterruptionFilterIsDnd() {
        assertEquals(mapOf(PhoneEventKinds.DND to EventField(false), PhoneEventKinds.MODE to EventField("ALL")), PhoneSignals.dnd(NotificationManager.INTERRUPTION_FILTER_ALL))
        assertEquals(EventField(true), PhoneSignals.dnd(NotificationManager.INTERRUPTION_FILTER_PRIORITY)!![PhoneEventKinds.DND])
        assertEquals(EventField("ALARMS"), PhoneSignals.dnd(NotificationManager.INTERRUPTION_FILTER_ALARMS)!![PhoneEventKinds.MODE])
        assertEquals(EventField("NONE"), PhoneSignals.dnd(NotificationManager.INTERRUPTION_FILTER_NONE)!![PhoneEventKinds.MODE])
        assertNull(PhoneSignals.dnd(NotificationManager.INTERRUPTION_FILTER_UNKNOWN))
    }

    @Test fun thePlugIsCharging() {
        assertEquals(mapOf(PhoneEventKinds.CHARGING to EventField(true), PhoneEventKinds.PLUG to EventField("USB")), PhoneSignals.charging(BatteryManager.BATTERY_PLUGGED_USB))
        assertEquals(EventField("WIRELESS"), PhoneSignals.charging(BatteryManager.BATTERY_PLUGGED_WIRELESS)[PhoneEventKinds.PLUG])
        assertEquals(mapOf(PhoneEventKinds.CHARGING to EventField(false)), PhoneSignals.charging(0))
    }

    @Test fun theBatteryIsReportedInTenPercentSteps() {
        assertEquals(87, PhoneSignals.batteryStep(87, null))
        assertNull(PhoneSignals.batteryStep(81, 87))
        assertEquals(79, PhoneSignals.batteryStep(79, 81))
        assertEquals(80, PhoneSignals.batteryStep(80, 79))
        assertNull(PhoneSignals.batteryStep(-1, null))
    }

    @Test fun aFactThatSaysWhatTheStateSaysIsNotRepeatedPerArea() {
        val inWork = mapOf(PhoneEventKinds.AREA to EventField("Work"), PhoneEventKinds.INSIDE to EventField(true))
        val inGym = mapOf(PhoneEventKinds.AREA to EventField("Gym"), PhoneEventKinds.INSIDE to EventField(true))
        assertTrue(PhoneFacts.post(EventKind.AREA_ENTERED, inWork))
        assertFalse("the same again (a restart's initial trigger)", PhoneFacts.post(EventKind.AREA_ENTERED, inWork))
        assertTrue("another area is its own state", PhoneFacts.post(EventKind.AREA_ENTERED, inGym))
        assertTrue(PhoneFacts.post(EventKind.AREA_LEFT, mapOf(PhoneEventKinds.AREA to EventField("Work"), PhoneEventKinds.INSIDE to EventField(false))))
        val e = Events.query().first()
        assertEquals(ActorType.PHONE, e.actor.type)
        assertNull("no watch", e.watch)
    }
}
