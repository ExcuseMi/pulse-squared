package io.github.excusemi.pulsesquared.battery

import io.github.excusemi.pulsesquared.catalog.FamilyBattery

/** How a watch's battery is kept up. */
enum class Charging {
    /** Tough Solar: light is its only charger. */
    SOLAR,
    /** Light and a charging cable (the H5600 family, the GPS and heart rate models). */
    SOLAR_USB,
    /** A cable only. */
    USB,
    /** A plain cell (CR2025 and the like), replaced when empty. */
    CELL;

    /** Light keeps it up: the level moves with light, not with use. */
    val solar: Boolean get() = this == SOLAR || this == SOLAR_USB
}

/** Where a watch's [Charging] comes from. */
enum class ChargingSource {
    /** The family profile's "battery" (assets/definitions/watch-families.json). */
    DEFINITION,
    /** [WatchCharging.TABLE], by its exact model name. */
    TABLE,
    /** Not in the table: a G-Shock square (5000, 5600), an MTG or an OCW, taken to be solar. */
    ASSUMED,
}

/** How the watch [model] charges, from [source]; [sure] false where the table guesses (see [WatchCharging.TABLE]). */
data class ChargingInfo(val model: String, val charging: Charging, val source: ChargingSource, val sure: Boolean)

/**
 * How each supported watch charges: one entry per exact name of the library's model table (WatchInfo's exactModelMap;
 * a test checks they stay the same set). From Casio's product pages and manuals as known; [UNSURE] marks the names
 * where that is a guess (an odd name, or a line with both solar and cell models). A name not in the table is solar
 * when it is a G-Shock square (5000, 5600), an MTG or an OCW (almost all of those are Tough Solar), else unknown, and
 * an unknown watch keeps the drain view.
 */
object WatchCharging {
    private val S = Charging.SOLAR
    private val SU = Charging.SOLAR_USB
    private val C = Charging.CELL

    val TABLE: Map<String, Charging> = linkedMapOf(
        // G-Shock squares: Tough Solar; the Bluetooth DW-B5600 runs on a CR2032.
        "GMW-B5000" to S, "GW-B5000" to S, "GW-B5600" to S, "MRG-B5000" to S, "GMW-BZ5000" to S, "GW-BX5600" to S,
        "GMW-B5000#" to S, "GW-B5600#" to S, "MRG-B5000#" to S, "TRN-50" to S, "GCW-B5000" to S, "PRJ-BW002" to S,
        "DW-B5600" to C,
        // H5600 family and the other heart rate / GPS models: a cable and solar assist (GBX-H5600: Casio lists USB
        // charging plus solar assisted charging).
        "DW-H5600" to SU, "GBX-H5600" to SU, "GM-H5600" to SU, "DW-GH5600" to SU, "GBD-H2000" to SU,
        "GBD-H1000" to SU, "GSR-H1000" to SU, "GPR-H1000" to SU, "GPR-B1000" to SU,
        // G-Squad and the like without solar.
        "GBD-800" to C, "GMD-B800" to C, "GBD-100" to C, "GBX-100" to C, "GBD-200" to C, "GBD-300" to C, "GD-B500" to C,
        "GDG-B100" to C, "GMD-B300" to C, "GMA-B800" to C,
        // Small and retro: a cell.
        "ABL-100" to C, "ABL-100WE" to C, "F-B100W" to C, "BSA-B100" to C, "WS-B1000" to C, "STB-1000" to C, "SHB-100" to C, "SHB-200" to C,
        // The first Bluetooth squares and GBA: a cell.
        "GB-5600A" to C, "GB-6900A" to C, "GB-5600B" to C, "GB-6900B" to C, "GB-X6900B" to C,
        "GBA-400" to C, "GBA-800" to C, "GBA-900" to C, "GBA-950" to C,
        // Octagons (GA-B2100 and its metal versions): Tough Solar; the GA-B001, G-B001 and GA-B010: a cell.
        "GA-B2100" to S, "GM-B2100" to S, "GBM-2100" to S, "MRG-B2100" to S, "GMC-B2100" to S,
        "GA-B001" to C, "G-B001" to C, "GA-B010" to C, "PRJ-B001" to C,
        // G-Steel, G-MS: Tough Solar.
        "GST-B100" to S, "GST-B200" to S, "GST-B300" to S, "GST-B400" to S, "GST-B500" to S, "GST-B600" to S,
        "GST-W1000" to S, "GST-B1000" to S, "MSG-B100" to S,
        // Master of G, Frogman, Gravitymaster, Pro Trek: Tough Solar.
        "GWR-B1000" to S, "GWR-B3000" to S, "GWG-B1000" to S, "GWF-300" to S, "GWF-A1000" to S,
        "GR-B100" to S, "GR-B200" to S, "GR-B300" to S, "GG-B100" to S, "GG-B100X" to S,
        "PRT-B50" to S, "PRT-B70" to S, "PRW-B1000" to S, "GPW-2000" to S, "GPW-G2000" to S,
        // MT-G, MR-G and Lineage: Tough Solar.
        "MTG-B1000" to S, "MTG-B2000" to S, "MTG-B3000" to S, "MTG-B3100" to S, "MTG-B4000" to S,
        "MRG-BF1000" to S, "MRG-B1000" to S, "MRG-B2000" to S, "MRG-G2000" to S, "LIW-B1000" to S, "GMC-B100" to S,
        // Oceanus: Tough Solar.
        "OCW-S400" to S, "OCW-S7000" to S, "OCW-S4000" to S, "OCW-S5000" to S, "OCW-S6000" to S, "OCW-SG1000" to S,
        "OCW-B1200" to S, "OCW-B1300" to S, "OCW-B1400" to S, "OCW-G2000" to S, "OCW-P2000" to S, "OCW-P3000" to S,
        "OCW-T200" to S, "OCW-T3000" to S, "OCW-T4000" to S, "OCW-T4000A" to S, "OCW-T4000B" to S, "OCW-T4000C" to S,
        "OCW-T5000" to S, "OCW-T6000" to S, "OCW-5700" to S, "OCW-5800" to S,
        // Edifice Bluetooth: Tough Solar for most.
        "ECB-800" to S, "ECB-900" to S, "ECB-950" to S, "ECB-10" to S, "ECB-20" to S, "ECB-30" to S, "ECB-30D" to S, "ECB-40" to S,
        "ECB-500" to S, "ECB-S100" to S, "ECB-S10" to S, "ECB-2000" to S, "ECB-2200" to S, "ECB-2300" to S,
        "EQB-500" to C, "EQB-501" to S, "EQB-510" to S, "EQB-600" to S, "EQB-700" to S, "EQB-800" to S, "EQB-900" to S,
        "EQB-1000" to S, "EQB-1100" to S, "EQB-1200" to S, "EQB-1300" to S, "EQB-2000" to S,
    )

