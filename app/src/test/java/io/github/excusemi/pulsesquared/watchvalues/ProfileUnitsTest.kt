package io.github.excusemi.pulsesquared.watchvalues

import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.utils.NightGuard
import org.avmedia.gshockapi.io.SettingWriteResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The energy unit on the watch (0x45 flag bit 0x10), on a made-up DW-H5600 profile; no weight unit (the watch refuses pounds). */
class ProfileUnitsTest {
    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()
    private fun hex(b: ByteArray?) = b?.joinToString(" ") { "%02X".format(it) }

    /** A made-up profile: metric, left wrist. */
    private val frames = mapOf(RawSettings.name(0x45) to hex("45 00 7F FE 7F FF 6F E6 FE FE 00"))

    @Test fun energyReadsAndChangesOnlyItsBit() {
        val energy = WatchSettingRegistry.find("energy_unit")!!
        assertEquals("kcal", energy.valueIn(frames))
        assertEquals("45 10 7F FE 7F FF 6F E6 FE FE 00", hex(energy.change(frames.getValue("0x45"), "kj")))
        assertTrue(WatchSettingRegistry.check(energy, "kj") is SettingCheck.Ok)
        assertTrue(WatchSettingRegistry.check(energy, "joule") is SettingCheck.Refused)
    }

    @Test fun noWeightUnit() {
        assertNull(WatchSettingRegistry.find("weight_unit"))
        assertTrue(SettingsCatalog.HEALTH.sections.flatMap { it.settings }.none { it.id == "weight_unit" })
        assertFalse("weight_unit" in NightGuard.GUARDED)
        assertFalse("weight_unit" in WristSettingsLog.KEYS)
    }

    @Test fun energyIsTheOneRowOfUnitsAndMayBeWrittenAtNight() {
        val section = SettingsCatalog.HEALTH.sections.first { it.id == "units" }
        assertEquals(listOf("energy_unit"), section.settings.map { it.id })
        assertEquals("The app shows energy in the same unit.", section.note)
        assertFalse("energy_unit" in NightGuard.GUARDED)
        assertEquals(setOf("button_tone", "button_vibration", "notification_popup_size"), WatchSettingRegistry.UNVERIFIED)
    }

    @Test fun eachReadOfANewValueAndEachWriteIsOneLogLine() {
        assertEquals(listOf("Settings: energy_unit read kcal [u1]"), WristSettingsLog.lines("u1", mapOf("weight_unit" to "kg", "energy_unit" to "kcal")))
        assertEquals(emptyList<String>(), WristSettingsLog.lines("u1", mapOf("energy_unit" to "kcal")))
        assertEquals("Settings: energy_unit = kj written: Done", WristSettingsLog.line("energy_unit", "kj", SettingWriteResult.Done))
    }
}
