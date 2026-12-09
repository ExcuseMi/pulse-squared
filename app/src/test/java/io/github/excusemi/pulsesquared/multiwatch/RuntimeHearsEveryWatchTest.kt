package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.plugins.PluginWatches
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The runtime of the user plugins has no per-watch switch of its own, so the per-watch filter let only the
 * first watch's events through: a JS plugin switched on for B never saw B's Connected, values, button or health events.
 * The runtime now hears every watch and its instances filter per watch.
 */
class RuntimeHearsEveryWatchTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    private val first = "gshock-aa0000000001"
    private val second = "gshock-bb0000000002"

    @Test fun theRuntimeHearsTheSecondWatchAndABuiltInPluginOnlyWhereItIsOn() {
        val kv = Mem()
        // The runtime's own id has no switch: on for the first watch only, as every plugin without a choice.
        val runtimeSwitchB = PluginWatches.on(kv, owner = first, id = "js_runtime", watch = second)
        assertFalse(runtimeSwitchB)
        assertTrue("the runtime still hears B", PluginHub.hears(isRuntime = true) { runtimeSwitchB })
        // A built-in plugin is still filtered by its own switch.
        assertFalse(PluginHub.hears(isRuntime = false) { PluginWatches.on(kv, first, "home_assistant", second) })
        kv.put("$second/plugin_on.home_assistant", "on")
        assertTrue(PluginHub.hears(isRuntime = false) { PluginWatches.on(kv, first, "home_assistant", second) })
    }

    @Test fun theHubsFilterExemptsTheRuntime() {
        val hub = File("src/main/java/io/github/excusemi/pulsesquared/plugins/PluginHub.kt").readText()
        val line = hub.lines().single { it.trim().startsWith("onFor = ") }
        assertTrue(line, "hears(" in line && "isRuntime" in line)
    }
}
