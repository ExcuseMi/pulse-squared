package io.github.excusemi.pulsesquared.setupimport

import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.routines.SettingValue
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import java.time.DayOfWeek
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading an import file: refused files, each part checked whole, the reasons of what is left out, and the ticks. */
class SetupFormatTest {
    private var ids = 0
    private val work = Place("area:work", "Work", 51.0, 4.0, 200)
    private val state = SetupState(places = listOf(work), watch = "W1", newPlaceId = { "area:new${++ids}" })

    private fun plan(body: String, s: SetupState = state): SetupPlan =
        (SetupFormat.read("""{"pulse_squared_import":2,$body}""", s) as SetupRead.Ok).plan

    private fun only(p: SetupPlan): Skipped { assertEquals(p.skipped.toString(), 1, p.skipped.size); return p.skipped.single() }

    @Test fun wholeFilesAreRefused() {
        assertEquals(RejectWhy.NOT_JSON, (SetupFormat.read("not json", state) as SetupRead.Rejected).why)
        assertEquals(RejectWhy.NOT_JSON, (SetupFormat.read("[1,2]", state) as SetupRead.Rejected).why)
        assertEquals(RejectWhy.NOT_OURS, (SetupFormat.read("""{"routines":[]}""", state) as SetupRead.Rejected).why)
        assertEquals(RejectWhy.NEWER, (SetupFormat.read("""{"pulse_squared_import":3}""", state) as SetupRead.Rejected).why)
        assertEquals("version 1 is not read", RejectWhy.NOT_OURS, (SetupFormat.read("""{"pulse_squared_import":1}""", state) as SetupRead.Rejected).why)
        assertEquals(RejectWhy.TOO_BIG, (SetupFormat.read("{" + " ".repeat(SetupFormat.MAX_CHARS) + "}", state) as SetupRead.Rejected).why)
    }

    /** A link can sit on any web page: its routines start off whatever it says; a file's are taken as written. */
    @Test fun aRoutineOfALinkStartsOffAndOneThatSendsOutIsKnown() {
        val json = """{"pulse_squared_import":2,"routines":[
            {"name":"Away","on":true,"trigger":{"key":"app:phone/notification"},"steps":[{"key":"app:messages/send"}]},
            {"name":"Here","on":true,"trigger":{"key":"app:phone/notification"},"steps":[{"key":"app:phone/forward"}]}]}"""
        fun routines(link: Boolean) = (SetupFormat.read(json, state, link) as SetupRead.Ok).plan.changes.filterIsInstance<SetupChange.RoutineChange>().map { it.routine }
        assertEquals(listOf(true, true), routines(false).map { it.on })
        assertEquals(listOf(false, false), routines(true).map { it.on })
        assertEquals(listOf(true, false), routines(true).map(SetupFormat::sendsOut))
    }

    @Test fun unknownPartsAreNamedAndGoodPartsStillGoIn() {
        val p = plan(""""widgets":[], "watch_settings":[{"name":"Light","settings":["auto_light"],
            "cases":[{"only_when":[{"type":"dark"}],"values":{"auto_light":"on"}}]}]""")
        assertEquals(listOf("Light"), p.changes.map { (it as SetupChange.WatchSettings).routine.name })
        assertEquals(listOf(PartKind.FILE to SkipWhy.UNKNOWN_PART), p.skipped.map { it.kind to it.why })
    }

    /** An older setup that still has the weekday language: that routine is left out and named, the rest goes in. */
    @Test fun aSetupWithTheOldWeekdayLanguageStillGoesIn() {
        val p = plan(""""watch_settings":[
            {"name":"Weekday","settings":["weekday_language"],"cases":[{"only_when":[{"type":"dark"}],"values":{"weekday_language":"german"}}]},
            {"name":"Light","settings":["auto_light"],"cases":[{"only_when":[{"type":"dark"}],"values":{"auto_light":"on"}}]}]""")
        assertEquals(listOf("Light"), p.changes.map { (it as SetupChange.WatchSettings).routine.name })
        assertEquals(listOf(SkipWhy.UNKNOWN_SETTING to "weekday_language"), p.skipped.map { it.why to it.detail })
    }

