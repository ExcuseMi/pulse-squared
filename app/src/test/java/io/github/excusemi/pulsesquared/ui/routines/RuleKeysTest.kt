package io.github.excusemi.pulsesquared.ui.routines

import io.github.excusemi.pulsesquared.conditions.ValueRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** The While routine's rule rows are keyed by rule, not by place: a drop does not show one rule's row on another for a moment. */
class RuleKeysTest {
    private val a = ValueRule(mapOf("light" to "on"), name = "Evening")
    private val b = ValueRule(mapOf("light" to "off"), name = "Night")

    @Test fun aKeyMovesWithItsRule() {
        val before = ruleKeys(listOf(a, b))
        val after = ruleKeys(listOf(b, a))
        assertEquals(before.reversed(), after)
    }

    @Test fun equalRulesHaveTheirOwnKeys() {
        val keys = ruleKeys(listOf(a, a))
        assertNotEquals(keys[0], keys[1])
    }
}
