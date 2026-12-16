package io.github.excusemi.pulsesquared.phoneevents

import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Android drops every geofence when location is turned off (or Play services restart) and says so once
 * (GEOFENCE_NOT_AVAILABLE). Home and areas are watched again then, and once location is back when that was refused;
 * not only after the process dies.
 */
@RunWith(RobolectricTestRunner::class)
class GeofenceRewatchTest {
    private class FakeSensing : PhoneSensing {
        override val supported = setOf(Sensing.PLACES, Sensing.POSITION)
        var watched = 0
        var refuse = false
        override fun startActivity(app: Context, to: PendingIntent, onRefused: (String) -> Unit) = Unit
        override fun stopActivity(app: Context, to: PendingIntent) = Unit
        override fun startSleep(app: Context, to: PendingIntent, onRefused: (String) -> Unit) = Unit
        override fun stopSleep(app: Context, to: PendingIntent) = Unit
        override fun watchPlaces(app: Context, places: List<Place>, to: (String?) -> PendingIntent, onRefused: (String) -> Unit, done: () -> Unit) {
            watched++
            if (refuse) onRefused("location off")
        }
        override fun stopPlaces(app: Context, to: (String?) -> PendingIntent) = Unit
        override suspend fun position(app: Context, precise: Boolean): PhoneFix? = null
        override fun read(kind: Sensing, intent: Intent): List<Sensed> = listOf(Sensed.Problem("GEOFENCE_NOT_AVAILABLE"))
    }

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val fake = FakeSensing()
    private var caps: Set<Sensing> = emptySet()

    @Before fun setUp() {
        caps = SensingSupport.caps
        SensingSupport.caps = Sensing.entries.toSet()
        PhoneEventsRuntime.sensingForTest = fake
        shadowOf(app).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        PhoneEventsRuntime.settings(app).setOn(PhoneSource.HOME)
        PhonePlaces.of(app).setHome(50.0 + Math.random(), 4.0)
    }

    @After fun tearDown() {
        PhoneEventsRuntime.settings(app).setOff(PhoneSource.HOME)
        PhoneEventsRuntime.apply(app)
        PhoneEventsRuntime.sensingForTest = null
        SensingSupport.caps = caps
    }

    private fun geofenceError() = PhoneEventsRuntime.onIntent(app, Intent("io.github.excusemi.pulsesquared.PHONE_GEOFENCE"))

    @Test fun aGeofenceErrorWatchesThePlacesAgain() {
        PhoneEventsRuntime.apply(app)
        assertEquals(1, fake.watched)
        PhoneEventsRuntime.apply(app)
        assertEquals("unchanged places are not asked for twice", 1, fake.watched)
        geofenceError()
        assertEquals(2, fake.watched)
        PhoneEventsRuntime.apply(app)
        assertEquals(2, fake.watched)
    }

    @Test fun refusedWhileLocationIsOffTheyAreWatchedWhenItIsBack() {
        PhoneEventsRuntime.apply(app)
        fake.refuse = true
        geofenceError()
        assertEquals(2, fake.watched)
        fake.refuse = false
        app.sendBroadcast(Intent(LocationManager.PROVIDERS_CHANGED_ACTION))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(3, fake.watched)
        // Watched again: another providers change asks for nothing.
        app.sendBroadcast(Intent(LocationManager.PROVIDERS_CHANGED_ACTION))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(3, fake.watched)
    }
}
