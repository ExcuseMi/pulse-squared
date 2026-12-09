package io.github.excusemi.pulsesquared.setupimport

import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenStore
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.providers.core.ActionStep
import io.github.excusemi.pulsesquared.providers.core.Binding
import io.github.excusemi.pulsesquared.providers.core.BindingStore
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.routines.WhileStore
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.watchbutton.ButtonPlan
import io.github.excusemi.pulsesquared.watchbutton.ButtonStep
import io.github.excusemi.pulsesquared.watchbutton.ButtonStepRules
import io.github.excusemi.pulsesquared.watchbutton.WatchButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Applying an import onto the app's own stores: routines, their rules, places, settings routines, the button; undo; all or nothing. */
class SetupApplyTest {
    class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        var failOn: String? = null
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { if (failOn != null && key.startsWith(failOn!!)) error("disk full"); m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys
    }

    private val kv = Mem()
    private val store = WatchStore(kv)
    private val places = PhonePlaces(kotlin.io.path.createTempFile("places", ".json").toFile().also { it.delete() })
    private var ids = 0

    private fun state() = SetupImportTestState.of(store, places, "W1", newId = { "area:new${++ids}" })

    private val file = """{"pulse_squared_import":1,
        "places":[{"name":"Gym","lat":50.1,"lon":4.2}],
        "routines":[{"name":"Gym time","on":true,"trigger":{"type":"area_entered","place":"Gym"},"only_when":[{"type":"in_place","place":"Gym","not":true}],
          "steps":[{"type":"watch_message","title":"Gym","text":"Go"}]},
          {"trigger":{"type":"woke_up"},"steps":[{"type":"buzz_watch","pattern":"urgent"}]}],
        "watch_settings":[{"name":"Watch light","on":true,"settings":["auto_light"],"cases":[{"only_when":[{"type":"dark"}],"values":{"auto_light":"on"}}],"otherwise":{"auto_light":"off"}}],
        "watch_button":{"mode":"add","steps":[{"type":"buzz_watch","only_when":[{"type":"asleep","not":true}]}]}}"""

    private fun plan(text: String = file) = (SetupFormat.read(text, state()) as SetupRead.Ok).plan

    @Test fun theAlertPatternsChoicesForDoNotDisturbGoInAndAreUndone() {
        val p = plan("""{"pulse_squared_import":1,"alert_patterns":{"during_dnd":{"Important":"list"},"vibrate_only_during_dnd":true}}""")
        assertEquals(listOf(SetupChange.AlertPatterns(1, mapOf("important" to "list"), true)), p.changes)
        val u = SetupApply(kv, places).apply(p, p.all())
        val b = io.github.excusemi.pulsesquared.notifications.BuzzPatterns(kv)
        assertEquals(mapOf("important" to "list"), b.dndChoices())
        assertTrue(b.vibrateOnlyInDnd())
        SetupApply(kv, places).undo(u)
        assertTrue(b.dndChoices().isEmpty())
        assertFalse(b.vibrateOnlyInDnd())
        // An own pattern or another key: the part is left out whole.
        assertEquals(SkipWhy.BAD_VALUE, plan("""{"pulse_squared_import":1,"alert_patterns":{"during_dnd":{"normal":"own:x"}}}""").skipped.single().why)
        assertEquals(SkipWhy.UNKNOWN_PART, plan("""{"pulse_squared_import":1,"alert_patterns":{"gap":"slow"}}""").skipped.single().why)
    }

