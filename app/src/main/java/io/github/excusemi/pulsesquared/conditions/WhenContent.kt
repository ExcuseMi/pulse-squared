package io.github.excusemi.pulsesquared.conditions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** Where the editor's links go (Phone events, for a condition that needs a source on), and [turnOn] what turns one on from here; null: no link. */
data class WhenLinks(val phoneEvents: (() -> Unit)? = null, val turnOn: ((io.github.excusemi.pulsesquared.phoneevents.PhoneSource) -> Unit)? = null)

/** Given by the app's navigation; a test or a page without it gets no links. */
val LocalWhenLinks = staticCompositionLocalOf { WhenLinks() }

/**
 * The rule on a page: one row "Only when" with the conditions as a short sentence ("at home, awake"; "Always"), and
 * under it one quiet line only while it holds something back ("Waits now: not at home"). A watch setting keeps its
 * switch above it. A tap opens the editor page ([WhenEditor]).
 */
@Composable
fun WhenContent(ui: WhenUi, onChange: (WhenChoice) -> Unit = {}, lead: String? = null) {
    val f = ui.feature
    val c = ui.choice
    var editing by rememberSaveable(f) { mutableStateOf(false) }
    val rows = mutableListOf<@Composable () -> Unit>()
    rows += {
        SettingSwitchRow(RowText(stringResource(switchOf(f)), if (c.on) statusText(ui) else stringResource(aboutOf(f))), c.on) { on ->
            onChange(if (on) (if (c.preset == null && c.custom.empty) WhenChoice.first(f) else c).copy(on = true) else c.copy(on = false))
        }
    }
    val open = c.on
    // A watch setting reads as the value rules do ("On · Only when ...", "Otherwise: Off"): one look for everything
    // that changes by itself. Its rule is the one "On" rule; Otherwise is off.
    if (open) {
        val rule = WhenEdit.rule(f, c)
        val nowOn = ui.now?.takeIf { !it.usedBase || it.reason.kind == ReasonKind.NO_CONDITIONS }?.value
        rows += {
            Box(Modifier.testTag(SUMMARY_TAG)) {
                SwListRow(stringResource(R.string.rules_light_on), subtitle = if (rule.empty) stringResource(R.string.rules_always_row)
                    else stringResource(R.string.rules_only_when, lowerFirst(summaryText(ui))), opens = true, onClick = { editing = true },
                    trailing = if (nowOn == true) { { NowLabel() } } else null)
            }
        }
        rows += {
            SwListRow(stringResource(R.string.rules_otherwise) + ": " + stringResource(R.string.rules_light_off), Modifier.testTag(OTHERWISE_TAG),
                trailing = if (nowOn == false) { { NowLabel() } } else null)
        }
    }
    Column(Modifier.padding(top = 8.dp).testTag(WHEN_TAG), verticalArrangement = Arrangement.spacedBy(Space.row)) {
        GroupCard(title = stringResource(R.string.when_title), rows = rows)
    }
    if (editing) WhenPage(ui, onChange, lead) { editing = false }
}

/**
 * A routine's rule as one plain sentence: what starts it ([lead], "When it starts raining within 15 min"), then its
 * conditions with "is / is not" in them ("while you are not asleep"); [lead] alone without any.
 */
@Composable
fun ruleSentence(lead: String, rule: Rule, places: List<Place>, facts: List<FactRow> = emptyList()): String =
    if (rule.empty) lead else stringResource(R.string.when_rule_sentence, lead, lowerFirst(ruleSummary(rule, places, facts)))

/** "Now" at the end of the row that holds now. */
@Composable
internal fun NowLabel() {
    Text(stringResource(R.string.rules_now), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
}

/** The editor as a page of its own over the one it was opened from. */
@Composable
internal fun WhenPage(ui: WhenUi, onChange: (WhenChoice) -> Unit, lead: String? = null, onBack: () -> Unit) {
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            // A link out (Phone events) closes the page first.
            val links = LocalWhenLinks.current
            androidx.compose.runtime.CompositionLocalProvider(LocalWhenLinks provides WhenLinks(links.phoneEvents?.let { go -> { onBack(); go() } })) {
                SwScreen(stringResource(R.string.when_only), onBack = onBack) { WhenEditor(ui, onChange, lead = lead) }
            }
        }
    }
}

/**
 * A short sentence of the set conditions: "at home, awake", two at most then "+2"; the alternatives after "; or "
 * ("At home, not asleep; or at the cottage"); "Always" without any.
 */
@Composable
fun summaryText(ui: WhenUi): String = ruleSummary(WhenEdit.rule(ui.feature, ui.choice), ui.places, ui.facts)

