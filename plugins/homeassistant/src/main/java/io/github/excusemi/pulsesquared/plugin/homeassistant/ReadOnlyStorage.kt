package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.PluginStorage

/** [inner] for reading only: a write is dropped (the required-settings check reads while the plugin is off). */
internal class ReadOnlyStorage(private val inner: PluginStorage) : PluginStorage {
    override fun get(key: String): String? = inner.get(key)
    override fun put(key: String, value: String) {}
    override fun delete(key: String) {}
    override fun putAll(values: Map<String, String?>) {}
    override fun keys(): Set<String> = inner.keys()
}
