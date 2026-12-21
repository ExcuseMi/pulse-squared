package io.github.excusemi.pulsesquared.routines

import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A routine turned off and on: everything kept, nothing put back, checked at once when on again, absent switch is on. */
class RoutineSwitchTest {
    private val sets = listOf("auto_light", "light_duration")
    private val dark = Rule(listOf(Condition.Dark()))
    private val light = WhileRoutine("w1", "Evening light", sets, ValueRules(listOf(
        ValueRule(mapOf("auto_light" to "on", "light_duration" to "long"), dark),
    ), mapOf("auto_light" to "off", "light_duration" to SettingValue.LEAVE)), on = true)
    private val night = ConditionsSnapshot(LocalDateTime.of(2026, 12, 1, 22, 0), dark = true)

    @Test fun offKeepsEverythingButTheSwitch() {
        val off = light.copy(on = false)
        val back = WhileStore.decode(WhileStore.encode(listOf(off))).single()
        assertEquals(off, back)
        assertEquals(light, back.copy(on = true))
    }

    /** 03-L7: a routine kept without its switch reads as off (a new thing starts off). */
    @Test fun aRoutineKeptWithoutItsSwitchIsOff() {
        val text = WhileStore.encode(listOf(light)).replace(",\"on\":true", "")
        assertFalse(text.contains("\"on\""))
        assertFalse(WhileStore.decode(text).single().on)
        assertTrue(WhileStore.decode(WhileStore.encode(listOf(light))).single().on)
    }

    @Test fun anOffRoutineOwnsNoSetting() {
        assertTrue(WhileRules.owners(listOf(light.copy(on = false))).isEmpty())
        assertEquals(null, WhileRules.clash(light, listOf(light, light.copy(id = "w2", on = false))))
    }

    @Test fun offSaysWhatStaysOnTheWatch() {
        assertEquals("Routine \"Evening light\" [w] turned off, nothing put back: what it last set stays (auto_light on, light_duration long), as when removed",
            RoutineSwitch.whileLine("Routine \"Evening light\" [w]", false, mapOf("auto_light" to "on", "light_duration" to "long")))
        assertEquals("Watch light turned off, nothing put back: it had set nothing, as when removed", RoutineSwitch.whileLine("Watch light", false, emptyMap()))
        assertEquals("Watch light turned on, its cases are checked now", RoutineSwitch.whileLine("Watch light", true, emptyMap()))
        assertEquals("Routine \"Arrived home\" (b1) turned off, nothing put back: what its steps set stays, as when removed", RoutineSwitch.bindingLine("Arrived home", "b1", false))
    }

    /** Changed by hand while it was off: on again, the case that holds is written at once, not taken for a change by hand. */
    @Test fun onAgainWritesTheCaseThatHoldsAtOnce() {
        val pick = WhileResolver.pick(light, night)
        val last = WhileState(0, mapOf("auto_light" to "on", "light_duration" to "long"), 1L, "Light on, long (dark)", WhileResolver.caseKey(light, pick))
        val byHand = mapOf("auto_light" to "off", "light_duration" to "long")
        assertTrue(WhileResolver.decide(light, pick, byHand, last).writes.isEmpty())
        val fresh = RoutineSwitch.freshState(last)
        assertEquals("Light on, long (dark)", fresh.line)
        assertEquals(mapOf("auto_light" to "on"), WhileResolver.decide(light, pick, byHand, fresh).writes)
    }
}
