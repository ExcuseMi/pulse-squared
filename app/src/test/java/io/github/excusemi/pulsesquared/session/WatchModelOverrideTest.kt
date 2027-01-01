package io.github.excusemi.pulsesquared.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchModelOverrideTest {
    @Test
    fun h5600FamilyIsAlwaysConnected() {
        assertTrue(WatchModelOverride.isAlwaysConnected("GBX-H5600"))
        assertTrue(WatchModelOverride.isAlwaysConnected("CASIO GBX-H5600"))
        assertTrue(WatchModelOverride.isAlwaysConnected("DW-H5600"))
        assertTrue(WatchModelOverride.isAlwaysConnected("GM-H5600"))
        assertTrue(WatchModelOverride.isAlwaysConnected("ECB-30D"))
    }

    @Test
    fun buttonConnectWatchesAreNot() {
        assertFalse(WatchModelOverride.isAlwaysConnected("GW-B5600"))
        assertFalse(WatchModelOverride.isAlwaysConnected("GBD-H2000"))
        assertFalse(WatchModelOverride.isAlwaysConnected("GA-B2100"))
    }

    /** The family goes by the exact supported names: a name that only holds "H5600" is another watch. */
    @Test
    fun aNameThatOnlyHoldsH5600IsNotTheFamily() {
        for (name in listOf("DW-GH5600", "CASIO DW-GH5600", "GM-GH5600", "CASIO GM-GH5600", "CASIO GBX-H5600X", "H5600")) {
            assertFalse(name, WatchModelOverride.isH5600Family(name))
            assertFalse(name, WatchModelOverride.isAlwaysConnected(name))
            assertFalse(name, KeepConnected.defaultFor(name))
            assertFalse(name, KeepConnected.fixedOn(name))
        }
        for (name in listOf("CASIO DW-H5600", "CASIO GBX-H5600", "CASIO GM-H5600", "GM-H5600")) {
            assertTrue(name, WatchModelOverride.isH5600Family(name))
            assertTrue(name, KeepConnected.fixedOn(name))
        }
    }
}
