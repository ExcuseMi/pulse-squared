package io.github.excusemi.pulsesquared.providers.core

import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The bindings: which events fire which binding, the "When" gate, the order of the actions, a
 * failure that goes on or stops, the depth cap of a chain of reactions, the rule that the watch must be involved, the
 * runs a minute, and the list as kept.
 */
class BindingRunnerTest {
    private val auto = Provider(ProviderId("app:automations"), "Automations", setOf(Role.ACTION), actions = listOf(
        ActionSpec("buzz_watch", "Buzz the watch", watch = true), ActionSpec("ring_phone", "Ring the phone"), ActionSpec("phone_notification", "Phone note"),
        ActionSpec("send_message", "Send a message"),
    ))
    private val haMqtt = Provider(ProviderId(BindingRules.HOME_ASSISTANT), "Home Assistant", setOf(Role.ACTION), origin = Origin.KOTLIN_PLUGIN,
        actions = listOf(ActionSpec("scene_on", "Turn on a scene"), ActionSpec("script_run", "Run a script")))
    private val ha = Provider(ProviderId("plugin:home_assistant"), "Home Assistant", setOf(Role.ACTION), origin = Origin.KOTLIN_PLUGIN,
        actions = listOf(ActionSpec("scene_on", "Turn on a scene")))
    private val off = Provider(ProviderId("js:lights"), "Lights", setOf(Role.ACTION), origin = Origin.JS_PLUGIN, state = ProviderState.OFF,
        actions = listOf(ActionSpec("dim", "Dim")))

    private inner class Env(var open: Boolean = true, val fail: Set<String> = emptySet()) : BindingEnv {
        var now = 1_000_000L
        val ran = mutableListOf<String>()
        val log = mutableListOf<String>()
        val saved = mutableMapOf<String, BindingRun>()
        override fun now() = now
        override fun gate(b: Binding, watch: String) = open to (if (open) "rule holds" else "rule: asleep")
        override fun action(key: String): ActionRef? = listOf(auto, ha, haMqtt, off).firstNotNullOfOrNull { p -> p.actions.firstOrNull { it.key(p.id) == key }?.let { ActionRef(p, it) } }
        override suspend fun run(step: ActionStep, ref: ActionRef, ctx: RunContext): StepResult {
            ran += ref.key + step.params.entries.joinToString("") { "?${it.key}=${it.value}" }
            if (ref.key in fail) error("lamp gone")
            return StepResult.done()
        }
        override fun log(line: String) { log += line }
        override fun save(b: Binding, run: BindingRun) { saved[b.id] = run }
        var pause = false
        override fun paused(watch: String) = pause
    }

    private fun event(kind: EventKind, vararg fields: Pair<String, Any>, depth: Int = 0, watch: String? = "W1") =
        Event("e-${kind.name}", kind, Actor.app(), 1L, "UTC", watch = watch, depth = depth, fields = fields.associate { (k, v) -> k to EventField(v) })

    private val buzz = ActionStep("app:automations/buzz_watch", mapOf("pattern" to "important"))
    private val ring = ActionStep("app:automations/ring_phone")
    private val scene = ActionStep("plugin:home_assistant/scene_on", mapOf("entity" to "scene.evening"))

    @Test fun anEventFiresOnlyItsTriggerOnItsWatch() {
        val home = Binding("b1", Trigger(TriggerKind.HOME_ENTERED), listOf(buzz))
        val work = Binding("b2", Trigger(TriggerKind.AREA_ENTERED, "Work"), listOf(buzz))
        val other = Binding("b3", Trigger(TriggerKind.HOME_ENTERED), listOf(buzz), watch = "W2")
        val offB = Binding("b4", Trigger(TriggerKind.HOME_ENTERED), listOf(buzz), on = false)
        val button = Binding(Binding.BUTTON, Trigger(TriggerKind.WATCH_BUTTON), listOf(buzz))
        val r = BindingRunner(Env())
        val all = listOf(home, work, other, offB, button)
        assertEquals(listOf("b1"), r.matching(all, event(EventKind.HOME_ENTERED), "W1").map { it.id })
        assertEquals(listOf("b2"), r.matching(all, event(EventKind.AREA_ENTERED, "area" to "work"), "W1").map { it.id })
        assertEquals(emptyList<String>(), r.matching(all, event(EventKind.AREA_ENTERED, "area" to "Gym"), "W1").map { it.id })
        // The watch button's list runs in WatchButton, never here.
        assertEquals(emptyList<String>(), r.matching(all, event(EventKind.WATCH_BUTTON_PRESSED), "W1").map { it.id })
    }

