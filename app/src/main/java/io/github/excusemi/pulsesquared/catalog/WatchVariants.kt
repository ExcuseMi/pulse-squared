package io.github.excusemi.pulsesquared.catalog

import com.google.gson.JsonObject

/**
 * One colour variant of a family ([FamilyProfile.variants]): the model code on the case back ("GBX-H5600-1"), its
 * colour name (English, and Dutch in [nameNl]), the colours the drawing is made from (accent: the bezel's lettering; a
 * dark dial is an inverted display, drawn with light digits) and an optional edition or region
 * tag. Data only: no pictures. Capabilities stay the family's.
 */
data class WatchVariant(val code: String, val name: String, val colors: VariantColors, val edition: String? = null, val nameNl: String? = null) {
    /** The colour name in [language] ("nl", "en"): the English one where there is no other. */
    fun nameIn(language: String): String = if (language == "nl") nameNl ?: name else name
}

/** "#RRGGBB" each; [check] says which do not parse. */
data class VariantColors(
    val case: String, val bezel: String, val band: String, val dial: String, val accent: String,
    /** The bezel is metal (`"bezel_finish": "metal"` on the variant): the drawing shows it brushed. */
    val metalBezel: Boolean = false,
    /** The thin line round the display (`"frame"` in the colours) where it is not the [accent] colour; blank: the accent. */
    val frame: String = "",
    /** The line round the display has round bends (`"frame_bends": "round"` on the variant), as on the DW-H5600MB-1A4. */
    val roundFrame: Boolean = false,
) {
    fun all(): Map<String, String> = linkedMapOf("case" to case, "bezel" to bezel, "band" to band, "dial" to dial, "accent" to accent)
        .also { if (frame.isNotEmpty()) it["frame"] = frame }
}

/** Parsing and checking the `variants` of a family in the watch definitions. */
object WatchVariants {
    fun parse(family: String, o: JsonObject): WatchVariant {
        fun str(k: String, from: JsonObject = o) = from.get(k)?.takeIf { it.isJsonPrimitive }?.asString
        val code = str("code") ?: error("$family: a variant without code")
        val c = o.get("colors")?.takeIf { it.isJsonObject }?.asJsonObject ?: error("$family $code: no colors")
        return WatchVariant(
            code = code,
            name = str("name").orEmpty(),
            colors = VariantColors(str("case", c).orEmpty(), str("bezel", c).orEmpty(), str("band", c).orEmpty(), str("dial", c).orEmpty(), str("accent", c).orEmpty(),
                metalBezel = str("bezel_finish") == "metal", frame = str("frame", c).orEmpty(), roundFrame = str("frame_bends") == "round"),
            edition = str("edition")?.takeIf { it.isNotBlank() },
            nameNl = str("name_nl")?.takeIf { it.isNotBlank() },
        )
    }

    /** A layer's variants replace those of the same code and add new ones. */
    fun merge(base: List<WatchVariant>, layer: List<WatchVariant>): List<WatchVariant> {
        val out = LinkedHashMap(base.associateBy { it.code.uppercase() })
        layer.forEach { out[it.code.uppercase()] = it }
        return out.values.toList()
    }

    /** 0xRRGGBB from "#RRGGBB"; null for anything else. */
    fun rgb(hex: String): Int? =
        hex.takeIf { it.length == 7 && it[0] == '#' }?.substring(1)?.toIntOrNull(16)

    /**
     * What is wrong, in words: a code listed twice (in any family), a code that does not name its family, no colour
     * name, a colour that is not #RRGGBB.
     */
    fun problems(profiles: List<FamilyProfile>): List<String> {
        val out = mutableListOf<String>()
        profiles.flatMap { f -> f.variants.map { it.code.uppercase() } }.groupBy { it }.filter { it.value.size > 1 }
            .keys.forEach { out += "variant $it: listed twice" }
        for (f in profiles) for (v in f.variants) {
            val at = "${f.id} ${v.code}"
            if (v.code.isBlank()) out += "${f.id}: a variant without code"
            else if (f.match.none { v.code.contains(it, ignoreCase = true) }) out += "$at: the code does not name the family"
            if (v.name.isBlank()) out += "$at: no colour name"
            v.colors.all().filter { rgb(it.value) == null }.forEach { (k, value) -> out += "$at: colour $k \"$value\" is not #RRGGBB" }
        }
        return out
    }
}
