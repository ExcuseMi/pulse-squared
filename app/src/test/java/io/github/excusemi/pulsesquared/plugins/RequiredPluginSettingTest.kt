package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.StoredSettings
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import io.github.excusemi.pulsesquared.plugin.homeassistant.HomeAssistantPlugin
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A Kotlin plugin's required settings (plugin interface 0.4.23, [WatchPlugin.missingSetting]): it cannot be switched
 * on while one is empty, pauses with the reason when one is cleared, and starts again once it is filled. Plugins
 * start off; Home Assistant's required fields and its health sharing default.
 */
class RequiredPluginSettingTest {
    private class Mem : KeyValueStore {
        val m = mutableMapOf<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private class P : WatchPlugin {
        override val id = "hook"
        override val name = "Hook"
        override val apiVersion = PluginApi.VERSION
        override val version = "1"
        override val access = io.github.excusemi.pulsesquared.plugin.api.PluginAccess()
        override suspend fun activate(host: PluginHost) {}
        override suspend fun deactivate() {}
        override suspend fun onEvent(event: WatchEvent) {}
        override fun missingSetting(settings: StoredSettings): String? = if (settings.storage().get("url").isNullOrBlank()) "Webhook URL" else null
    }

    private val kv = Mem()
    private val plugin = P()
    private val stored = object : StoredSettings {
        override fun storage() = NamespacedStorage(kv, PluginNamespaces.prefixOf("hook"))
        override fun storage(watch: WatchId) = WatchStorage(kv, WatchStore(kv), PluginNamespaces.perWatchPrefixOf("hook"), watch.key)
        override val watches: List<WatchId> = emptyList()
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val runtime = PluginRuntime(scope, hostFor = { mockk(relaxed = true) }, log = { _, _ -> }).also { it.register(listOf(plugin)) }
    private val paused = mutableListOf<String>()
    private val board = PluginSwitchboard(PluginToggles(kv), runtime,
        unmet = { id -> runtime.plugin(id)?.missingSetting(stored)?.let { "Fill in $it first" } },
        onPaused = { _, why -> paused += why })

    @Test fun aPluginStartsOff() = assertFalse(board.isOn("hook"))

    @Test fun cannotTurnOnUntilFilledPausesWhenClearedAndStartsAgain() = runBlocking {
        assertFalse("refused", board.set("hook", true))
        assertEquals(PluginState.Off, runtime.state("hook"))
        stored.storage().put("url", "https://example.org/x")
        assertTrue(board.set("hook", true))
        assertEquals(PluginState.Active, runtime.state("hook"))

        stored.storage().put("url", "")
        board.dependenciesChanged()
        assertEquals(PluginState.Off, runtime.state("hook"))
        assertTrue(board.isPaused("hook"))
        assertEquals(listOf("Fill in Webhook URL first"), paused)

        stored.storage().put("url", "https://example.org/y")
        board.dependenciesChanged()
        assertEquals(PluginState.Active, runtime.state("hook"))
    }

    @Test fun homeAssistantNamesItsRequiredField() {
        assertEquals("Home Assistant address", HomeAssistantPlugin.missingField("problem_no_ha_address", "en"))
        assertEquals("Long-lived access token", HomeAssistantPlugin.missingField("problem_no_token", "en"))
        assertEquals("Broker address", HomeAssistantPlugin.missingField("problem_no_broker", "en"))
        assertNull(HomeAssistantPlugin.missingField(null, "en"))
        val empty = NamespacedStorage(Mem(), "plugin.home_assistant_mqtt.")
        val ha = HomeAssistantPlugin()
        val missing = ha.missingSetting(object : StoredSettings {
            override fun storage() = empty
            override fun storage(watch: WatchId) = empty
            override val watches: List<WatchId> = emptyList()
        })
        assertTrue(missing != null)
        // The check reads only: no client id is made.
        assertTrue(empty.keys().isEmpty())
    }
}
