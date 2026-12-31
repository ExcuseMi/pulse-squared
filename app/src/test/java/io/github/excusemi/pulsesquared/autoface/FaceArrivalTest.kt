package io.github.excusemi.pulsesquared.autoface

import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.conditions.ValueRulesEval
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Arriving at one of the person's places ends the drive for the face at once; the area case says its place, not the tide. */
class FaceArrivalTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(h: Int, m: Int = 0, s: Int = 0) = ZonedDateTime.of(2026, 12, 6, h, m, s, 0, zone).toInstant().toEpochMilli()
    private val pool = "a1"
    private val driveFace = Face(Face.TIME_ONLY)
    private val poolFace = Face.CUSTOM_HR
    // Case 1 driving, case 2 in the pool, otherwise steps.
    private val rules = ValueRules(listOf(ValueRule(driveFace, Rule(listOf(Condition.Driving()))), ValueRule(poolFace, Rule(listOf(Condition.InArea(pool))))), Face.CUSTOM_STEPS)

    private var st = AutoFaceState(tick = at(12, 0), hrMode = "always", wornAt = at(12, 0), steps = 3000, hr = 70, stepGoal = 8000)
    private var areas: Set<String> = emptySet()
    private var last: FaceDecision? = null

    private fun go(input: AutoFaceInput): FaceDecision =
        FaceRulesPlan.step(rules, st, input, zone, ConditionsSnapshot(LocalDateTime.now(), areas = areas), false).also { st = it.state; last = it }

    @Test fun arrivingEndsTheDriveAtOnce() {
        go(AutoFaceInput.Tick(at(12, 1)))
        assertEquals(driveFace, go(AutoFaceInput.Driving(at(12, 2), true)).show)
        // Arrived at the pool while driving: its face within the same step.
        areas = setOf(pool)
        val d = go(AutoFaceInput.Area(at(12, 21), "Zwembad", true))
        assertEquals(poolFace, d.show)
        assertEquals(Reason.AREA_IN, d.reason)
        assertEquals(1, d.pick?.index)
        assertFalse(st.driving)
        // The log numbers it as the routine's page does.
        assertEquals("case 2 (custom heart_rate) holds: in area $pool (case 1 (time_only) not: not driving)",
            ValueRulesEval.logText(d.pick!!, AutoFaceRunner::faceName, rules).replace("rule ", "case "))
    }

    /**
     * The log of 7 Dec: arrived with the car still on, the phone's driving state said driving minutes later. The
     * per-minute check saw the two differ and set driving again: three face writes in 8 minutes.
     */
    @Test fun aStaleDrivingStateAfterTheArrivalDoesNotFlipTheFaceBack() {
        go(AutoFaceInput.Tick(at(10, 0)))
        assertEquals(driveFace, go(AutoFaceInput.Driving(at(10, 1), true)).show)
        val arrived = go(AutoFaceInput.Area(at(10, 16, 14), "Werk", true))
        assertEquals(Face.CUSTOM_STEPS, arrived.show)
        // The phone's driving state still started at 10:01: the kept end is newer, nothing to follow.
        val s = AutoFaceSettings()
        assertEquals(emptyList<AutoFaceInput>(), AutoFacePlan.reconcile(s, st, PhoneNow(driving = true, drivingAt = at(10, 1)), at(10, 17, 21)))
        assertEquals(null, go(AutoFaceInput.Tick(at(10, 17, 21))).show)
        // A real new drive (started after the arrival): followed.
        assertEquals(listOf(AutoFaceInput.Driving(at(10, 40), true)),
            AutoFacePlan.reconcile(s, st, PhoneNow(driving = true, drivingAt = at(10, 39)), at(10, 40)))
        assertEquals(driveFace, go(AutoFaceInput.Driving(at(10, 39), true)).show)
    }

    @Test fun arrivingWhileTheCarStillCountsAsDriving() {
        go(AutoFaceInput.Tick(at(12, 1)))
        go(AutoFaceInput.Driving(at(12, 2), true))
        areas = setOf(pool)
        assertEquals(poolFace, go(AutoFaceInput.Area(at(12, 21), "Zwembad", true)).show)
        // Leaving it: the pool's case stops, its reason says so.
        areas = emptySet()
        val d = go(AutoFaceInput.Area(at(13, 30), "Zwembad", false))
        assertEquals(Face.CUSTOM_STEPS, d.show)
        assertEquals(Reason.AREA_OUT, d.reason)
    }
}
