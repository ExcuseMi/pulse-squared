package io.github.excusemi.pulsesquared.services

import android.Manifest
import android.app.Application
import android.location.Location
import android.location.LocationManager
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.services.PositionRules.FUSED
import io.github.excusemi.pulsesquared.services.PositionRules.GPS
import io.github.excusemi.pulsesquared.services.PositionRules.NETWORK
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The one reader of the phone's position: which provider, which of several positions, and what is kept. Places are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PhonePositionTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val lm = app.getSystemService(LocationManager::class.java)
    private val now = System.currentTimeMillis()

    private fun allow(vararg p: String) = shadowOf(app).grantPermissions(*p)
    private fun at(provider: String, lat: Double, ageMs: Long) = Location(provider).apply {
        latitude = lat; longitude = 20.0; accuracy = 30f; time = now - ageMs; elapsedRealtimeNanos = 1
    }
    private fun known(provider: String, lat: Double, ageMs: Long) {
        shadowOf(lm).setProviderEnabled(provider, true)
        shadowOf(lm).setLastKnownLocation(provider, at(provider, lat, ageMs))
    }

    @Test fun aRoughPositionAsksTheNetworkThenGps() {
        val all = listOf(GPS, NETWORK, FUSED, "passive")
        assertEquals(listOf(NETWORK, GPS), PositionRules.order(PositionNeed.ROUGH, all, 34, fine = true))
        assertEquals(listOf(FUSED, GPS), PositionRules.order(PositionNeed.ROUGH, listOf(GPS, FUSED), 34, fine = true))
        // For the watch's sunrise the network alone; GPS only when it is the only one on.
        assertEquals(listOf(NETWORK), PositionRules.order(PositionNeed.CHEAP, all, 34, fine = true))
        assertEquals(listOf(GPS), PositionRules.order(PositionNeed.CHEAP, listOf(GPS, FUSED), 34, fine = true))
        assertEquals(listOf(GPS), PositionRules.order(PositionNeed.ROUGH, listOf(GPS, FUSED), 30, fine = true))
        assertEquals(emptyList<String>(), PositionRules.order(PositionNeed.ROUGH, listOf("passive"), 34, fine = true))
    }

    @Test fun theApproximatePermissionLeavesGpsOutBeforeAndroid12() {
        assertEquals(listOf(NETWORK), PositionRules.order(PositionNeed.ROUGH, listOf(GPS, NETWORK), 30, fine = false))
        assertEquals(listOf(NETWORK, GPS), PositionRules.order(PositionNeed.ROUGH, listOf(GPS, NETWORK), 31, fine = false))
    }

    @Test fun theOtherNeeds() {
        val all = listOf(GPS, NETWORK, FUSED)
        assertEquals(listOf(FUSED, GPS), PositionRules.order(PositionNeed.USUAL, all, 34, fine = true))
        assertEquals(listOf(NETWORK, GPS), PositionRules.order(PositionNeed.USUAL, all, 30, fine = true))
        assertEquals(listOf(FUSED, NETWORK), PositionRules.order(PositionNeed.PRECISE, all, 34, fine = true))
        assertEquals(listOf(GPS, NETWORK), PositionRules.order(PositionNeed.PRECISE, all, 30, fine = true))
        assertEquals(listOf(NETWORK), PositionRules.order(PositionNeed.PRECISE, listOf(NETWORK), 34, fine = true))
    }

    /** What the light's and the face's place rules read: an old GPS position never takes the place of a newer one. */
    @Test @Config(sdk = [26, 33]) fun theNewestWinsByItsAge() {
        allow(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        known(LocationManager.GPS_PROVIDER, 40.0, 3 * 60 * 60_000)
        known(LocationManager.NETWORK_PROVIDER, 10.0, 60_000)
        assertEquals(10.0, PhonePosition.newest(app)!!.lat, 0.0)
    }

    @Test @Config(sdk = [26, 33]) fun gpsAloneCountsToo() {
        allow(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        known(LocationManager.GPS_PROVIDER, 40.0, 60_000)
        assertEquals(40.0, PhonePosition.newest(app)!!.lat, 0.0)
    }

    /** After a restart Android knows none: the app's own last one, with its age. Without the permission nothing. */
    @Test @Config(sdk = [33]) fun theLastOneIsKept() {
        allow(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        known(LocationManager.NETWORK_PROVIDER, 10.0, 60_000)
        PhonePosition.newest(app)
        shadowOf(lm).setLastKnownLocation(LocationManager.NETWORK_PROVIDER, null)
        assertEquals(PhoneFix(10.0, 20.0, 1_000f, now - 60_000), PhonePosition.newest(app))
        // An older one of Android's does not replace it.
        known(LocationManager.GPS_PROVIDER, 40.0, 60 * 60_000)
        assertEquals(10.0, PhonePosition.newest(app)!!.lat, 0.0)
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        assertNull(PhonePosition.newest(app))
    }

    /** The network gives nothing in time: GPS is asked; on Android 8 and 9 too. */
    @Test @Config(sdk = [26, 28, 30, 33]) fun aFreshOneFallsBackToGps() {
        allow(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(lm).setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        val fix = runBlocking {
            val asked = async(Dispatchers.IO) { PhonePosition.fresh(app, PositionNeed.ROUGH, eachMs = 400) }
            val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (!asked.isCompleted && System.nanoTime() < until) {
                shadowOf(lm).simulateLocation(at(LocationManager.GPS_PROVIDER, 40.0, 0))
                shadowOf(android.os.Looper.getMainLooper()).idle()
                Thread.sleep(20)
            }
            asked.await()
        }
        assertEquals(40.0, fix!!.lat, 0.0)
    }

    /** Android's location setting: high accuracy, battery saving, device only, off; for an automatic sync and one the person asked for. */
    @Test fun theLocationSettingDecidesWhatIsAsked() {
        fun asked(need: PositionNeed, vararg on: String) = PositionRules.order(need, on.toList() + "passive", 26, fine = true)
        assertEquals(listOf(NETWORK), asked(PositionNeed.CHEAP, GPS, NETWORK))
        assertEquals(listOf(NETWORK, GPS), asked(PositionNeed.SEARCH, GPS, NETWORK))
        assertEquals(listOf(NETWORK), asked(PositionNeed.CHEAP, NETWORK))
        assertEquals(listOf(NETWORK), asked(PositionNeed.SEARCH, NETWORK))
        assertEquals(listOf(GPS), asked(PositionNeed.CHEAP, GPS))
        assertEquals(listOf(GPS), asked(PositionNeed.SEARCH, GPS))
        assertEquals(emptyList<String>(), asked(PositionNeed.CHEAP))
        assertEquals(emptyList<String>(), asked(PositionNeed.SEARCH))
    }

    /** GPS alone gives nothing: the wait ends with the total time, and it is remembered until one is found. */
    @Test @Config(sdk = [26, 33]) fun gpsAloneEndsWithTheTotalTime() {
        allow(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(lm).setProviderEnabled(LocationManager.NETWORK_PROVIDER, false)
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        val told = mutableListOf<Pair<String, Boolean>>()
        assertNull(runBlocking { PhonePosition.fresh(app, PositionNeed.SEARCH, totalMs = 300) { p, _, ok -> told += p to ok } })
        assertEquals(listOf(GPS to false), told)
        assertEquals(true, PhonePosition.gpsFailedAgoMs(app)!! < 60_000)
    }

    /** One found in another time zone does not count; back in that zone it does. Android's own of before the change neither. */
    @Test @Config(sdk = [33]) fun anotherTimeZoneDropsTheLastOne() {
        allow(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        val zone = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/Berlin"))
            known(LocationManager.GPS_PROVIDER, 10.12345, 60_000)
            assertEquals(10.12345, PhonePosition.here(app)!!.lat, 0.0)
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Tokyo"))
            assertNull(PhonePosition.here(app))
            assertEquals("the others still get it", 10.12345, PhonePosition.newest(app)!!.lat, 0.0)
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/Berlin"))
            assertEquals("kept to about 1 km", 10.12, PhonePosition.here(app)!!.lat, 0.0)
        } finally { java.util.TimeZone.setDefault(zone) }
    }

    /** A workout's position is kept too, rounded, whatever its age later. */
    @Test @Config(sdk = [33]) fun aWorkoutsPositionIsKept() {
        allow(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        PhonePosition.seen(app, PhoneFix(10.12345, 20.0, 5f, now - 3 * 24 * 60 * 60_000L))
        assertEquals(PhoneFix(10.12, 20.0, 1_000f, now - 3 * 24 * 60 * 60_000L), PhonePosition.here(app))
        assertNull(PhonePosition.newestExact(app))
    }

    @Test fun withoutThePermissionNothingIsAsked() {
        assertNull(runBlocking { PhonePosition.fresh(app, PositionNeed.PRECISE) })
    }
}
