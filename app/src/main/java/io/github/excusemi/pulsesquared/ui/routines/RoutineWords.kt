package io.github.excusemi.pulsesquared.ui.routines

import android.content.Context
import android.content.res.Resources
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.routines.FaceRoutine
import io.github.excusemi.pulsesquared.routines.SettingValue
import io.github.excusemi.pulsesquared.routines.SummaryWords
import io.github.excusemi.pulsesquared.ui.catalog.CatalogStrings

/**
 * What a routine sets, in the app's words: each setting by the name and each value by the label the settings pages
 * use. Every place that says what a routine sets or last did (its page, the routine list, Activity, its notice) says
 * it through here. A setting or value the catalog does not know reads as a plain phrase, never its id.
 */
class RoutineWords(private val c: Context, private val t: CatalogStrings = CatalogStrings(c)) : SummaryWords {
    private val res: Resources get() = c.resources

    private fun lower(s: String): String = io.github.excusemi.pulsesquared.i18n.MidSentence.lower(s, res.configuration.locales[0] ?: java.util.Locale.getDefault())

    /** A setting's name ("Sound"); "Another setting" for one the catalog does not know. */
    fun title(setting: String): String = SettingsCatalog.find(setting)?.let(t::title) ?: res.getString(R.string.wr_other_setting)

    /** "Sound, Vibration": the names of [settings], each once. */
    fun titles(settings: Collection<String>): String = settings.map(::title).distinct().joinToString(", ")

    override fun subject(setting: String): String? = when {
        setting.endsWith("auto_light") -> res.getString(R.string.wr_word_light)
        // The Custom face's item is said as the face with it ("Face custom (heart rate)").
        setting == "watch_face" || setting == "custom_slot" -> res.getString(R.string.wr_word_face)
        setting.endsWith("light_duration") -> null
        // Unknown: its value says it ([value]).
        else -> SettingsCatalog.find(setting)?.let(t::title)
    }

    override fun value(setting: String, raw: String): String {
        val s = SettingsCatalog.find(setting) ?: return lower(res.getString(R.string.wr_other_setting))
        val v = SettingValue.decode(s, raw) ?: return res.getString(R.string.wr_other_value)
        return when (s.control) {
            Control.Switch -> res.getString(if (v == true) R.string.wr_on else R.string.wr_off)
            // The Custom face is said with its item ("custom (heart rate)"), as everywhere a face is named.
            is Control.Choice if setting == FaceRoutine.ITEM ->
                lower(t.face(io.github.excusemi.pulsesquared.watchface.FaceNames.CUSTOM, v) ?: t.option(s, v))
            // Languages keep their capitals ("English"); in another choice only the first letter goes ("right to left (Arabic)").
            is Control.Choice -> if (setting == "classic_language") t.option(s, v)
                else io.github.excusemi.pulsesquared.i18n.MidSentence.first(t.option(s, v), res.configuration.locales[0] ?: java.util.Locale.getDefault())
            is Control.Stepper, is Control.Slider, is Control.Number -> t.number(s, v)
            // A time as the phone shows it (12 or 24 hours).
            Control.Time -> io.github.excusemi.pulsesquared.i18n.ClockText.time(v.toString(), io.github.excusemi.pulsesquared.utils.AppClock.hour24(c),
                res.configuration.locales[0] ?: java.util.Locale.getDefault())
            else -> v.toString()
        }
    }

    // In words only in the composition: [whileSummary] gives them.
    override fun conditions(rule: Rule): String = ""
    override fun whileCase(values: String, conditions: String) = res.getString(R.string.wr_while_join, values, conditions)
    override fun otherwise(values: String) = res.getString(R.string.wr_otherwise_join, values)
    override fun otherwiseLeft() = res.getString(R.string.wr_otherwise_left)
    override fun more(n: Int): String = res.getQuantityString(R.plurals.wr_more_cases, n, n)
}
