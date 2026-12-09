package io.github.excusemi.pulsesquared.providers.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.providers.builtin.automations.BindingWords
import io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerChoices
import io.github.excusemi.pulsesquared.providers.plugin.PluginTriggers
import java.util.concurrent.Executor
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Plugin triggers end to end: a plugin fires a declared trigger with fields, the TRIGGER_FIRED event carries
 * the trigger and the field names only, the binding on it runs with the values in its message's placeholders; the
 * trigger picker lists the app's triggers, the weather's rain row (a fact turning yes) and each provider's triggers
 * under its name; a binding on a plugin trigger without an action on the watch is refused.
 */
@RunWith(RobolectricTestRunner::class)
class TriggersEndToEndTest {
    private val res get() = ApplicationProvider.getApplicationContext<Context>().resources
    private val ha = Provider(ProviderId.plugin("home_assistant"), "Home Assistant", setOf(Role.TRIGGER), origin = Origin.KOTLIN_PLUGIN,
        triggers = listOf(TriggerSpec("doorbell", "Doorbell", fields = listOf("who"))))
    private val calendars = Provider(ProviderId.CALENDAR, "Calendars", setOf(Role.TRIGGER), triggers = listOf(TriggerSpec("starts:work", "An event of Work starts", fields = listOf("title", "location"))))
    private val weather = Provider(ProviderId("js:weather"), "Weather", setOf(Role.CONDITION), conditions = listOf(ConditionSpec("rain_within_15", "Rain within 15 min")))
    private val washer = Provider(ProviderId.js("washer"), "Washer", setOf(Role.TRIGGER), origin = Origin.JS_PLUGIN, state = ProviderState.OFF,
        triggers = listOf(TriggerSpec("done", "Done")))
    private val auto = Provider(ProviderId("app:automations"), "Automations", setOf(Role.ACTION), actions = listOf(
        ActionSpec("watch_message", "Send a message to the watch", watch = true), ActionSpec("ring_phone", "Ring the phone"),
    ))
    private val registry = ProviderRegistry().apply { register { listOf(ha, calendars, weather, washer, auto) } }

    @Before fun setUp() {
        Events.install(null, Executor { it.run() })
        Events.clear()
        Events.sink = {}
    }

    @After fun reset() {
        Events.clear()
        Events.sink = { io.github.excusemi.pulsesquared.log.AppLog.eventLine(it) }
    }

    private class Env(val actions: List<ActionRef>) : BindingEnv {
        val sent = mutableListOf<Map<String, String>>()
        override fun now() = 1_000_000L
        override fun gate(b: Binding, watch: String) = true to "no rule"
        override fun action(key: String) = actions.firstOrNull { it.key == key }
        override suspend fun run(step: ActionStep, ref: ActionRef, ctx: RunContext): StepResult {
            // As LiveBindings does: the trigger's values fill the placeholders of the person's texts.
            sent += Placeholders.fill(step.params, ctx.values)
            return StepResult.done()
        }
        override fun log(line: String) {}
    }

    @Test fun aFiredPluginTriggerRunsItsBindingWithTheFieldsInTheMessage() = runBlocking {
        val key = "plugin:home_assistant/doorbell"
        val fields = (PluginTriggers.check(ha.triggers, "doorbell", mapOf("who" to "Ann", "colour" to "red")) as PluginResult.Ok).value
        val e = LiveTriggers.fire(key, "W1", fields, Actor.plugin("home_assistant", "Home Assistant", "0.1.13"), "Home Assistant")!!
        assertEquals(EventKind.TRIGGER_FIRED, e.kind)
        assertEquals(key, e.fields["trigger"]?.value)
        // Only the names: the values stay in memory for the run.
        assertEquals("who", e.fields["fields"]?.value)
        assertTrue(e.fields.values.none { it.value == "Ann" })
        assertEquals(mapOf("who" to "Ann"), LiveTriggers.values(e.id))

        val b = Binding("b1", Trigger(TriggerKind.PROVIDER, key), listOf(ActionStep("app:automations/watch_message", mapOf("title" to "Door", "text" to "{who} is at the door, {nobody}"))))
        val other = Binding("b2", Trigger(TriggerKind.PROVIDER, "plugin:home_assistant/garage"), listOf(ActionStep("app:automations/watch_message")))
        val env = Env(registry.actions())
        val runs = BindingRunner(env).onEvent(listOf(b, other), e, "W1", LiveTriggers.values(e.id)) { "Doorbell" }
        assertEquals(listOf(RunEnd.RAN), runs.map { it.end })
        assertEquals(listOf(mapOf("title" to "Door", "text" to "Ann is at the door, {nobody}")), env.sent)
    }

