package io.github.excusemi.pulsesquared.messages

import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds
import java.time.LocalTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "Travel by" for {eta}: the choice as set, or Automatic from the phone's events today; car and bike by road. */
class TravelTest {
    private val day = 1_000_000L
    private fun ev(kind: EventKind, at: Long, activity: String? = null) = Event("e$at", kind, Actor.phone(), at, "",
        fields = activity?.let { mapOf(PhoneEventKinds.ACTIVITY to EventField(it)) } ?: emptyMap())

    @Test fun aChoiceIsKept() {
        assertEquals(Travel.BIKE, Travel.resolve(Travel.BIKE, drivingNow = true, emptyList(), day))
        assertEquals(Travel.WALK, Travel.resolve(Travel.WALK, drivingNow = true, emptyList(), day))
        assertEquals(Travel.CAR, Travel.resolve(Travel.CAR, drivingNow = false, emptyList(), day))
        assertEquals(Travel.AUTO, Travel.of(null))
        assertEquals(Travel.BIKE, Travel.of("bike"))
    }

    @Test fun automaticDrivingNowIsTheCar() = assertEquals(Travel.CAR, Travel.resolve(Travel.AUTO, drivingNow = true, emptyList(), day))

    /** At the pool, the car parked: it came by car today, so home by car, not at walking speed. */
    @Test fun automaticTheWayYouCame() {
        val cameByCar = listOf(ev(EventKind.PHONE_ACTIVITY_CHANGED, day + 900, "WALKING"), ev(EventKind.DRIVING_STOPPED, day + 800), ev(EventKind.DRIVING_STARTED, day + 500))
        assertEquals(Travel.CAR, Travel.resolve(Travel.AUTO, drivingNow = false, cameByCar, day))
        val cameByBike = listOf(ev(EventKind.PHONE_ACTIVITY_CHANGED, day + 900, "STILL"), ev(EventKind.PHONE_ACTIVITY_CHANGED, day + 700, "ON_BICYCLE"), ev(EventKind.DRIVING_STOPPED, day + 100))
        assertEquals(Travel.BIKE, Travel.resolve(Travel.AUTO, drivingNow = false, cameByBike, day))
        val inVehicle = listOf(ev(EventKind.PHONE_ACTIVITY_CHANGED, day + 700, "IN_VEHICLE"))
        assertEquals(Travel.CAR, Travel.resolve(Travel.AUTO, drivingNow = false, inVehicle, day))
    }

    @Test fun automaticNothingTodayIsOnFoot() {
        val yesterday = listOf(ev(EventKind.PHONE_ACTIVITY_CHANGED, day + 10, "WALKING"), ev(EventKind.DRIVING_STOPPED, day - 100))
        assertNull(Travel.cameBy(yesterday, day))
        assertEquals(Travel.WALK, Travel.resolve(Travel.AUTO, drivingNow = false, yesterday, day))
    }

    /** By road: the straight distance times 1.3 for car and bike, at 50, 15 and 5 km/h. */
    @Test fun arrivalTimeByMode() {
        val noon = LocalTime.of(12, 0)
        // 10 km straight: 13 km by road, 15.6 min by car, 52 min by bike; 120 min on foot.
        assertEquals("12:16", MessagePlaceholders.eta(noon, 10.0, Travel.CAR, hour24 = true, Locale.UK))
        assertEquals("12:52", MessagePlaceholders.eta(noon, 10.0, Travel.BIKE, hour24 = true, Locale.UK))
        assertEquals("14:00", MessagePlaceholders.eta(noon, 10.0, Travel.WALK, hour24 = true, Locale.UK))
        val v = MessagePlaceholders.values(Whereabouts("Zwembad", 10.0, driving = false, travel = Travel.BIKE), noon, miles = false, hour24 = true, Locale.UK)
        assertEquals("12:52", v["eta"])
        assertEquals("bike", v[MessagePlaceholders.TRAVEL])
    }
}