    @Test fun placesAreNewOrChangedAndARoutineNeedsItsNewPlace() {
        val p = plan(""""places":[{"name":"Gym","lat":50.1,"lon":4.2},{"name":"work","lat":51.5,"lon":4.0,"radius_m":300},{"home":true,"lat":50,"lon":4},
            {"name":"Same","lat":1,"lon":2,"radius_m":99999}],
            "watch_settings":[{"name":"Gym light","settings":["auto_light"],"cases":[{"only_when":[{"type":"in_place","place":"GYM"}],"values":{"auto_light":"off"}}]}]""")
        val (gym, workChange, home) = p.changes.take(3).map { it as SetupChange.PlaceChange }
        assertTrue(gym.isNew)
        assertEquals("area:new1", gym.place.id)
        assertEquals(150, gym.place.radiusM)
        assertFalse(workChange.isNew)
        assertEquals("area:work", workChange.place.id)
        assertEquals(300, workChange.place.radiusM)
        assertEquals("home", home.place.id)
        assertEquals(SkipWhy.BAD_VALUE to "radius_m", only(p).let { it.why to it.detail })
        val r = p.changes[3] as SetupChange.WatchSettings
        assertEquals(setOf(gym.id), r.needs)
        assertEquals(Condition.InArea(gym.place.id), r.routine.cases.rules.single().rule.conditions.single())
        // Unticking the place unticks its routine; ticking the routine ticks its place.
        val all = p.all()
        val without = p.toggle(all, gym.id, false)
        assertFalse(r.id in without)
        assertEquals(all, p.toggle(without, r.id, true))
    }

    @Test fun aPlaceAsItIsChangesNothing() {
        assertEquals(emptyList<SetupChange>(), plan(""""places":[{"name":"Work","lat":51.0,"lon":4.0,"radius_m":200}]""").changes)
    }

    private val light = WhileRoutine("light", "Watch light", listOf("auto_light"), ValueRules(listOf(ValueRule(mapOf("auto_light" to "on"),
        io.github.excusemi.pulsesquared.conditions.Rule(listOf(Condition.Asleep())))), mapOf("auto_light" to "off")), on = true)

    @Test fun aSettingsRoutineIsNewOrChangesTheOneThatSetsItsSettings() {
        val body = """"watch_settings":[{"name":"Light after dark","settings":["auto_light","light_duration"],
            "cases":[{"only_when":[{"type":"dark","offset_min":-30}],"values":{"auto_light":true,"light_duration":"LONG"}}],
            "otherwise":{"auto_light":"off"}}]"""
        val fresh = plan(body).changes.single() as SetupChange.WatchSettings
        assertTrue(fresh.isNew)
        assertFalse(fresh.routine.on)
        assertEquals(mapOf("auto_light" to "on", "light_duration" to "long"), fresh.routine.cases.rules.single().value)
        assertEquals(mapOf("auto_light" to "off", "light_duration" to SettingValue.LEAVE), fresh.routine.cases.otherwise)
        assertEquals(Condition.Dark(offsetMin = -30), fresh.routine.cases.rules.single().rule.conditions.single())
        val change = plan(body, state.copy(watchRoutines = listOf(light))).changes.single() as SetupChange.WatchSettings
        assertEquals("light", change.replaces)
        assertTrue(change.routine.on)
        assertEquals("Light after dark", change.routine.name)
    }

    @Test fun settingsRoutinesAreCheckedWhole() {
        fun why(r: String, s: SetupState = state) = only(plan(""""watch_settings":[$r]""", s)).let { it.why to it.detail }
        val case = """"cases":[{"only_when":[{"type":"asleep"}],"values":{"auto_light":"off"}}]"""
        assertEquals(SkipWhy.NO_WATCH to "", why("""{"name":"x","settings":["auto_light"],$case}""", state.copy(watch = null)))
        assertEquals(SkipWhy.NO_NAME to "", why("""{"settings":["auto_light"],$case}"""))
        assertEquals(SkipWhy.UNKNOWN_SETTING to "height", why("""{"name":"x","settings":["height"],$case}"""))
        // A setting the app had before: now as any unknown one.
        assertEquals(SkipWhy.UNKNOWN_SETTING to "weekday_language", why("""{"name":"x","settings":["weekday_language"],"cases":[{"only_when":[{"type":"asleep"}],"values":{"weekday_language":"german"}}]}"""))
        assertEquals(SkipWhy.MISSING to "cases[1].only_when", why("""{"name":"x","settings":["auto_light"],"cases":[{"values":{"auto_light":"off"}}]}"""))
        assertEquals(SkipWhy.MISSING to "cases[1].values.light_duration", why("""{"name":"x","settings":["auto_light","light_duration"],$case}"""))
        assertEquals(SkipWhy.CONDITION_NOT_HERE to "heart_rate_high", why("""{"name":"x","settings":["auto_light"],"cases":[{"only_when":[{"type":"heart_rate_high"}],"values":{"auto_light":"off"}}]}"""))
        val sound = light.copy(id = "w2", name = "Sound", sets = listOf("light_duration"))
        assertEquals(SkipWhy.SETTING_TAKEN to "auto_light, light_duration",
            why("""{"name":"x","settings":["auto_light","light_duration"],"cases":[{"only_when":[{"type":"asleep"}],"values":{"auto_light":"off","light_duration":"short"}}]}""",
                state.copy(watchRoutines = listOf(light, sound))))
        // A face routine may read the heart rate.
        assertTrue(plan(""""watch_settings":[{"name":"Face","settings":["watch_face"],"cases":[{"only_when":[{"type":"heart_rate_high","high":130}],"values":{"watch_face":"custom"}}]}]""").skipped.isEmpty())
    }

