package io.github.excusemi.pulsesquared.plugins

import android.content.Context
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.PerWatch

/**
 * Each plugin is on or off per watch (its instance there). A watch's events reach only the plugins on for it, so
 * Health Connect ("Send to Health Connect") exports only the watches it is on for. Without a choice: on for the first
 * watch (the setup of one watch's time, [PerWatch.owner]), off for watches added later.
 */
object PluginWatches {
    private fun key(id: String, watch: String) = "$watch/plugin_on.$id"

    /** Whether [id] is on for [watch]. Pure apart from [kv] and [owner]. */
    fun on(kv: KeyValueStore, owner: String, id: String, watch: String): Boolean {
        val stored = kv.get(key(id, watch)) ?: return watch == owner
        return stored == "on"
    }

    fun on(context: Context, id: String, watch: String): Boolean {
        val kv = AppStores.LocalKeyValueStore(context.applicationContext)
        return on(kv, PerWatch.owner(context, kv), id, watch)
    }

    fun set(context: Context, id: String, watch: String, on: Boolean) {
        AppStores.LocalKeyValueStore(context.applicationContext).put(key(id, watch), if (on) "on" else "off")
        AppLog.log(LogSource.App, "Plugins: $id ${if (on) "on" else "off"} for $watch")
    }
}
