package io.github.excusemi.pulsesquared.setupimport

import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.routines.SettingValue
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.watchbutton.ButtonStep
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
    private val state = SetupState(places = listOf(work), watch = "W1", ways = mapOf("telegram" to true, "sms" to false), newPlaceId = { "area:new${++ids}" })

    private fun plan(body: String, s: SetupState = state): SetupPlan =
        (SetupFormat.read("""{"pulse_squared_import":1,$body}""", s) as SetupRead.Ok).plan

    private fun only(p: SetupPlan): Skipped { assertEquals(p.skipped.toString(), 1, p.skipped.size); return p.skipped.single() }

    @Test fun wholeFilesAreRefused() {
        assertEquals(RejectWhy.NOT_JSON, (SetupFormat.read("not json", state) as SetupRead.Rejected).why)
        assertEquals(RejectWhy.NOT_JSON, (SetupFormat.read("[1,2]", state) as SetupRead.Rejected).why)
        assertEquals(RejectWhy.NOT_OURS, (SetupFormat.read("""{"routines":[]}""", state) as SetupRead.Rejected).why)
        assertEquals(RejectWhy.NEWER, (SetupFormat.read("""{"pulse_squared_import":2}""", state) as SetupRead.Rejected).why)
        assertEquals(RejectWhy.TOO_BIG, (SetupFormat.read("{" + " ".repeat(SetupFormat.MAX_CHARS) + "}", state) as SetupRead.Rejected).why)
    }

    @Test fun aRoutineReadsIntoABinding() {
        val p = plan("""
            "routines":[{"name":"Arrived safely","on":true,"trigger":{"type":"area_entered","place":"work"},
              "only_when":[{"type":"days","days":["mon","Tuesday"]},{"type":"time","from":"7:00","to":"10:30"}],
              "or_when":[[{"type":"asleep","not":true}]],
              "steps":[{"type":"send_message","way":"telegram","to":"123456","text":"Here","stop_on_fail":true},{"type":"buzz_watch"}]}]""")
        assertEquals(emptyList<Skipped>(), p.skipped)
        val r = p.changes.single() as SetupChange.Routine
        assertEquals("Arrived safely", r.name)
        assertEquals(TriggerKind.AREA_ENTERED, r.binding.trigger.kind)
        assertEquals("Work", r.binding.trigger.param)
        assertTrue(r.binding.on)
        assertFalse(r.needsLogin)
        assertEquals(listOf(Condition.Days(setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY)), Condition.TimeWindow(420, 630)), r.rule!!.conditions)
        assertEquals(listOf(listOf(Condition.Asleep(Mode.NOT_WHEN))), r.rule!!.or)
        val send = r.binding.actions[0]
        assertEquals("app:automations/send_message", send.action)
        assertEquals("telegram", send.params["channel"])
        assertEquals("false", send.params["tell_sent"])
        assertEquals("true", send.params["tell_failed"])
        assertEquals(io.github.excusemi.pulsesquared.providers.core.OnFail.STOP, send.onFail)
        assertEquals("important", r.binding.actions[1].params["pattern"])
    }

    @Test fun onlyInTheListIsAPatternValue() {
        val r = plan(""""routines":[{"trigger":{"type":"home_left"},"steps":[{"type":"buzz_watch","pattern":"list"}]}]""").changes.single() as SetupChange.Routine
        assertEquals("list", r.binding.actions.single().params["pattern"])
    }

    @Test fun newThingsStartOffAndAStepWithoutItsLoginIsFlagged() {
        val p = plan(""""routines":[
            {"trigger":{"type":"home_left"},"steps":[{"type":"send_message","way":"sms","to":"+32 470 12 34 56","text":"Out"}]},
            {"trigger":{"type":"fell_asleep"},"steps":[{"type":"home_assistant_scene","entity":"night"}]}]""")
        val (sms, ha) = p.changes.map { it as SetupChange.Routine }
        assertFalse(sms.binding.on)
        assertTrue(sms.needsLogin)
        assertTrue(ha.needsLogin)
        assertEquals("plugin:home_assistant_mqtt/scene_on", ha.binding.actions.single().action)
        assertEquals("scene.night", ha.binding.actions.single().params["entity"])
        assertFalse((plan(""""routines":[{"trigger":{"type":"fell_asleep"},"steps":[{"type":"home_assistant_script","entity":"script.off"}]}]""",
            state.copy(homeAssistantReady = true)).changes.single()).needsLogin)
    }

    @Test fun eachBadPartIsLeftOutWholeWithItsReason() {
        fun why(routine: String) = only(plan(""""routines":[$routine]""")).let { it.why to it.detail }
        assertEquals(SkipWhy.UNKNOWN_TRIGGER to "lights_on", why("""{"trigger":{"type":"lights_on"},"steps":[{"type":"buzz_watch"}]}"""))
        assertEquals(SkipWhy.UNKNOWN_TRIGGER to "watch_button", why("""{"trigger":{"type":"watch_button"},"steps":[{"type":"buzz_watch"}]}"""))
        assertEquals(SkipWhy.UNKNOWN_STEP to "dim", why("""{"trigger":{"type":"home_left"},"steps":[{"type":"dim"}]}"""))
        assertEquals(SkipWhy.UNKNOWN_PLACE to "Gym", why("""{"trigger":{"type":"area_left","place":"Gym"},"steps":[{"type":"buzz_watch"}]}"""))
        assertEquals(SkipWhy.CONDITION_NOT_HERE to "dark", why("""{"trigger":{"type":"home_left"},"only_when":[{"type":"dark"}],"steps":[{"type":"buzz_watch"}]}"""))
        assertEquals(SkipWhy.UNKNOWN_CONDITION to "raining", why("""{"trigger":{"type":"home_left"},"only_when":[{"type":"raining"}],"steps":[{"type":"buzz_watch"}]}"""))
        assertEquals(SkipWhy.NOTHING_ON_WATCH to "", why("""{"trigger":{"type":"home_left"},"steps":[{"type":"ring_phone"}]}"""))
        assertEquals(SkipWhy.NO_STEPS to "", why("""{"trigger":{"type":"home_left"},"steps":[]}"""))
        assertEquals(SkipWhy.BAD_VALUE to "time.from", why("""{"trigger":{"type":"home_left"},"only_when":[{"type":"time","from":"25:00","to":"07:00"}],"steps":[{"type":"buzz_watch"}]}"""))
        assertEquals(SkipWhy.BAD_VALUE to "send_message.to", why("""{"trigger":{"type":"home_left"},"steps":[{"type":"send_message","way":"email","to":"nobody","text":"x"}]}"""))
        assertEquals(SkipWhy.UNKNOWN_SETTING to "height", why("""{"trigger":{"type":"home_left"},"steps":[{"type":"set_watch_settings","settings":{"height":180}}]}"""))
        assertEquals(SkipWhy.BAD_VALUE to "auto_light: bright", why("""{"trigger":{"type":"home_left"},"steps":[{"type":"set_watch_settings","settings":{"auto_light":"bright"}}]}"""))
        assertEquals(SkipWhy.BAD_VALUE to "on", why("""{"on":"yes","trigger":{"type":"home_left"},"steps":[{"type":"buzz_watch"}]}"""))
        assertEquals(SkipWhy.NOT_AN_OBJECT to "", why("42"))
    }

    @Test fun goodPartsGoInBesideBadOnesAndUnknownPartsAreNamed() {
        val p = plan(""""widgets":[], "routines":[{"trigger":{"type":"lights_on"},"steps":[]},{"name":"Ok","trigger":{"type":"woke_up"},"steps":[{"type":"buzz_watch"}]}]""")
        assertEquals(listOf("Ok"), p.changes.map { (it as SetupChange.Routine).name })
        assertEquals(listOf(PartKind.FILE to SkipWhy.UNKNOWN_PART, PartKind.ROUTINE to SkipWhy.UNKNOWN_TRIGGER), p.skipped.map { it.kind to it.why })
        assertEquals(1, p.skipped[1].index)
    }

    @Test fun placesAreNewOrChangedAndARoutineNeedsItsNewPlace() {
        val p = plan(""""places":[{"name":"Gym","lat":50.1,"lon":4.2},{"name":"work","lat":51.5,"lon":4.0,"radius_m":300},{"home":true,"lat":50,"lon":4},
            {"name":"Same","lat":1,"lon":2,"radius_m":99999}],
            "routines":[{"trigger":{"type":"area_entered","place":"GYM"},"only_when":[{"type":"in_place","place":"Work"}],"steps":[{"type":"buzz_watch"}]}]""")
        val (gym, workChange, home) = p.changes.take(3).map { it as SetupChange.PlaceChange }
        assertTrue(gym.isNew)
        assertEquals("area:new1", gym.place.id)
        assertEquals(150, gym.place.radiusM)
        assertFalse(workChange.isNew)
        assertEquals("area:work", workChange.place.id)
        assertEquals(300, workChange.place.radiusM)
        assertEquals("home", home.place.id)
        assertEquals(SkipWhy.BAD_VALUE to "radius_m", only(p).let { it.why to it.detail })
        val r = p.changes[3] as SetupChange.Routine
        assertEquals("Gym", r.binding.trigger.param)
        assertEquals(setOf(gym.id), r.needs)
        assertEquals(Condition.InArea("area:work"), r.rule!!.conditions.single())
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

    @Test fun theWatchButtonListWithAStepRule() {
        val p = plan(""""watch_button":{"steps":[{"type":"ring_phone"},{"type":"send_message","way":"sms","to":"0470123456","text":"On my way, {distance} away.",
            "only_when":[{"type":"away"}]}]}""")
        val b = p.changes.single() as SetupChange.WatchButton
        assertTrue(b.replace)
        assertEquals(ButtonStep.Ring, b.steps[0])
        assertTrue(b.needsLogin)
        assertEquals(listOf(Condition.Away()), b.rules[b.steps[1]]!!.conditions)
        assertNull(b.rules[b.steps[0]])
        assertEquals(SkipWhy.NO_WATCH, only(plan(""""watch_button":{"steps":[]}""", state.copy(watch = null))).why)
        assertEquals(SkipWhy.BAD_VALUE, only(plan(""""watch_button":{"mode":"merge","steps":[]}""")).why)
    }

    @Test fun aRoutineStepTakesNoOnlyWhen() {
        assertEquals(SkipWhy.CONDITION_NOT_HERE, only(plan(""""routines":[{"trigger":{"type":"home_left"},"steps":[{"type":"buzz_watch","only_when":[{"type":"away"}]}]}]""")).why)
    }

    @Test fun aSecretInAFileIsNeverKept() {
        val r = plan(""""routines":[{"trigger":{"type":"home_left"},"steps":[{"type":"send_message","way":"telegram","to":"1","text":"x","token":"123:ABC","password":"p"}]}]""")
            .changes.single() as SetupChange.Routine
        assertFalse(r.binding.actions.single().params.values.any { "ABC" in it || it == "p" })
    }
}
