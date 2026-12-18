package io.github.excusemi.pulsesquared.ui.patterns

import org.junit.Assert.assertEquals
import org.junit.Test

/** The phone in Do Not Disturb, the switch turned on: the watch check reads "on", never the value before. */
class VibrateOnlyChangeTest {
    @Test fun theCheckRunsAfterTheValueIsKept() {
        var stored = false
        var seen: Boolean? = null
        val line = vibrateOnlyChange(true, set = { stored = true }, check = { seen = stored })
        assertEquals(true, seen)
        assertEquals("Alert patterns: vibrate only during Do Not Disturb on", line)
    }
}
