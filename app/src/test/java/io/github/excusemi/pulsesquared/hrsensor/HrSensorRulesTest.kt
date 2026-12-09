package io.github.excusemi.pulsesquared.hrsensor

import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.conditions.ValueRulesEval
import io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode
import io.github.excusemi.pulsesquared.hrsensor.HrSensor.Step
import io.github.excusemi.pulsesquared.utils.NightGuard
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Heart rate sensor Automatic as value rules ([HrSensor.DEFAULT_RULES], [HrSensor.stepRules]) against the decision of
 * before ([HrSensor.step] with Automatic): every minute of a day, for each window, value held, wake-up and night read.
 */
class HrSensorRulesTest {
    private val day = LocalDateTime.of(2026, 11, 30, 0, 0)
    private val windows = listOf(listOf(NightGuard.DEFAULT), listOf(NightGuard.Span(60, 420)), NightGuard.union(listOf(NightGuard.Span(23 * 60, 7 * 60), NightGuard.Span(13 * 60, 14 * 60))))

    private fun snap(now: LocalDateTime, spans: List<NightGuard.Span>, wakeIdle: Boolean, nightAt: LocalDateTime?, healthAt: LocalDateTime?) =
        ConditionsSnapshot(now, nightSpans = spans, nightRead = HrSensor.nightRead(now, spans, wakeIdle, nightAt, healthAt))

    @Test fun everyMinuteTheSameAsBefore() {
        var checked = 0
        for (spans in windows) for (held in listOf(HrSensor.ALWAYS, HrSensor.ACTIVITIES)) for (wakeIdle in listOf(true, false)) {
            val start = HrSensor.lastNight(day.plusHours(12), spans)!!.first
            val end = HrSensor.lastNight(day.plusHours(12), spans)!!.second
            for ((nightAt, healthAt) in listOf(null to null, start.plusHours(1) to null, null to end.plusMinutes(30), start.minusDays(1) to end.minusMinutes(5))) {
                for (m in 0 until 24 * 60) {
                    val now = day.plusMinutes(m.toLong())
                    val old = HrSensor.step(Mode.AUTO, held, now, spans, wakeIdle, nightAt, healthAt)
                    val s = snap(now, spans, wakeIdle, nightAt, healthAt)
                    val (new, pick) = HrSensor.stepRules(HrSensor.DEFAULT_RULES, held, s)
                    assertEquals("$spans $held idle=$wakeIdle night=$nightAt health=$healthAt at $now", old, new)
                    val oldWhy = HrSensor.why(Mode.AUTO, old, held, now, spans, wakeIdle, nightAt, healthAt)
                    assertEquals("why at $now ($spans $held)", oldWhy, HrSensor.whyOf(new, pick, s))
                    checked++
                }
            }
        }
        assertTrue(checked > 10_000)
    }

    @Test fun nothingWithoutAValue() {
        assertEquals(Step.Keep, HrSensor.stepRules(HrSensor.DEFAULT_RULES, null, snap(day, windows[0], true, null, null)).first)
    }

    @Test fun rulesKeptAndReadBack() {
        assertEquals(HrSensor.DEFAULT_RULES, HrSensor.decodeRules(HrSensor.encodeRules(HrSensor.DEFAULT_RULES)))
        // An unknown value drops its rule, never guessed.
        assertEquals(null, HrSensor.decodeRules("""{"rules":[],"otherwise":"sometimes"}"""))
    }

    @Test fun ownRulesOrderAndLogLine() {
        // Off while driving first, then the night: the first that holds wins.
        val r = ValueRules(listOf(ValueRule("off", Rule(listOf(Condition.Driving()))), ValueRule(HrSensor.ALWAYS, Rule(listOf(Condition.NightWindow())))), HrSensor.ACTIVITIES)
        val night = ConditionsSnapshot(day.plusHours(23), driving = true, nightSpans = windows[0])
        val (step, pick) = HrSensor.stepRules(r, HrSensor.ACTIVITIES, night)
        // Inside the window: never written there, off waits for after it.
        assertEquals(Step.Pending, step)
        assertEquals(0, pick!!.index)
        assertEquals("rule 1 (off) holds: driving", ValueRulesEval.logText(pick, HrSensor::valueName, r))
        val (day2, p2) = HrSensor.stepRules(r, HrSensor.ACTIVITIES, ConditionsSnapshot(day.plusHours(12), driving = false, nightSpans = windows[0]))
        assertEquals(Step.Keep, day2)
        assertEquals("otherwise workouts only, no rule holds (rule 1 (off) not: not driving; rule 2 (always) not: not in the night window)",
            ValueRulesEval.logText(p2!!, HrSensor::valueName, r))
    }
}
