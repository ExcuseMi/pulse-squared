package io.github.excusemi.pulsesquared.ui.routines

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Pick
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import org.junit.Rule as JRule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Now line says "no rule holds" only when Otherwise applied; a winning rule without conditions says "always". */
@RunWith(RobolectricTestRunner::class)
class WhileNowTextTest {
    @get:JRule val rule = createAndroidComposeRule<ComponentActivity>()
    private val sets = listOf("auto_light")
    private val r = WhileRoutine("light", "Watch light", sets, ValueRules(listOf(
        ValueRule(mapOf("auto_light" to "on"), Rule(listOf(Condition.Dark()))),
        ValueRule(mapOf("auto_light" to "off")),
    ), mapOf("auto_light" to "off")), on = true)

    private fun now(p: Pick<Map<String, String>>): String {
        rule.setContent { Text(nowText(r, p), Modifier.testTag("now")) }
        return rule.activity.getString(R.string.wr_now_no_rule)
    }

    @Test fun otherwiseSaysNoRuleHolds() {
        val none = now(Pick(r.cases.otherwise, -1))
        rule.onNodeWithTag("now").assertTextContains("($none)", substring = true)
    }

    @Test fun aRuleWithoutConditionsSaysAlways() {
        now(Pick(r.cases.rules[1].value, 1))
        val always = rule.activity.getString(R.string.rules_always_mid)
        rule.onNodeWithTag("now").assertTextContains("($always)", substring = true)
    }

    @Test fun aRuleWithConditionsSaysThem() {
        now(Pick(r.cases.rules[0].value, 0, held = listOf(Condition.Dark())))
        val none = rule.activity.getString(R.string.wr_now_no_rule)
        val always = rule.activity.getString(R.string.rules_always_mid)
        val text = rule.onNodeWithTag("now").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString()
        org.junit.Assert.assertTrue(text, !text.contains("($none)") && !text.contains("($always)"))
    }
}
