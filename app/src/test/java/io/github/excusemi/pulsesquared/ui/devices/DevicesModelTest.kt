package io.github.excusemi.pulsesquared.ui.devices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DevicesModelTest {
    private val old = DeviceItem("GBX-H5600", "AA:00:00:00:00:01", isLastUsed = false, modelName = "CASIO GBX-H5600")
    private val dw = DeviceItem("DW-H5600", "AA:BB:CC:DD:EE:02", isLastUsed = false, modelName = "CASIO DW-H5600")
    private val new = "AA:00:00:00:00:02"

    /** Before: each re-pair gave a new address, and the old one stayed as a second card. */
    @Test fun aRePairedWatchFindsItsOldCard() {
        assertEquals(listOf(old.address), DevicesModel.rePairCandidates(new, "CASIO GBX-H5600", listOf(old, dw, old.copy(address = new))).map { it.address })
        // A renamed card still matches by its model name, and shows its name.
        assertEquals(listOf("Blue one"), DevicesModel.rePairCandidates(new, "CASIO GBX-H5600", listOf(old.copy(name = "Blue one"), dw)).map { it.name })
    }

    @Test fun noCandidateForAnotherModelAndSeveralOfTheSameAreAllOffered() {
        assertTrue(DevicesModel.rePairCandidates(new, "CASIO GM-H5600", listOf(old, dw)).isEmpty())
        assertEquals(2, DevicesModel.rePairCandidates(new, "CASIO GBX-H5600", listOf(old, old.copy(address = "AA:AA:AA:AA:AA:AA"))).size)
        assertTrue(DevicesModel.rePairCandidates(new, "", listOf(old)).isEmpty())
    }

    @Test fun lastSyncReadsShort() {
        val now = 10L * 24 * 3_600_000
        assertEquals(DevicesModel.Ago(DevicesModel.AgoUnit.NEVER), DevicesModel.ago(null, now))
        assertEquals(DevicesModel.Ago(DevicesModel.AgoUnit.JUST_NOW), DevicesModel.ago(now - 20_000, now))
        assertEquals(DevicesModel.Ago(DevicesModel.AgoUnit.MINUTES, 5), DevicesModel.ago(now - 5 * 60_000, now))
        assertEquals(DevicesModel.Ago(DevicesModel.AgoUnit.HOURS, 3), DevicesModel.ago(now - 3 * 3_600_000, now))
        assertEquals(DevicesModel.Ago(DevicesModel.AgoUnit.DAYS, 2), DevicesModel.ago(now - 49 * 3_600_000, now))
    }
}
