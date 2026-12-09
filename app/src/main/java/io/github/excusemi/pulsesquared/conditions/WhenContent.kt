package io.github.excusemi.pulsesquared.conditions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.PickItem
import io.github.excusemi.pulsesquared.ui.design.PickerList
import io.github.excusemi.pulsesquared.ui.design.PickerTags
import io.github.excusemi.pulsesquared.ui.design.LabelAction
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.SettingTimeRow
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwChip
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import java.time.DayOfWeek
import java.time.format.TextStyle

/** Where the editor's links go (Phone events, for a condition that needs a source on); null: no link. */
data class WhenLinks(val phoneEvents: (() -> Unit)? = null)

/** Given by the app's navigation; a test or a page without it gets no links. */
val LocalWhenLinks = staticCompositionLocalOf { WhenLinks() }

/**
 * The rule on a page: one row "Only when" with the conditions as a short sentence ("at home, awake"; "Always"), and
 * under it one quiet line only while it holds something back ("Waits now: not at home"). A watch setting keeps its
 * switch above it. A tap opens the editor page ([WhenEditor]). [gateNote]: what happens while the conditions are not
 * met (the page's), behind the editor's info icon.
 */
@Composable
fun WhenContent(ui: WhenUi, gateNote: String? = null, onChange: (WhenChoice) -> Unit = {}, lead: String? = null) {
    val f = ui.feature
    val c = ui.choice
    val gate = f.gate
    var editing by rememberSaveable(f) { mutableStateOf(false) }
    val rows = mutableListOf<@Composable () -> Unit>()
    // A gate (a source, a calendar, an automation) has no switch of its own: its rule always applies.
    if (!gate) rows += {
        SettingSwitchRow(RowText(stringResource(switchOf(f)), if (c.on) statusText(ui) else stringResource(aboutOf(f))), c.on) { on ->
            onChange(if (on) (if (c.preset == null && c.custom.empty) WhenChoice.first(f) else c).copy(on = true) else c.copy(on = false))
        }
    }
    val open = c.on || gate
    if (open && gate) rows += {
        // No condition: an add row (never "Always"); with one, the condition itself. The editor removes it.
        val rule = WhenEdit.rule(f, c)
        Box(Modifier.testTag(SUMMARY_TAG)) {
            if (rule.empty) SwListRow(stringResource(R.string.when_add), icon = Icons.Filled.Add, onClick = { editing = true })
            else SwListRow(lead?.let { ruleSentence(it, rule, ui.places, ui.facts) } ?: stringResource(R.string.rules_only_when, lowerFirst(summaryText(ui))), onClick = { editing = true })
        }
    }
    // A watch setting reads as the value rules do ("On · Only when ...", "Otherwise: Off"): one look for everything
    // that changes by itself. Its rule is the one "On" rule; Otherwise is off.
    if (open && !gate) {
        val rule = WhenEdit.rule(f, c)
        val nowOn = ui.now?.takeIf { !it.usedBase || it.reason.kind == ReasonKind.NO_CONDITIONS }?.value
        rows += {
            Box(Modifier.testTag(SUMMARY_TAG)) {
                SwListRow(stringResource(R.string.rules_light_on), subtitle = if (rule.empty) stringResource(R.string.rules_always_row)
                    else stringResource(R.string.rules_only_when, lowerFirst(summaryText(ui))), onClick = { editing = true },
                    trailing = if (nowOn == true) { { NowLabel() } } else null)
            }
        }
        rows += {
            SwListRow(stringResource(R.string.rules_otherwise) + ": " + stringResource(R.string.rules_light_off), Modifier.testTag(OTHERWISE_TAG),
                trailing = if (nowOn == false) { { NowLabel() } } else null)
        }
    }
    Column(Modifier.padding(top = 8.dp).testTag(WHEN_TAG), verticalArrangement = Arrangement.spacedBy(Space.row)) {
        GroupCard(title = if (gate) null else stringResource(R.string.when_title), rows = rows)
        // Only while it holds something back now.
        if (open && gate && ui.now?.value == false && ui.state?.hold == null) statusText(ui)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp).testTag(STATUS_TAG))
        }
    }
    if (editing) WhenPage(ui, gateNote, onChange, lead) { editing = false }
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
internal fun WhenPage(ui: WhenUi, gateNote: String?, onChange: (WhenChoice) -> Unit, lead: String? = null, onBack: () -> Unit) {
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            // A link out (Phone events) closes the page first.
            val links = LocalWhenLinks.current
            androidx.compose.runtime.CompositionLocalProvider(LocalWhenLinks provides WhenLinks(links.phoneEvents?.let { go -> { onBack(); go() } })) {
                SwScreen(stringResource(R.string.when_only), onBack = onBack) { WhenEditor(ui, gateNote, onChange, lead = lead) }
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
fun WhenEditor(ui: WhenUi, gateNote: String? = null, onChange: (WhenChoice) -> Unit = {}, initialRow: Int? = null, showNow: Boolean = true, orLabel: Int = R.string.when_add_or,
    lead: String? = null) {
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
                Text(stringResource(R.string.when_none), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Space.inner, vertical = 14.dp))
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
                        SwListRow(text, subtitle = need?.let { needText(it, ui) }, onClick = { sheet = g * 1000 + i }, trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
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
    val note = if (f.gate) gateNote ?: stringResource(if (f.skips) R.string.when_bind_note else R.string.when_gate_note) else stringResource(R.string.when_note)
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
        AddConditionSheet(ui, target, presets, onDismiss = { picking = null }, onPreset = { id ->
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
        f.skips -> if (e.value) R.string.when_w_runs else R.string.when_w_skipped
        f.gate -> if (e.value) R.string.when_w_goes else R.string.when_w_waits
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RowSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { content() }
}

/**
 * One condition's sheet: its sentence, Only when / Not when as two options, its value where it has one (a place, 30
 * min, a calendar, the times, the days), what it needs switched on, and Remove.
 */
@Composable
fun ConditionSheet(ui: WhenUi, cond: Condition, onSet: (Condition) -> Unit = {}, onRemove: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).testTag(SHEET_TAG)) {
        Text(rowSentence(cond, ui), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 8.dp))
        SheetValue(ui, cond, onSet)
        WhenPicker.source(cond.kind)?.takeIf { it in ui.sourcesOff }?.let { Box(Modifier.padding(top = 8.dp)) { NeedLine(it, ui) } }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            SwTextButton(stringResource(R.string.when_remove), onRemove, Modifier.testTag(REMOVE_TAG), color = MaterialTheme.colorScheme.error)
        }
    }
}

