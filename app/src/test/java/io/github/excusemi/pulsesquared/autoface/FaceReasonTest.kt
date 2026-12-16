package io.github.excusemi.pulsesquared.autoface

import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** The reason of a case that stops holding names the condition that stopped, not every condition of the case. */
class FaceReasonTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(h: Int, m: Int) = ZonedDateTime.of(2026, 12, 7, h, m, 0, 0, zone).toInstant().toEpochMilli()

    private val night = Face(Face.TIME_ONLY)
    private val rules = ValueRules(listOf(ValueRule(night, Rule(listOf(Condition.Asleep(), Condition.Dark())))), Face.CUSTOM_STEPS)

    private fun asleepInTheDark(): AutoFaceState {
        val start = at(2, 0)
        var st = AutoFaceState(tick = start, hrMode = "always", wornAt = start, steps = 100, hr = 60, stepGoal = 8000)
        st = FaceRulesPlan.step(rules, st, AutoFaceInput.Sleep(start, true), zone, ConditionsSnapshot(LocalDateTime.now(), dark = true), false).state
        return st.copy(wornAt = at(8, 0))
    }

    @Test fun sunriseWhileAsleepIsNoWakingUp() {
        val d = FaceRulesPlan.step(rules, asleepInTheDark(), AutoFaceInput.Tick(at(8, 44)), zone, ConditionsSnapshot(LocalDateTime.now(), dark = false), false)
        assertEquals(Face.CUSTOM_STEPS, d.show)
        assertEquals(true, d.state.asleep)
        assertNotEquals(Reason.AWAKE, d.reason)
    }

    @Test fun wakingUpInTheDarkIsAwake() {
        val d = FaceRulesPlan.step(rules, asleepInTheDark(), AutoFaceInput.Sleep(at(6, 30), false), zone, ConditionsSnapshot(LocalDateTime.now(), dark = true), false)
        assertEquals(Face.CUSTOM_STEPS, d.show)
        assertEquals(Reason.AWAKE, d.reason)
    }
}
