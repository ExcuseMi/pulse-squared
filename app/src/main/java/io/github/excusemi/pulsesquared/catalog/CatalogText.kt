package io.github.excusemi.pulsesquared.catalog

/**
 * The string resource key of every text the catalog shows, derived from its ids. The catalog keeps its English text
 * (the canonical name Home Assistant and the plugins read); the screens look the key up in the app's resources and
 * fall back to the English. CatalogStringsTest checks that every key here has the same English in values/ and a
 * Dutch entry in values-nl/. Pure, no Android.
 */
object CatalogText {
    private fun slug(text: String, max: Int = 48): String =
        text.lowercase().map { if (it in 'a'..'z' || it in '0'..'9') it else '_' }.joinToString("")
            .replace(Regex("_+"), "_").trim('_').take(max).trimEnd('_')

    fun categoryTitle(c: Category) = "catalog_cat_${c.id}_title"
    fun categorySubtitle(c: Category) = "catalog_cat_${c.id}_subtitle"
    fun sectionTitle(c: Category, s: Section) = "catalog_sec_${c.id}_${s.id}_title"
    fun sectionNote(c: Category, s: Section) = "catalog_sec_${c.id}_${s.id}_note"
    fun title(s: CatalogSetting) = "catalog_set_${s.id}_title"
    fun subtitle(s: CatalogSetting) = "catalog_set_${s.id}_subtitle"
    fun eventTitle(s: CatalogSetting) = "catalog_set_${s.id}_event_title"
    fun option(s: CatalogSetting, value: Any) = "catalog_opt_${s.id}_${slug(value.toString(), 24)}"
    fun line(s: CatalogSetting, value: Any) = "catalog_line_${s.id}_${slug(value.toString(), 24)}"
    fun hint(s: CatalogSetting) = "catalog_hint_${s.id}"
    fun unit(unit: String) = "catalog_unit_${slug(unit, 16).ifEmpty { "percent" }}"
    fun reason(text: String) = "catalog_reason_${slug(text)}"
    fun measurement(m: Measurement) = "catalog_measure_${m.id}"

    /**
     * Choice labels that stay as they are in every language: numbers with a unit, and names written in their own
     * language (the weekday languages of a watch without a driver).
     */
    fun optionTranslated(s: CatalogSetting, value: Any): Boolean = value !is Number && s.id != "classic_language"

    /** Units that read the same in every language. */
    val SAME_UNITS = setOf("cm", "kg", "bpm", "ms", "min", "%", "m", "°C", "kcal")

    /** Every catalog text that has a key: key to English, in catalog order. */
    fun entries(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        fun put(key: String, english: String) {
            val before = out.put(key, english)
            check(before == null || before == english) { "$key: two texts, '$before' and '$english'" }
        }
        val reasons = SettingsCatalog.GLOBAL_RULES.map { it.reason } + Present.READ_ONLY + io.github.excusemi.pulsesquared.watchvalues.SettingReasons.ALL +
            io.github.excusemi.pulsesquared.watchvalues.HealthReadReasons.ALL
        for (c in SettingsCatalog.CATEGORIES) {
            put(categoryTitle(c), c.title)
            put(categorySubtitle(c), c.subtitle)
            for (sec in c.sections) {
                put(sectionTitle(c, sec), sec.title)
                sec.note?.let { put(sectionNote(c, sec), it) }
                for (s in sec.settings) {
                    put(title(s), s.title)
                    put(subtitle(s), s.subtitle)
                    s.eventTitle?.let { put(eventTitle(s), it) }
                    (s.control as? Control.Choice)?.let { ch ->
                        ch.values.forEach { v -> if (optionTranslated(s, v)) put(option(s, v), ch.label(v) ?: v.toString()) }
                        ch.lines.forEach { (v, line) -> put(line(s, v), line) }
                        ch.hint?.let { put(hint(s), it) }
                    }
                    s.unit?.takeIf { it !in SAME_UNITS }?.let { put(unit(it), it) }
                    s.rules.map { it.reason }.filter { it.isNotBlank() }.forEach { put(reason(it), it) }
                }
            }
        }
        reasons.forEach { put(reason(it), it) }
        Measurements.ALL.forEach { m ->
            put(measurement(m), m.title)
            m.unit?.takeIf { it !in SAME_UNITS }?.let { put(unit(it), it) }
        }
        return out
    }
}
