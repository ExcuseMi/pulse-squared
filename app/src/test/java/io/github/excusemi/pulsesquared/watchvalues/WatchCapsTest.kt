package io.github.excusemi.pulsesquared.watchvalues

import org.avmedia.gshockapi.driver.Keys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A watch with a driver is asked by capability; any other watch keeps the model table's answer (the fallback). */
class WatchCapsTest {
    @Test fun theDriverAnswersForItsWatchesAndTheModelTableForTheRest() {
        for (name in listOf("CASIO DW-H5600", "CASIO GBX-H5600", "CASIO GM-H5600", "CASIO GBD-H2000", "CASIO DW-GH5600")) {
            assertTrue(name, WatchCaps.hasDriver(name))
            // The fallback is not asked for a watch with a driver.
            assertTrue(name, WatchCaps.has(Keys.LIFELOG, name) { error("asked") })
            assertTrue(name, WatchCaps.has(Keys.worldCity(1), name) { false })
            assertEquals(name, 4, WatchCaps.alarmCount(name) { error("asked") })
        }
        assertTrue(WatchCaps.has(Keys.FACE, "CASIO GBX-H5600") && WatchCaps.has(Keys.CONDITION, "CASIO GBX-H5600"))
        for (name in listOf("CASIO GSR-H1000", "")) {
            assertFalse(name, WatchCaps.hasDriver(name))
            assertTrue(name, WatchCaps.has(Keys.BATTERY, name) { true })
            assertFalse(name, WatchCaps.has(Keys.BATTERY, name) { false })
            assertFalse(name, WatchCaps.has(Keys.LIFELOG, name))
            assertEquals(name, 5, WatchCaps.alarmCount(name) { 5 })
        }
    }
}
