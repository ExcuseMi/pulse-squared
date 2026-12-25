package io.github.excusemi.pulsesquared.permissions

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager

/** The Permissions page's rows: every manifest permission has one, and a runtime and a special-access row ask right. */
@RunWith(RobolectricTestRunner::class)
class AppPermissionsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test fun everyManifestPermissionHasARowOrIsNamedNotAsked() {
        val requested = AppPermissions.requested(app)
        assertTrue("the manifest was read", Manifest.permission.USE_FULL_SCREEN_INTENT in requested)
        assertEquals("a permission in the manifest with no row on the Permissions page (or in NOT_ASKED)", emptyList<String>(),
            requested.filterNot { AppPermissions.covered(it, app.packageName) })
    }

    @Test fun missingFirstThenNotNeededThenAllowed() {
        val rows = listOf(
            PermissionStatus(AppPermission.BLUETOOTH, granted = true, needed = true),
            PermissionStatus(AppPermission.SMS, granted = false, needed = false),
            PermissionStatus(AppPermission.FULL_SCREEN, granted = false, needed = true),
        )
        assertEquals(listOf(AppPermission.FULL_SCREEN, AppPermission.SMS, AppPermission.BLUETOOTH), AppPermissions.ordered(rows).map { it.permission })
        assertEquals(1, AppPermissions.attention(rows))
    }

    @Test fun fullScreenAndExactAlarmAreNeededWhileThePhoneRings() {
        val phone = AppPermissions.Features(wakeAlarm = true, phoneAlarm = true)
        assertTrue(AppPermissions.needed(AppPermission.FULL_SCREEN, phone))
        assertTrue(AppPermissions.needed(AppPermission.EXACT_ALARM, phone))
        assertFalse(AppPermissions.needed(AppPermission.FULL_SCREEN, AppPermissions.Features(wakeAlarm = true)))
        assertFalse(AppPermissions.needed(AppPermission.EXACT_ALARM, AppPermissions.Features()))
    }

    /** Phone calls: never missed by something on, allowed only with all three, and only the missing ones are asked. */
    @Test fun phoneCallsAreOptionalAndAskOnlyWhatIsMissing() {
        val calls = AppPermission.CALLS
        assertFalse(AppPermissions.needed(calls, AppPermissions.Features(phoneNotifications = true)))
        assertEquals(calls.manifest, AppPermissions.runtimeAsk(app, calls)!!.toList())
        shadowOf(app).grantPermissions(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CONTACTS)
        assertFalse(AppPermissions.granted(app, calls))
        assertEquals(listOf(Manifest.permission.READ_CALL_LOG), AppPermissions.runtimeAsk(app, calls)!!.toList())
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALL_LOG)
        assertTrue(AppPermissions.granted(app, calls))
    }

    /** A runtime row: its state follows Android's grant, Allow asks with Android's dialog for the permission itself. */
    @Test fun activityRecognitionIsAskedWithTheDialog() {
        shadowOf(app).denyPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        assertFalse(AppPermissions.granted(app, AppPermission.ACTIVITY))
        val stepProof = AppPermissions.Features(wakeAlarm = true, phoneAlarm = true, stepProof = true)
        assertEquals(PermissionState.MISSING, PermissionStatus(AppPermission.ACTIVITY, false, AppPermissions.needed(AppPermission.ACTIVITY, stepProof)).state)
        var asked: Array<String>? = null
        AppPermissions.request(app, AppPermission.ACTIVITY) { asked = it }
        assertArrayEquals(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION), asked)
        assertNull("no settings page for a runtime permission", shadowOf(app).nextStartedActivity)
        shadowOf(app).grantPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        assertTrue(AppPermissions.granted(app, AppPermission.ACTIVITY))
    }

    /** A special-access row: its state follows Android's switch, Allow opens Android's own page for this app. */
    @Test fun exactAlarmsOpenTheirSystemPage() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertFalse(AppPermissions.granted(app, AppPermission.EXACT_ALARM))
        var asked = false
        AppPermissions.request(app, AppPermission.EXACT_ALARM) { asked = true }
        assertFalse("no dialog for a special access", asked)
        val opened = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, opened.action)
        assertEquals("package:${app.packageName}", opened.dataString)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        assertTrue(app.getSystemService(AlarmManager::class.java).canScheduleExactAlarms())
        assertTrue(AppPermissions.granted(app, AppPermission.EXACT_ALARM))
    }

    @Test fun fullScreenOpensItsOwnPage() {
        assertEquals(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, AppPermissions.settingsIntent(app, AppPermission.FULL_SCREEN).action)
    }

    @Test fun healthConnectWithSharingOffIsNotNeededNotAllowed() {
        val granted = AppPermissions.granted(app, AppPermission.HEALTH_CONNECT)
        assertFalse(granted)
        val needed = AppPermissions.needed(AppPermission.HEALTH_CONNECT, AppPermissions.Features(healthConnect = false))
        assertEquals(PermissionState.NOT_NEEDED, PermissionStatus(AppPermission.HEALTH_CONNECT, granted, needed).state)
    }
}
