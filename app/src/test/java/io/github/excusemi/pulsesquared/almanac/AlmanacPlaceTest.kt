package io.github.excusemi.pulsesquared.almanac

import io.github.excusemi.pulsesquared.sync.H5600Firmware
import org.avmedia.gshockapi.io.H5600Version
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** "Sunrise and sunset here" gives no place while off or for a watch with a tide port; the firmware text keeps its parts. */
@RunWith(RobolectricTestRunner::class)
class AlmanacPlaceTest {
    private val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun offOrWithoutTheCapabilityGivesNoPlace() {
        assertNull(AlmanacPlace.placeFor(context, "CASIO DW-H5600", on = false, has = { true }))
        assertNull(AlmanacPlace.placeFor(context, "CASIO GBX-H5600", on = true))
        // On and capable, but no location permission in the test: still nothing.
        assertNull(AlmanacPlace.placeFor(context, "CASIO DW-H5600", on = true))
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
