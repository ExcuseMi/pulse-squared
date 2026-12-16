package io.github.excusemi.pulsesquared.conditions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.design.ChoiceDialog
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.design.SwTextButton

/**
 * One page component for anything that picks a value over time: the rules as sentence rows ("Time only · Only when
 * driving"), first that holds wins, then "Otherwise: Steps"; a tap opens a rule (its value, its Only when, move up or
 * down, remove); "Add a rule". [base]: the editor's context (the feature, places, facts, what is off); [now]: which
 * rule holds now, marked on its row and said in one line under the list ([nowWhy] its own words, else the rule's
 * conditions). [values] are the choices, [label] their names.
 */
@Composable
fun <T> ValueRulesContent(
    rules: ValueRules<T>,
    values: List<T>,
    label: @Composable (T) -> String,
    base: WhenUi,
    now: Pick<T>? = null,
    nowWhy: String? = null,
    onChange: (ValueRules<T>) -> Unit = {},
    initialOpen: Int? = null,
) {
    var open by rememberSaveable { mutableStateOf(initialOpen) }
    var otherwise by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.padding(bottom = Space.inner).testTag(VR_TAG), verticalArrangement = Arrangement.spacedBy(Space.row)) {
        val rows = mutableListOf<@Composable () -> Unit>()
        rules.rules.forEachIndexed { i, vr ->
            rows += {
                SwListRow(label(vr.value), Modifier.testTag(VR_ROW_TAG + i), subtitle = onlyWhen(vr.rule, base), opens = true, onClick = { open = i },
                    trailing = if (now?.index == i) { { NowMark() } } else null)
            }
        }
        rows += {
            SwListRow(stringResource(R.string.rules_otherwise) + ": " + label(rules.otherwise), Modifier.testTag(VR_OTHERWISE_TAG), onClick = { otherwise = true },
                trailing = if (now?.otherwise == true) { { NowMark() } } else null)
        }
        rows += {
            Row(Modifier.fillMaxWidth().clickable {
                onChange(rules.add(ValueRule(values.firstOrNull { it != rules.otherwise } ?: rules.otherwise)))
                open = rules.rules.size
            }.padding(horizontal = Space.inner, vertical = 14.dp).testTag(VR_ADD_TAG), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.rules_add), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
            }
        }
        now?.let { p ->
            val v = label(p.value)
            val text = when {
                nowWhy != null -> nowWhy
                p.otherwise -> stringResource(R.string.rules_now_otherwise, v)
                p.held.isEmpty() -> stringResource(R.string.rules_now_rule, v, stringResource(R.string.rules_always_mid))
                else -> stringResource(R.string.rules_now_rule, v, ruleSummary(Rule(p.held), base.places, base.facts).let(::lowerFirst))
            }
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp).testTag(VR_NOW_TAG))
        }
        GroupCard(rows = rows, note = stringResource(R.string.rules_order_note))
    }
    if (otherwise) ChoiceDialog(stringResource(R.string.rules_otherwise), values.map { label(it) }, values.indexOf(rules.otherwise).coerceAtLeast(0),
        { otherwise = false; onChange(rules.copy(otherwise = values[it])) }, { otherwise = false })
    open?.let { i ->
        if (i in rules.rules.indices) RulePage(rules, i, values, label, base, onChange, onMoved = { open = it }) { open = null }
    }
}

/** "Only when driving, or in an event of Teams"; "Always" for a rule without conditions. */
@Composable
fun onlyWhen(rule: Rule, base: WhenUi): String =
    if (rule.empty) stringResource(R.string.rules_always_row) else stringResource(R.string.rules_only_when, lowerFirst(ruleSummary(rule, base.places, base.facts)))

/** The one line on the parent page: "4 rules, otherwise Steps". */
@Composable
fun <T> valueRulesSummary(rules: ValueRules<T>, label: @Composable (T) -> String): String = when (rules.rules.size) {
    0 -> stringResource(R.string.rules_summary_none, label(rules.otherwise))
    else -> androidx.compose.ui.res.pluralStringResource(R.plurals.rules_summary, rules.rules.size, rules.rules.size, label(rules.otherwise))
}

@Composable
private fun NowMark() {
    Text(stringResource(R.string.rules_now), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.testTag(VR_NOW_MARK_TAG))
}

/** One rule as a page over the list: its value, its Only when (with "Add another when"), move up or down, remove. */
@Composable
private fun <T> RulePage(
    rules: ValueRules<T>, i: Int, values: List<T>, label: @Composable (T) -> String, base: WhenUi,
    onChange: (ValueRules<T>) -> Unit, onMoved: (Int) -> Unit, onBack: () -> Unit,
) {
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            SwScreen(stringResource(R.string.rules_rule) + " ${i + 1}", onBack = onBack) { RuleEditor(rules, i, values, label, base, onChange, onMoved, onBack) }
        }
    }
}

/** The content of a rule's page (also drawn on its own by the screenshots). */
@Composable
fun <T> RuleEditor(
    rules: ValueRules<T>, i: Int, values: List<T>, label: @Composable (T) -> String, base: WhenUi,
    onChange: (ValueRules<T>) -> Unit = {}, onMoved: (Int) -> Unit = {}, onRemoved: () -> Unit = {},
) {
    val vr = rules.rules[i]
    Column(Modifier.testTag(VR_RULE_TAG), verticalArrangement = Arrangement.spacedBy(Space.row)) {
        GroupCard(rows = listOf {
            SettingChoiceRow(RowText(stringResource(R.string.rules_value)), values.map { label(it) }, values.indexOf(vr.value).coerceAtLeast(0)) {
                onChange(rules.set(i, vr.copy(value = values[it])))
            }
        })
        SectionLabel(stringResource(R.string.when_only), Modifier.padding(top = 4.dp))
        WhenEditor(base.copy(choice = WhenChoice(on = true, custom = vr.rule), now = null, state = null), onChange = { c ->
            onChange(rules.set(i, vr.copy(rule = c.custom)))
        }, showNow = false, orLabel = R.string.rules_add_another_when)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (i > 0) SwTextButton(stringResource(R.string.rules_move_up), { onChange(rules.move(i, -1)); onMoved(i - 1) }, Modifier.testTag(VR_UP_TAG))
            if (i < rules.rules.lastIndex) SwTextButton(stringResource(R.string.rules_move_down), { onChange(rules.move(i, 1)); onMoved(i + 1) }, Modifier.testTag(VR_DOWN_TAG))
            Spacer(Modifier.weight(1f))
            SwTextButton(stringResource(R.string.rules_remove), { onRemoved(); onChange(rules.remove(i)) }, Modifier.testTag(VR_REMOVE_TAG), color = MaterialTheme.colorScheme.error)
        }
    }
}

const val VR_TAG = "value-rules"
const val VR_ROW_TAG = "value-rule:"
const val VR_OTHERWISE_TAG = "value-rules-otherwise"
const val VR_ADD_TAG = "value-rules-add"
const val VR_NOW_TAG = "value-rules-now"
const val VR_NOW_MARK_TAG = "value-rules-now-mark"
const val VR_RULE_TAG = "value-rule-page"
const val VR_UP_TAG = "value-rule-up"
const val VR_DOWN_TAG = "value-rule-down"
const val VR_REMOVE_TAG = "value-rule-remove"