    @Test fun everyPartLandsWhereThePagesKeepIt() {
        BindingStore(store).put(Binding("b1", Trigger(TriggerKind.HOME_LEFT), listOf(ActionStep("app:automations/buzz_watch"))))
        val p = plan()
        assertEquals(emptyList<Skipped>(), p.skipped)
        val u = SetupApply(kv, places).apply(p, p.all())
        assertEquals(p.changes.size, u.done.size)

        assertEquals(listOf("Gym"), places.areas().map { it.name })
        val gym = places.areas().single()
        val bindings = BindingStore(store).all()
        assertEquals(listOf("b1", "b2", "b3"), bindings.map { it.id })
        assertEquals(listOf("b2", "b3"), u.routines)
        val b2 = bindings[1]
        assertEquals(Trigger(TriggerKind.AREA_ENTERED, "Gym"), b2.trigger)
        assertEquals(SourceStore.ALL, b2.watch)
        assertTrue(b2.on)
        assertFalse(bindings[2].on)
        val rule = WhenStore(store).saved(SourceStore.ALL, WhenFeature.BINDING, Binding.scopeOf("b2"))!!
        assertTrue(rule.on)
        assertEquals(listOf(Condition.InArea(gym.id, io.github.excusemi.pulsesquared.conditions.Mode.NOT_WHEN)), rule.custom.conditions)
        assertNull(WhenStore(store).saved(SourceStore.ALL, WhenFeature.BINDING, Binding.scopeOf("b3")))

        val light = WhileStore(store).all("W1").single()
        assertEquals("w1", light.id)
        assertEquals("Watch light", light.name)
        assertTrue(light.on)

        val button = ButtonPlan.decode(store.get("W1", WatchButton.KEY)?.value)
        assertEquals(ButtonStep.Ring, button.steps[0])
        val buzz = button.steps[1] as ButtonStep.Action
        assertEquals("app:automations/buzz_watch", buzz.step.action)
        assertTrue(WhenStore(store).saved("W1", WhenFeature.BUTTON_STEP, ButtonStepRules.scopeOf(buzz))!!.custom.conditions.single() is Condition.Asleep)
    }

    @Test fun undoPutsEverythingBack() {
        places.setHome(50.0, 4.0)
        BindingStore(store).put(Binding("b1", Trigger(TriggerKind.HOME_LEFT), listOf(ActionStep("app:automations/buzz_watch"))))
        val before = HashMap(kv.m)
        val placesBefore = places.all()
        val apply = SetupApply(kv, places)
        val u = apply.apply(plan(), plan().all())
        assertTrue(kv.m != before)
        apply.undo(u)
        assertEquals(before, kv.m)
        assertEquals(placesBefore, places.all())
    }

    @Test fun onlyTheTickedChangesGoIn() {
        val p = plan()
        val routineOnly = p.changes.filterIsInstance<SetupChange.Routine>().last().id
        SetupApply(kv, places).apply(p, setOf(routineOnly))
        assertEquals(1, BindingStore(store).all().size)
        assertEquals(emptyList<Place>(), places.all())
        assertTrue(WhileStore(store).all("W1").isEmpty())
        assertNull(store.get("W1", WatchButton.KEY))
    }

    @Test fun aFailureHalfWayChangesNothing() {
        val before = HashMap(kv.m)
        val p = plan()
        // The button's store write fails after the places, routines and settings went in.
        kv.failOn = WatchButton.KEY
        try {
            SetupApply(kv, places).apply(p, p.all())
            fail("no failure")
        } catch (e: IllegalStateException) {
            assertEquals("disk full", e.message)
        }
        assertEquals(before, kv.m)
        assertEquals(emptyList<Place>(), places.all())
    }

    @Test fun aSettingsRoutineChangedKeepsItsId() {
        WhileStore(store).put("W1", io.github.excusemi.pulsesquared.routines.WhileRoutine("light", "Old light", listOf("auto_light"),
            io.github.excusemi.pulsesquared.conditions.ValueRules(emptyList(), mapOf("auto_light" to "off"))))
        val p = plan(""" {"pulse_squared_import":1,"watch_settings":[{"name":"Watch light","settings":["auto_light"],"cases":[{"only_when":[{"type":"dark"}],"values":{"auto_light":"on"}}]}]}""")
        SetupApply(kv, places).apply(p, p.all())
        val r = WhileStore(store).all("W1").single()
        assertEquals("light", r.id)
        assertEquals("Watch light", r.name)
        assertFalse(r.on)
    }
}

/** The state an import is read against, from the test's stores. */
object SetupImportTestState {
    fun of(store: WatchStore, places: PhonePlaces, watch: String?, newId: () -> String, ready: Map<String, Boolean> = emptyMap(), ha: Boolean = false) = SetupState(
        places = places.all(), watch = watch, watchRoutines = watch?.let { WhileStore(store).all(it) }.orEmpty(),
        button = ButtonPlan.decode(watch?.let { store.get(it, WatchButton.KEY)?.value }), ways = ready, homeAssistantReady = ha, newPlaceId = newId,
    )
}
