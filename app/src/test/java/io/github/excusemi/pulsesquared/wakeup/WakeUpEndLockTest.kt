package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowPowerManager

/** The lock that keeps the phone awake behind a stopped wake-up buzz: held at once, one lock however often, under its own name. */
@RunWith(RobolectricTestRunner::class)
class WakeUpEndLockTest {
    @Test fun aStopHoldsItAndASecondOneTakesNoSecondLock() {
        val context: Context = ApplicationProvider.getApplicationContext()
        // Another test's stop may have made the lock already: the app keeps one for as long as it runs.
        org.robolectric.util.ReflectionHelpers.setStaticField(WakeUpEndLock::class.java, "lock", null)
        WakeUpEndLock.hold(context)
        assertTrue(WakeUpEndLock.held)
        val first = ShadowPowerManager.getLatestWakeLock()
        WakeUpEndLock.hold(context)
        assertTrue(first === ShadowPowerManager.getLatestWakeLock())
        assertEquals(WakeUpEndLock.TAG, org.robolectric.Shadows.shadowOf(first).tag)
    }
}
