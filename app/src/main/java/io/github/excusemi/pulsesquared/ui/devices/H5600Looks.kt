package io.github.excusemi.pulsesquared.ui.devices

import androidx.compose.ui.graphics.Color

/**
 * The drawing of an H5600-family watch without a known colour version: the family's shape (the traced square case,
 * [WatchForms.H5600]) in neutral greys. The GM-H5600 has a steel bezel, so its neutral look is a brushed steel bezel on
 * grey resin. The colour versions themselves come from the definitions' variants.
 */
object H5600Looks {
    /** Grey resin, the family's inverted LCD: no colour of any one version. */
    val Neutral = WatchColors(
        case = Color(0xFF2E2F33), bezel = Color(0xFF55575C), band = Color(0xFF45474C),
        dial = Color(0xFF17181A), accent = Color(0xFF8C8E94), button = Color(0xFF9A9CA0),
        digits = Color(0xFFE3E4E0), outline = Color(0xFF5A5A62),
    )

    /** Grey resin under a steel bezel. */
    val NeutralMetal = Neutral.copy(bezel = Color(0xFFA8ABB0), metalBezel = true)

    /** The family names. */
    val FAMILIES = listOf("GBX-H5600", "DW-H5600", "GM-H5600")

    /** The family of [name] ("CASIO GBX-H5600", "GBX-H5600KI-5"); null outside the H5600 family. */
    fun family(name: String?): String? {
        val n = name?.removePrefix("CASIO")?.trim()?.uppercase() ?: return null
        return FAMILIES.firstOrNull { n.startsWith(it) }
    }

    /** The neutral look of [name]'s family; null outside the H5600 family. */
    fun neutral(name: String?): WatchColors? = when (family(name)) {
        null -> null
        "GM-H5600" -> NeutralMetal
        else -> Neutral
    }
}
