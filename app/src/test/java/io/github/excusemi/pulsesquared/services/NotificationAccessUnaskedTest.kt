package io.github.excusemi.pulsesquared.services

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** A watch link that becomes ready without notification access opens no settings page; the App log says so once. */
@RunWith(RobolectricTestRunner::class)
class NotificationAccessUnaskedTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test fun withoutAccessNoSettingsPageOpens() {
        assertFalse(NotificationMonitorService.startService(app))
        assertNull("a settings page opened unasked", shadowOf(app).nextStartedActivity)
    }

    @Test fun theMissingAccessIsLoggedOncePerWatchWhilePhoneNotificationsAreOn() {
        val watch = "gshock-0a1b2c3d4e5f"
        NotificationMonitorService.accessMissingLine(watch, phoneNotificationsOn = true, granted = true)
        assertNull(NotificationMonitorService.accessMissingLine(watch, phoneNotificationsOn = false, granted = false))
        assertNotNull(NotificationMonitorService.accessMissingLine(watch, phoneNotificationsOn = true, granted = false))
        assertNull(NotificationMonitorService.accessMissingLine(watch, phoneNotificationsOn = true, granted = false))
        // Access on, then off again: said again.
        assertNull(NotificationMonitorService.accessMissingLine(watch, phoneNotificationsOn = true, granted = true))
        assertNotNull(NotificationMonitorService.accessMissingLine(watch, phoneNotificationsOn = true, granted = false))
    }
}
