package io.github.excusemi.pulsesquared.watchbutton

import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.ReasonKind
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.providers.core.ActionStep
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Each step's own "Only when": a step runs while its rule holds, is skipped (and said so) when not, and runs without one. */
class ButtonStepRulesTest {
    private val message = ButtonStep.Action(ActionStep("app:automations/send", mapOf("to" to "sam@example.org", "text" to "Help")))
    private val notHome = Rule(listOf(Condition.InArea(PhonePlaces.HOME_ID, Mode.NOT_WHEN)))
    private fun at(vararg areas: String) = ConditionsSnapshot(LocalDateTime.of(2026, 12, 5, 12, 0), areas = areas.toSet())

    /** A press with [rules] by scope on [snapshot]: what ran and what was skipped, in order. */
    private fun press(steps: List<ButtonStep>, rules: Map<String, Rule>, snapshot: ConditionsSnapshot): Pair<List<ButtonStep>, List<Pair<ButtonStep, StepGate>>> = runBlocking {
        val ran = mutableListOf<ButtonStep>()
        val skipped = mutableListOf<Pair<ButtonStep, StepGate>>()
        runInOrder(steps, run = { ran += it }, report = { _, _ -> },
            gate = { s -> ButtonStepRules.gate(rules[ButtonStepRules.scopeOf(s)]) { snapshot } }, skipped = { s, g -> skipped += s to g })
        ran to skipped
    }

    @Test fun aStepRunsWhileItsRuleHolds() {
        val (ran, skipped) = press(listOf(ButtonStep.Ring, message), mapOf(ButtonStepRules.scopeOf(message) to notHome), at("work"))
        assertEquals(listOf(ButtonStep.Ring, message), ran)
        assertTrue(skipped.isEmpty())
    }

    @Test fun aStepIsSkippedWithItsReasonWhenItsRuleDoesNotHold() {
        val (ran, skipped) = press(listOf(ButtonStep.Ring, message), mapOf(ButtonStepRules.scopeOf(message) to notHome), at(PhonePlaces.HOME_ID))
        // The ring still runs every time; the message is skipped, with the condition that failed.
        assertEquals(listOf(ButtonStep.Ring), ran)
        val (step, gate) = skipped.single()
        assertEquals(message, step)
        assertFalse(gate.open)
        assertEquals(ReasonKind.NOT_MET, gate.evaluation?.reason?.kind)
        assertEquals(notHome.conditions.single(), gate.evaluation?.reason?.parts?.single())
    }

    @Test fun aStepWithoutARuleRunsAndTheFactsAreNotRead() {
        var reads = 0
        val g = ButtonStepRules.gate(null) { reads++; at(PhonePlaces.HOME_ID) }
        assertTrue(g.open)
        assertNull(g.evaluation)
        assertTrue(ButtonStepRules.gate(Rule(emptyList())) { reads++; at() }.open)
        assertEquals(0, reads)
        val (ran, skipped) = press(listOf(ButtonStep.Ring, message), emptyMap(), at(PhonePlaces.HOME_ID))
        assertEquals(listOf(ButtonStep.Ring, message), ran)
        assertTrue(skipped.isEmpty())
    }

    @Test fun aGateThatCannotBeReadRunsTheStep() = runBlocking {
        val ran = mutableListOf<ButtonStep>()
        runInOrder(listOf(message), run = { ran += it }, report = { _, _ -> }, gate = { error("no facts") })
        assertEquals(listOf<ButtonStep>(message), ran)
    }

    /** The Recent row of a skipped step says so, with the reason. */
    @Test fun aSkippedStepIsARecentRowWithItsReason() {
        val o = io.github.excusemi.pulsesquared.events.Outcome(io.github.excusemi.pulsesquared.events.OutcomeStatus.SKIPPED, why = "not at home")
        assertEquals("Send a message (watch button) skipped: not at home", io.github.excusemi.pulsesquared.log.RecentWords.jobLine("Send a message (watch button)", o, null))
    }

    /** Kept by the step's key: a move keeps it; an action's texts never show in it, and other fields give another. */
    @Test fun theScopeFollowsTheStepNotItsPlace() {
        assertEquals("step:ring", ButtonStepRules.scopeOf(ButtonStep.Ring))
        assertEquals("step:plugin:tasker", ButtonStepRules.scopeOf(ButtonStep.Plugin("tasker")))
        val scope = ButtonStepRules.scopeOf(message)
        assertTrue(scope.startsWith("step:act:app:automations/send:"))
        assertFalse("sam" in scope)
        assertEquals(scope, ButtonStepRules.scopeOf(ButtonStep.Action(message.step.copy())))
        assertNotEquals(scope, ButtonStepRules.scopeOf(ButtonStep.Action(message.step.copy(params = message.step.params + ("text" to "Call me")))))
        val plan = ButtonPlan(listOf(ButtonStep.Ring, message))
        assertEquals(scope, ButtonStepRules.scopeOf(plan.move(message, -1, emptyList()).steps.first()))
    }
}
