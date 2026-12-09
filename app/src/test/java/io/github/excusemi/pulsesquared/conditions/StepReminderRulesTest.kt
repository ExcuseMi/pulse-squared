package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The step reminder as value rules: made once from the "When" rule of before, kept per watch, its pick as the runner's value. */
class StepReminderRulesTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val daytime = Rule(listOf(Condition.TimeWindow(8 * 60, 21 * 60)))

    @Test fun keptRulesAreReadAndNoneIsSetByHand() {
        val ws = WatchStore(Mem())
        assertFalse(StepReminderRules.active(StepReminderRules.rules(ws, "a")))
        val mine = ValueRules(listOf(ValueRule(false, Rule(listOf(Condition.Asleep())))), true)
        StepReminderRules.save(ws, "a", mine)
        assertEquals(mine, StepReminderRules.rules(ws, "a"))
        // Removing every rule stays so: set by hand.
        StepReminderRules.save(ws, "a", StepReminderRules.NONE)
        assertFalse(StepReminderRules.active(StepReminderRules.rules(ws, "a")))
    }

    @Test fun keptRulesThatDoNotReadAreSetByHandAndStayAsTheyAre() {
        val ws = WatchStore(Mem())
        ws.put("a", StepReminderRules.KEY, "{broken")
        val logs = mutableListOf<String>()
        assertFalse(StepReminderRules.active(StepReminderRules.rules(ws, "a") { logs += it }))
        assertEquals("{broken", ws.get("a", StepReminderRules.KEY)?.value)
        assertEquals(1, logs.size)
    }

    @Test fun theCodecKeepsOnOffAndOtherwise() {
        val r = ValueRules(listOf(ValueRule(true, daytime), ValueRule(false, Rule(listOf(Condition.Asleep())))), true)
        assertEquals(r, StepReminderRules.decode(StepReminderRules.encode(r)))
        assertNull(StepReminderRules.decode("""{"rules":[],"otherwise":"maybe"}"""))
    }

    @Test fun thePickIsTheRunnersValueWithWhy() {
        val r = ValueRules(listOf(ValueRule(true, daytime)), false)
        val noon = ConditionsSnapshot(LocalDateTime.of(2026, 12, 2, 12, 0))
        val night = ConditionsSnapshot(LocalDateTime.of(2026, 12, 2, 23, 0))
        val on = StepReminderRules.evaluation(ValueRulesEval.pick(r, noon))
        assertEquals(true, on.value)
        assertEquals(ReasonKind.MET, on.reason.kind)
        val off = StepReminderRules.evaluation(ValueRulesEval.pick(r, night))
        assertEquals(false, off.value)
        assertEquals(Reason(ReasonKind.NOT_MET, daytime.conditions), off.reason)
        // Otherwise On ("off only while asleep"): no rule holds gives on.
        val asleep = ValueRules(listOf(ValueRule(false, Rule(listOf(Condition.Asleep())))), true)
        assertEquals(true, StepReminderRules.evaluation(ValueRulesEval.pick(asleep, ConditionsSnapshot(LocalDateTime.of(2026, 12, 2, 12, 0), asleep = false))).value)
        assertEquals(false, StepReminderRules.evaluation(ValueRulesEval.pick(asleep, ConditionsSnapshot(LocalDateTime.of(2026, 12, 2, 12, 0), asleep = true))).value)
    }

    @Test fun theRunnerSwitchesOnThePickWithTheDwellAndHoldAsBefore() {
        val e = Evaluation(true, Reason(ReasonKind.MET, daytime.conditions))
        val first = RuleRunner.step(e, RuleState(), 1_000L)
        assertEquals(true, first.write)
        // The person's change holds until the rules' value changes.
        val held = RuleRunner.manual(first.state, false, null, 2_000L)!!
        assertNull(RuleRunner.step(e, held, 10 * 60_000L).write)
        assertEquals(false, RuleRunner.step(Evaluation(false, Reason(ReasonKind.NOT_MET, daytime.conditions)), held, 20 * 60_000L).state.value)
    }
}
