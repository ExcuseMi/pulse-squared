package io.github.excusemi.pulsesquared.utils

import android.content.Context
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * How the app shows distances (Settings > Units): km or miles. The watch always sends km; only the display changes.
 * Until the person chooses, the phone's region decides. Pure formatting in [Distance]; the choice is kept in
 * [LocalDataStorage].
 */
object AppUnits {
    private const val KEY = "units_miles"
    private val _miles = MutableStateFlow(false)
    val miles: StateFlow<Boolean> = _miles

    /** Regions that write distances in miles: the US, Liberia, Myanmar and the United Kingdom. */
    val MILES_REGIONS = setOf("US", "LR", "MM", "GB")

    /** Miles when [stored] says so; never chosen (null): miles for a [region] that uses them. Pure. */
    fun milesOf(stored: String?, region: String?): Boolean = stored?.let { it == "true" } ?: (region?.uppercase() in MILES_REGIONS)

    fun load(context: Context) {
        val stored = runCatching { LocalDataStorage.get(context, KEY) }.getOrNull()
        val region = phoneRegion()
        _miles.value = milesOf(stored, region)
    }

    /** The phone's region; the JVM property `units.region` stands in for it in tests (never set on a phone). */
    fun phoneRegion(): String? = System.getProperty("units.region")
        ?: runCatching { androidx.core.os.ConfigurationCompat.getLocales(android.content.res.Resources.getSystem().configuration)[0]?.country }.getOrNull()

    fun setMiles(context: Context, on: Boolean) {
        _miles.value = on
        runCatching { LocalDataStorage.put(context, KEY, on.toString()) }
    }
}

/** Distance, pace and speed in km or miles from the watch's km values. Pure. */
object Distance {
    const val KM_PER_MILE = 1.609344

    fun unit(miles: Boolean) = if (miles) "mi" else "km"

    fun value(km: Double, miles: Boolean): Double = if (miles) km / KM_PER_MILE else km

    /** "4.70 km", with the decimal mark of [locale] (the app's language: "4,70 km" in Dutch). */
    fun text(km: Double, miles: Boolean, locale: Locale = Locale.getDefault()): String = "%.2f %s".format(locale, value(km, miles), unit(miles))

    /** Seconds per km as "m:ss min/km" or "min/mi". */
    fun pace(secPerKm: Int, miles: Boolean): String {
        val sec = if (miles) (secPerKm * KM_PER_MILE).toInt() else secPerKm
        return "%d:%02d %s".format(Locale.US, sec / 60, sec % 60, paceUnit(miles))
    }

    fun paceUnit(miles: Boolean) = "min/${unit(miles)}"

    /** "km/h", "km/u" in Dutch, "mph" in miles. */
    fun speedUnit(miles: Boolean, locale: Locale = Locale.getDefault()) = if (miles) "mph" else if (locale.language == "nl") "km/u" else "km/h"

    /** A whole distance for a sentence: "12 km", in miles "7 mi". */
    fun whole(km: Number, miles: Boolean): String = "${Math.round(value(km.toDouble(), miles))} ${unit(miles)}"

    /** A whole distance to a place: rounded ("5 km"), and "<1 km" (or "<1 mi") for one that would round to 0. */
    fun near(km: Double, miles: Boolean): String =
        if (Math.round(value(km, miles)) < 1) "<1 ${unit(miles)}" else whole(km, miles)

    fun speed(kmh: Double, miles: Boolean, locale: Locale = Locale.getDefault()): String = "%.1f %s".format(locale, value(kmh, miles), speedUnit(miles, locale))
}
