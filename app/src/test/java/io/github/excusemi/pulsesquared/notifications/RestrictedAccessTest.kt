package io.github.excusemi.pulsesquared.notifications

import android.app.AppOpsManager.MODE_ALLOWED
import android.app.AppOpsManager.MODE_ERRORED
import android.content.pm.PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE
import android.content.pm.PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE
import android.content.pm.PackageInstaller.PACKAGE_SOURCE_OTHER
import android.content.pm.PackageInstaller.PACKAGE_SOURCE_STORE
import android.content.pm.PackageInstaller.PACKAGE_SOURCE_UNSPECIFIED
import org.junit.Assert.assertEquals
import org.junit.Test

/** When the restricted settings steps show before notification access: install source x Android version x granted. */
class RestrictedAccessTest {
    private val pi = "com.google.android.packageinstaller"

    private fun show(sdk: Int, source: Int?, granted: Boolean = false, installer: String? = null, op: Int? = null) =
        RestrictedAccess.showSteps(sdk, granted, source, installer, op)

    @Test fun fromAFileOnAndroid13AndLater() {
        for (sdk in listOf(33, 34, 35, 36)) for (source in listOf(PACKAGE_SOURCE_DOWNLOADED_FILE, PACKAGE_SOURCE_LOCAL_FILE)) {
            assertEquals("sdk $sdk source $source", true, show(sdk, source, installer = pi))
            assertEquals("granted sdk $sdk source $source", false, show(sdk, source, granted = true, installer = pi))
        }
    }

    @Test fun neverBelowAndroid13() {
        for (sdk in listOf(26, 30, 31, 32)) {
            assertEquals(false, show(sdk, PACKAGE_SOURCE_DOWNLOADED_FILE))
            assertEquals(false, show(sdk, null, installer = pi, op = MODE_ERRORED))
        }
    }

    @Test fun neverForStoreOrSessionInstalls() {
        // Play, Obtainium and other session installers: store, other or unspecified.
        for (sdk in listOf(33, 34, 35)) {
            assertEquals(false, show(sdk, PACKAGE_SOURCE_STORE, installer = "com.android.vending"))
            assertEquals(false, show(sdk, PACKAGE_SOURCE_OTHER, installer = "dev.imranr.obtainium"))
            assertEquals(false, show(sdk, PACKAGE_SOURCE_UNSPECIFIED, installer = "dev.imranr.obtainium"))
        }
    }

    @Test fun noSourceFallsBackToTheInstaller() {
        assertEquals(true, show(33, null, installer = pi))
        assertEquals(true, show(34, null, installer = "com.samsung.android.packageinstaller"))
        assertEquals(false, show(33, null, installer = "com.android.vending"))
        assertEquals(false, show(33, null, installer = null))
    }

    @Test fun theOpDecidesWhereAndroidKeepsItThere() {
        // Refused: restricted whatever the source.
        assertEquals(true, show(33, PACKAGE_SOURCE_STORE, op = MODE_ERRORED))
        assertEquals(false, show(33, PACKAGE_SOURCE_STORE, granted = true, op = MODE_ERRORED))
        // Allowed on Android 13 and 14: restricted settings were allowed already.
        assertEquals(false, show(33, PACKAGE_SOURCE_DOWNLOADED_FILE, op = MODE_ALLOWED))
        assertEquals(false, show(34, PACKAGE_SOURCE_LOCAL_FILE, op = MODE_ALLOWED))
        // Android 15 and later keep the block elsewhere: the op saying allowed does not count.
        assertEquals(true, show(35, PACKAGE_SOURCE_DOWNLOADED_FILE, op = MODE_ALLOWED))
    }
}
