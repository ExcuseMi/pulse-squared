package io.github.excusemi.pulsesquared.services

import android.Manifest
import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The fallback link holder never crashes the app: not started without Bluetooth permission, and its flag follows it. */
@RunWith(RobolectricTestRunner::class)
class LinkForegroundServiceTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test fun withoutTheBluetoothPermissionItIsNotStarted() {
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        LinkForegroundService.start(app, "x")
        assertFalse(LinkForegroundService.running)
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test fun startedItRunsAndItsEndResetsTheFlag() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        LinkForegroundService.start(app, "x")
        assertTrue(LinkForegroundService.running)
        val started = shadowOf(app).nextStartedService
        assertEquals(LinkForegroundService::class.java.name, started.component?.className)
        val service = Robolectric.buildService(LinkForegroundService::class.java, Intent(started)).create().startCommand(0, 1).get()
        assertTrue(shadowOf(service).isLastForegroundNotificationAttached || shadowOf(service).lastForegroundNotification != null)
        Robolectric.buildService(LinkForegroundService::class.java).create().destroy()
        assertFalse(LinkForegroundService.running)
    }
}
