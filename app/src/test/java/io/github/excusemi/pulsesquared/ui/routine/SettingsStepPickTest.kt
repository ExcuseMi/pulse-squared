package io.github.excusemi.pulsesquared.ui.routine

import io.github.excusemi.pulsesquared.routine.model.*
import io.github.excusemi.pulsesquared.routine.model.ParamType
import io.github.excusemi.pulsesquared.routine.model.Params
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Set watch settings": a newly ticked setting is kept with a real value, never "", so the step does not fail at each run. */
class SettingsStepPickTest {
    @Test fun aNewSettingTakesItsStartValueAndAKeptOneKeepsItsOwn() {
        val now = mapOf("auto_light" to "on")
        val seed = mapOf("vibration" to "off", "light_duration" to "3")
        assertEquals(mapOf("auto_light" to "on", "vibration" to "off"), settingsPicked(listOf("auto_light", "vibration"), now, seed))
    }

    @Test fun aSettingWithNoValueToStartFromIsLeftOutNotKeptEmpty() {
        assertEquals(mapOf("auto_light" to "on"), settingsPicked(listOf("auto_light", "date_field"), mapOf("auto_light" to "on"), mapOf("date_field" to "")))
    }

    /**
     * An older routine with "" kept in its settings step: no bad param (the routine's other steps go on running, only
     * that step fails at its run); the editor sees it as needing a value (degraded, not broken).
     */
    @Test fun anOldEmptyValueOnlyDegradesTheRoutine() {
        val empty = Arg.Scalar(settingsJson(mapOf("vibration" to "", "auto_light" to "on")))
        assertTrue(Params.valid(ParamType.WatchSettings, empty))
        assertTrue(Params.hasEmptySetting(empty))
        assertFalse(Params.hasEmptySetting(Arg.Scalar(settingsJson(mapOf("vibration" to "off")))))

        val settings = StepDef("app:watch/settings", "Set watch settings", watch = true, params = listOf(ParamSpec("settings", "Settings", ParamType.WatchSettings)))
        val message = StepDef("app:watch/message", "Message", watch = true, params = listOf(ParamSpec("title", "Title", ParamType.Text(40))))
        val trigger = TriggerDef("app:time/at", "At", "", Group.AGENDA, Shape.MOMENT)
        val catalog = RoutineCatalog.of(listOf(trigger), emptyList(), listOf(settings, message))
        val r = Routine(id = "r1", on = true, trigger = Call(trigger.key), steps = listOf(
            StepCall("s1", Call(settings.key, mapOf("settings" to empty))),
            StepCall("s2", Call(message.key, mapOf("title" to Arg.Scalar("Hi"))))))
        val health = RoutineHealth.of(r, catalog, RefResolver.ANY)
        assertFalse(health.broken)
        assertEquals("nothing picked is nothing kept", null, settingsArg(emptyMap()))
        assertTrue(health is Health.Degraded)
        assertEquals(listOf(ProblemKind.PARAM_MISSING), health.problems.map { it.kind })
    }
}
