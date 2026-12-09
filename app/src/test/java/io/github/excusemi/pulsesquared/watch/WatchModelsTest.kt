package io.github.excusemi.pulsesquared.watch

import io.github.excusemi.pulsesquared.catalog.FamilyProfiles
import io.github.excusemi.pulsesquared.tide.MemStore
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchModelsTest {
    private val profiles = FamilyProfiles.parse(File("src/main/assets/${FamilyProfiles.ASSET}").readText())

    @Test fun aPickedVariantIsTheModel() {
        val m = WatchModels.resolve(profiles, "CASIO GBX-H5600", "GBX-H5600KI-5")
        assertEquals("GBX-H5600KI-5", m.name)
        assertEquals("Earth two-tone", m.variant?.name)
        assertFalse(m.needsPick)
    }

    @Test fun beforeAnAnswerTheFamilyNameShowsAndThePickerIsOffered() {
        val m = WatchModels.resolve(profiles, "CASIO GBX-H5600", null)
        assertEquals("GBX-H5600", m.name)
        assertTrue(m.needsPick)
    }

    @Test fun notListedKeepsTheFamilyNameAndAsksNoMore() {
        val m = WatchModels.resolve(profiles, "CASIO GBX-H5600", WatchModels.NOT_LISTED)
        assertEquals("GBX-H5600", m.name)
        assertNull(m.variant)
        assertFalse(m.needsPick)
    }

    @Test fun aFamilyWithoutVariantsFallsBackToTheFamilyName() {
        val m = WatchModels.resolve(profiles, "CASIO GW-B5600", null)
        assertEquals("GW-B5600", m.name)
        assertFalse("nothing to pick from", m.needsPick)
    }

    @Test fun anUnknownStoredCodeDoesNotCrashAndFallsBackToTheFamily() {
        for (stored in listOf("GBX-H5600-99", "", "DW-H5600-7", "\u0000garbage")) {
            val m = WatchModels.resolve(profiles, "CASIO GBX-H5600", stored)
            assertEquals(stored, "GBX-H5600", m.name)
            assertNull(stored, m.variant)
        }
        assertEquals("no definitions at all", "GBX-H5600", WatchModels.resolve(emptyList(), "CASIO GBX-H5600", "GBX-H5600-1").name)
    }

    @Test fun theStoreKeepsOneChoicePerWatch() {
        val s = WatchModelStore(WatchStore(MemStore()))
        assertNull(s.chosen("a"))
        s.choose("a", "GBX-H5600-2")
        s.choose("b", null)
        assertEquals("GBX-H5600-2", s.chosen("a"))
        assertEquals(WatchModels.NOT_LISTED, s.chosen("b"))
        s.forget("a")
        assertNull(s.chosen("a"))
    }
}
