package io.github.excusemi.pulsesquared.wakeup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A change of the full-screen alarm permission is one log line; no change is none. */
class FullScreenWatchTest {
    @Test fun aLossIsOneLine() {
        assertEquals("Full-screen alarm: Android took it away (app start, 0.1.252, installed by io.github.excusemi.pulsesquared); the wake-up alarm rings without its screen until it is allowed again",
            FullScreenWatch.line(true, false, "app start", "0.1.252", "io.github.excusemi.pulsesquared"))
    }

    @Test fun noChangeIsNoLine() {
        assertNull(FullScreenWatch.line(true, true, "app back", "1", null))
        assertNull(FullScreenWatch.line(false, false, "app back", "1", null))
    }

    @Test fun theFirstCheckAndARegainAreLogged() {
        assertEquals("Full-screen alarm: not allowed (app start, 1)", FullScreenWatch.line(null, false, "app start", "1", null))
        assertEquals("Full-screen alarm: allowed again (app back, 1)", FullScreenWatch.line(false, true, "app back", "1", null))
    }
}
