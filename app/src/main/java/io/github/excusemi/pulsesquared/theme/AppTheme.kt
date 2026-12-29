package io.github.excusemi.pulsesquared.theme

import android.content.Context
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The app's colours (Settings > Theme): Automatic follows the phone. Kept in [LocalDataStorage]. */
object AppTheme {
    enum class Choice(val stored: String) { AUTO("auto"), LIGHT("light"), DARK("dark") }

    private const val KEY = "app_theme"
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

    fun dark(choice: Choice, phoneDark: Boolean): Boolean = when (choice) {
        Choice.AUTO -> phoneDark
        Choice.LIGHT -> false
        Choice.DARK -> true
    }
}
