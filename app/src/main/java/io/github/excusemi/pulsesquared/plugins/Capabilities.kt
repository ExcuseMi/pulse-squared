package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugin.api.Capability
import io.github.excusemi.pulsesquared.watchvalues.WatchCaps
import org.avmedia.gshockapi.driver.Keys

/** What a watch model has, from the library's model table, as the plugin interface names it. Android-free. */
object Capabilities {
    /** The flags of the model table the mapping reads. */
    data class Model(
        val healthFamily: Boolean,
        val alwaysConnected: Boolean,
        val notifications: Boolean,
        val battery: Boolean,
        val temperature: Boolean,
        val stepCounter: Boolean,
        val homeTime: Boolean,
        val worldCities: Boolean,
        val timer: Boolean,
        val alarms: Boolean,
        val watchSettings: Boolean,
    )

    fun of(m: Model): Set<Capability> = buildSet {
        if (m.healthFamily) addAll(HEALTH_FAMILY)
        if (m.alwaysConnected) add(Capability.ALWAYS_CONNECTED)
        if (m.notifications) add(Capability.NOTIFICATIONS)
        if (m.battery) add(Capability.BATTERY)
        if (m.temperature) add(Capability.TEMPERATURE)
        if (m.stepCounter) add(Capability.STEPS)
        if (m.homeTime) add(Capability.HOME_TIME)
        if (m.worldCities) add(Capability.WORLD_CITIES)
        if (m.timer) add(Capability.TIMER)
        if (m.alarms) add(Capability.ALARMS)
        if (m.watchSettings) add(Capability.WATCH_SETTINGS)
    }

    /** The capabilities of the watch with [info] (its own link's) from the library's model table; [notifications] as the link says. */
    fun connected(notifications: Boolean, info: org.avmedia.gshockapi.LinkWatchInfo?): Set<Capability> {
        val w = info ?: return emptySet()
        return of(
            Model(
                healthFamily = io.github.excusemi.pulsesquared.session.WatchModelOverride.isH5600Family(w.name) || WatchCaps.has(Keys.LIFELOG, w.name),
                alwaysConnected = runCatching { w.alwaysConnected }.getOrDefault(false),
                notifications = notifications,
                battery = WatchCaps.has(Keys.BATTERY, w.name) { w.hasBatteryLevel }, temperature = w.hasTemperature,
                stepCounter = WatchCaps.has(Keys.STEPS_TODAY, w.name) { w.hasStepCounter },
                homeTime = WatchCaps.has(Keys.HOME_TIME, w.name) { w.hasHomeTime }, worldCities = WatchCaps.has(Keys.worldCity(0), w.name) { w.hasWorldCities }, timer = w.hasTimer,
                alarms = true, watchSettings = w.hasWatchSettings,
            ),
        )
    }

    /** The DW-H5600 family: the health log and what it carries. */
    val HEALTH_FAMILY = setOf(
        Capability.HEALTH_LOG, Capability.HEART_RATE, Capability.SLEEP, Capability.BLOOD_OXYGEN, Capability.WORKOUTS,
        Capability.HEALTH_SETTINGS, Capability.FIRMWARE_INFO,
    )

    fun names(caps: Set<Capability>): String = caps.map { it.name }.sorted().joinToString(",")

    fun parse(text: String?): Set<Capability> =
        text.orEmpty().split(',').mapNotNull { n -> Capability.entries.firstOrNull { it.name == n.trim() } }.toSet()
}

/** What a watch could do at its last connection, kept per watch by the plugin hub. */
object WatchCapabilities {
    /** Whether [watch] showed app notifications at its last connection; null before its first connection. */
    fun notificationsSupported(context: android.content.Context, watch: String): Boolean? {
        val store = io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context)
        store.get(watch, PluginHub.KEY_CAPS)?.value?.let { return io.github.excusemi.pulsesquared.plugin.api.Capability.NOTIFICATIONS in Capabilities.parse(it) }
        // Before its first connection with this version: what versions before the plugin interface kept.
        return store.get(watch, "ha.push.ok")?.value?.let { it == "yes" }
    }
}
