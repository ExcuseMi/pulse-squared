package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import java.util.ServiceLoader

/** Finds the plugins shipped with the app (ServiceLoader); one that cannot be loaded is logged and left out. */
object PluginLoader {
    fun load(): List<WatchPlugin> {
        val out = ArrayList<WatchPlugin>()
        val it = ServiceLoader.load(WatchPlugin::class.java, WatchPlugin::class.java.classLoader).iterator()
        while (true) {
            val next = try { if (!it.hasNext()) break; it.next() } catch (e: Throwable) {
                AppLog.failure(LogSource.App, "A plugin could not be loaded", e); continue
            }
            out += next
        }
        return out
    }
}