/** The value of a condition that has one, as setting rows; none for asleep and the like. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SheetValue(ui: WhenUi, cond: Condition, set: (Condition) -> Unit) {
    val rows = mutableListOf<@Composable () -> Unit>()
    when (cond) {
        is Condition.TimeWindow -> {
            rows += { SettingTimeRow(RowText(stringResource(R.string.when_t_from)), cond.startMinute / 60 to cond.startMinute % 60) { h, m ->
                (h * 60 + m).takeIf { it != cond.endMinute }?.let { set(cond.copy(startMinute = it)) } } }
            rows += { SettingTimeRow(RowText(stringResource(R.string.when_t_to)), cond.endMinute / 60 to cond.endMinute % 60) { h, m ->
                (h * 60 + m).takeIf { it != cond.startMinute }?.let { set(cond.copy(endMinute = it)) } } }
        }
        is Condition.Days -> rows += {
            val locale = LocalConfiguration.current.locales[0]
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = Space.inner, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                io.github.excusemi.pulsesquared.i18n.WeekDays.of(io.github.excusemi.pulsesquared.i18n.WeekDays.firstDay).forEach { day ->
                    SwChip(day.getDisplayName(TextStyle.SHORT, locale).replace(".", ""), day in cond.days) {
                        val next = if (day in cond.days) cond.days - day else cond.days + day
                        if (next.isNotEmpty()) set(cond.copy(days = next))
                    }
                }
            }
        }
        is Condition.InArea, is Condition.Away -> rows += {
            val base = WhenPicker.placeChoices(ui.places, cond.mode)
            // A place that is gone still shows, by its id.
            val choices = if (cond in base) base else base + cond
            SettingChoiceRow(RowText(stringResource(R.string.when_g_place)), choices.map { placeLabel(it, ui.places) }, choices.indexOf(cond).coerceAtLeast(0)) { set(choices[it]) }
        }
        is Condition.Fact -> FactFamily.of(cond.key)?.first?.let { fam ->
            rows += {
                val options = ui.facts.filter { FactFamily.of(it.key)?.first == fam }.map { it.key }.let { if (cond.key in it) it else it + cond.key }
                SettingChoiceRow(RowText(familyName(fam)), options.map { k -> optionLabel(k, ui.facts.firstOrNull { it.key == k }) },
                    options.indexOf(cond.key).coerceAtLeast(0)) { set(Condition.Fact(options[it], cond.mode)) }
            }
        }
        is Condition.NightWindow -> {
            rows += { MinutesRow(R.string.rules_t_before, cond.beforeMin, listOf(0, 30, 60, 90, 120, 180)) { set(cond.copy(beforeMin = it)) } }
            rows += { MinutesRow(R.string.rules_t_after, cond.afterMin, listOf(0, 30, 60, 120, 180, 240)) { set(cond.copy(afterMin = it)) } }
        }
        is Condition.AfterWaking -> rows += {
            MinutesRow(R.string.rules_t_within, cond.minutes, listOf(30, 60, 90, 120, 180, 0), anyText = stringResource(R.string.rules_v_any_time)) { set(cond.copy(minutes = it)) }
        }
        is Condition.SleepLeft -> rows += {
            MinutesRow(R.string.rules_t_less_than, cond.minutes, io.github.excusemi.pulsesquared.sleepleft.SleepLeftTrigger.CHOICES) { set(cond.copy(minutes = it)) }
        }
        is Condition.HeartRateHigh -> {
            rows += { io.github.excusemi.pulsesquared.ui.design.SettingStepperRow(RowText(stringResource(R.string.rules_t_hr_high)), cond.high, 80..200, {
                set(cond.copy(high = it, back = cond.back.coerceAtMost(it - 1))) }, 5) }
            rows += { io.github.excusemi.pulsesquared.ui.design.SettingStepperRow(RowText(stringResource(R.string.rules_t_hr_back)), cond.back, 60..(cond.high - 1).coerceAtMost(190), {
                set(cond.copy(back = it)) }, 5) }
            rows += {
                val opts = Condition.HeartRateHigh.RECENT_CHOICES.let { if (cond.recentMin in it) it else (it + cond.recentMin).sorted() }
                SettingChoiceRow(RowText(stringResource(R.string.rules_t_hr_recent), stringResource(R.string.rules_t_hr_recent_sub)),
                    opts.map { if (it == 0) stringResource(R.string.when_off) else durationText(it) }, opts.indexOf(cond.recentMin)) { set(cond.copy(recentMin = opts[it])) }
            }
        }
        is Condition.Dark -> if (ui.feature == WhenFeature.AUTO_LIGHT) rows += {
            val offsets = (-30..60 step 5).toList()
            val labels = offsets.map { o -> if (o == 0) stringResource(R.string.rules_v_at_sunset) else if (o > 0) stringResource(R.string.rules_v_after_sunset, durationText(o)) else stringResource(R.string.rules_v_before_sunset, durationText(-o)) }
            SettingChoiceRow(RowText(stringResource(R.string.rules_t_dark_offset)), labels, offsets.indexOf(cond.offsetMin).coerceAtLeast(0)) { set(cond.copy(offsetMin = offsets[it])) }
        }
        else -> Unit
    }
    // "Not" inside the value's own card; day or night (sun) as its two choices, kept as Not when and Only when dark.
    rows += {
        Box(Modifier.testTag(MODE_TAG + "sheet")) {
            if (cond is Condition.Dark) {
                val modes = listOf(Mode.NOT_WHEN, Mode.ONLY_WHEN)
                SettingChoiceRow(RowText(stringResource(kindTitle(ConditionKind.DARK))), listOf(stringResource(R.string.when_dark_day), stringResource(R.string.when_dark_night)),
                    modes.indexOf(cond.mode)) { set(cond.withMode(modes[it])) }
            } else {
                // "While you are asleep" or "While you are not asleep": the two sentences to pick from, never a "Not" switch.
                Column {
                    listOf(Mode.ONLY_WHEN, Mode.NOT_WHEN).forEach { m ->
                        SwListRow(rowSentence(cond.withMode(m), ui), onClick = { set(cond.withMode(m)) }, modifier = Modifier.testTag(MODE_TAG + "sheet:" + m.name),
                            trailing = { androidx.compose.material3.RadioButton(selected = cond.mode == m, onClick = { set(cond.withMode(m)) }) })
                    }
                }
            }
        }
    }
    Box(Modifier.padding(top = 8.dp).testTag(VALUE_TAG)) { GroupCard(rows = rows) }
}

/** A choice of durations; 0 reads [anyText] where given, else "None". */
@Composable
private fun MinutesRow(title: Int, value: Int, options: List<Int>, anyText: String? = null, set: (Int) -> Unit) {
    val opts = if (value in options) options else (options + value).sorted()
    val labels = opts.map { if (it == 0) anyText ?: stringResource(R.string.rules_v_none) else durationText(it) }
    SettingChoiceRow(RowText(stringResource(title)), labels, opts.indexOf(value)) { set(opts[it]) }
}