    @Test fun aBindingOnAPluginTriggerNeedsAnActionOnTheWatch() = runBlocking {
        val b = Binding("b1", Trigger(TriggerKind.PROVIDER, "plugin:home_assistant/doorbell"), listOf(ActionStep("app:automations/ring_phone")))
        assertEquals(BindingProblem.NO_WATCH, BindingRules.problem(b) { registry.action(it)?.spec })
        val e = LiveTriggers.fire("plugin:home_assistant/doorbell", "W1", emptyMap(), Actor.app(), "test")!!
        assertEquals(listOf(RunEnd.REFUSED), BindingRunner(Env(registry.actions())).onEvent(listOf(b), e, "W1") { "Doorbell" }.map { it.end })
    }

    @Test fun thePickerListsProviderTriggersUnderTheirName() {
        val rows = TriggerChoices.of(res, registry)
        val app = rows.takeWhile { it.group == null }
        assertEquals(TriggerKind.PICKABLE, app.map { it.trigger.kind })
        val rest = rows.drop(app.size).map { Triple(it.name, it.group, it.trigger.key) }
        assertEquals(listOf(
            Triple("An event of Work starts", "Calendars", "provider:app:calendar/starts:work"),
            Triple("Doorbell", "Home Assistant", "provider:plugin:home_assistant/doorbell"),
        ), rest)
        assertEquals(listOf("who"), rows.last().fields)
        // A calendar's trigger carries the calendar's name (its source's; here none is listed: its id), for "An event starts" > Which calendar?
        assertEquals("work", rows.first { it.trigger.key == "provider:app:calendar/starts:work" }.calendar)
        val named = ProviderRegistry().apply { register { listOf(calendars.copy(sources = listOf(io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarProvider.spec("work", "Work")))) } }
        assertEquals("Work", TriggerChoices.of(res, named).first { it.trigger.kind == TriggerKind.PROVIDER }.calendar)
        // A binding's trigger finds its row; a provider trigger that is gone has none.
        assertEquals(rows.size - 1, TriggerChoices.selected(rows, Trigger(TriggerKind.PROVIDER, "plugin:home_assistant/doorbell")))
        assertEquals(rows.indexOfFirst { it.trigger == Trigger(TriggerKind.FACT_TRUE) }, TriggerChoices.selected(rows, Trigger(TriggerKind.FACT_TRUE, "js:weather/windy")))
        assertNull(TriggerChoices.selected(rows, Trigger(TriggerKind.PROVIDER, "js:washer/done")))
    }

    @Test fun aTriggerInWords() {
        val name = { k: String -> registry.trigger(k)?.let { BindingWords.name(res, it) } }
        assertEquals("Doorbell (Home Assistant)", BindingWords.of(res, Trigger(TriggerKind.PROVIDER, "plugin:home_assistant/doorbell"), triggerName = name))
        assertEquals("An event of Work starts", BindingWords.of(res, Trigger(TriggerKind.PROVIDER, "app:calendar/starts:work"), triggerName = name))
        assertEquals("plugin:gone/x", BindingWords.of(res, Trigger(TriggerKind.PROVIDER, "plugin:gone/x"), triggerName = name))
        // A condition of a built-in the app no longer has (the old weather) says so, never its key.
        assertEquals("Condition no longer available", BindingWords.of(res, Trigger(TriggerKind.FACT_TRUE, "app:weather/rain_within_15"), factName = { null }))
        // Yes goes without saying; no reads as the end of it.
        assertEquals("Rain within 15 min", BindingWords.of(res, Trigger(TriggerKind.FACT_TRUE, "js:weather/rain_within_15"), factName = { "Rain within 15 min" }))
        assertEquals("Rain within 15 min ends", BindingWords.of(res, Trigger(TriggerKind.FACT_FALSE, "js:weather/rain_within_15"), factName = { "Rain within 15 min" }))
    }

    @Test fun aConditionOfAPluginThatIsOffKeepsItsLabel() {
        val off = ProviderRegistry().apply { register { listOf(weather.copy(id = ProviderId.js("weather"), origin = Origin.JS_PLUGIN, state = ProviderState.OFF)) } }
        assertEquals("Rain within 15 min", FactUse.label("js:weather/rain_within_15", off))
        assertEquals("Weather", FactUse.offPlugin("js:weather/rain_within_15", off))
        assertEquals(false, FactUse.missing("js:weather/rain_within_15", off))
        // A plugin no longer installed: nothing names it, so it shows as gone, never as its key.
        assertNull(FactUse.label("js:gone/x", off))
        assertEquals(true, FactUse.missing("js:gone/x", off))
        assertNull(FactUse.offPlugin("js:weather/rain_within_15", registry))
    }

    @Test fun placeholders() {
        assertEquals("Ann at 3", Placeholders.fill("{who} at {floor}", mapOf("who" to "Ann", "floor" to "3")))
        assertEquals("{Who} {x y} {who}", Placeholders.fill("{Who} {x y} {who}", mapOf("x" to "1")))
        assertEquals("plain", Placeholders.fill("plain", emptyMap()))
    }
}
