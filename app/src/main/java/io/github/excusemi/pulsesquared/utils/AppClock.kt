package io.github.excusemi.pulsesquared.utils

import android.content.Context
import android.provider.Settings
import android.text.format.DateFormat
import io.github.excusemi.pulsesquared.i18n.AppLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 12 or 24 hours (Settings > Clock), for the app and the watch: Automatic follows the phone. Kept in [LocalDataStorage].
 */
object AppClock {
    enum class Choice(val stored: String) { AUTO("auto"), H12("12h"), H24("24h") }

    private const val KEY = "clock_format"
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

    /** 24 hours for [choice], the phone's own for Automatic. Pure but for the phone's setting. */
    fun hour24(choice: Choice, phone24: () -> Boolean): Boolean = when (choice) {
        Choice.AUTO -> phone24()
        Choice.H12 -> false
        Choice.H24 -> true
    }

    /** Whether times show in 24 hours, in the app and on the watch. */
    fun hour24(context: Context): Boolean = hour24(_choice.value) { phone24(context) }

    /**
     * The phone's own clock. Never set by the person, Android takes the usual one of the context's language, which is
     * the app's or the phone's by turns ([AppLanguage.wrap]): asked in the phone's language then.
     */
    fun phone24(context: Context): Boolean = DateFormat.is24HourFormat(if (phoneSet(context)) context else AppLanguage.inPhoneLanguage(context))

    /** The person set the phone's clock to 12 or 24 hours: no language is needed for it. */
    fun phoneSet(context: Context): Boolean =
        runCatching { Settings.System.getString(context.contentResolver, Settings.System.TIME_12_24) }.getOrNull() != null
}
