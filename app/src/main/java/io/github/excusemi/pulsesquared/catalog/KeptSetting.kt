package io.github.excusemi.pulsesquared.catalog

import android.content.Context
import io.github.excusemi.pulsesquared.di.appEntry

/**
 * A watch setting's value as last read from the watch the screen shows (the opened one, else the connected one), from the
 * values the app keeps; null when never read. No watch is asked.
 */
object KeptSetting {
    fun value(context: Context, id: String): Any? = runCatching {
        val s = SettingsCatalog.find(id) ?: return null
        val key = io.github.excusemi.pulsesquared.session.ScreenWatch.key().takeIf { it.isNotBlank() } ?: return null
        context.appEntry().pluginHub().values.kept(io.github.excusemi.pulsesquared.plugin.api.WatchId(key)).values[CatalogValues.keyOf(s)]
    }.getOrNull()
}
