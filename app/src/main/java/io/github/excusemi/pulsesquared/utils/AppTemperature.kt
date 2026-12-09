package io.github.excusemi.pulsesquared.utils

import android.content.Context
import android.content.res.Resources
import androidx.core.os.ConfigurationCompat
import androidx.core.text.util.LocalePreferences
import java.util.Locale
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * °C or °F (Settings > Units > Temperature), one unit for every temperature the app shows. Automatic follows the
 * phone: its own temperature preference (Android 14 regional preferences) first, else its region. The watch and the
 * stored values stay in °C; only the display changes. Kept in [LocalDataStorage].
 */
object AppTemperature {
    enum class Choice(val stored: String) { AUTO("auto"), CELSIUS("c"), FAHRENHEIT("f") }

    /** Regions that write temperatures in Fahrenheit. */
    val FAHRENHEIT_REGIONS = setOf("US", "LR", "BS", "BZ", "KY", "PW", "FM", "MH")

    private const val KEY = "temperature_unit"
    private val _choice = MutableStateFlow(Choice.AUTO)
    val choice: StateFlow<Choice> = _choice

    fun load(context: Context) {
        val v = runCatching { LocalDataStorage.get(context, KEY) }.getOrNull()
        _choice.value = Choice.entries.firstOrNull { it.stored == v } ?: Choice.AUTO
    }

    fun set(context: Context, choice: Choice) {
        _choice.value = choice
        runCatching { LocalDataStorage.put(context, KEY, choice.stored) }
    }

    /**
     * Fahrenheit for [choice]; for Automatic the phone's [phoneUnit] (a [LocalePreferences.TemperatureUnit] value,
     * empty when the person set none), else whether [region] uses Fahrenheit. Pure.
     */
    fun fahrenheit(choice: Choice, phoneUnit: String?, region: String?): Boolean = when (choice) {
        Choice.CELSIUS -> false
        Choice.FAHRENHEIT -> true
        Choice.AUTO -> when (phoneUnit) {
            LocalePreferences.TemperatureUnit.FAHRENHEIT -> true
            LocalePreferences.TemperatureUnit.CELSIUS, LocalePreferences.TemperatureUnit.KELVIN -> false
            else -> region?.uppercase() in FAHRENHEIT_REGIONS
        }
    }

    /** The phone's first locale (not the app's language choice): it holds the region and the regional preferences. */
    private fun phoneLocale(): Locale = runCatching { ConfigurationCompat.getLocales(Resources.getSystem().configuration)[0] }.getOrNull() ?: Locale.getDefault()

    /** Whether temperatures show in Fahrenheit now. */
    fun fahrenheit(): Boolean {
        val phone = phoneLocale()
        val unit = runCatching { LocalePreferences.getTemperatureUnit(phone, false) }.getOrNull()
        return fahrenheit(_choice.value, unit, System.getProperty("units.region") ?: phone.country)
    }

    /** [fahrenheit], read again when the choice changes: for a screen. */
    @androidx.compose.runtime.Composable
    fun fahrenheitNow(): Boolean {
        val c = choice.collectAsState().value
        return androidx.compose.runtime.remember(c) { fahrenheit() }
    }
}