@Composable
private fun AddRow(tag: String = ADD_TAG, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = Space.inner, vertical = 14.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.when_add), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** "Needs Sleep on under Phone events": a link to it where the app gives one; none for one not in this build. */
@Composable
private fun NeedLine(s: PhoneSource, ui: WhenUi) {
    val link = LocalWhenLinks.current.phoneEvents?.takeIf { s !in ui.notInBuild }
    Text(needText(s, ui), style = MaterialTheme.typography.bodySmall,
        color = if (link != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.then(if (link != null) Modifier.clickable(onClick = link) else Modifier).testTag(NEED_TAG + s.name))
}

/** A condition as a line of a sentence: "At home", "Not while asleep", "Not when rain within 30 min". */
@Composable
fun rowSentence(c: Condition, ui: WhenUi): String {
    val only = c.mode == Mode.ONLY_WHEN
    val h24 = io.github.excusemi.pulsesquared.i18n.hour24()
    fun hm(m: Int) = ClockText.time(m / 60, m % 60, h24)
    return when (c) {
        is Condition.TimeWindow -> stringResource(if (only) R.string.when_s_time else R.string.when_s_not_time, hm(c.startMinute), hm(c.endMinute))
        is Condition.Days -> {
            val locale = LocalConfiguration.current.locales[0]
            stringResource(if (only) R.string.when_s_days else R.string.when_s_not_days,
                c.days.sorted().joinToString(" ") { it.getDisplayName(TextStyle.SHORT, locale).replace(".", "") })
        }
        is Condition.FreeDay -> stringResource(if (only) R.string.when_s_free_day else R.string.when_s_not_free_day)
        is Condition.Asleep -> stringResource(if (only) R.string.when_s_asleep else R.string.when_s_not_asleep)
        is Condition.Driving -> stringResource(if (only) R.string.when_s_driving else R.string.when_s_not_driving)
        is Condition.Dnd -> stringResource(if (only) R.string.when_s_dnd else R.string.when_s_not_dnd)
        is Condition.Dark -> if (c.offsetMin == 0) stringResource(if (only) R.string.when_s_dark else R.string.when_s_not_dark)
            else conditionPhrase(c).let { if (only) it else stringResource(R.string.when_s_not_phrase, lowerFirst(it)) }
        is Condition.InArea -> if (c.id == PhonePlaces.HOME_ID) stringResource(if (only) R.string.when_s_home else R.string.when_s_not_home)
            else stringResource(if (only) R.string.when_s_area else R.string.when_s_not_area, placeLabel(c, ui.places))
        is Condition.Away -> stringResource(if (only) R.string.when_s_away else R.string.when_s_not_away)
        // A condition the app no longer has says only that, in either mode (a row has room for one line).
        is Condition.Fact -> if (ui.facts.none { it.key == c.key } && io.github.excusemi.pulsesquared.providers.core.FactUse.missing(c.key)) stringResource(R.string.when_f_gone)
            else factPhrase(c.key, ui.facts.firstOrNull { it.key == c.key }).let { stringResource(if (only) R.string.when_s_fact else R.string.when_s_not_fact, lowerFirst(it)) }
        is Condition.NightWindow, is Condition.AfterWaking, is Condition.StepGoal, is Condition.NightRead,
        is Condition.HeartRateHigh, is Condition.NearTidePort, is Condition.SleepLeft -> conditionPhrase(c).let { if (only) it else stringResource(R.string.when_s_not_phrase, lowerFirst(it)) }
    }
}

/** A condition of the newer kinds as a phrase ("In the night window and up to 3 h after", "Within 1 h after waking up"). */
@Composable
fun conditionPhrase(c: Condition): String = when (c) {
    is Condition.NightWindow -> when {
        c.beforeMin > 0 && c.afterMin > 0 -> stringResource(R.string.rules_s_night_both, durationText(c.beforeMin), durationText(c.afterMin))
        c.beforeMin > 0 -> stringResource(R.string.rules_s_night_before, durationText(c.beforeMin))
        c.afterMin > 0 -> stringResource(R.string.rules_s_night_after, durationText(c.afterMin))
        else -> stringResource(R.string.rules_s_night)
    }
    is Condition.AfterWaking -> if (c.minutes > 0) stringResource(R.string.rules_s_after_waking, durationText(c.minutes)) else stringResource(R.string.rules_s_after_waking_any)
    is Condition.StepGoal -> stringResource(R.string.rules_s_step_goal)
    is Condition.NightRead -> stringResource(R.string.rules_s_night_read)
    is Condition.HeartRateHigh -> if (c.recentMin > 0) stringResource(R.string.rules_s_hr_high_recent, c.high, c.back, durationText(c.recentMin))
        else stringResource(R.string.rules_s_hr_high, c.high, c.back)
    is Condition.NearTidePort -> stringResource(R.string.rules_s_tide_port)
    is Condition.SleepLeft -> stringResource(R.string.rules_s_sleep_left, durationText(c.minutes))
    is Condition.Dark -> when {
        c.offsetMin > 0 -> stringResource(R.string.rules_s_dark_after, durationText(c.offsetMin))
        c.offsetMin < 0 -> stringResource(R.string.rules_s_dark_before, durationText(-c.offsetMin))
        else -> stringResource(R.string.when_s_dark)
    }
    else -> ""
}

/** "45 min", "1 h", "1 h 30 min". */
@Composable
fun durationText(minutes: Int): String = when {
    minutes < 60 -> stringResource(R.string.when_v_minutes, minutes)
    minutes % 60 == 0 -> stringResource(R.string.rules_v_hours, minutes / 60)
    else -> stringResource(R.string.rules_v_hours_minutes, minutes / 60, minutes % 60)
}

/**
 * A fact as words: a family's with its value ("Rain within 30 min", "Pollen high: birch"), else the fact's name; one the
 * app no longer has says so.
 */
@Composable
fun factPhrase(key: String, row: FactRow?): String {
    // A plugin that is off keeps its manifest's label; only a condition nothing declares says it is gone, never its key.
    val fam = FactFamily.of(key)?.first ?: return row?.name?.takeIf { it != key }
        ?: io.github.excusemi.pulsesquared.providers.core.FactUse.label(key)
        ?: if (io.github.excusemi.pulsesquared.providers.core.FactUse.missing(key)) stringResource(R.string.when_f_gone) else key
    val v = optionLabel(key, row)
    return stringResource(when (fam) {
        FactFamily.RAIN -> R.string.when_f_rain
        FactFamily.COLD -> R.string.when_f_cold
        FactFamily.POLLEN -> R.string.when_f_pollen
        FactFamily.CALENDAR -> R.string.when_f_calendar
    }, v)
}

/** "Rain within" to "rain within"; a name that starts with two capitals ("HA door") stays. */
fun lowerFirst(s: String): String {
    // "GPS", and a name of several capitalised words ("Do Not Disturb on"), stay as they are.
    if (s.length > 1 && s[1].isUpperCase()) return s
    val words = s.split(' ')
    if (words.size > 1 && words[1].firstOrNull()?.isUpperCase() == true) return s
    return s.replaceFirstChar { it.lowercase() }
}

/** A built-in condition's name in the picker ("Between two times", "Asleep", "At a place"). */
fun kindTitle(k: ConditionKind): Int = when (k) {
    ConditionKind.TIME -> R.string.when_e_time
    ConditionKind.DAYS -> R.string.when_e_days
    ConditionKind.FREE_DAY -> R.string.when_e_free_day
    ConditionKind.ASLEEP -> R.string.when_e_asleep
    ConditionKind.DRIVING -> R.string.when_e_driving
    ConditionKind.DND -> R.string.when_e_dnd
    ConditionKind.DARK -> R.string.when_e_dark
    ConditionKind.IN_AREA, ConditionKind.AWAY -> R.string.when_e_place
    ConditionKind.PROVIDER_FACT -> R.string.when_k_fact
    ConditionKind.NIGHT_WINDOW -> R.string.rules_e_night
    ConditionKind.AFTER_WAKING -> R.string.rules_e_after_waking
    ConditionKind.STEP_GOAL -> R.string.rules_e_step_goal
    ConditionKind.NIGHT_READ -> R.string.rules_e_night_read
    ConditionKind.HEART_RATE_HIGH -> R.string.rules_e_hr_high
    ConditionKind.TIDE_PORT -> R.string.rules_e_tide_port
    ConditionKind.SLEEP_LEFT -> R.string.rules_e_sleep_left
}

@Composable
fun familyName(f: FactFamily): String = stringResource(when (f) {
    FactFamily.RAIN -> R.string.when_e_rain
    FactFamily.COLD -> R.string.when_e_cold
    FactFamily.POLLEN -> R.string.when_e_pollen
    FactFamily.CALENDAR -> R.string.when_e_calendar
})

/** A family's value: "30 min", "5 °C", "birch", "any kind", a calendar's name. */
@Composable
fun optionLabel(key: String, row: FactRow?): String {
    val (fam, v) = FactFamily.of(key) ?: return row?.name ?: key
    return when (fam) {
        FactFamily.RAIN -> v.toIntOrNull()?.let { stringResource(R.string.when_v_minutes, it) } ?: v
        FactFamily.COLD -> v.toIntOrNull()?.let { io.github.excusemi.pulsesquared.battery.TemperatureUnits.text(it, io.github.excusemi.pulsesquared.utils.AppTemperature.fahrenheitNow()) } ?: v
        FactFamily.POLLEN -> if (v == FactFamily.ANY) stringResource(R.string.when_v_pollen_any)
            // The plugin names it "Pollen high: birch": the kind is what follows the colon.
            else row?.name?.substringAfterLast(": ", "")?.takeIf { it.isNotBlank() } ?: v
        FactFamily.CALENDAR -> {
            // The fact's name is "In an event of <calendar>": the calendar's name is what the template leaves.
            val name = row?.name ?: return v
            val parts = stringResource(R.string.calrem_fact_in_event, "\u0000").split('\u0000')
            listOf(parts, listOf("In an event of ", "")).firstNotNullOfOrNull { p ->
                val pre = p.getOrElse(0) { "" }
                val post = p.getOrElse(1) { "" }
                name.takeIf { it.startsWith(pre) && it.endsWith(post) && it.length > pre.length + post.length }?.substring(pre.length, name.length - post.length)
            } ?: name
        }
    }
}

@Composable
private fun placeLabel(c: Condition, places: List<Place>): String = when (c) {
    is Condition.Away -> stringResource(R.string.when_v_no_place)
    is Condition.InArea -> if (c.id == PhonePlaces.HOME_ID) stringResource(R.string.when_v_home) else places.firstOrNull { it.id == c.id }?.name ?: stringResource(R.string.when_v_a_place)
    else -> ""
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddConditionSheet(ui: WhenUi, rule: Rule, presets: Boolean, onDismiss: () -> Unit, onPreset: (String) -> Unit, onPick: (Condition) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ConditionPicker(ui, rule, presets = presets, onPreset = onPreset, onPick = onPick)
    }
}

/**
 * "Add a condition": a search field, then the groups (Common: the presets, which replace the conditions; Time and
 * days, You and the phone, Place, Calendar, Weather, each provider). A long group starts closed with its count; a
 * search shows every match. An entry that needs a Phone events source that is off says so.
 */
@Composable
fun ConditionPicker(ui: WhenUi, rule: Rule, initialQuery: String = "", presets: Boolean = true, onPreset: (String) -> Unit = {}, onPick: (Condition) -> Unit = {}) {
    // "Always" is not offered: a condition goes by its cross.
    val entries = WhenPicker.entries(ui.allowed ?: ui.feature.allowed, if (presets) WhenPresets.of(ui.feature).filter { it.id != WhenPresets.ALWAYS } else emptyList(), ui.facts, rule)
    val items = entries.map { e ->
        val need = WhenPicker.source(e.kind)?.takeIf { it in ui.sourcesOff }
        PickItem(e.id, entryName(e), entryLine(e, ui), WhenPicker.groupId(e), groupName(e), adds = e.preset == null,
            below = need?.let { n -> { NeedLine(n, ui) } })
    }
    val byId = entries.associateBy { it.id }
    // The Pulse Squared plugins not installed that add conditions, each its own group, with Get.
    val getter = io.github.excusemi.pulsesquared.plugins.discover.rememberGetter()
    val plugins = io.github.excusemi.pulsesquared.providers.ui.discoverItems(io.github.excusemi.pulsesquared.plugins.discover.DiscoverRole.CONDITIONS, getter)
    PickerList(stringResource(R.string.when_add), items + plugins, { item ->
        io.github.excusemi.pulsesquared.plugins.discover.Discover.pluginOf(item.id)?.let { getter.get(it); return@PickerList }
        val e = byId.getValue(item.id)

        if (e.preset != null) onPreset(e.preset) else WhenPicker.make(e, ui.places)?.let(onPick)
    }, PickerTags("when"), initialQuery, stringResource(R.string.when_search), stringResource(R.string.when_search_none))
}

/** The conditions [ui] allows as rows under one heading ([group], [groupName]), for a new routine's "When?"; each with what it adds. */
@Composable
fun conditionItems(ui: WhenUi, group: String, groupName: String): List<Pair<PickItem, PickEntry>> =
    WhenPicker.entries(ui.allowed ?: ui.feature.allowed, emptyList(), ui.facts, Rule(emptyList())).map { e ->
        PickItem(group + e.id, entryName(e), entryLine(e, ui), group, groupName) to e
    }

@Composable
private fun entryName(e: PickEntry): String = when {
    e.preset != null -> stringResource(presetTitle(e.preset))
    e.family != null -> familyName(e.family)
    e.kind != null -> stringResource(kindTitle(e.kind))
    else -> e.fact?.name ?: e.id
}

@Composable
private fun groupName(e: PickEntry): String = when (e.group) {
    PickGroup.COMMON -> stringResource(R.string.when_g_common)
    PickGroup.TIME -> stringResource(R.string.when_g_time)
    PickGroup.YOU -> stringResource(R.string.when_g_you)
    PickGroup.PLACE -> stringResource(R.string.when_g_place)
    PickGroup.CALENDAR -> stringResource(R.string.when_g_calendar)
    PickGroup.WEATHER -> stringResource(R.string.when_g_weather)
    PickGroup.OTHER -> e.provider.orEmpty()
}

/** The line under an entry: a preset's conditions, a family's values ("15 min, 30 min, 60 min"), the places, or nothing. */
@Composable
private fun entryLine(e: PickEntry, ui: WhenUi): String? = when {
    e.preset != null -> WhenPresets.of(ui.feature).firstOrNull { it.id == e.preset }?.rule?.conditions.orEmpty().let { cs ->
        if (cs.isEmpty()) stringResource(R.string.when_always_line)
        else cs.map { conditionText(it, met = true, ui.places, ui.facts) }.joinToString(", ").replaceFirstChar { it.uppercase() }
    }
    e.family != null -> e.facts.map { optionLabel(it.key, it) }.joinToString(", ")
    e.kind == ConditionKind.IN_AREA -> if (ui.places.isEmpty()) stringResource(R.string.when_v_no_places)
        else WhenPicker.placeChoices(ui.places).filterIsInstance<Condition.InArea>().map { placeLabel(it, ui.places) }.joinToString(", ")
    else -> null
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
const val NEED_TAG = "when-need:"
const val ADD_TAG = "when-add"
const val ADD_OR_TAG = "when-add-or"
const val OTHERWISE_TAG = "when-otherwise"
const val OR_LABEL_TAG = "when-or:"
const val PICKER_TAG = "when-picker"
const val SEARCH_TAG = "when-search"
const val GROUP_TAG = "when-group:"
const val PICK_TAG = "when-pick:"
