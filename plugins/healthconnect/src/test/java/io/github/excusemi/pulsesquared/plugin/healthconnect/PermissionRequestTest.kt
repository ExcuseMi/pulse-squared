package io.github.excusemi.pulsesquared.plugin.healthconnect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Turning the plugin on asks for Health Connect's write permissions at once: the host can do it only when the plugin
 * declares them, checks them itself (they are not runtime permissions before Android 14) and gives Health Connect's own
 * request screen. Without these the person had to open the plugin's screen and press "Allow".
 */
class PermissionRequestTest {
    @Test fun theWritePermissionsAreDeclaredWithTheirOwnCheckAndRequestScreen() {
        val declared = HealthConnectPlugin.ACCESS.androidPermissions.map { it.name }.toSet()
        assertEquals("every record type and the route", HealthConnectSink.permissions(RecordType.entries.toSet()) + "android.permission.health.WRITE_EXERCISE_ROUTE", declared)
        assertEquals(declared, HealthConnectPlugin.ALL_PERMISSIONS)
        assertTrue("routes are read through the host", io.github.excusemi.pulsesquared.plugin.api.DataUse.ROUTES in HealthConnectPlugin.ACCESS.reads)
        assertTrue(HealthConnectPlugin.ACCESS.androidPermissions.all { it.reason.isNotBlank() })
        val own = HealthConnectPlugin::class.java.declaredMethods.map { it.name }.toSet()
        assertTrue("Health Connect's own request screen for the host", "permissionIntent" in own)
        assertTrue("its own check of what is granted", "missingPermissions" in own)
    }
}
