package io.github.excusemi.pulsesquared.plugins

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.ServiceLoader
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin

/** Every plugin shipped with the app loads; a plugin that throws while loading is a release blocker. */
class PluginLoaderTest {
    @Test
    fun everyShippedPluginLoads() {
        val failures = ArrayList<String>()
        val names = ArrayList<String>()
        val it = ServiceLoader.load(WatchPlugin::class.java, WatchPlugin::class.java.classLoader).iterator()
        while (true) {
            try { if (!it.hasNext()) break; names += it.next().javaClass.simpleName } catch (e: Throwable) {
                failures += generateSequence(e) { it.cause }.joinToString(" <- ") { "${it.javaClass.name}: ${it.message}" }
            }
        }
        assertEquals("plugins that could not be loaded", emptyList<String>(), failures)
        assertEquals(setOf("HealthConnectPlugin", "HomeAssistantPlugin", "TrmnlPlugin", "JsRuntimePlugin", "WorkoutRoutesPlugin"), names.filter { it != "TaskerPlugin" }.toSet())
    }
}
