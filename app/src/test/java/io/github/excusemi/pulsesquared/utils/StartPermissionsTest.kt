package io.github.excusemi.pulsesquared.utils

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only the watch link's own permissions hold the app back at start; notifications and the others may be denied. */
class StartPermissionsTest {
    private val s = 33
    private val firstStart = { _: String -> false }

    @Test fun theFirstStartAsksOnlyWhatTheLinkNeeds() {
        val ask = StartPermissions.toAsk(s, firstStart)
        assertTrue(Manifest.permission.BLUETOOTH_SCAN in ask && Manifest.permission.BLUETOOTH_CONNECT in ask)
        // Notifications after pairing, location by the feature that uses it.
        assertFalse(Manifest.permission.POST_NOTIFICATIONS in ask || Manifest.permission.ACCESS_COARSE_LOCATION in ask)
    }

    @Test fun notificationsDeniedLetTheAppGoOnAndAreNotAskedAgainAtStart() {
        val granted = setOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_COARSE_LOCATION)
        assertTrue(StartPermissions.linkAllowed(s, granted::contains))
        assertEquals(emptyList<String>(), StartPermissions.toAsk(s, granted::contains))
    }

    @Test fun locationDeniedFromAndroid12IsOptional() {
        val granted = setOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        assertTrue(StartPermissions.linkAllowed(31, granted::contains))
    }

    @Test fun bluetoothDeniedHoldsTheLinkBack() {
        val granted = setOf(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.BLUETOOTH_CONNECT)
        assertFalse(StartPermissions.linkAllowed(s, granted::contains))
        assertEquals(listOf(Manifest.permission.BLUETOOTH_SCAN), StartPermissions.toAsk(s, granted::contains).filter { it.contains("BLUETOOTH") })
    }

    @Test fun beforeAndroid12EitherLocationLetsTheLinkWork() {
        assertTrue(StartPermissions.linkAllowed(30) { it == Manifest.permission.ACCESS_FINE_LOCATION })
        assertFalse(StartPermissions.linkAllowed(30, firstStart))
        assertFalse(Manifest.permission.POST_NOTIFICATIONS in StartPermissions.toAsk(30, firstStart))
    }
}
