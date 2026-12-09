package io.github.excusemi.pulsesquared.catalog

import java.util.Locale

/**
 * A setting's value in English words, for the log: the choice's label, On or Off, a number with its unit. Screens use
 * [io.github.excusemi.pulsesquared.ui.catalog.CatalogStrings.number] for the app's language. Pure.
 */
object CatalogValueText {
    fun of(setting: CatalogSetting, value: Any?): String {
        val unit = setting.unit?.let { " $it" }.orEmpty()
        return when (val c = setting.control) {
            Control.Switch -> if (value == true) "On" else "Off"
            is Control.Choice -> c.label(value) ?: value.toString()
            is Control.Stepper, is Control.Slider, is Control.Number -> ((value as? Number)?.let(::whole) ?: value.toString()) + unit
            Control.Time, Control.Date, is Control.Text -> value.toString()
        }
    }

    /** 8000 as "8,000" ("8.000" in Dutch). */
    fun whole(n: Number, locale: Locale = Locale.US): String = String.format(locale, "%,d", Math.round(n.toDouble()))
}
