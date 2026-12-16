package io.github.excusemi.pulsesquared.conditions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.Space

/**
 * A routine's "If" as one block of lines that read as a sentence, in the card under [top] (its switch):
 *
 *   **When** rain within 15 min starts
 *   **and** you are not at home
 *   **and** you are not asleep
 *   + Condition
 *
 * [lead]: the trigger's line ("When rain within 15 min starts"), its first word in bold when it starts with "When";
 * a tap on it calls [onLead] (the trigger picker). Then each condition of the routine's rule ([ui]; null while it is
 * read): a tap opens its sheet, the cross removes it; an alternative's first line starts with "or". [hidden]: a
 * condition left out (one that only repeats the trigger). "+ Condition" adds one. Under the card, only while the rule
 * holds the routine back now: "Skipped now, because you are at home".
 */
@Composable
fun RoutineIfBlock(top: List<@Composable () -> Unit>, lead: String, onLead: () -> Unit, ui: WhenUi?, onChange: (WhenChoice) -> Unit,
    hidden: (Rule, Condition) -> Boolean = { _, _ -> false }) {
    var sheet by rememberSaveable { mutableStateOf<Int?>(null) }
    var adding by remember { mutableStateOf(false) }
    val rule = ui?.let { WhenEdit.rule(it.feature, it.choice) } ?: Rule(emptyList())
    val word = stringResource(R.string.bind_if_when)
    Column(Modifier.testTag(IF_BLOCK_TAG), verticalArrangement = Arrangement.spacedBy(Space.row)) {
        GroupCard(rows = top + listOf<@Composable () -> Unit>({
            Column(Modifier.padding(vertical = 4.dp)) {
                if (lead.startsWith("$word ")) IfLine(word, lead.removePrefix("$word "), Modifier.testTag(IF_LEAD_TAG), onClick = onLead)
                else IfLine(null, lead, Modifier.testTag(IF_LEAD_TAG), onClick = onLead)
                if (ui != null) {
                    rule.groups.forEachIndexed { g, group ->
                        var first = true
                        group.forEachIndexed { i, cond ->
                            if (hidden(rule, cond)) return@forEachIndexed
                            val conj = stringResource(if (g > 0 && first) R.string.bind_if_or else R.string.bind_if_and)
                            first = false
                            val at = if (g == 0) "$i" else "$g.$i"
                            val need = WhenPicker.source(cond.kind)?.takeIf { it in ui.sourcesOff }
                            IfLine(conj, conditionText(cond, met = true, ui.places, ui.facts), Modifier.testTag(IF_ROW_TAG + at), need?.let { needText(it, ui) },
                                onClick = { sheet = g * 1000 + i }, onRemove = { onChange(WhenEdit.remove(ui.feature, ui.choice, i, g)) }, removeTag = IF_REMOVE_TAG + at)
                        }
                    }
                    AddLine { adding = true }
                }
            }
        }))
        // Only while it holds the routine back now.
        if (ui != null && ui.now?.value == false && ui.state?.hold == null) statusText(ui)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp).testTag(STATUS_TAG))
        }
    }
    if (ui == null) return
    sheet?.let { key ->
        val g = key / 1000
        val i = key % 1000
        val cond = RuleGroups.group(rule, g).getOrNull(i)
        if (cond == null) sheet = null
        else IfSheet({ sheet = null }) {
            ConditionSheet(ui, cond, onSet = { onChange(WhenEdit.replace(ui.feature, ui.choice, i, it, g)) },
                onRemove = { sheet = null; onChange(WhenEdit.remove(ui.feature, ui.choice, i, g)) })
        }
    }
    // A preset ("Only while awake") is offered while there is no condition to replace.
    if (adding) AddConditionSheet(ui, Rule(RuleGroups.group(rule, 0)), presets = rule.empty, onDismiss = { adding = false },
        onPreset = { id -> adding = false; onChange(WhenEdit.preset(ui.choice, id)) }) { cond -> adding = false; onChange(WhenEdit.add(ui.feature, ui.choice, cond, 0)) }
}

/** One line of the block: [word] in bold ("and"), then [clause] in the same ink; the cross where it can be removed. */
@Composable
private fun IfLine(word: String?, clause: String, modifier: Modifier = Modifier, subtitle: String? = null, onClick: () -> Unit,
    onRemove: (() -> Unit)? = null, removeTag: String = "") {
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).padding(start = Space.inner, end = if (onRemove != null) 4.dp else Space.inner),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(buildAnnotatedString {
                if (word != null) { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(word) }; append(" ") }
                append(clause)
            }, style = MaterialTheme.typography.bodyLarge)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        if (onRemove != null) IconButton(onClick = onRemove, modifier = Modifier.size(40.dp).testTag(removeTag)) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.when_remove), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

/** "+ Condition": the plus is the mark, the word in ink. */
@Composable
private fun AddLine(onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).padding(horizontal = Space.inner).testTag(IF_ADD_TAG),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.bind_if_add), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IfSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { content() }
}

const val IF_BLOCK_TAG = "routine-if"
const val IF_LEAD_TAG = "routine-if-lead"
const val IF_ROW_TAG = "routine-if-row:"
const val IF_REMOVE_TAG = "routine-if-remove:"
const val IF_ADD_TAG = "routine-if-add"
