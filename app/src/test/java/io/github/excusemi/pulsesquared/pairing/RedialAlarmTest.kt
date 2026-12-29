package io.github.excusemi.pulsesquared.pairing

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Each watch has its own reconnect alarm: two watches whose old request codes collided keep both. */
@RunWith(RobolectricTestRunner::class)
class RedialAlarmTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val manager get() = context.getSystemService(AlarmManager::class.java)

    @Test fun twoWatchesWithTheSameOldCodeKeepTheirOwnAlarm() {
        val a = "AA:BB:CC:DD:EE:01"
        // A second address whose hash had the same low byte (the old request code).
        val b = (2..0xFFFF).asSequence().map { "AA:BB:CC:DD:%02X:%02X".format(it shr 8, it and 0xFF) }
            .first { it != a && (it.hashCode() and 0xFF) == (a.hashCode() and 0xFF) }
        RedialAlarm.set(context, a, 1_000_000L)
        RedialAlarm.set(context, b, 2_000_000L)
        val alarms = shadowOf(manager).scheduledAlarms
        assertEquals(setOf(a, b), alarms.map { shadowOf(it.operation).savedIntent.getStringExtra(RedialAlarm.EXTRA_ADDRESS) }.toSet())
        // Cancelling one leaves the other.
        RedialAlarm.cancel(context, a)
        val left = shadowOf(manager).scheduledAlarms.map { shadowOf(it.operation).savedIntent.getStringExtra(RedialAlarm.EXTRA_ADDRESS) }
        assertEquals(listOf(b), left)
        assertNotEquals(RedialAlarm.intent(context, a).data, RedialAlarm.intent(context, b).data)
        RedialAlarm.cancel(context, b)
    }

    @Test fun eachWatchHasItsOwnWakeLockAndLettingItGoTwiceIsHarmless() {
        val a = "AA:BB:CC:DD:EE:11"
        val b = "AA:BB:CC:DD:EE:12"
        RedialAlarm.hold(context, a)
        val lockA = org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock()
        RedialAlarm.hold(context, b)
        val lockB = org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock()
        assertNotEquals(lockA, lockB)
        RedialAlarm.hold(context, a.lowercase())
        RedialAlarm.release(a)
        assertEquals("one release ends two holds", false, lockA.isHeld)
        assertEquals("the other watch's try goes on", true, lockB.isHeld)
        RedialAlarm.release(a)
        RedialAlarm.release("AA:BB:CC:DD:EE:13")
        RedialAlarm.release(b)
        assertEquals(false, lockB.isHeld)
    }
}
