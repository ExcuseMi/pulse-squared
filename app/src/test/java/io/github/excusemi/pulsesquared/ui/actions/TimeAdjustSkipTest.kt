package io.github.excusemi.pulsesquared.ui.actions

import io.github.excusemi.pulsesquared.catalog.WatchBusyGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The automatic time adjustment is left out while the watch asks not to be changed (0x28 b8 bit 04). */
class TimeAdjustSkipTest {
    private fun frame(b8: Int) = byteArrayOf(0x28, 5, 0x20, 0, 0, 0xFA.toByte(), 0, 0, b8.toByte(), 0)

    @Test fun skippedOnlyWhileTheWatchIsHeld() {
        val gate = WatchBusyGate()
        val lines = mutableListOf<String>()
        assertFalse(skipWhileBusy("w1", gate) { lines += it })
        gate.onCondition("w1", "AA", frame(0x04))
        assertTrue(skipWhileBusy("w1", gate) { lines += it })
        assertEquals("Time adjustment skipped: the watch asks not to be changed (0x28 b8 bit 04), tried again later [w1]", lines.single())
        assertFalse("another watch", skipWhileBusy("w2", gate) { lines += it })
        assertFalse("no watch", skipWhileBusy("", gate) { lines += it })
        gate.onCondition("w1", "AA", frame(0x03))
        assertFalse("time or home changed on the watch is no hold", skipWhileBusy("w1", gate) { lines += it })
    }
}
