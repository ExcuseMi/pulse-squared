package io.github.excusemi.pulsesquared.plugin.jsruntime

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** The JS plugins that may set a watch setting the app's own feature owns (auto light after dark): only those that are on. */
class SettingWritersTest {
    private fun manifest(id: String, name: String, actions: String) = """
        id: $id
        name: $name
        version: 0.1.0
        spi: ${io.github.excusemi.pulsesquared.plugin.api.PluginApi.VERSION}
        permissions:
          actions: [$actions]
    """.trimIndent()

    private fun parsed(text: String) = (ManifestParser.parse(text) as ManifestResult.Ok).manifest

    @Test fun theKeysOfItsSetSettingActions() {
        assertEquals(setOf("auto_light", "light_duration"), JsRuntimePlugin.settingKeys(parsed(manifest("a", "A", "watch.notify, watch.setSetting:auto_light, watch.setSetting:light_duration"))))
        assertEquals(emptySet<String>(), JsRuntimePlugin.settingKeys(parsed(manifest("b", "B", "watch.notify"))))
        assertEquals(emptySet<String>(), JsRuntimePlugin.settingKeys(null))
    }

    @Test fun onlyThePluginsThatAreOnAndSetTheLight() = runBlocking {
        val host = FakeHost()
        val store = UserPluginStore(host.storage())
        for ((id, on, actions) in listOf(Triple("light_on", true, "watch.setSetting:auto_light"), Triple("light_off", false, "watch.setSetting:light_duration"), Triple("goal", true, "watch.setSetting:step_goal"))) {
            val text = manifest(id, id.replace('_', ' ').replaceFirstChar { it.uppercase() }, actions)
            store.save(StoredPlugin(id, PluginFiles(mapOf("manifest.yaml" to text, "index.js" to "")), on = on, approved = parsed(text).permissions.toSet()))
        }
        val rt = JsRuntimePlugin(QuickJsEngine()) { System.currentTimeMillis() }
        rt.activate(host)
        val end = System.currentTimeMillis() + 5_000
        while (rt.views.size < 3 && System.currentTimeMillis() < end) Thread.sleep(10)
        assertEquals(listOf("Light on"), rt.writersOf(setOf("auto_light", "light_duration")))
        assertEquals(listOf("Light on"), JsRuntimePlugin.settingWriters(setOf("auto_light")))
        rt.deactivate()
    }
}
