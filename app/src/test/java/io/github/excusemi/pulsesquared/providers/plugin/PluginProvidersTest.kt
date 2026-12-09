package io.github.excusemi.pulsesquared.providers.plugin

import io.github.excusemi.pulsesquared.conditions.WhenPresets
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.SourceField
import io.github.excusemi.pulsesquared.plugin.api.SourceFieldType
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsProvided
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.SettingField
import io.github.excusemi.pulsesquared.plugins.TestSources
import io.github.excusemi.pulsesquared.providers.builtin.phone.PhoneProvider
import io.github.excusemi.pulsesquared.providers.core.FieldType
import io.github.excusemi.pulsesquared.providers.core.Origin
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.ProviderState
import io.github.excusemi.pulsesquared.providers.core.SourceKeys
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.excusemi.pulsesquared.plugin.api.SourceSpec as PluginSourceSpec

/**
 * The plugin adapters' rows: a plugin with notifications and no source of its own gets the implicit default (named
 * after it, When Always, it waits as long as its write may), declared sources come as declared (Kotlin and JS, fields
 * and defaults), one without notifications is no provider, an off plugin stays listed with its state, and plugin rows
 * are plugins while a built-in never is one.
 */
class PluginProvidersTest {
    private val declared = DeclaredSources(TestSources.Mem())
    private var kotlin = listOf<KotlinPluginInfo>()
    private var js: List<JsProvided>? = null
    private val registry = ProviderRegistry().apply {
        register(PhoneProvider)
        register(PluginProviders({ kotlin }, { js }, declared))
    }

    @Test fun aNotifyingPluginWithoutSourcesHasItsImplicitOne() {
        kotlin = listOf(KotlinPluginInfo("tasker", "Tasker", notifies = true, provides = null, state = ProviderState.ON), KotlinPluginInfo("hc", "Health Connect", false, null, ProviderState.ON))
        val list = registry.refresh()
        val p = list.single { it.id == ProviderId.plugin("tasker") }
        val s = p.sources.single()
        assertEquals(listOf(SourceKeys.DEFAULT, "Tasker", WhenPresets.ALWAYS, SourceSetup.UNTIL_DEADLINE), listOf(s.id, s.name, s.defaultWhen, s.defaultWait))
        assertEquals(Origin.KOTLIN_PLUGIN, p.origin)
        assertFalse("no notifications, no sources: no provider", list.any { it.id == ProviderId.plugin("hc") })
        assertEquals("built-ins first", ProviderId.PHONE, list.first().id)
    }

    @Test fun declaredSourcesComeAsDeclared() {
        val specs = listOf(PluginSourceSpec("notify", "Notifications", "From the server", defaultWhen = PluginSourceSpec.WHEN_ALWAYS, defaultWait = -1,
            fields = listOf(SourceField("level", "Level", SourceFieldType.CHOICE, "high", choices = listOf("high", "all")))), PluginSourceSpec("x y", "Bad"))
        kotlin = listOf(KotlinPluginInfo("ha", "Home Assistant", true, specs, ProviderState.OFF))
        val p = registry.refresh().single { it.id == ProviderId.plugin("ha") }
        assertEquals("a bad id is left out", listOf("notify"), p.sources.map { it.id })
        val s = p.sources.single()
        assertEquals(listOf("From the server", WhenPresets.ALWAYS, SourceSetup.UNTIL_DEADLINE), listOf(s.description, s.defaultWhen, s.defaultWait))
        assertEquals(FieldType.CHOICE to listOf("high" to "high", "all" to "all"), s.fields.single().let { it.type to it.choices })
        assertEquals("off: listed with its state (its rows are not listed on Notifications)", ProviderState.OFF, p.state)
        // A declaration at run time wins over the static one.
        declared.declare(ProviderId.plugin("ha"), listOf(PluginSourceSpec("other", "Other")))
        assertEquals(listOf("other"), registry.refresh().single { it.id == ProviderId.plugin("ha") }.sources.map { it.id })
    }

    @Test fun jsPluginsAreProvidersOnOrOff() {
        js = listOf(
            JsProvided("github", "GitHub", "0.2.0", on = true, running = true, notifies = true, sources = listOf(
                ManifestSource("reviews", "Reviews", kind = "message", whenPreset = "always", wait = 60, fields = listOf(SettingField("drafts", SettingField.Type.BOOLEAN, "Drafts", false))),
                ManifestSource("ci", "CI", urgent = true),
            )),
            JsProvided("rain", "Rain", "1", on = false, running = false, notifies = true, sources = emptyList()),
            JsProvided("face", "Faces", "1", on = true, running = true, notifies = false, sources = emptyList()),
        )
        val list = registry.refresh()
        val gh = list.single { it.id == ProviderId.js("github") }
        assertEquals(listOf("reviews", "ci"), gh.sources.map { it.id })
        val r = gh.sources[0]
        assertEquals(listOf(NotificationKind.MESSAGE, WhenPresets.ALWAYS, 60, FieldType.SWITCH, "false"), listOf(r.kind, r.defaultWhen, r.defaultWait, r.fields.single().type, r.fields.single().default))
        assertTrue(gh.sources[1].urgent)
        val rain = list.single { it.id == ProviderId.js("rain") }
        assertEquals(ProviderState.OFF to listOf("Rain"), rain.state to rain.sources.map { it.name })
        // The App log names a JS plugin and its sources by id (English), not by their names in the app's language.
        assertEquals("github (Watch, reviews)", io.github.excusemi.pulsesquared.providers.core.SourceRef(gh, r).label("Watch"))
        assertEquals("rain (Watch, rain)", io.github.excusemi.pulsesquared.providers.core.SourceRef(rain, rain.sources.single()).label("Watch"))
        assertFalse(list.any { it.id == ProviderId.js("face") })
        assertTrue("plugins are plugins", list.filter { it.origin != Origin.BUILT_IN }.none { it.id.builtIn })
        assertTrue("a built-in never is one", list.single { it.id == ProviderId.PHONE }.let { it.origin == Origin.BUILT_IN && it.id.builtIn })
    }

    @Test fun remoteHelpHasThePluginSources() {
        js = listOf(JsProvided("github", "GitHub", "0.2.0", on = false, running = false, notifies = true, sources = listOf(ManifestSource("ci", "CI", urgent = true))))
        val kv = TestSources.Mem()
        val json = io.github.excusemi.pulsesquared.providers.core.SourcesState.json(
            io.github.excusemi.pulsesquared.providers.core.SourceStore(io.github.excusemi.pulsesquared.watch.WatchStore(kv)),
            io.github.excusemi.pulsesquared.conditions.WhenStore(io.github.excusemi.pulsesquared.watch.WatchStore(kv)), registry.refresh(), listOf("W1"),
        ) { true }
        val ci = json.getAsJsonObject("js:github/ci")
        assertEquals(listOf("GitHub", "off", "js_plugin", "default"), listOf(ci.get("provider").asString, ci.get("state").asString, ci.get("origin").asString,
            ci.getAsJsonObject("watches").getAsJsonObject("W1").get("setup").asString))
        // The alert pattern of each source and watch (Normal until chosen; the person's own as "own").
        assertEquals("normal", ci.getAsJsonObject("watches").getAsJsonObject("W1").get("pattern").asString)
    }
}
