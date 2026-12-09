package io.github.excusemi.pulsesquared.session

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import io.github.excusemi.pulsesquared.utils.LocalDataStorage

/**
 * Settings > "Connection notification": off by default, so a watch with companion presence is held without a
 * foreground service ([LinkHolders]). On is the escape hatch when the link drops without it.
 */
object ConnectionNotificationSetting {
    private const val KEY = "connection_notification"
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on

    @Volatile private var loaded = false

    fun load(context: Context) {
        loaded = true
        _on.value = runCatching { LocalDataStorage.get(context, KEY) == "on" }.getOrDefault(false)
    }

    /** A process the system started for the watch (no screen yet) reads it once. */
    fun ensureLoaded(context: Context) {
        if (!loaded) load(context)
    }

    fun set(context: Context, on: Boolean) {
        _on.value = on
        runCatching { LocalDataStorage.put(context, KEY, if (on) "on" else "off") }
    }

    internal fun resetForTest(on: Boolean = false) {
        _on.value = on
        loaded = true
    }
}
