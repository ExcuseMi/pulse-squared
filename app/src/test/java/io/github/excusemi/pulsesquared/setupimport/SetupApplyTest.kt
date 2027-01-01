package io.github.excusemi.pulsesquared.setupimport

import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.notifications.DndChoice
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.routines.WhileStore
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Applying an import onto the app's own stores: places, settings routines, alert patterns; undo; all or nothing. */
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

    private val file = """{"pulse_squared_import":2,
        "places":[{"name":"Gym","lat":50.1,"lon":4.2}],
        "watch_settings":[{"name":"Watch light","on":true,"settings":["auto_light"],"cases":[{"only_when":[{"type":"dark"},{"type":"in_place","place":"Gym","not":true}],"values":{"auto_light":"on"}}],"otherwise":{"auto_light":"off"}}],
        "alert_patterns":{"during_dnd":{"normal":"list"}}}"""

    private fun plan(text: String = file) = (SetupFormat.read(text, state()) as SetupRead.Ok).plan

    @Test fun theAlertPatternsChoicesForDoNotDisturbGoInAndAreUndone() {
        val p = plan("""{"pulse_squared_import":2,"alert_patterns":{"during_dnd":"Buzz","vibrate_only_during_dnd":true}}""")
        assertEquals(listOf(SetupChange.AlertPatterns(1, DndChoice.BUZZ, true)), p.changes)
        val u = SetupApply(kv, places).apply(p, p.all())
        val b = io.github.excusemi.pulsesquared.notifications.BuzzPatterns(kv)
        assertEquals(DndChoice.BUZZ, b.dnd())
        assertTrue(b.vibrateOnlyInDnd())
        SetupApply(kv, places).undo(u)
        assertEquals(DndChoice.ALWAYS, b.dnd())
        assertFalse(b.vibrateOnlyInDnd())
        // A file from before, a choice per pattern: folded, never louder.
        fun old(json: String) = (plan("""{"pulse_squared_import":2,"alert_patterns":{"during_dnd":$json}}""").changes.single() as SetupChange.AlertPatterns).dnd
        assertEquals(DndChoice.LIST, old("""{"important":"list"}"""))
        assertEquals(DndChoice.BUZZ, old("""{"urgent":"normal","normal":"normal"}"""))
        assertEquals(DndChoice.ALWAYS, old("""{"urgent":"urgent"}"""))
        assertEquals(SkipWhy.BAD_VALUE, plan("""{"pulse_squared_import":2,"alert_patterns":{"during_dnd":"loud"}}""").skipped.single().why)
        // An own pattern or another key: the part is left out whole.
        assertEquals(SkipWhy.BAD_VALUE, plan("""{"pulse_squared_import":2,"alert_patterns":{"during_dnd":{"normal":"own:x"}}}""").skipped.single().why)
        assertEquals(SkipWhy.UNKNOWN_PART, plan("""{"pulse_squared_import":2,"alert_patterns":{"gap":"slow"}}""").skipped.single().why)
    }

    /** A routine from a file without a summary gets its sentence (or its readable name) as one; a file's own stays. */
    @Test fun anImportedRoutineKeepsASummaryForWhileItsPluginIsGone() {
        val routines = io.github.excusemi.pulsesquared.routine.store.RoutineStore(kotlin.io.path.createTempFile("routines", ".json").toFile().also { it.delete() })
        val call = io.github.excusemi.pulsesquared.routine.model.Call("js:tides/high_water")
        val bare = io.github.excusemi.pulsesquared.routine.model.Routine("rtide", trigger = call)
        val own = bare.copy(id = "rown", summary = "When the tide is high")
        val p = SetupPlan(null, null, listOf(SetupChange.RoutineChange(1, bare, null, emptySet()), SetupChange.RoutineChange(2, own, null, emptySet())), emptyList())
        SetupApply(kv, places, routines) { r -> "Tides: " + r.trigger.id }.apply(p, p.all())
        assertEquals("Tides: high_water", routines.get("rtide")!!.summary)
        assertEquals("When the tide is high", routines.get("rown")!!.summary)
    }

    @Test fun everyPartLandsWhereThePagesKeepIt() {
        val p = plan()
        assertEquals(emptyList<Skipped>(), p.skipped)
        val u = SetupApply(kv, places).apply(p, p.all())
        assertEquals(p.changes.size, u.done.size)

        assertEquals(listOf("Gym"), places.areas().map { it.name })
        val gym = places.areas().single()

        val light = WhileStore(store).all("W1").single()
        assertEquals("w1", light.id)
        assertEquals("Watch light", light.name)
        assertTrue(light.on)
        assertEquals(Condition.InArea(gym.id, io.github.excusemi.pulsesquared.conditions.Mode.NOT_WHEN), light.cases.rules.single().rule.conditions.last())

        assertEquals(DndChoice.LIST, io.github.excusemi.pulsesquared.notifications.BuzzPatterns(kv).dnd())
    }

    @Test fun undoPutsEverythingBack() {
        places.setHome(50.0, 4.0)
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
        val patternsOnly = p.changes.filterIsInstance<SetupChange.AlertPatterns>().single().id
        SetupApply(kv, places).apply(p, setOf(patternsOnly))
        assertEquals(DndChoice.LIST, io.github.excusemi.pulsesquared.notifications.BuzzPatterns(kv).dnd())
        assertEquals(emptyList<Place>(), places.all())
        assertTrue(WhileStore(store).all("W1").isEmpty())
    }

    @Test fun aFailureHalfWayChangesNothing() {
        val before = HashMap(kv.m)
        val p = plan()
        // The alert patterns' store write fails after the places and the settings routine went in.
        kv.failOn = io.github.excusemi.pulsesquared.notifications.BuzzPatterns.DND_KEY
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
        val p = plan(""" {"pulse_squared_import":2,"watch_settings":[{"name":"Watch light","settings":["auto_light"],"cases":[{"only_when":[{"type":"dark"}],"values":{"auto_light":"on"}}]}]}""")
        SetupApply(kv, places).apply(p, p.all())
        val r = WhileStore(store).all("W1").single()
        assertEquals("light", r.id)
        assertEquals("Watch light", r.name)
        assertFalse(r.on)
    }

    @Test fun aWatchSoundRoutineBecomesTheAppsSoundRoutine() {
        val p = plan(""" {"pulse_squared_import":2,"watch_settings":[{"name":"Watch sound","on":true,"settings":["notification_sound_mode","notification_vibration_mode"],
            "cases":[{"only_when":[{"type":"dnd"}],"values":{"notification_sound_mode":"off","notification_vibration_mode":"on"}}],
            "otherwise":{"notification_sound_mode":"custom_per_event","notification_vibration_mode":"custom_per_event"}}]}""")
        assertEquals(emptyList<Skipped>(), p.skipped)
        SetupApply(kv, places).apply(p, p.all())
        val all = WhileStore(store).all("W1")
        val r = io.github.excusemi.pulsesquared.routines.SubjectRoutines.owner(all, io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject.SOUND)!!
        assertEquals(io.github.excusemi.pulsesquared.routines.SubjectRoutines.Subject.SOUND.id, r.id)
        assertEquals(listOf(Condition.Dnd()), r.cases.rules.single().rule.conditions)
        assertEquals(mapOf("notification_sound_mode" to "off", "notification_vibration_mode" to "on"), r.cases.rules.single().value)
        assertEquals(mapOf("notification_sound_mode" to "custom_per_event", "notification_vibration_mode" to "custom_per_event"), r.cases.otherwise)
        // Imported again: the same routine changed, not a second one.
        val again = plan(""" {"pulse_squared_import":2,"watch_settings":[{"name":"Watch sound","settings":["notification_sound_mode","notification_vibration_mode"],
            "cases":[{"only_when":[{"type":"asleep"}],"values":{"notification_sound_mode":"off","notification_vibration_mode":"off"}}]}]}""")
        SetupApply(kv, places).apply(again, again.all())
        assertEquals(listOf("sound"), WhileStore(store).all("W1").map { it.id })
    }

    // Undo of an import puts back only the routines it touched: one made after it stays.
    @Test fun undoPutsBackOnlyTheRoutinesTheImportTouched() {
        val rt = io.github.excusemi.pulsesquared.routine.model.Routine("ra", name = "A", trigger = io.github.excusemi.pulsesquared.routine.model.Call("app:health/battery_low"))
        val before = listOf(rt, rt.copy(id = "rb", name = "B"), rt.copy(id = "rold", name = "Old"))
        val done = listOf<SetupChange>(
            SetupChange.RoutineChange(1, rt.copy(name = "A from the file"), "ra", emptySet()),
            SetupChange.RoutineChange(2, rt.copy(id = "rnew", name = "New"), null, emptySet()),
            SetupChange.RoutineChange(3, rt.copy(id = "rrep", name = "Replaces old"), "rold", emptySet()),
        )
        val now = listOf(rt.copy(name = "A from the file"), rt.copy(id = "rb", name = "B changed later"), rt.copy(id = "rnew", name = "New"),
            rt.copy(id = "rrep", name = "Replaces old"), rt.copy(id = "rlater", name = "Made after"))
        val undone = SetupApply.routinesUndone(now, before, done)
        assertEquals(listOf("ra" to "A", "rb" to "B changed later", "rlater" to "Made after", "rold" to "Old"), undone.map { it.id to it.name })
    }
}

/** The state an import is read against, from the test's stores. */
object SetupImportTestState {
    fun of(store: WatchStore, places: PhonePlaces, watch: String?, newId: () -> String) = SetupState(
        places = places.all(), watch = watch, watchRoutines = watch?.let { WhileStore(store).all(it) }.orEmpty(), newPlaceId = newId,
    )
}