    @Test fun routinesAreMatchedByIdThenByNameAndTheirPlacesByLabel() {
        val there = io.github.excusemi.pulsesquared.routine.model.Routine("rain", name = "Rain", trigger = io.github.excusemi.pulsesquared.routine.model.Call("js:weather/precipitation"))
        val named = there.copy(id = "rx1", name = "Battery")
        val s = state.copy(routines = listOf(there, named), newRoutineId = { "rnew" })
        val p = plan("""
            "places": [{"name": "Gym", "lat": 51.0, "lon": 4.0}],
            "routines": [
              {"id": "rain", "on": true, "trigger": {"key": "js:weather/precipitation", "args": {"before": ["15"]}}},
              {"name": "battery", "trigger": {"key": "app:health/battery_low"}, "steps": [{"key": "app:watch/message", "args": {"title": "Low"}}]},
              {"name": "Gym", "trigger": {"key": "app:places/arrived", "args": {"places": [{"kind": "place", "id": "x", "label": "gym"}, {"kind": "place", "id": "y", "label": "Work"}]}}},
              {"name": "Bad", "trigger": {"args": {}}}
            ]""", s)
        val r = p.changes.filterIsInstance<SetupChange.RoutineChange>()
        assertEquals(listOf("rain" to "rain", "rx1" to "rx1", "rnew" to null), r.map { it.routine.id to it.replaces })
        assertTrue(r[0].routine.on)
        assertEquals(listOf("s1"), r[1].routine.steps.map { it.id })
        val refs = (r[2].routine.trigger.args["places"] as io.github.excusemi.pulsesquared.routine.model.Arg.Refs).v
        assertEquals(listOf("area:new1", work.id), refs.map { it.id })
        assertEquals("the new place goes in with it", setOf(p.changes.first { it is SetupChange.PlaceChange }.id), r[2].needs)
        assertEquals(SkipWhy.MISSING, p.skipped.single().why)
    }
    /** A name in a file may not be whose address it is: it does not come in, the address does. */
    @Test fun aRecipientsNameIsNotTakenFromAFile() {
        val p = plan("""
            "routines": [{"name": "Help", "trigger": {"key": "app:watch/button"}, "steps": [
              {"key": "app:messages/send", "args": {"channel": ["telegram"], "to": "-100200", "to_name": "Mum", "text": "Hello"}}]}]""")
        val args = p.changes.filterIsInstance<SetupChange.RoutineChange>().single().routine.steps.single().call.args
        assertEquals(setOf("channel", "to", "text"), args.keys)
    }

    @Test fun referencesThatMatchNothingAreListedForTheRoutine() {
        fun m(kind: String, id: String, label: String) = io.github.excusemi.pulsesquared.routine.model.Ref(kind, id, label)
        val refs = io.github.excusemi.pulsesquared.routine.model.RefResolver.of(m("calendar", "cal:9", "Family"), m("app", "org.example.chat", "Chat"))
        val p = plan("""
            "routines": [{"name": "Events", "trigger": {"key": "app:calendar/event", "args": {
              "calendars": [{"kind": "calendar", "id": "cal:old", "label": "family"}, {"kind": "calendar", "id": "cal:2", "label": "Job"}],
              "apps": [{"kind": "app", "id": "org.example.chat", "label": "x"}],
              "places": [{"kind": "place", "id": "p", "label": "work"}, {"kind": "place", "id": "q", "label": "Gym"}]}}}]""", state.copy(refs = refs))
        val r = p.changes.filterIsInstance<SetupChange.RoutineChange>().single()
        assertEquals(listOf("Job", "Gym"), r.unmatched.map { it.label })
        val cals = (r.routine.trigger.args["calendars"] as io.github.excusemi.pulsesquared.routine.model.Arg.Refs).v
        assertEquals("matched by its one label; the one that matches nothing stays as it is", listOf("cal:9", "cal:2"), cals.map { it.id })
        assertEquals("matched by id, its label refreshed", "Chat", (r.routine.trigger.args["apps"] as io.github.excusemi.pulsesquared.routine.model.Arg.Refs).v.single().label)
    }

    // One routine whose values have the wrong JSON type is left out with its reason; the file and the rest still read.
    @Test fun aRoutineOfTheWrongShapeIsLeftOutNotTheFile() {
        val p = plan("""
            "routines": [
              {"name": "Odd", "trigger": {"key": "app:health/battery_low", "args": []}, "steps": [{"key": "app:watch/message", "args": {"title": ["a", {"b": 1}]}}], "conditions": "x", "on": {"a": 1}},
              {"name": "Battery", "trigger": {"key": "app:health/battery_low"}}
            ]""")
        assertEquals(listOf("Battery"), p.changes.filterIsInstance<SetupChange.RoutineChange>().map { it.routine.name })
        assertEquals(listOf("Odd"), p.skipped.map { it.name })
    }
}
