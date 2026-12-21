package io.github.excusemi.pulsesquared.ui.recent

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import io.github.excusemi.pulsesquared.catalog.CatalogSetting
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.log.Words
import io.github.excusemi.pulsesquared.ui.catalog.CatalogStrings
import java.text.NumberFormat

/**
 * [Words] from the app's resources in the app's language: a key (or `<plurals>` key) of strings_recent.xml (kept from shrinking by
 * res/raw/keep_catalog.xml), else the code's English; catalog titles, values and reasons through [CatalogStrings].
 */
class ResWords(private val context: Context) : Words {
    private val catalog = CatalogStrings(context)
    private val locale get() = context.resources.configuration.locales[0]

    @SuppressLint("DiscouragedApi") // the keys are named in the pure event texts; RecentStringsTest checks each one is here
    override fun t(key: String, english: String, vararg args: Any): String {
        val id = context.resources.getIdentifier(key, "string", context.packageName)
        val text = if (id == 0) english else context.resources.getString(id)
        return if (args.isEmpty() && '%' !in text) text else String.format(locale, text, *args)
    }

    @SuppressLint("DiscouragedApi") // as [t]: RecentStringsTest checks each plural key is here
    override fun plural(key: String, count: Int, one: String, other: String, vararg args: Any): String {
        val id = context.resources.getIdentifier(key, "plurals", context.packageName)
        val text = if (id == 0) (if (count == 1) one else other) else context.resources.getQuantityString(id, count)
        return String.format(locale, text, *args)
    }

    override fun number(n: Number): String = NumberFormat.getIntegerInstance(locale).format(Math.round(n.toDouble()))

    override fun decimal(v: Double): String = String.format(locale, "%.1f", v)

    override fun settingTitle(key: String): String = SettingsCatalog.find(key)?.let { catalog.eventTitle(it) } ?: Words.English.settingTitle(key)

    override fun settingValue(key: String, value: Any): String {
        val s: CatalogSetting = SettingsCatalog.find(key) ?: return value.toString()
        val unit = catalog.unit(s.unit)?.let { " $it" }.orEmpty()
        return when (s.control) {
            Control.Switch -> if (value == true) t("recent_on", "On") else t("recent_off", "Off")
            is Control.Choice -> catalog.option(s, value)
            is Control.Stepper, is Control.Slider, is Control.Number -> ((value as? Number)?.let(::number) ?: value.toString()) + unit
            // A time as the phone shows it (12 or 24 hours).
            Control.Time -> io.github.excusemi.pulsesquared.i18n.ClockText.time(value.toString(), io.github.excusemi.pulsesquared.utils.AppClock.hour24(context), locale)
            Control.Date, is Control.Text -> value.toString()
        }
    }

    @SuppressLint("DiscouragedApi") // keys of strings the code named with R.string when it stored the event
    override fun stored(key: String, args: List<Any?>, english: String): String = runCatching {
        val res = context.resources
        fun id(k: String) = res.getIdentifier(k, "string", context.packageName)
        val text = id(key).takeIf { it != 0 }?.let(res::getString) ?: return english
        val values = args.map { a ->
            when {
                a is String && a.startsWith(io.github.excusemi.pulsesquared.log.EventText.REF) -> id(a.removePrefix(io.github.excusemi.pulsesquared.log.EventText.REF)).takeIf { it != 0 }?.let(res::getString) ?: return english
                // Numbers come back from JSON as doubles: 3.0 is the slot 3 of a %d.
                a is Double && a == Math.floor(a) -> a.toLong()
                else -> a ?: ""
            }
        }
        String.format(locale, text, *values.toTypedArray())
    }.getOrDefault(english)

    override fun reason(text: String): String =
        io.github.excusemi.pulsesquared.i18n.NightWindowText.reason(context, text, io.github.excusemi.pulsesquared.utils.AppClock.hour24(context))
            ?: catalog.reason(text) ?: text
}

/** [ResWords] for the current composition (follows a language change). */
@Composable
fun recentWords(): Words {
    val configuration = LocalConfiguration.current
    val context = LocalContext.current
    return remember(configuration, context) { ResWords(context) }
}