    @Test fun connectionFactsAndWakeUpTriggers() {
        fun fires(t: Trigger, e: Event) = t.matches(e)
        assertTrue(fires(Trigger(TriggerKind.WATCH_CONNECTED), event(EventKind.WATCH_CONNECTION_CHANGED, "connected" to true)))
        assertFalse(fires(Trigger(TriggerKind.WATCH_CONNECTED), event(EventKind.WATCH_CONNECTION_CHANGED, "connected" to false)))
        assertTrue(fires(Trigger(TriggerKind.WATCH_DISCONNECTED), event(EventKind.WATCH_CONNECTION_CHANGED, "connected" to false)))
        val rain = "js:weather/rain_within_30"
        assertTrue(fires(Trigger(TriggerKind.FACT_TRUE, rain), event(EventKind.CONDITION_CHANGED, "key" to rain, "value" to "yes")))
        assertFalse(fires(Trigger(TriggerKind.FACT_TRUE, rain), event(EventKind.CONDITION_CHANGED, "key" to rain, "value" to "unknown")))
        assertTrue(fires(Trigger(TriggerKind.FACT_FALSE, rain), event(EventKind.CONDITION_CHANGED, "key" to rain, "value" to "no")))
        assertTrue(fires(Trigger(TriggerKind.WAKEUP_ALARM_STOPPED), event(EventKind.WAKEUP_ALARM_STOPPED, "how" to "STOP")))
        assertTrue(fires(Trigger(TriggerKind.AWAKE_CHECK_MISSED), event(EventKind.AWAKE_CHECK_MISSED)))
        assertTrue(fires(Trigger(TriggerKind.FELL_ASLEEP), event(EventKind.SLEEP_STARTED)))
        assertTrue(fires(Trigger(TriggerKind.PROVIDER, "plugin:ha/doorbell"), event(EventKind.TRIGGER_FIRED, "trigger" to "plugin:ha/doorbell")))
    }

    @Test fun theActionsRunInOrderWhenTheRuleHolds() = runBlocking {
        val env = Env()
        val b = Binding("b1", Trigger(TriggerKind.HOME_ENTERED), listOf(ring, scene, buzz))
        val run = BindingRunner(env).run(b, "W1", "Arrived home", "e1", 0)
        assertEquals(RunEnd.RAN, run.end)
        assertEquals(listOf("app:automations/ring_phone", "plugin:home_assistant/scene_on?entity=scene.evening", "app:automations/buzz_watch?pattern=important"), env.ran)
        assertEquals(listOf(true, true, true), run.steps.map { it.ok })
        assertEquals(run, env.saved["b1"])
        // Each step is a log line, with the binding's trigger and watch.
        assertTrue(env.log.joinToString("\n"), env.log.any { it.startsWith("Automations: \"Arrived home\" [W1] step 2 Turn on a scene: done") })
    }

    @Test fun theRuleSkipsTheRun() = runBlocking {
        val env = Env(open = false)
        val run = BindingRunner(env).run(Binding("b1", Trigger(TriggerKind.HOME_ENTERED), listOf(buzz)), "W1", "Arrived home", "e1", 0)
        assertEquals(RunEnd.WHEN, run.end)
        assertEquals("rule: asleep", run.detail)
        assertTrue(env.ran.isEmpty())
        assertEquals("Automations: \"Arrived home\" [W1]: skipped by its rule (rule: asleep)", env.log.single())
    }

    @Test fun aFailureGoesOnOrStopsAsTheStepSays() = runBlocking {
        val goOn = Env(fail = setOf("plugin:home_assistant/scene_on"))
        val r1 = BindingRunner(goOn).run(Binding("b1", Trigger(TriggerKind.HOME_ENTERED), listOf(scene, buzz)), "W1", "t", null, 0)
        assertEquals(listOf(false, true), r1.steps.map { it.ok })
        // The exception's class only, never its message (it can hold a URL or a value).
        assertEquals("IllegalStateException", r1.steps[0].text)
        assertEquals("1 of 2 failed", r1.detail)
        // A plugin's own result text: at most 80 characters.
        assertEquals(StepResult.TEXT_MAX, StepResult.plugin(false, "x".repeat(300)).text.length)
        assertEquals("done", StepResult.plugin(true, " ").text)
        val stop = Env(fail = setOf("plugin:home_assistant/scene_on"))
        val r2 = BindingRunner(stop).run(Binding("b1", Trigger(TriggerKind.HOME_ENTERED), listOf(scene.copy(onFail = OnFail.STOP), buzz, ring)), "W1", "t", null, 0)
        assertEquals(listOf(false, null, null), r2.steps.map { it.ok })
        assertEquals(listOf("plugin:home_assistant/scene_on?entity=scene.evening"), stop.ran)
        // A provider that is off, or an action that is gone: that step fails, the others run.
        val env = Env()
        val r3 = BindingRunner(env).run(Binding("b1", Trigger(TriggerKind.HOME_ENTERED), listOf(ActionStep("js:lights/dim"), ActionStep("plugin:gone/x"), buzz)), "W1", "t", null, 0)
        assertEquals(listOf("Lights is off", "this action is not there any more", "done"), r3.steps.map { it.text })
    }

