package io.github.excusemi.pulsesquared.update

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.session.KeepConnected
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Review 12-18 slice 01 M5: after an app update a kept watch gets a redial alarm too, so a process frozen before the
 * in-process wait ends still reconnects it.
 */
@RunWith(RobolectricTestRunner::class)
class UpdateReconnectAlarmTest {
    private val address = "AA:00:00:00:00:09"

    @After fun tearDown() = KeepConnected.resetForTest()

    @Test fun aKeptWatchGetsARedialAlarmAfterTheUpdate() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        KeepConnected.resetForTest(address)
        val now = System.currentTimeMillis()
        assertEquals(listOf(address), UpdatedReceiver.backstop(context, now))
        val alarm = shadowOf(context.getSystemService(AlarmManager::class.java)).nextScheduledAlarm
        assertTrue("an alarm is set", alarm != null)
        assertEquals(now + UpdatedReceiver.BACKSTOP_AFTER_MS, alarm!!.triggerAtTime)
        val intent = shadowOf(alarm.operation).savedIntent
        assertTrue("its own line", intent.getBooleanExtra(io.github.excusemi.pulsesquared.pairing.RedialAlarm.EXTRA_AFTER_UPDATE, false))
        assertEquals("Reconnect: after the update the watch is not back yet: the tries go on",
            io.github.excusemi.pulsesquared.pairing.CompanionDeviceCoordinator.redialLine(true, "5 min"))
    }
}