/** [summaryText] of any rule. */
@Composable
fun ruleSummary(rule: Rule, places: List<Place>, facts: List<FactRow> = emptyList()): String {
    if (rule.empty) return stringResource(R.string.when_no_condition)
    val groups = rule.groups.filter { it.isNotEmpty() }.map { conds ->
        val text = conds.take(2).map { conditionText(it, met = true, places, facts) }.joinToString(", ")
        if (conds.size > 2) stringResource(R.string.when_more, text, conds.size - 2) else text
    }
    return groups.joinToString(stringResource(R.string.when_or_join)).replaceFirstChar { it.uppercase() }
}

/** Where a picked condition goes: group [g] (0 the first, then the alternatives), or a new alternative ([g] null). */
private data class AddTo(val g: Int?)

/**
 * The editor page's content: the conditions as rows that read like a sentence ("At home", "Not while asleep"), each
 * opening its sheet; "Add a condition"; the alternatives ("Or when") each in a card of its own, shown only once one
 * was added ("+ Or when..."); one line of how it is now, with what waiting means behind the info icon.
 * [showNow]: the line of how it is now (a value rule's page says that itself).
 */
@Composable
fun WhenEditor(ui: WhenUi, onChange: (WhenChoice) -> Unit = {}, initialRow: Int? = null, showNow: Boolean = true, orLabel: Int = R.string.when_add_or,
    lead: String? = null,
    /** What a group without conditions says: "always" for a setting; a While rule's "does nothing yet". */
    emptyText: Int = R.string.when_none) {
    val f = ui.feature
    val c = ui.choice
    val rule = WhenEdit.rule(f, c)
    // The open sheet: group * 1000 + row.
    var sheet by rememberSaveable { mutableStateOf(initialRow) }
    var picking by remember { mutableStateOf<AddTo?>(null) }
    var info by remember { mutableStateOf(false) }
    var replace by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.row), modifier = Modifier.testTag(EDITOR_TAG)) {
        lead?.let { Text(ruleSentence(it, rule, ui.places, ui.facts), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp).testTag(RULE_SENTENCE_TAG)) }
        rule.groups.forEachIndexed { g, group ->
            if (g > 0) Text(stringResource(R.string.when_or_when), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp).testTag(OR_LABEL_TAG + g))
            val rows = mutableListOf<@Composable () -> Unit>()
            if (group.isEmpty()) rows += {
                Text(stringResource(emptyText), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Space.inner, vertical = 14.dp).testTag(EMPTY_TAG + g))
            }
            // One flat list joined by "and": a condition with a value opens its sheet, one without has its "not" on the
            // row; the cross removes it.
            group.forEachIndexed { i, cond ->
                rows += {
                    val need = WhenPicker.source(cond.kind)?.takeIf { it in ui.sourcesOff }
                    val at = if (g == 0) "$i" else "$g.$i"
                    val text = rowSentence(cond, ui).let { if (i > 0) stringResource(R.string.when_and, lowerFirst(it)) else it }
                    // Every row opens its sheet: "is" or "is not" there, its value, what it needs and Remove.
                    Box(Modifier.testTag(ROW_TAG + at)) {
                        SwListRow(text, subtitle = need?.let { needText(it, ui) } ?: if (cond is Condition.FreeDay) io.github.excusemi.pulsesquared.ui.settings.weekendLine(ui.weekend) else null, onClick = { sheet = g * 1000 + i }, trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                // Day or night (sun): its two values on the row, one tap to change.
                                if (cond is Condition.Dark) DayNightChips(cond.mode == Mode.ONLY_WHEN, DAY_NIGHT_TAG + at) { night ->
                                    onChange(WhenEdit.replace(f, c, i, cond.withMode(if (night) Mode.ONLY_WHEN else Mode.NOT_WHEN), g))
                                }
                                IconButton(onClick = { onChange(WhenEdit.remove(f, c, i, g)) }, modifier = Modifier.size(40.dp).testTag(ROW_REMOVE_TAG + at)) {
                                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.when_remove), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        })
                    }
                }
            }
            rows += { AddRow(if (g == 0) ADD_TAG else "$ADD_TAG:$g") { picking = AddTo(g) } }
            // "Or in another case": the last row, once a condition is there.
            if (g == rule.groups.lastIndex && !rule.empty) rows += {
                SwListRow(stringResource(orLabel), Modifier.testTag(ADD_OR_TAG), onClick = { picking = AddTo(null) })
            }
            GroupCard(rows = rows)
        }
        if (showNow) Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(nowLine(ui) ?: "", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).testTag(STATUS_TAG))
            IconButton(onClick = { info = true }, modifier = Modifier.testTag(INFO_TAG)) {
                Icon(Icons.Outlined.Info, contentDescription = stringResource(R.string.when_info), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    val note = stringResource(R.string.when_note)
    if (info) SwDialog(stringResource(R.string.when_only), { info = false }, confirm = stringResource(R.string.ok), onConfirm = { info = false }) {
        Text(note, style = MaterialTheme.typography.bodyMedium)
    }
    sheet?.let { key ->
        val g = key / 1000
        val i = key % 1000
        val cond = RuleGroups.group(rule, g).getOrNull(i)
        if (cond != null) RowSheet(onDismiss = { sheet = null }) {
            ConditionSheet(ui, cond, onSet = { onChange(WhenEdit.replace(f, c, i, it, g)) }, onRemove = { sheet = null; onChange(WhenEdit.remove(f, c, i, g)) })
        }
    }
    picking?.let { to ->
        val target = Rule(to.g?.let { RuleGroups.group(rule, it) }.orEmpty())
        // The presets replace every condition: offered only for the first group of a rule without alternatives.
        val presets = to.g == 0 && rule.groups.size == 1
        AddConditionSheet(ui, target, presets, title = stringResource(if (to.g == null) R.string.when_or_title else R.string.when_add), onDismiss = { picking = null }, onPreset = { id ->
            picking = null
            // Replacing conditions that are there asks first.
            if (rule.empty || WhenPresets.of(f).firstOrNull { it.id == id }?.rule?.let { RuleGroups.same(it, rule) } == true) onChange(WhenEdit.preset(c, id))
            else replace = id
        }) { cond -> picking = null; onChange(if (to.g == null) WhenEdit.or(f, c, cond) else WhenEdit.add(f, c, cond, to.g)) }
    }
    replace?.let { id ->
        SwDialog(stringResource(R.string.when_replace_title), { replace = null }, confirm = stringResource(R.string.when_replace), onConfirm = {
            replace = null; onChange(WhenEdit.preset(c, id))
        }, dismiss = stringResource(R.string.cancel)) {
            Text(stringResource(R.string.when_replace_line, stringResource(presetTitle(id))), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** "Now: goes out", "Now: waits, not at home"; the person's change or the next connection as the status says. */
@Composable
private fun nowLine(ui: WhenUi): String? {
    if (ui.state?.hold != null || (!ui.connected && ui.waiting != null)) return statusText(ui)
    val e = ui.now ?: return null
    val f = ui.feature
    val word = stringResource(when {
        else -> if (e.value) R.string.when_w_on else R.string.when_w_off
    })
    val why = when (e.reason.kind) {
        ReasonKind.NOT_MET -> conditionText(e.reason.parts.first(), met = false, ui.places, ui.facts)
        ReasonKind.UNKNOWN -> stringResource(R.string.when_w_unknown, e.reason.parts.map { p ->
            (p as? Condition.Fact)?.let { lowerFirst(factPhrase(it.key, ui.facts.firstOrNull { r -> r.key == it.key })) } ?: stringResource(kindName(p.kind))
        }.distinct().joinToString())
        ReasonKind.NOT_WORN -> stringResource(R.string.when_w_not_worn)
        else -> null
    }
    return stringResource(R.string.when_now_line, if (why == null) word else stringResource(R.string.when_now_why, word, why))
}

const val WHEN_TAG = "when"
const val SUMMARY_TAG = "when-summary"
const val EDITOR_TAG = "when-editor"
const val STATUS_TAG = "when-status"
const val INFO_TAG = "when-info"
const val ROW_TAG = "when-row:"
const val SHEET_TAG = "when-sheet"
const val MODE_TAG = "when-mode:"
/** The rule as one sentence on top of the editor of a routine. */
const val RULE_SENTENCE_TAG = "when-rule-sentence"
const val VALUE_TAG = "when-value"
const val REMOVE_TAG = "when-remove"
const val ROW_REMOVE_TAG = "when-row-remove:"
/** A group's line while it has no condition: "<tag><group>". */
const val EMPTY_TAG = "when-empty:"
/** A day or night row's two values: "<tag><row>:day", "<tag><row>:night". */
const val DAY_NIGHT_TAG = "when-day-night:"
const val NEED_TAG = "when-need:"
const val ADD_TAG = "when-add"
const val ADD_OR_TAG = "when-add-or"
const val OTHERWISE_TAG = "when-otherwise"
const val OR_LABEL_TAG = "when-or:"
const val SEARCH_TAG = "when-search"
const val GROUP_TAG = "when-group:"
const val PICK_TAG = "when-pick:"