    @Test fun aChainOfReactionsDeeperThanTheCapRunsNothing() = runBlocking {
        val env = Env()
        val b = Binding("b1", Trigger(TriggerKind.FACT_TRUE, "plugin:ha/door"), listOf(buzz))
        assertEquals(RunEnd.TOO_DEEP, BindingRunner(env).run(b, "W1", "t", "e", Events.MAX_DEPTH).end)
        assertTrue(env.ran.isEmpty())
        assertEquals(RunEnd.RAN, BindingRunner(env).run(b, "W1", "t", "e", Events.MAX_DEPTH - 1).end)
        // Through onEvent: the event's own depth counts.
        val deep = event(EventKind.CONDITION_CHANGED, "key" to "plugin:ha/door", "value" to "yes", depth = Events.MAX_DEPTH)
        assertEquals(listOf(RunEnd.TOO_DEEP), BindingRunner(Env()).onEvent(listOf(b), deep, "W1") { "Door: yes" }.map { it.end })
    }

    @Test fun aBindingWithNothingOnTheWatchIsRefused() = runBlocking {
        val env = Env()
        // A doorbell (a fact) that only turns on a scene: Home Assistant to Home Assistant, refused.
        val haToHa = Binding("b1", Trigger(TriggerKind.FACT_TRUE, "plugin:home_assistant/doorbell"), listOf(scene))
        assertEquals(BindingProblem.NO_WATCH, BindingRules.problem(haToHa) { env.action(it)?.spec })
        val run = BindingRunner(env).run(haToHa, "W1", "Doorbell: yes", null, 0)
        assertEquals(RunEnd.REFUSED, run.end)
        assertTrue(env.ran.isEmpty())
        // The same doorbell may buzz the watch; a watch trigger may turn on the scene alone.
        assertNull(BindingRules.problem(haToHa.copy(actions = listOf(scene, buzz))) { env.action(it)?.spec })
        assertNull(BindingRules.problem(Binding("b2", Trigger(TriggerKind.WATCH_DISCONNECTED), listOf(scene))) { env.action(it)?.spec })
        assertEquals(BindingProblem.NO_ACTIONS, BindingRules.problem(Binding("b3", Trigger(TriggerKind.WATCH_CONNECTED))) { env.action(it)?.spec })
        assertEquals(BindingProblem.NO_PARAM, BindingRules.problem(Binding("b4", Trigger(TriggerKind.AREA_LEFT), listOf(buzz))) { env.action(it)?.spec })
    }

