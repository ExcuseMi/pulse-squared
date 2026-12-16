package io.github.excusemi.pulsesquared.providers.plugin

import io.github.excusemi.pulsesquared.plugin.jsruntime.JsProvided
import io.github.excusemi.pulsesquared.providers.core.Origin
import io.github.excusemi.pulsesquared.providers.core.Provider
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.ProviderState
import io.github.excusemi.pulsesquared.providers.core.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The plugin adapters' rows: a plugin with notifications is a provider whose messages are triggers, one without
 * notifications is no provider, an off plugin stays listed with its state, and plugin rows are plugins while a
 * built-in never is one.
 */
class PluginProvidersTest {
    private var kotlin = listOf<KotlinPluginInfo>()
    private var js: List<JsProvided>? = null
    private val registry = ProviderRegistry().apply {
        register(io.github.excusemi.pulsesquared.providers.core.ProviderSupplier { listOf(Provider(ProviderId.PHONE, "Phone", setOf(Role.SOURCE))) })
        register(PluginProviders({ kotlin }, { js }))
    }

    @Test fun aNotifyingPluginIsAProvider() {
        kotlin = listOf(KotlinPluginInfo("tasker", "Tasker", notifies = true, state = ProviderState.ON), KotlinPluginInfo("hc", "Health Connect", false, ProviderState.ON))
        val list = registry.refresh()
        val p = list.single { it.id == ProviderId.plugin("tasker") }
        assertTrue(Role.SOURCE in p.roles)
        assertEquals(Origin.KOTLIN_PLUGIN, p.origin)
        assertFalse("no notifications: no provider", list.any { it.id == ProviderId.plugin("hc") })
        assertEquals("built-ins first", ProviderId.PHONE, list.first().id)
    }

    @Test fun jsPluginsAreProvidersOnOrOff() {
        val ci = io.github.excusemi.pulsesquared.plugin.jsruntime.RoutineTrigger("ci", "mirror", "messages", "CI", "If CI fails", emptyList(), emptyList())
        js = listOf(
            JsProvided("github", "GitHub", "0.2.0", on = true, running = true, routines = io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestRoutines(triggers = listOf(ci))),
            JsProvided("rain", "Rain", "1", on = false, running = false, routines = io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestRoutines(triggers = listOf(ci.copy(id = "rain")))),
            JsProvided("face", "Faces", "1", on = true, running = true),
        )
        val list = registry.refresh()
        val gh = list.single { it.id == ProviderId.js("github") }
        assertEquals(listOf("js:github/ci"), gh.routines.triggers.map { it.key })
        assertTrue(Role.TRIGGER in gh.roles)
        val rain = list.single { it.id == ProviderId.js("rain") }
        assertEquals(ProviderState.OFF, rain.state)
        // The App log names a JS plugin by id (English), not by its name in the app's language.
        assertEquals("rain", rain.logLabel)
        assertFalse(list.any { it.id == ProviderId.js("face") })
        assertTrue("plugins are plugins", list.filter { it.origin != Origin.BUILT_IN }.none { it.id.builtIn })
        assertTrue("a built-in never is one", list.single { it.id == ProviderId.PHONE }.let { it.origin == Origin.BUILT_IN && it.id.builtIn })
    }
}
