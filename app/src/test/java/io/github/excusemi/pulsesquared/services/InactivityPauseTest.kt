package io.github.excusemi.pulsesquared.services

import android.os.Looper
import io.github.excusemi.pulsesquared.overlayOpen
import kotlin.time.Duration.Companion.milliseconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * The 3-minute timeout that sends the app to Today waits while a sheet or dialog is open (the alarm editor: its touches
 * do not reach the page), and goes on once it is closed.
 */
@RunWith(RobolectricTestRunner::class)
class InactivityPauseTest {
    /** One timeout further: the handler compares the real clock, the main looper runs its delay. */
    private fun step() {
        Thread.sleep(130)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
    }

    @Test fun waitsWhileASheetIsOpenThenGoesOn() {
        var open = true
        var fired = 0
        val h = InactivityHandler(100.milliseconds, paused = { open }) { fired++ }
        h.startMonitoring()
        shadowOf(Looper.getMainLooper()).idle()
        step()
        assertEquals(0, fired)
        step()
        assertEquals(0, fired)
        open = false
        step()
        assertEquals(1, fired)
        h.stopMonitoring()
    }

    /** A sheet closed just before the deadline: the page gets the focus back and the full time starts again. */
    @Test fun aSheetClosedJustBeforeTheDeadlineStartsTheTimeAgain() {
        var open = true
        var fired = 0
        val h = InactivityHandler(100.milliseconds, paused = { open }) { fired++ }
        h.startMonitoring()
        val looper = shadowOf(Looper.getMainLooper())
        looper.idle()
        Thread.sleep(90)
        looper.idleFor(Duration.ofMillis(90))
        // Closed at 90 of 100 ms.
        open = false
        h.pageFocusChanged(true)
        Thread.sleep(30)
        looper.idleFor(Duration.ofMillis(30))
        assertEquals("not at the old deadline", 0, fired)
        Thread.sleep(100)
        looper.idleFor(Duration.ofMillis(100))
        assertEquals("a full timeout after the close", 1, fired)
        // Losing the focus starts nothing.
        h.pageFocusChanged(false)
        h.stopMonitoring()
    }

    @Test fun overlayOnlyWhileTheAppIsInFront() {
        assertTrue(overlayOpen(resumed = true, pageHasFocus = false))
        assertFalse(overlayOpen(resumed = true, pageHasFocus = true))
        // In the background the page has no focus either: the timeout works as before.
        assertFalse(overlayOpen(resumed = false, pageHasFocus = false))
        // Split screen: the other app has the focus, no sheet of ours.
        assertFalse(overlayOpen(resumed = true, pageHasFocus = false, multiWindow = true))
    }
}
