package io.github.excusemi.pulsesquared.almanac

import io.github.excusemi.pulsesquared.sync.H5600Firmware
import org.avmedia.gshockapi.casio.WriteResult
import org.avmedia.gshockapi.io.H5600Version
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Which place each H5600 family watch gets at a time sync, and what is kept of its write; the firmware text keeps its parts. */
@RunWith(RobolectricTestRunner::class)
class AlmanacPlaceTest {
    private val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    /** Without a permission or a choice: the city of the time zone the sync writes, so the watch never has a city without coordinates. */
    @Test fun withoutAPlaceTheTimeZonesCityGoes() {
        val p = AlmanacPlace.placeFor(context, "CASIO DW-H5600", "Europe/Berlin")!!
        assertEquals(52.5 to 13.37, p.latitude to p.longitude)
        assertEquals("the time zone's city", p.from)
        assertNull(AlmanacPlace.placeFor(context, "CASIO DW-H5600", "Etc/UTC"))
        assertNull(AlmanacPlace.placeFor(context, "CASIO GMW-B5000", "Europe/Berlin"))
    }

    /** The GBX-H5600 takes the place too: its tide port is a choice on the watch, not the only source. */
    @Test fun theWholeFamilyTakesThePlace() {
        for (m in listOf("DW-H5600", "GM-H5600", "GBX-H5600")) assertEquals(m, true, AlmanacPlace.hasAlmanac("CASIO $m"))
        assertEquals(false, AlmanacPlace.hasAlmanac("CASIO GMW-B5000"))
    }

    /** With a phone position (made up) that goes, not the city's. */
    @Test @org.robolectric.annotation.Config(sdk = [33]) fun thePhonesPositionGoesWhenAllowed() {
        val app = org.robolectric.Shadows.shadowOf(context as android.app.Application)
        val lm = context.getSystemService(android.location.LocationManager::class.java)
        org.robolectric.Shadows.shadowOf(lm).setProviderEnabled(android.location.LocationManager.GPS_PROVIDER, true)
        org.robolectric.Shadows.shadowOf(lm).setLastKnownLocation(android.location.LocationManager.GPS_PROVIDER, android.location.Location("gps").apply {
            latitude = 10.12345; longitude = 20.0; time = System.currentTimeMillis(); elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos() })
        assertEquals("the time zone's city", AlmanacPlace.placeFor(context, "CASIO GBX-H5600", "Europe/Berlin")!!.from)
        app.grantPermissions(android.Manifest.permission.ACCESS_COARSE_LOCATION, android.Manifest.permission.ACCESS_FINE_LOCATION)
        val p = AlmanacPlace.placeFor(context, "CASIO GBX-H5600", "Europe/Berlin")!!
        assertEquals(10.12 to 20.0, p.latitude to p.longitude)
        assertEquals("the phone", p.from)
    }

    /** A chosen place needs no permission; removed later, Automatic is used again. Made-up places. */
    @Test fun aChosenPlaceIsSentRoundedUntilItIsRemoved() {
        val places = io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.of(context)
        places.addArea("Cabin", 11.23456, 21.98765, 150, id = "area:cabin")
        AlmanacPlace.choose(context, "area:cabin")
        try {
            val p = AlmanacPlace.placeFor(context, "CASIO DW-H5600", "Europe/Berlin")!!
            assertEquals(11.23 to 21.99, p.latitude to p.longitude)
            assertEquals(AlmanacSource.CHOSEN, AlmanacPlace.status(context, W).source)
            // What the watch answered is what the status says.
            for ((result, how) in listOf(WriteResult(true, 0) to AlmanacWrite.CONFIRMED, WriteResult(false, 3) to AlmanacWrite.REFUSED, WriteResult(false) to AlmanacWrite.NO_RESULT)) {
                AlmanacPlace.written(context, W, p, result)
                assertEquals(how, AlmanacPlace.status(context, W).write)
            }
            places.remove("area:cabin")
            assertEquals("the time zone's city", AlmanacPlace.placeFor(context, "CASIO DW-H5600", "Europe/Berlin")!!.from)
            assertEquals(true, AlmanacPlace.status(context, W).gone)
            assertNull(AlmanacPlace.status(context, W).write)
        } finally { places.remove("area:cabin"); AlmanacPlace.choose(context, null) }
        assertEquals(false, AlmanacPlace.status(context, W).gone)
    }

    @Test fun firmwareTextRoundTrips() {
        val v = H5600Version.Version(18, 9, 4)
        assertEquals("18,9,4", H5600Firmware.encode(v))
        assertEquals(v, H5600Firmware.decode("18,9,4"))
        assertEquals(H5600Version.Version(18, null, null), H5600Firmware.decode(H5600Firmware.encode(H5600Version.Version(18, null, null))))
        assertNull(H5600Firmware.decode("x"))
        assertNull(H5600Firmware.decode(null))
    }

    private companion object { const val W = "gshock-test" }
}
