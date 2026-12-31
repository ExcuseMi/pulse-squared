package io.github.excusemi.pulsesquared.battery

import io.github.excusemi.pulsesquared.catalog.FamilyProfiles
import org.avmedia.gshockapi.WatchInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * How each watch charges: every exact name of the library's model table (WatchInfo's private map, read by reflection
 * as the other tests do) has an entry, the family profile goes first, and the Battery page each one gets.
 */
class WatchChargingTest {
    @Suppress("UNCHECKED_CAST")
    private val tableNames: Set<String> by lazy {
        val f = WatchInfo::class.java.getDeclaredField("exactModelMap").apply { isAccessible = true }
        (f.get(WatchInfo) as Map<String, *>).keys
    }

    private val profiles by lazy { FamilyProfiles.layered(File("src/main/assets/${FamilyProfiles.ASSET}").readText()).first }
    private fun charging(name: String) = WatchCharging.of("CASIO $name", FamilyProfiles.family(profiles, "CASIO $name")?.battery)

    @Test fun everyModelOfTheTableHasItsCharging() {
        assertEquals("names of the model table without charging", emptySet<String>(), tableNames - WatchCharging.TABLE.keys)
        assertEquals("charging for names the model table does not have", emptySet<String>(), WatchCharging.TABLE.keys - tableNames)
        assertEquals("unsure names not in the table", emptySet<String>(), WatchCharging.UNSURE - WatchCharging.TABLE.keys)
        for (name in tableNames) {
            val c = charging(name)
            assertTrue(name, c != null)
            if (c!!.source == ChargingSource.TABLE) assertEquals(name, WatchCharging.TABLE[name], c.charging)
        }
    }

    @Test fun theKnownOnes() {
        mapOf(
            "GMW-B5000" to Charging.SOLAR, "GW-B5600" to Charging.SOLAR, "MTG-B1000" to Charging.SOLAR, "OCW-S400" to Charging.SOLAR,
            "GW-BX5600" to Charging.SOLAR, "GA-B2100" to Charging.SOLAR, "ECB-2000" to Charging.SOLAR,
            "DW-H5600" to Charging.SOLAR_USB, "GBX-H5600" to Charging.SOLAR_USB, "GBD-H2000" to Charging.SOLAR_USB,
            "DW-B5600" to Charging.CELL, "GBD-200" to Charging.CELL, "ABL-100WE" to Charging.CELL, "GA-B001" to Charging.CELL,
        ).forEach { (name, c) -> assertEquals(name, c, charging(name)?.charging) }
    }

    @Test fun theFamilyProfileGoesFirst() {
        assertEquals(ChargingSource.DEFINITION, charging("GBX-H5600")!!.source)
        assertEquals(ChargingSource.DEFINITION, charging("DW-H5600")!!.source)
        assertEquals(ChargingSource.TABLE, charging("GMW-B5000")!!.source)
        assertEquals(false, charging("TRN-50")!!.sure)
        assertEquals(true, charging("GMW-B5000")!!.sure)
    }

    @Test fun aNameNotInTheTableIsSolarWhenASquareMtgOrOcwElseUnknown() {
        listOf("GW-B5600NEW", "GMW-B5000Z", "MTG-B9999", "OCW-X1").forEach {
            val c = WatchCharging.of("CASIO $it")
            assertEquals(it, Charging.SOLAR, c?.charging)
            assertEquals(it, ChargingSource.ASSUMED, c?.source)
            assertEquals(it, false, c?.sure)
        }
        assertNull(WatchCharging.of("CASIO XYZ-1"))
        assertNull(WatchCharging.of(""))
    }

    @Test fun theViewPerWatch() {
        assertEquals(BatteryView.LEVEL, BatteryView.of(charging("GMW-B5000")))
        assertEquals(BatteryView.LEVEL, BatteryView.of(charging("DW-H5600")))
        assertEquals(BatteryView.LEVEL, BatteryView.of(WatchCharging.of("CASIO MTG-B9999")))
        assertEquals(BatteryView.DRAIN, BatteryView.of(charging("DW-B5600")))
        assertEquals(BatteryView.DRAIN, BatteryView.of(WatchCharging.of("CASIO XYZ-1")))
        assertEquals(BatteryView.DRAIN, BatteryView.of(ChargingInfo("X", Charging.USB, ChargingSource.DEFINITION, true)))
        assertEquals("GMW-B5000: solar, from the model table; light keeps it charged, so the level over time and no drain", BatteryView.why(charging("GMW-B5000")))
        assertEquals("DW-H5600: solar and cable, from its family profile; light can add charge, so the level over time and no days left", BatteryView.why(charging("DW-H5600")))
        assertEquals("DW-B5600: a cell, from the model table; the drain per day and days left", BatteryView.why(charging("DW-B5600")))
        assertEquals("charging unknown: the drain view, as for a cell", BatteryView.why(null))
    }

    @Test fun aSolarWatchHasNoDaysLeft() {
        val day = BatteryHistoryStore.DAY_MS
        val now = 100 * day
        val rs = listOf(BatteryReading(now - 10 * day, 90), BatteryReading(now - 5 * day, 70), BatteryReading(now - day, 50))
        assertNull(WatchBattery.of("w", rs, null, now, charging("GMW-B5000"))!!.life)
        assertTrue(WatchBattery.of("w", rs, null, now, charging("DW-B5600"))!!.life is BatteryLife.Days)
        // Solar and cable (the GBX-H5600): light tops it up, so no days left either; "almost empty" goes by its level.
        assertNull(WatchBattery.of("w", rs, null, now, charging("GBX-H5600"))!!.life)
        assertTrue(WatchBattery.of("w", rs, null, now, charging("GBX-H5600"))!!.almostEmpty.not())
        assertTrue(WatchBattery.of("w", rs + BatteryReading(now, 33), null, now, charging("GBX-H5600"))!!.almostEmpty)
        assertTrue("the light texts for a solar only watch", WatchBattery.of("w", rs, null, now, charging("GMW-B5000"))!!.solarOnly)
        assertEquals(false, WatchBattery.of("w", rs, null, now, charging("DW-H5600"))!!.solarOnly)
    }
}
