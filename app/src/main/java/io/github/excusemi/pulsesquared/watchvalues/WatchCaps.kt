package io.github.excusemi.pulsesquared.watchvalues

import org.avmedia.gshockapi.driver.Drivers
import org.avmedia.gshockapi.driver.Key
import org.avmedia.gshockapi.driver.Keys

/**
 * What the connected watch has, asked by capability instead of by model: its driver's capabilities when the library
 * has a driver for it (the H5600 family), else the [fallback] (the library's model table, as before). The library
 * checks that both agree for every model of a driver (H5600SettingsTest).
 */
object WatchCaps {
    private fun current(): String = io.github.excusemi.pulsesquared.data.repository.Watches.name()

    /** True when the library has a driver for the watch named [name] (the connected one by default). */
    fun hasDriver(name: String = current()): Boolean = SettingsSeam.hasDriver(name)

    /** True when the watch has [key]: its driver's answer for a watch with a driver, else [fallback]. */
    fun has(key: Key<*>, name: String = current(), fallback: () -> Boolean = { false }): Boolean {
        val caps = SettingsSeam.capabilities(name)
        return if (caps.isEmpty()) fallback() else Keys.capabilityOf(key.id) in caps
    }

    /** The watch's alarm slots: its driver's for a watch with a driver, else [fallback]. */
    fun alarmCount(name: String = current(), fallback: () -> Int): Int =
        (if (name.isBlank()) null else runCatching { Drivers.alarmCount(name) }.getOrNull()) ?: fallback()
}
