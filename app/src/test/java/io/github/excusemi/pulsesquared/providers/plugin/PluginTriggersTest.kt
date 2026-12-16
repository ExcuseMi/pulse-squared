package io.github.excusemi.pulsesquared.providers.plugin

import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.TriggerSpec
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsProvided
import io.github.excusemi.pulsesquared.plugins.TestMem
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.ProviderState
import io.github.excusemi.pulsesquared.providers.core.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.excusemi.pulsesquared.providers.core.TriggerSpec as AppTriggerSpec

/**
 * Plugin triggers (plugin interface 0.4.21) in the registry and the fire's checks: a Kotlin plugin's
 * `WatchPlugin.triggers` or `declareTriggers` and a JS plugin's `provides.triggers` give role TRIGGER, a bad id is left
 * out, only a declared id fires, declared fields are the only ones kept, an off plugin's triggers stay known but are
 * not offered, and a plugin of an older interface (no triggers) is a provider as before.
 */
class PluginTriggersTest {
    private var kotlin = listOf<KotlinPluginInfo>()
    private var js: List<JsProvided>? = null
    private val kv = TestMem()
    private val declared = DeclaredTriggers(kv)
    private val registry = ProviderRegistry().apply { register(PluginProviders({ kotlin }, { js }, declaredTriggers = declared)) }

    @Test fun kotlinAndJsTriggersAreInTheRegistry() {
        kotlin = listOf(
            KotlinPluginInfo("door", "Door", notifies = false, state = ProviderState.ON,
                triggers = listOf(TriggerSpec("rang", "Doorbell", fields = listOf("who", "Bad Field")), TriggerSpec("Bad Id", "x"))),
            KotlinPluginInfo("washer", "Washer", notifies = false, state = ProviderState.OFF, triggers = listOf(TriggerSpec("done", "Done"))),
            // A plugin of 0.4.20 or older: no triggers, still a provider for what it had.
            KotlinPluginInfo("old", "Old", notifies = true, state = ProviderState.ON),
        )
        js = listOf(JsProvided("lights", "Lights", "1", on = true, running = true, routines = io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestRoutines(
            triggers = listOf(io.github.excusemi.pulsesquared.plugin.jsruntime.RoutineTrigger("dark", "event", "other", "It got dark", "If it got dark", emptyList(), emptyList())))))
        registry.refresh()
        val door = registry.provider(ProviderId.plugin("door"))!!
        assertEquals(setOf(Role.TRIGGER), door.roles)
        assertEquals(listOf("rang"), door.triggers.map { it.id })
        assertEquals(listOf("who"), door.triggers.single().fields)
        assertEquals(listOf("js:lights/dark"), registry.provider(ProviderId.js("lights"))!!.routines.triggers.map { it.key })
        // Off: known (a binding names it), not offered.
        assertNotNull(registry.trigger("plugin:washer/done"))
        assertEquals(listOf("plugin:door/rang"), registry.triggers().map { it.key }.sorted())
        assertEquals("a Kotlin plugin's trigger is a routine trigger too", listOf("plugin:door/rang"), door.routines.triggers.map { it.key })
        assertEquals(setOf(Role.SOURCE), registry.provider(ProviderId.plugin("old"))!!.roles)
    }

    @Test fun declaredAtRunTimeTheyReplaceTheStaticOnesAndAreKept() {
        kotlin = listOf(KotlinPluginInfo("ha", "Home Assistant", notifies = false, state = ProviderState.ON))
        assertTrue(declared.declare(ProviderId.plugin("ha"), listOf(TriggerSpec("doorbell", "Doorbell"), TriggerSpec("doorbell", "Twice"))))
        registry.refresh()
        assertEquals(listOf("doorbell" to "Doorbell"), registry.provider(ProviderId.plugin("ha"))!!.triggers.map { it.id to it.name })
        // Kept across a restart (read back from the store).
        assertEquals(listOf("doorbell"), DeclaredTriggers(kv).of(ProviderId.plugin("ha"))!!.map { it.id })
        assertTrue(!declared.declare(ProviderId.plugin("ha"), listOf(TriggerSpec("doorbell", "Doorbell"))))
    }

    @Test fun onlyADeclaredIdFiresWithItsDeclaredFields() {
        val specs = listOf(AppTriggerSpec("rang", "Doorbell", fields = listOf("who")), AppTriggerSpec("open", "Open"))
        val undeclared = PluginTriggers.check(specs, "garage", emptyMap()) as PluginResult.Failed
        assertEquals(FailReason.NOT_DECLARED, undeclared.reason)
        assertTrue(undeclared.message, undeclared.message.contains("one of rang, open"))
        assertEquals(mapOf("who" to "Ann"), (PluginTriggers.check(specs, "rang", mapOf("who" to "Ann", "colour" to "red")) as PluginResult.Ok).value)
        assertEquals(FailReason.INVALID, (PluginTriggers.check(specs, "open", mapOf("Who" to "x")) as PluginResult.Failed).reason)
        // Without declared fields any (valid) field goes, cut at its length.
        val long = (PluginTriggers.check(specs, "open", mapOf("note" to "x".repeat(900))) as PluginResult.Ok).value
        assertEquals(TriggerSpec.VALUE_MAX, long.getValue("note").length)
        assertEquals(FailReason.INVALID, (PluginTriggers.check(specs, "open", (1..11).associate { "f$it" to "v" }) as PluginResult.Failed).reason)
        assertEquals(FailReason.NOT_DECLARED, (PluginTriggers.check(emptyList(), "x", emptyMap()) as PluginResult.Failed).reason)
    }
}
