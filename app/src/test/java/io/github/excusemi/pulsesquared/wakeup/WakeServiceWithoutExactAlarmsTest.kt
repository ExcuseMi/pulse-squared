package io.github.excusemi.pulsesquared.wakeup

import android.app.Application
import android.app.ForegroundServiceStartNotAllowedException
import androidx.test.core.app.ApplicationProvider
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/**
 * Review 12-18 slice 02 I2: the wake-up service is not refused up front without exact alarms (an exempt app may still
 * start it); only a foreground start Android refuses falls back (false: the receiver's notification path).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class WakeServiceWithoutExactAlarmsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val normal = WakeUpService.startService

    @After fun tearDown() { WakeUpService.startService = normal; ShadowAlarmManager.setCanScheduleExactAlarms(true) }

    @Test fun withoutExactAlarmsTheStartIsStillTried() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertTrue(WakeUpService.start(app, WakeEvent.Fire(Instant.now())))
        assertNotNull(shadowOf(app).nextStartedService)
    }

    @Test fun aRefusedForegroundStartFallsBack() {
        WakeUpService.startService = { _, _ -> throw ForegroundServiceStartNotAllowedException("not allowed") }
        assertFalse(WakeUpService.start(app, WakeEvent.Fire(Instant.now())))
        assertFalse(WakeUpService.ensure(app))
        WakeUpService.startService = { _, _ -> throw SecurityException("type not allowed") }
        assertFalse(WakeUpService.start(app, WakeEvent.Tick))
        assertTrue(WakeUpService.refused(SecurityException("x")))
        assertFalse(WakeUpService.refused(IllegalStateException("x")))
    }
}
