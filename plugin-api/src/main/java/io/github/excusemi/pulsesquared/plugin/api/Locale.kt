package io.github.excusemi.pulsesquared.plugin.api

import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * The app's locale and units, as a plugin reads them ([PluginHost.locale]). Not personal: no declaration or
 * permission is needed. It changes with [WatchEvent.LocaleChanged], [WatchEvent.UnitsChanged] and
 * [WatchEvent.TimeZoneChanged]. A script plugin gets the same fields. README "Texts and locale".
 */
data class PluginLocale(
    /** The languages, most wanted first: the app's own choice (when set), then the phone's list. BCP 47 tags. */
    val languageTags: List<String>,
    /** The language picked in the app, null for automatic (the phone's). */
    val appLanguage: String? = null,
    /** The region (ISO 3166, "NL", "BE"), null when the phone has none. */
    val region: String? = null,
    /** IANA time zone id, "Europe/Brussels". */
    val timeZone: String = "UTC",
    /** True for 24-hour clock times. */
    val hour24: Boolean = true,
    val firstDayOfWeek: DayOfWeek = DayOfWeek.MONDAY,
    val measurementSystem: MeasurementSystem = MeasurementSystem.METRIC,
    val temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
    /** The app's own unit choices, by name: "distance" to "km" or "mi". More names may come. */
    val units: Map<String, String> = mapOf(UNIT_DISTANCE to "km"),
) {
    /** The first language as a [Locale], for formatting. */
    fun javaLocale(): Locale {
        val tag = languageTags.firstOrNull()?.let(PluginStrings::normalize).orEmpty().ifEmpty { "en" }
        val base = Locale.forLanguageTag(tag)
        return if (base.country.isEmpty() && region != null) Locale.Builder().setLocale(base).setRegion(region).build() else base
    }

    fun zone(): ZoneId = runCatching { ZoneId.of(timeZone) }.getOrDefault(ZoneId.of("UTC"))

    companion object {
        const val UNIT_DISTANCE = "distance"
        /** The app's energy unit: "kcal" or "kj". Since 0.4.27. */
        const val UNIT_ENERGY = "energy"

        /** What an older host gives: English, UTC, metric. */
        val DEFAULT = PluginLocale(listOf("en"))
    }
}

enum class MeasurementSystem { METRIC, US, UK }

enum class TemperatureUnit { CELSIUS, FAHRENHEIT }

/** Numbers, dates, times and units in the words of a [PluginLocale]; never formatted by hand in a plugin. */
object PluginFormat {
    /** [value] with the locale's separators, at most [decimals] decimals. */
    fun number(locale: PluginLocale, value: Number, decimals: Int = 0): String =
        NumberFormat.getNumberInstance(locale.javaLocale()).apply { maximumFractionDigits = decimals; minimumFractionDigits = 0 }.format(value)

    /** A date, short ("25-11-2026") or [style]. */
    fun date(locale: PluginLocale, date: LocalDate, style: FormatStyle = FormatStyle.SHORT): String =
        DateTimeFormatter.ofLocalizedDate(style).withLocale(locale.javaLocale()).format(date)

    /** The date of [instant] in the locale's time zone. */
    fun date(locale: PluginLocale, instant: Instant, style: FormatStyle = FormatStyle.SHORT): String =
        date(locale, instant.atZone(locale.zone()).toLocalDate(), style)

    /** The clock time of [instant] in the locale's time zone, 24-hour or with AM/PM as the locale says. */
    fun time(locale: PluginLocale, instant: Instant): String {
        val pattern = if (locale.hour24) "HH:mm" else "h:mm a"
        return DateTimeFormatter.ofPattern(pattern, locale.javaLocale()).format(instant.atZone(locale.zone()))
    }

    /** [meters] in the app's distance unit: "5,2 km" or "3.2 mi". */
    fun distance(locale: PluginLocale, meters: Double, decimals: Int = 1): String {
        val miles = locale.units[PluginLocale.UNIT_DISTANCE] == "mi"
        val v = if (miles) meters / 1609.344 else meters / 1000.0
        return number(locale, v, decimals) + if (miles) " mi" else " km"
    }

    /** [kcal] in the app's energy unit: "1.450 kcal" or "6.067 kJ", whole numbers. Since 0.4.27. */
    fun energy(locale: PluginLocale, kcal: Double): String =
        if (locale.units[PluginLocale.UNIT_ENERGY] == "kj") number(locale, kcal * 4.184, 0) + " kJ" else number(locale, kcal, 0) + " kcal"

    /** [celsius] in the locale's temperature unit: "21 °C" or "70 °F". */
    fun temperature(locale: PluginLocale, celsius: Double, decimals: Int = 0): String =
        if (locale.temperatureUnit == TemperatureUnit.FAHRENHEIT) number(locale, celsius * 9 / 5 + 32, decimals) + " °F"
        else number(locale, celsius, decimals) + " °C"
}
