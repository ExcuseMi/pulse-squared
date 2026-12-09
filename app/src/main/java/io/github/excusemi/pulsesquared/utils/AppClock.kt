package io.github.excusemi.pulsesquared.utils

import android.content.Context
import android.text.format.DateFormat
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
    fun hour24(context: Context): Boolean = hour24(_choice.value) { DateFormat.is24HourFormat(context) }
}
