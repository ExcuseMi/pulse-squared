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
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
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

    /** A nap after 11:00 has no waking up of the morning; its end said "no steps by 11:00". */
    @Test fun aNapEndsAwakeNotWithoutSteps() {
        val nap = ValueRules(listOf(ValueRule(night, Rule(listOf(Condition.Asleep())))), Face.CUSTOM_STEPS)
        val facts = ConditionsSnapshot(LocalDateTime.now())
        val start = at(14, 0)
        val awake = AutoFaceState(tick = start, hrMode = "always", wornAt = start, steps = 3000, hr = 60, stepGoal = 8000,
            winner = FaceRules.encode(Face.CUSTOM_STEPS), winnerRule = -1)
        val asleep = FaceRulesPlan.step(nap, awake, AutoFaceInput.Sleep(start, true), zone, facts, false)
        assertEquals(night, asleep.show)
        val d = FaceRulesPlan.step(nap, asleep.state, AutoFaceInput.Sleep(at(14, 40), false), zone, facts, false)
        assertEquals("the face stays right", Face.CUSTOM_STEPS, d.show)
        assertEquals(0L, d.state.wokeUpAt)
        assertEquals(Reason.AWAKE, d.reason)
    }

    @Test fun aCaseWithOnlyATimeEndsWithTheTime() {
        val evening = ValueRules(listOf(ValueRule(night, Rule(listOf(Condition.TimeWindow(21 * 60, 0))))), Face.CUSTOM_STEPS)
        val facts = ConditionsSnapshot(LocalDateTime.now())
        val start = at(23, 0)
        val st = AutoFaceState(tick = start, hrMode = "always", wornAt = start, steps = 3000, hr = 60, stepGoal = 8000, winner = FaceRules.encode(Face.CUSTOM_STEPS), winnerRule = -1)
        val held = FaceRulesPlan.step(evening, st, AutoFaceInput.Tick(start), zone, facts, false)
        assertEquals(night, held.show)
        val d = FaceRulesPlan.step(evening, held.state, AutoFaceInput.Tick(at(23, 0) + 62 * 60_000L), zone, facts, false)
        assertEquals(Face.CUSTOM_STEPS, d.show)
        assertEquals(Reason.TIME_OVER, d.reason)
        val c = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals("otherwise, its time is over", AutoFaceRunner.caseWhyText(c, d.pick, d.reason, null, null))
    }

    @Test fun wakingUpInTheDarkIsAwake() {
        val d = FaceRulesPlan.step(rules, asleepInTheDark(), AutoFaceInput.Sleep(at(6, 30), false), zone, ConditionsSnapshot(LocalDateTime.now(), dark = true), false)
        assertEquals(Face.CUSTOM_STEPS, d.show)
        assertEquals(Reason.AWAKE, d.reason)
    }
}
