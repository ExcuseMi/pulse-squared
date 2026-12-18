package io.github.excusemi.pulsesquared.providers.plugin

import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsProvided
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestCalendar
import io.github.excusemi.pulsesquared.plugins.TestMem
import io.github.excusemi.pulsesquared.providers.core.ConditionSpec
import io.github.excusemi.pulsesquared.providers.core.FactStore
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.ProviderState
import io.github.excusemi.pulsesquared.providers.core.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.excusemi.pulsesquared.plugin.api.ConditionSpec as PluginConditionSpec

/**
 * The plugins' facts (plugin interface 0.4.19): only a declared condition is set, true, false or unknown, for its own
 * time or the declared one; an undeclared one or a bad time is refused; a plugin that stops has its facts unknown, the
 * built-in ones stay. The adapters give a plugin with conditions role CONDITION (its facts listed under its name) and
 * one with calendars role DATA, with no source of its own unless it notifies.
 */
class PluginFactsTest {
    private var now = 1_000_000L
    private val store = FactStore { now }
    private val ha = ProviderId.plugin("home_assistant_mqtt")
    private val declared = listOf(ConditionSpec("someone_home", "Someone home"), ConditionSpec("rain", "Rain soon", validMinutes = 30))

    @Test fun aDeclaredFactIsSetTrueFalseOrUnknown() {
        assertEquals(PluginResult.Ok(Unit), PluginFacts.set(store, ha, declared, "someone_home", true, null, now))
        assertEquals(true, store.values()["plugin:home_assistant_mqtt/someone_home"])
        assertNull("no time given, none declared: until the next one", store.fact("plugin:home_assistant_mqtt/someone_home")?.validUntil)
        PluginFacts.set(store, ha, declared, "someone_home", null, null, now)
        assertNull(store.values()["plugin:home_assistant_mqtt/someone_home"])
        PluginFacts.set(store, ha, declared, "someone_home", false, 60_000L, now)
        assertEquals(false, store.values()["plugin:home_assistant_mqtt/someone_home"])
        now += 60_000L
        assertNull("past its time: unknown, never no", store.values()["plugin:home_assistant_mqtt/someone_home"])
    }

    @Test fun theDeclaredValidityHoldsWhenTheCallGivesNone() {
        PluginFacts.set(store, ha, declared, "rain", true, null, now)
        assertEquals(now + 30 * 60_000L, store.fact("plugin:home_assistant_mqtt/rain")?.validUntil)
    }

    @Test fun anUndeclaredFactOrABadTimeIsRefused() {
        val r = PluginFacts.set(store, ha, declared, "garage_open", true, null, now) as PluginResult.Failed
        assertEquals(FailReason.NOT_DECLARED, r.reason)
        assertTrue(r.message, r.message.contains("one of someone_home, rain"))
        assertEquals(FailReason.NOT_DECLARED, (PluginFacts.set(store, ha, emptyList(), "rain", true, null, now) as PluginResult.Failed).reason)
        assertEquals(FailReason.INVALID, (PluginFacts.set(store, ha, declared, "rain", true, 0L, now) as PluginResult.Failed).reason)
        assertEquals(FailReason.INVALID, (PluginFacts.set(store, ha, declared, "rain", true, PluginFacts.MAX_VALID_MS + 1, now) as PluginResult.Failed).reason)
        assertTrue("nothing was set", store.all.value.isEmpty())
    }

    @Test fun aKotlinDeclarationIsCheckedAndKept() {
        val kv = TestMem()
        val d = DeclaredConditions(kv)
        assertTrue(d.declare(ha, listOf(PluginConditionSpec("home", "Home"), PluginConditionSpec("Bad Id", "x"), PluginConditionSpec("home", "Twice"))))
        assertEquals(listOf("home"), DeclaredConditions(kv).of(ha)?.map { it.id })
        assertEquals(false, d.declare(ha, listOf(PluginConditionSpec("home", "Home"))))
        assertNull(PluginFacts.spec(PluginConditionSpec("x-y", "X")))
        assertEquals(null, PluginFacts.spec(PluginConditionSpec("a", "A", validMinutes = 0))?.validMinutes)
    }

    private var kotlin = listOf<KotlinPluginInfo>()
    private var js: List<JsProvided>? = null
    private val calendars = mutableMapOf<ProviderId, List<String>>()
    private val registry = ProviderRegistry().apply {
        register(PluginProviders({ kotlin }, { js }, DeclaredConditions(TestMem())) { calendars[it].orEmpty() })
    }

    private val rota = JsProvided("rota", "Rota", "1", on = true, running = true, routines = io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestRoutines(
        facts = listOf(io.github.excusemi.pulsesquared.plugin.jsruntime.RoutineFact("on_call", "bool")),
        conditions = listOf(io.github.excusemi.pulsesquared.plugin.jsruntime.RoutineCondition("on_call", "on_call", null, "On call", "On call", "Not on call", emptyList())),
    ))

    @Test fun conditionsAndCalendarsMakeAProvider() {
        kotlin = listOf(KotlinPluginInfo("weatherplus", "Weather plus", notifies = false, state = ProviderState.ON,
            conditions = listOf(PluginConditionSpec("frost", "Frost tonight", validMinutes = 120))))
        js = listOf(rota.copy(calendars = listOf(ManifestCalendar("shifts", "Shifts"))))
        calendars[ProviderId.js("rota")] = listOf("js:rota.shifts")
        val list = registry.refresh()
        val w = list.single { it.id == ProviderId.plugin("weatherplus") }
        assertEquals(setOf(Role.CONDITION), w.roles)
        assertEquals(listOf("plugin:weatherplus/frost" to 120), registry.conditions().filter { it.provider.id == w.id }.map { it.key to it.spec.validMinutes })
        val r = list.single { it.id == ProviderId.js("rota") }
        assertEquals(setOf(Role.CONDITION, Role.DATA), r.roles)
        assertEquals(listOf("js:rota.shifts"), r.calendars)
        // The picker names a fact under its plugin's name.
        assertEquals("Rota", registry.condition("js:rota/on_call")?.provider?.name)
    }

    @Test fun aPluginThatStopsHasItsFactsUnknown() {
        js = listOf(rota)
        store.put("app:tide/low_within_1h", true, null)
        PluginFacts.set(store, ProviderId.js("rota"), registry.refresh().single().conditions, "on_call", true, null, now)
        assertTrue(PluginFacts.sync(store, registry.refresh()).isEmpty())
        assertEquals(true, store.values()["js:rota/on_call"])
        js = js!!.map { it.copy(running = false) }
        val changes = PluginFacts.sync(store, registry.refresh())
        assertEquals(listOf("js:rota/on_call" to null), changes.map { it.key to it.value })
        assertNull(store.values()["js:rota/on_call"])
        assertEquals("a built-in fact stays", true, store.values()["app:tide/low_within_1h"])
        assertTrue("the off plugin's facts are not offered", registry.conditions().isEmpty())
    }

    // A stored declaration Gson read with a field missing: that condition is left out or named by its id, never an NPE.
    @Test fun aStoredDeclarationWithAMissingFieldDoesNotThrow() {
        val gson = com.google.gson.Gson()
        val noName = gson.fromJson("""{"id":"raining","validMinutes":30}""", PluginConditionSpec::class.java)
        assertEquals("raining", PluginFacts.spec(noName)?.name)
        assertNull(PluginFacts.spec(noName)?.description)
        assertNull(PluginFacts.spec(gson.fromJson("""{"name":"Raining"}""", PluginConditionSpec::class.java)))
    }
}
