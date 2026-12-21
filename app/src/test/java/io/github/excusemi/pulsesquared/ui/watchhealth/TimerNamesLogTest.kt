package io.github.excusemi.pulsesquared.ui.watchhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** A timer's own name is the person's text: the App log gives its length, never the text (review 12-18 slice 13 L5). */
class TimerNamesLogTest {
    @Test fun theOwnNameIsCounted() {
        assertEquals("an own name, length 7", TimerNames.logName(2, "MUMMEDS"))
        assertEquals("\"WORKOUT_2\"", TimerNames.logName(2, ""))
        assertEquals("\"WORKOUT_3\"", TimerNames.logName(3, "WORKOUT_3"))
    }

    @Test fun theFrameKeepsCodeAndTimerOnly() {
        val f = byteArrayOf(0x44, 2) + "MUMMEDS".toByteArray() + ByteArray(3)
        val line = TimerNames.logFrame(f)
        assertEquals("44 02 + 10 name bytes", line)
        assertFalse(line.contains("4D 55"))
    }
}
