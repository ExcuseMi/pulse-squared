package io.github.excusemi.pulsesquared.ui.watchhealth

import org.avmedia.gshockapi.io.RunMeasurementCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneLocationFrameTest {
    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    /** The watch-wide switch: bare 0x40 as read on the GBX-H5600 gets bit 0x08 of its first value byte. */
    @Test fun turningItOnWritesTheBareFrame() {
        val read = hex("40 00 00 00 00 00")
        assertFalse(RunMeasurementCodec.parse(read)!!.phoneLocation)
        val written = RunMeasurementCodec.withPhoneLocation(read, true)!!
        assertArrayEquals(hex("40 08 00 00 00 00"), written)
        assertTrue(RunMeasurementCodec.parse(written)!!.phoneLocation)
        assertArrayEquals(read, RunMeasurementCodec.withPhoneLocation(written, false))
        assertEquals(setOf(1), RunMeasurementCodec.FLAG_BYTES)
    }

    @Test fun autoPauseOnlyWhereTheWatchHasIt() {
        assertFalse(WorkoutActivities.hasAutoPause(0x0E))
        assertFalse(WorkoutActivities.hasAutoPause(0x06))
        assertTrue(WorkoutActivities.hasAutoPause(0x01))
        assertTrue(WorkoutActivities.hasDistance(0x02))
        assertFalse(WorkoutActivities.hasDistance(0x06))
        assertFalse(WorkoutActivities.hasDistance(0x0E))
    }
}