    /** A phone-only routine (a message sent, a Home Assistant action) is kept and runs its step, even in the quiet night. */
    @Test fun aPhoneOnlyRoutineIsAcceptedAndRuns() = runBlocking {
        val env = Env()
        val send = ActionStep("app:automations/send_message", mapOf("channel" to "sms", "to" to "+32 470 00 00 00", "text" to "Arrived safely.", "tell_sent" to "false"))
        val arrived = Binding("b1", Trigger(TriggerKind.AREA_ENTERED, "Work"), listOf(send))
        assertNull(BindingRules.problem(arrived) { env.action(it)?.spec })
        assertTrue(BindingRules.phoneOnly(arrived) { env.action(it)?.spec })
        val run = BindingRunner(env).onEvent(listOf(arrived), event(EventKind.AREA_ENTERED, "area" to "Work"), "W1") { "Arrived at Work" }.single()
        assertEquals(RunEnd.RAN, run.end)
        assertEquals(listOf("app:automations/send_message?channel=sms?to=+32 470 00 00 00?text=Arrived safely.?tell_sent=false"), env.ran)

        val bedtime = Binding("b2", Trigger(TriggerKind.FELL_ASLEEP), listOf(ActionStep(BindingRules.HOME_ASSISTANT + "/scene_on", mapOf("entity" to "scene.night"))))
        assertNull(BindingRules.problem(bedtime) { env.action(it)?.spec })
        // Falling asleep is in the quiet night: a phone-only routine still runs, one on the watch is paused.
        env.pause = true
        env.ran.clear()
        assertEquals(RunEnd.RAN, BindingRunner(env).onEvent(listOf(bedtime), event(EventKind.SLEEP_STARTED), "W1") { "Fell asleep" }.single().end)
        assertEquals(listOf(BindingRules.HOME_ASSISTANT + "/scene_on?entity=scene.night"), env.ran)
        assertEquals(RunEnd.PAUSED, BindingRunner(env).run(Binding("b3", Trigger(TriggerKind.FELL_ASLEEP), listOf(buzz)), "W1", "Fell asleep", null, 0).end)
        env.pause = false

        // Other phone actions alone are still refused: ringing the phone, a note on the phone, another plugin's action.
        for (a in listOf(ring, ActionStep("app:automations/phone_notification"), scene)) {
            val b = Binding("b4", Trigger(TriggerKind.HOME_ENTERED), listOf(a))
            assertEquals(a.action, BindingProblem.NO_WATCH, BindingRules.problem(b) { env.action(it)?.spec })
            assertFalse(BindingRules.phoneOnly(b) { env.action(it)?.spec })
        }
        // A message with a ring is phone-only too; with a buzz it is on the watch.
        assertTrue(BindingRules.phoneOnly(arrived.copy(actions = listOf(send, ring))) { env.action(it)?.spec })
        assertFalse(BindingRules.phoneOnly(arrived.copy(actions = listOf(send, buzz))) { env.action(it)?.spec })
    }

    @Test fun oneBindingRunsAtMostSixTimesAMinute() = runBlocking {
        val env = Env()
        val r = BindingRunner(env)
        val b = Binding("b1", Trigger(TriggerKind.HOME_ENTERED), listOf(buzz))
        val ends = (1..7).map { r.run(b, "W1", "t", null, 0).end }
        assertEquals(List(6) { RunEnd.RAN } + RunEnd.RATE, ends)
        env.now += 61_000
        assertEquals(RunEnd.RAN, r.run(b, "W1", "t", null, 0).end)
    }

    @Test fun theListIsKeptAndReadBack() {
        val kv = object : KeyValueStore {
            val m = HashMap<String, String>()
            override fun get(key: String) = m[key]
            override fun put(key: String, value: String) { m[key] = value }
            override fun delete(key: String) { m.remove(key) }
            override fun keys() = m.keys.toSet()
        }
        val store = BindingStore(WatchStore(kv) { 0L })
        val b = Binding(store.newId(), Trigger(TriggerKind.AREA_ENTERED, "Work"), listOf(buzz, scene.copy(onFail = OnFail.STOP)), watch = "W1", on = false)
        store.put(b)
        assertEquals(listOf(b), store.all())
        assertEquals("b2", store.newId())
        store.saveRun("b1", BindingRun(5, "Arrived at Work", "W1", RunEnd.RAN, "all 1 done", listOf(StepRecord("a/b", "B", true, "done"))))
        assertEquals("all 1 done", store.runs()["b1"]?.detail)
        // A binding that does not read (a trigger of a later version) is left out; the others stay.
        assertEquals(listOf("x"), BindingStore.decode("""[{"id":"y","trigger":"later_kind"},{"id":"x","trigger":"home_left","actions":[]}]""").map { it.id })
        store.remove("b1")
        assertEquals(emptyList<Binding>(), store.all())
    }

    @Test fun aRoutinePausedForTheNightRunsNothingAndSaysItOnce() = runBlocking {
        val env = Env().apply { pause = true }
        val r = BindingRunner(env)
        val b = Binding("b1", Trigger(TriggerKind.HOME_ENTERED), listOf(buzz))
        repeat(3) { assertEquals(RunEnd.PAUSED, r.run(b, "W1", "Arrived home", "e$it", 0).end) }
        assertTrue("no step, no buzz", env.ran.isEmpty())
        assertEquals(listOf("Routine \"Arrived home\": paused for the night [W1]"), env.log)
        // After the night: it runs again at its next trigger (the skipped ones are not kept).
        env.pause = false
        assertEquals(RunEnd.RAN, r.run(b, "W1", "Arrived home", "e9", 0).end)
        assertEquals(1, env.ran.size)
    }
}
