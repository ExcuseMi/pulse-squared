package io.github.excusemi.pulsesquared.providers.plugin

import io.github.excusemi.pulsesquared.plugin.api.ActionSpec
import io.github.excusemi.pulsesquared.plugin.api.SourceField
import io.github.excusemi.pulsesquared.plugin.api.SourceFieldType
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsProvided
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestAction
import io.github.excusemi.pulsesquared.plugin.jsruntime.SettingField
import io.github.excusemi.pulsesquared.plugins.TestSources
import io.github.excusemi.pulsesquared.providers.core.FieldType
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.ProviderState
import io.github.excusemi.pulsesquared.providers.core.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Plugin actions (plugin interface 0.4.20) in the registry: a Kotlin plugin's `WatchPlugin.actions` and a JS plugin's
 * `provides.actions` give role ACTION with their fields, a bad id is left out, a plugin with actions only is a
 * provider, a plugin action never counts as one on the watch, and an off plugin's actions stay known but are not offered.
 */
class PluginActionsTest {
    private var kotlin = listOf<KotlinPluginInfo>()
    private var js: List<JsProvided>? = null
    private val registry = ProviderRegistry().apply { register(PluginProviders({ kotlin }, { js }, DeclaredSources(TestSources.Mem()))) }

    @Test fun kotlinAndJsActionsComeWithTheirFields() {
        kotlin = listOf(
            KotlinPluginInfo("tasker", "Tasker", notifies = false, provides = null, state = ProviderState.ON,
                actions = listOf(ActionSpec("run_task", "Run a Tasker task", fields = listOf(SourceField("task", "Task name"))), ActionSpec("Bad Id", "x"))),
            KotlinPluginInfo("homeassistant", "Home Assistant", notifies = true, provides = null, state = ProviderState.OFF,
                actions = listOf(ActionSpec("scene_on", "Turn on a scene", fields = listOf(SourceField("entity", "Scene", SourceFieldType.TEXT))))),
        )
        js = listOf(JsProvided("lights", "Lights", "1", on = true, running = true, notifies = false, sources = emptyList(),
            actions = listOf(ManifestAction("dim", "Dim", fields = listOf(SettingField("level", SettingField.Type.NUMBER, "Level", null))))))
        registry.refresh()
        val tasker = registry.provider(ProviderId.plugin("tasker"))!!
        assertEquals(setOf(Role.ACTION), tasker.roles)
        assertEquals(listOf("run_task"), tasker.actions.map { it.id })
        assertEquals(listOf("task"), tasker.actions.single().fields.map { it.id })
        assertEquals(FieldType.NUMBER, registry.action("js:lights/dim")!!.spec.fields.single().type)
        // A plugin's action alone is not on the watch.
        assertFalse(registry.actions().any { it.spec.watch })
        // Home Assistant is off: its action is known (a binding shows it off), not offered.
        assertNotNull(registry.action("plugin:homeassistant/scene_on"))
        assertEquals(listOf("plugin:tasker/run_task", "js:lights/dim").sorted(), registry.actions().map { it.key }.sorted())
        assertTrue(Role.ACTION in registry.provider(ProviderId.plugin("homeassistant"))!!.roles)
    }
}
