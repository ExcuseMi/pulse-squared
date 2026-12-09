package io.github.excusemi.pulsesquared.catalog

import io.github.excusemi.pulsesquared.log.Words

/** Why a value is empty, in one line; [setting] is the catalog setting to open (a requirement not met), else null. */
data class Hint(val text: String, val setting: String? = null)

/**
 * The line an empty value shows, from the family profile: not measured by this watch; a requirement not met (which,
 * with its setting); how to start it on the watch; or when it comes. Null when the profile does not know (the value
 * shows as before). The words come from [Words] (strings_hints.xml; English for the plugins' values). Pure.
 */
object MeasurementHints {
    /** [settings] are the catalog settings' values as read last, by setting id; a value not read never counts as unmet. */
    fun hint(measurement: String, family: FamilyProfile?, settings: Map<String, Any?>, w: Words = Words.English): Hint? {
        val m = family?.of(measurement) ?: return null
        when (m.supported) {
            null -> return null
            false -> return Hint(w.t("hint_not_measured", "This watch does not measure this"))
            true -> Unit
        }
        val ctx = CondContext(values = settings)
        m.requirements.firstOrNull { c -> Conditions.settingsIn(c).all { settings[it] != null } && !Conditions.eval(c, ctx) }?.let { c ->
            return Hint(w.t("hint_needs", "Needs %1\$s", describe(c, w)), Conditions.settingsIn(c).firstOrNull())
        }
        if (m.gathering == Gathering.MANUAL) return if (m.steps.isEmpty()) null else Hint(w.t("hint_measure_on_watch", "Measure on the watch: %1\$s", m.steps.joinToString("; ") { step(it, family, w) }))
        val history = m.history.joinToString("; ") { h -> history(h, w) }.takeIf { it.isNotEmpty() }?.let { "; " + w.t("hint_needs_history", "needs %1\$s", it) }.orEmpty()
        val wait = m.availableAfter?.let { r -> w.t("hint_hours_range", "%1\$s to %2\$s h", hours(r.first), hours(r.last)) }
        val text = when (m.whenGathered) {
            When.AFTER_WAKING -> w.t("hint_after_waking", "After waking") + (wait?.let { ", $it" } ?: "") +
                w.t("hint_after_waking_open", ", or at once when you open Nightly Recharge on the watch")
            When.OVERNIGHT -> w.t("hint_overnight", "After a night with the watch on")
            When.DAILY -> w.t("hint_daily", "Worked out once a day")
            When.IN_ACTIVITY -> w.t("hint_in_activity", "Measured during workouts on the watch")
            When.AFTER_ACTIVITY -> w.t("hint_after_activity", "After a workout saved on the watch")
            When.INTERVAL -> m.minutes?.let { w.t("hint_interval", "Measured every %1\$d min; appears after the next sync", it) }
                ?: w.t("hint_interval_few", "Measured every few min; appears after the next sync")
            When.CONTINUOUS, When.ON_READ, When.ON_DEMAND, null -> w.t("hint_next_read", "Appears after the next sync")
        }
        return Hint(text + history)
    }

    /** "C (lower left) in Watch mode until ..." for a press; the text for a thing to do. */
    fun step(s: StartStep, family: FamilyProfile, w: Words = Words.English, tags: List<String> = emptyList()): String {
        val own = tags.firstNotNullOfOrNull { t -> s.lang[t] ?: s.lang[t.substringBefore('-')] }?.takeIf { it.isNotBlank() }
        val b = s.button ?: return own ?: s.text?.let { data(it, w) }.orEmpty()
        val place = family.buttons[b]?.let { " (${data(it, w)})" }.orEmpty()
        return w.t("hint_press", "press %1\$s", b + place) + ((own ?: s.then?.let { data(it, w) })?.let { " $it" } ?: "")
    }

    /** "3 nights in 28 days, the last one included". */
    fun history(h: HistoryMinimum, w: Words = Words.English): String =
        w.t("hint_history", "%1\$s %2\$s", counted(h.count, h.of, w), w.plural("hint_in_days", h.inDays, "in %1\$d day", "in %1\$d days", h.inDays)) + if (h.includesLast) ", " + w.t("hint_last_included", "the last one included") else ""

    /** "3 nights", "1 activity day": [n] of the family profiles' [of] in the right form; another word as it is. */
    private fun counted(n: Int, of: String, w: Words): String = when (of) {
        "nights" -> w.plural("hint_nights", n, "%1\$d night", "%1\$d nights", n)
        "activity days" -> w.plural("hint_activity_days", n, "%1\$d activity day", "%1\$d activity days", n)
        else -> "$n ${data(of, w)}" // never 1: a word the app has no plural for, shown as the definitions give it
    }

    /** A word of the family profiles (assets/definitions/watch-families.json) in the language of [w]; another as it is. */
    private fun data(text: String, w: Words): String = when (text) {
        "upper left" -> w.t("hint_upper_left", "upper left")
        "upper right" -> w.t("hint_upper_right", "upper right")
        "lower left" -> w.t("hint_lower_left", "lower left")
        "lower right" -> w.t("hint_lower_right", "lower right")
        "again to start" -> w.t("hint_again_to_start", "again to start")
        "again to start (2 to 20 min)" -> w.t("hint_again_to_start_minutes", "again to start (2 to 20 min)")
        "until the activity shows" -> w.t("hint_until_activity", "until the activity shows")
        "to open Activity mode" -> w.t("hint_open_activity_mode", "to open Activity mode")
        else -> text
    }

    private fun hours(minutes: Int): String = if (minutes % 60 == 0) "${minutes / 60}" else "%.1f".format(minutes / 60.0)

    /** A condition in words, with the settings' titles and the words of their values. */
    fun describe(c: Cond, w: Words = Words.English): String {
        val or = " " + w.t("hint_or", "or") + " "
        return when (c) {
            is Cond.Eq -> "${w.settingTitle(c.setting)}: ${w.settingValue(c.setting, c.value)}"
            is Cond.In -> "${w.settingTitle(c.setting)}: " + c.values.joinToString(or) { w.settingValue(c.setting, it) }
            is Cond.Range -> w.t("hint_set", "%1\$s set", w.settingTitle(c.setting))
            is Cond.And -> c.all.joinToString(" " + w.t("hint_and", "and") + " ") { describe(it, w) }
            is Cond.Or -> c.any.joinToString(or) { describe(it, w) }
            is Cond.Not -> w.t("hint_not", "not %1\$s", describe(c.cond, w))
            is Cond.Capability, is Cond.Firmware, is Cond.AppState -> w.t("hint_newer", "a newer watch or app")
        }
    }
}
