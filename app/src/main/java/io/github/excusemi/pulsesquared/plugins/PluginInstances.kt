package io.github.excusemi.pulsesquared.plugins

import android.content.Context
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.jsruntime.InstanceWatches
import io.github.excusemi.pulsesquared.session.WatchRoles
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.github.excusemi.pulsesquared.watch.WatchIds

/**
 * A plugin runs as one instance per watch it is on for ([PluginWatches]): a built-in plugin sees and writes only those
 * watches, a JS plugin runs once for each. The watches offered are the paired always-connected ones (a watch that
 * connects when it asks gets no plugin work).
 */
object PluginInstances {
    /** A JS plugin's key in [PluginWatches]: never the id of a built-in plugin (ids have no dot). */
    fun userKey(id: String) = "$USER_PREFIX$id"

    const val USER_PREFIX = "js."

    /** A paired watch a plugin can be on for: its address, its key (the plugins' [WatchId]) and its name. */
    data class Watch(val address: String, val key: String, val name: String)

    /** The paired always-connected watches, in the order they were paired. */
    fun watches(context: Context): List<Watch> = runCatching { LocalDataStorage.getDeviceAddresses(context.applicationContext) }.getOrDefault(emptyList())
        .map { it.uppercase() }.distinct()
        .filterNot { WatchRoles.isSync(it) }
        .map { Watch(it, WatchIds.of(it), WatchRoles.nameOf(it)?.removePrefix("CASIO")?.trim()?.ifBlank { null } ?: it) }

    /** The keys of the watches plugin [key] ([userKey] for a JS one) is on for. */
    fun on(context: Context, key: String): List<String> =
        watches(context).map { it.key }.filter { PluginWatches.on(context, key, it) }

    /** The JS runtime's view: each JS plugin's watches, the first watch and the opened one (always per watch). */
    fun forJs(context: Context): InstanceWatches = object : InstanceWatches {
        private val app = context.applicationContext
        override fun parallel() = true
        override fun watches(id: String) = on(app, userKey(id)).map(::WatchId)
        override fun owner(): WatchId? = PerWatch.owner(app, AppStores.LocalKeyValueStore(app)).takeIf { it.isNotBlank() }?.let(::WatchId)
        override fun opened(): WatchId? = PerWatch.openedKey()?.takeIf { it.isNotBlank() }?.let(::WatchId)
    }
}
