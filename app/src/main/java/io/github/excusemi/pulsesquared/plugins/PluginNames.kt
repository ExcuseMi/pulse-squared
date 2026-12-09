package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugins.ui.PluginDetails

import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin

/** The names of the plugins this app ships, by id, in the app's language now; for texts that only have an id. */
object PluginNames {
    private val plugins: List<WatchPlugin> by lazy { runCatching { PluginLoader.load() }.getOrDefault(emptyList()) }

    fun all(): Map<String, String> = plugins.associate { it.id to PluginDetails.name(it) }

    /** The shipped plugin [id]'s own picture as a vector (as its Connections row shows it); null: none or a drawable. */
    fun vectorIcon(id: String): androidx.compose.ui.graphics.vector.ImageVector? =
        (plugins.firstOrNull { it.id == id }?.icon as? io.github.excusemi.pulsesquared.plugin.api.PluginIcon.Vector)?.image
}
