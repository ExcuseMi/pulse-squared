package io.github.excusemi.pulsesquared.plugins

import java.util.ServiceLoader
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The plugins the app ships: five of the plugins/ modules, which start off, and the JavaScript runtime. The old mobile app plugin is gone. */
class BundledPluginsTest {
    /** What the host finds at start (PluginHub), by class: no plugin is made. */
    private val found: Set<String> = ServiceLoader.load(WatchPlugin::class.java, WatchPlugin::class.java.classLoader)
        .stream().map { it.type().name }.toList().toSet()

    @Test fun theAppShipsFivePluginsAndTheJsRuntimeOfThisRepository() {
        assertEquals(
            setOf(
                "io.github.excusemi.pulsesquared.plugin.homeassistant.HomeAssistantPlugin",
                "io.github.excusemi.pulsesquared.plugin.healthconnect.HealthConnectPlugin",
                "io.github.excusemi.pulsesquared.plugin.trmnl.TrmnlPlugin",
                "io.github.excusemi.pulsesquared.plugin.tasker.TaskerPlugin",
                "io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin",
                "io.github.excusemi.pulsesquared.plugin.workoutroutes.WorkoutRoutesPlugin",
            ),
            found,
        )
    }

    /** Settings > Plugins has one Home Assistant entry, the MQTT plugin, under that name. */
    @Test fun thePluginListHasOneHomeAssistantEntry() {
        val plugins = ServiceLoader.load(WatchPlugin::class.java, WatchPlugin::class.java.classLoader).toList()
        assertEquals(plugins.map { it.name }.toString(), plugins.size, plugins.map { it.name }.toSet().size)
        assertEquals(plugins.size, plugins.map { it.id }.toSet().size)
        val ha = plugins.filter { it.name.contains("Home Assistant") }
        assertEquals(listOf("Home Assistant"), ha.map { it.name })
        assertEquals("home_assistant_mqtt", ha.single().id)
        assertFalse(plugins.any { it.id == "home_assistant" })
    }

    /** A phone where the old plugin was set up: nothing starts by itself (its data stays until deleted). */
    @Test fun everyPluginStartsOffEvenWhereTheOldPluginWasSetUp() {
        val kv = Mem().apply { m["ha.config"] = """{"baseUrl":"https://ha.example","token":"t"}"""; m["toggle.home_assistant"] = "on" }
        val toggles = PluginToggles(kv)
        listOf("home_assistant_mqtt", "health_connect", "trmnl").forEach { assertFalse(it, toggles.isOn(it, default = false)) }
    }

    private class Mem : io.github.excusemi.pulsesquared.watch.KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }
}
