package io.github.excusemi.pulsesquared.watch

import io.github.excusemi.pulsesquared.session.OpenedWatch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchSupportTest {
    private val others = listOf("CASIO GMW-B5000", "CASIO DW-B5600", "CASIO GBD-H2000", "CASIO DW-GH5600", "CASIO GM-GH5600",
        "CASIO GW-B5600", "CASIO GBX-H5600X", "CASIO GM-H5600X", "CASIO OCW-S7000", "CASIO ECB-30")

    @After fun reset() {
        OpenedWatch.supported = { true }
        OpenedWatch.fallback = { null }
        OpenedWatch.close()
    }

    @Test fun onlyTheH5600FamilyIsSupported() {
        listOf("CASIO GBX-H5600", "CASIO DW-H5600", "GBX-H5600", "CASIO GM-H5600", "GM-H5600").forEach { assertTrue(it, WatchSupport.isSupported(it)) }
        others.forEach {
            assertFalse(it, WatchSupport.isSupported(it))
            assertTrue(it, WatchSupport.isOtherModel(it))
            assertFalse(it, WatchSupport.allows(it))
        }
    }

    /** A name that says no model (not stored yet, or the library's "CASIO" for an unknown one) is refused by its link, not here. */
    @Test fun aNameWithoutAModelIsNotRefusedYet() {
        listOf(null, "", " ", "CASIO").forEach {
            assertFalse("$it", WatchSupport.isOtherModel(it))
            assertTrue("$it", WatchSupport.allows(it))
        }
    }

    /** R4: an H5600 and a refused GMW-B5000 still paired are one watch to choose from, so no watch choice shows. */
    @Test fun aRefusedWatchIsNoChoice() {
        assertEquals(1, WatchSupport.usableCount(listOf("CASIO GBX-H5600", "CASIO GMW-B5000")))
        assertEquals(2, WatchSupport.usableCount(listOf("CASIO GBX-H5600", "CASIO DW-H5600")))
        assertEquals(2, WatchSupport.usableCount(listOf("CASIO GBX-H5600", null)))
    }

    @Test fun anotherModelsScreensOpenASupportedWatchOrNone() {
        OpenedWatch.supported = { it != "AA:BB:CC:DD:EE:09" }
        OpenedWatch.fallback = { "aa:bb:cc:dd:ee:01" }
        OpenedWatch.open("aa:bb:cc:dd:ee:09")
        assertEquals("AA:BB:CC:DD:EE:01", OpenedWatch.address.value)
        OpenedWatch.fallback = { null }
        OpenedWatch.open("AA:BB:CC:DD:EE:09")
        assertNull(OpenedWatch.address.value)
        OpenedWatch.open("AA:BB:CC:DD:EE:01")
        assertEquals("AA:BB:CC:DD:EE:01", OpenedWatch.address.value)
    }
}