    /** The names whose entry is a guess: an odd name, or a line where both solar and cell models exist. */
    val UNSURE: Set<String> = setOf(
        "DW-GH5600", "PRJ-BW002", "TRN-50", "GD-B500", "GDG-B100", "GMD-B300", "GMA-B800", "GA-B010", "PRJ-B001",
        "GST-W1000", "GST-B600", "GST-B1000", "GWR-B3000", "GWF-300", "GG-B100", "GG-B100X", "PRW-B1000", "GMC-B100",
        "GBA-950", "STB-1000", "SHB-100", "SHB-200", "WS-B1000",
        "ECB-950", "ECB-20", "ECB-30", "ECB-30D", "ECB-40", "ECB-500", "ECB-S10", "ECB-2300",
        "EQB-500", "EQB-501", "EQB-510", "EQB-600", "EQB-700", "EQB-1300",
    )

    /** The model name of a Bluetooth device name ("CASIO GMW-B5000" is "GMW-B5000"). */
    fun modelOf(watchName: String): String = watchName.trim().removePrefix("CASIO").trim()

    /** A name not in the table that is taken to be solar: a G-Shock square, an MTG or an OCW. */
    fun assumedSolar(model: String): Boolean = model.uppercase().let { m ->
        m.startsWith("MTG-") || m.startsWith("OCW-") || Regex("^[A-Z]{1,4}-?[A-Z]{0,3}(5000|5600)").containsMatchIn(m)
    }

    private fun of(family: FamilyBattery): Charging? = when {
        family.charging.isEmpty() -> null
        family.solarOnly -> Charging.SOLAR
        "solar" in family.charging -> Charging.SOLAR_USB
        "usb" in family.charging -> Charging.USB
        else -> null
    }

    /**
     * How the watch named [watchName] charges: its family profile's battery when that says, else the table, else solar
     * by [assumedSolar]; null when unknown.
     */
    fun of(watchName: String, family: FamilyBattery? = null): ChargingInfo? {
        val model = modelOf(watchName)
        family?.let { of(it) }?.let { return ChargingInfo(model, it, ChargingSource.DEFINITION, true) }
        if (model.isBlank()) return null
        val exact = TABLE[model] ?: TABLE.entries.firstOrNull { it.key.equals(model, ignoreCase = true) }?.value
        exact?.let { return ChargingInfo(model, it, ChargingSource.TABLE, model !in UNSURE) }
        if (assumedSolar(model)) return ChargingInfo(model, Charging.SOLAR, ChargingSource.ASSUMED, false)
        return null
    }
}

/** Which Battery page a watch gets: the level kept by light ([LEVEL]) or the drain with its days left ([DRAIN]). */
enum class BatteryView {
    LEVEL, DRAIN;

    companion object {
        fun of(charging: ChargingInfo?): BatteryView = if (charging?.charging?.solar == true) LEVEL else DRAIN

        /** Why, in words for Remote help's state ("GMW-B5000: solar, from the model table"). */
        fun why(charging: ChargingInfo?): String {
            charging ?: return "charging unknown: the drain view, as for a cell"
            val how = when (charging.charging) {
                Charging.SOLAR -> "solar"
                Charging.SOLAR_USB -> "solar and cable"
                Charging.USB -> "cable only"
                Charging.CELL -> "a cell"
            }
            val from = when (charging.source) {
                ChargingSource.DEFINITION -> "from its family profile"
                ChargingSource.TABLE -> if (charging.sure) "from the model table" else "from the model table, a guess"
                ChargingSource.ASSUMED -> "assumed: not in the model table, a G-Shock square, MTG or OCW"
            }
            val view = if (charging.charging == Charging.SOLAR) "light keeps it charged, so the level over time and no drain"
                else if (charging.charging.solar) "light can add charge, so the level over time and no days left"
                else "the drain per day and days left"
            return "${charging.model}: $how, $from; $view"
        }
    }
}
