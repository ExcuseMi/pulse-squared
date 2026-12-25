package io.github.excusemi.pulsesquared.almanac

import io.github.excusemi.pulsesquared.sync.H5600Firmware
import org.avmedia.gshockapi.io.H5600Version
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** "Sunrise and sunset here" gives no place while off or for a watch that takes none; the firmware text keeps its parts. */
@RunWith(RobolectricTestRunner::class)
class AlmanacPlaceTest {
    private val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun offOrWithoutTheCapabilityGivesNoPlace() {
        assertNull(AlmanacPlace.placeFor(context, "CASIO DW-H5600", on = false, has = { true }))
        assertNull(AlmanacPlace.placeFor(context, "CASIO GMW-B5000", on = true))
        // On and capable, but no location permission in the test: still nothing.
        assertNull(AlmanacPlace.placeFor(context, "CASIO DW-H5600", on = true))
        assertNull(AlmanacPlace.placeFor(context, "CASIO GBX-H5600", on = true))
    }

    /** The GBX-H5600 takes the place too: its tide port is a choice on the watch, not the only source. */
    @Test fun theWholeFamilyTakesThePlace() {
        for (m in listOf("DW-H5600", "GM-H5600", "GBX-H5600")) assertEquals(m, true, AlmanacPlace.hasAlmanac("CASIO $m"))
        assertEquals(false, AlmanacPlace.hasAlmanac("CASIO GMW-B5000"))
    }

    /** With a phone place (made up) and the switch on, the time sync of a GBX-H5600 is given it; off, nothing. */
    @Test @org.robolectric.annotation.Config(sdk = [33]) fun theGbxGetsThePhonesPlaceOnlyWhileOn() {
        val app = org.robolectric.Shadows.shadowOf(context as android.app.Application)
        app.grantPermissions(android.Manifest.permission.ACCESS_COARSE_LOCATION, android.Manifest.permission.ACCESS_FINE_LOCATION)
        val lm = context.getSystemService(android.location.LocationManager::class.java)
        for (p in listOf(android.location.LocationManager.NETWORK_PROVIDER, android.location.LocationManager.GPS_PROVIDER)) {
            org.robolectric.Shadows.shadowOf(lm).setProviderEnabled(p, true)
            org.robolectric.Shadows.shadowOf(lm).setLastKnownLocation(p, android.location.Location(p).apply {
                latitude = 10.0; longitude = 20.0; time = System.currentTimeMillis(); elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos() })
        }
        assertEquals(10.0 to 20.0, AlmanacPlace.placeFor(context, "CASIO GBX-H5600", on = true))
        assertNull(AlmanacPlace.placeFor(context, "CASIO GBX-H5600", on = false))
    }

    @Test fun offUntilSwitchedOn() {
        assertEquals(false, AlmanacPlace.on(context))
    }

    @Test fun firmwareTextRoundTrips() {
        val v = H5600Version.Version(18, 9, 4)
        assertEquals("18,9,4", H5600Firmware.encode(v))
        assertEquals(v, H5600Firmware.decode("18,9,4"))
        assertEquals(H5600Version.Version(18, null, null), H5600Firmware.decode(H5600Firmware.encode(H5600Version.Version(18, null, null))))
        assertNull(H5600Firmware.decode("x"))
        assertNull(H5600Firmware.decode(null))
    }
}
