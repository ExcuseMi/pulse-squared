package io.github.excusemi.pulsesquared.ui.routines

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.CatalogSetting
import io.github.excusemi.pulsesquared.catalog.Control
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.lowerFirst
import io.github.excusemi.pulsesquared.conditions.ruleSummary
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.routines.SettingChoice
import io.github.excusemi.pulsesquared.routines.SettingChoices
import io.github.excusemi.pulsesquared.routines.SettingValue
import io.github.excusemi.pulsesquared.routines.SummaryWords
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.routines.WhileSummary
import io.github.excusemi.pulsesquared.ui.catalog.CatalogStrings
import io.github.excusemi.pulsesquared.ui.catalog.catalogStrings
import io.github.excusemi.pulsesquared.ui.catalog.parseTime
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.PickItem
import io.github.excusemi.pulsesquared.ui.design.PickerList
import io.github.excusemi.pulsesquared.ui.design.PickerTags
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.SettingStepperRow
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.SettingTextRow
import io.github.excusemi.pulsesquared.ui.design.SettingTimeRow
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwTextButton

/*
 * The rows of "Set watch settings" and of a While routine: each setting with the control of its settings page (switch,
 * choice, stepper, number, time), its value kept as [SettingValue]; in Otherwise one more choice, "Leave as it is".
 */

/** One setting's value as the row of its control. [leave]: Otherwise, where "Leave as it is" is one more choice. */
@Composable
fun SettingValueRow(s: CatalogSetting, raw: String, onChange: (String) -> Unit, leave: Boolean = false) {
    val t = catalogStrings()
    // Its name outside its section: a step or rule may hold two settings that are "Time" there (smart alarm, running goal).
    val title = t.eventTitle(s)
    val text = RowText(title)
    val leaveWord = stringResource(R.string.wr_leave)
    when (val c = s.control) {
        Control.Switch -> if (!leave) SettingSwitchRow(text, raw == "on") { onChange(SettingValue.encode(it)) }
        else {
            val values = listOf("on", "off", SettingValue.LEAVE)
            SettingChoiceRow(text, listOf(stringResource(R.string.rules_light_on), stringResource(R.string.rules_light_off), leaveWord),
                values.indexOf(raw).takeIf { it >= 0 } ?: 2) { onChange(values[it]) }
        }
        is Control.Choice -> {
            val values = c.values.map(SettingValue::encode) + (if (leave) listOf(SettingValue.LEAVE) else emptyList())
            val labels = c.values.map { t.option(s, it) } + (if (leave) listOf(leaveWord) else emptyList())
            // Nothing kept: in Otherwise that is "Leave as it is"; in a case "Pick a value", never a value not kept.
            val at = values.indexOfFirst { it.equals(raw.ifEmpty { if (leave) SettingValue.LEAVE else "" }, ignoreCase = true) }
            val unit = t.unit(s.unit).orEmpty()
            if (at >= 0) SettingChoiceRow(text, labels, at) { onChange(values[it]) }
            // A value kept that is none of the choices (a breathing length of 1 min): shown with why; a pick replaces it.
            else if (raw.isNotEmpty() && raw != SettingValue.LEAVE) SettingChoiceRow(text.copy(error = io.github.excusemi.pulsesquared.ui.design.unlistedProblem(c)),
                labels, null, unlisted = if (unit.isEmpty()) raw else "$raw $unit") { onChange(values[it]) }
            else PickValueRow(text, labels) { onChange(values[it]) }
        }
        else -> {
            val left = raw == SettingValue.LEAVE
            if (!left) when (c) {
                is Control.Stepper -> SettingStepperRow(text, raw.toIntOrNull() ?: c.range.first, c.range, { onChange(it.toString()) }, c.step, t.unit(s.unit).orEmpty())
                is Control.Slider -> SettingStepperRow(text, raw.toIntOrNull() ?: c.range.first, c.range, { onChange(it.toString()) }, c.step, t.unit(s.unit).orEmpty())
                // The watch's timer: minutes and seconds on its wheels, as the Timer page sets it, never a count of seconds.
                is Control.Number if s.id == TIMER_ID -> TimerValueRow(text, raw.toIntOrNull() ?: TIMER_DEFAULT_S) { onChange(it.toString()) }
                is Control.Number -> {
                    val unit = t.unit(s.unit).orEmpty()
                    val range = stringResource(R.string.range_from_to, c.range.first, c.range.last).let { if (unit.isEmpty()) it else "$it $unit" }
                    SettingTextRow(text, raw.ifEmpty { c.range.first.toString() }, { onChange(it.trim()) }, number = true,
                        check = { x -> if (x.trim().toIntOrNull()?.let { it in c.range } == true) null else range }, unit = unit)
                }
                Control.Time -> SettingTimeRow(text, parseTime(raw) ?: (0 to 0)) { h, m -> onChange("%02d:%02d".format(java.util.Locale.ROOT, h, m)) }
                else -> SettingTextRow(text, raw, { onChange(it) })
            }
            // Off again: the value the row shows is kept, never an empty one.
            if (leave) SettingSwitchRow(RowText(stringResource(R.string.wr_leave_row, lowerFirst(title))), left) {
                onChange(if (it) SettingValue.LEAVE else SettingValue.fallback(s))
            }
        }
    }
}

/** The watch's countdown timer setting, and the start time a step without a value shows (1:00). */
private const val TIMER_ID = "countdown_timer"
private const val TIMER_DEFAULT_S = 60

/** The timer's start time as "10:00"; a tap opens its quick times and wheels (minutes and seconds), kept by OK. */
@Composable
private fun TimerValueRow(text: RowText, seconds: Int, onSet: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    io.github.excusemi.pulsesquared.ui.design.SettingRowFrame(text, onClick = { open = true }, modifier = Modifier.testTag(TIMER_ROW_TAG)) {
        io.github.excusemi.pulsesquared.ui.design.RowValue(io.github.excusemi.pulsesquared.ui.alarms.timerMinSec(seconds))
    }
    if (open) {
        var v by remember { mutableStateOf(seconds) }
        SwDialog(text.title, { open = false }, confirm = stringResource(R.string.ok), onConfirm = { open = false; onSet(v) }, dismiss = stringResource(R.string.cancel),
            confirmEnabled = v in org.avmedia.gshockapi.io.CountdownTimerCodec.RANGE) {
            // OK takes where the chips and wheels stand now, not the pick written a second after they stop; 0:00 turns OK off.
            io.github.excusemi.pulsesquared.ui.alarms.TimerControl(seconds, enabled = true, onMove = { v = it }) { v = it }
        }
    }
}

/** The row of the timer's start time in a settings step. */
const val TIMER_ROW_TAG = "routine-timer-row"

/** A choice with no value kept yet: "Pick a value", and the choices on a tap. */
@Composable
private fun PickValueRow(text: RowText, labels: List<String>, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    io.github.excusemi.pulsesquared.ui.design.SettingRowFrame(text, onClick = { open = true }) {
        io.github.excusemi.pulsesquared.ui.design.RowValue(stringResource(R.string.wr_pick_value))
    }
    if (open) PickerSheetOf(text.title, labels, { open = false; onPick(it) }, { open = false })
}

@Composable
private fun PickerSheetOf(title: String, labels: List<String>, onPick: (Int) -> Unit, onDismiss: () -> Unit) =
    io.github.excusemi.pulsesquared.ui.design.PickerSheet(title, io.github.excusemi.pulsesquared.ui.design.Picker.items(labels), { onPick(it.id.toInt()) }, onDismiss)

/** The words of a routine's one line in the app's language ([WhileSummary]): [RoutineWords] of the composition. */
@Composable
fun summaryWords(): SummaryWords {
    // Read so a language change composes again.
    androidx.compose.ui.platform.LocalConfiguration.current
    return RoutineWords(androidx.compose.ui.platform.LocalContext.current)
}

/** "Light off while asleep; on, long while dark; otherwise off". */
@Composable
fun whileSummary(r: WhileRoutine, places: List<Place> = emptyList()): String {
    // Day or night alone reads as a time of day ("on, long at night"), not "while night".
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val atNight = io.github.excusemi.pulsesquared.i18n.MidSentence.lower(stringResource(R.string.when_s_dark), locale)
    val byDay = io.github.excusemi.pulsesquared.i18n.MidSentence.lower(stringResource(R.string.when_s_not_dark), locale)
    fun sunOnly(rule: Rule): String? = (rule.groups.singleOrNull()?.singleOrNull() as? io.github.excusemi.pulsesquared.conditions.Condition.Dark)
        ?.takeIf { it.offsetMin == 0 }?.let { if (it.mode == io.github.excusemi.pulsesquared.conditions.Mode.ONLY_WHEN) atNight else byDay }
    val conds = r.cases.rules.map { it.rule }.distinct().associateWith { sunOnly(it) ?: lowerFirst(ruleSummary(it, places)) }
    val base = summaryWords()
    val w = object : SummaryWords by base {
        override fun conditions(rule: Rule): String = conds[rule] ?: ""
        override fun whileCase(values: String, conditions: String) =
            if (conditions == atNight || conditions == byDay) "$values $conditions" else base.whileCase(values, conditions)
    }
    return WhileSummary.line(r, w)
}

const val SETTINGS_PICKER = "routine-settings"
val SETTINGS_PICKER_TAGS = PickerTags(SETTINGS_PICKER)
const val SETTINGS_DONE_TAG = "routine-settings-done"

/**
 * Step A: which settings, by the Watch settings pages (one over 4 starts closed with its count, unless one of it is
 * picked), more than one picked at once. A setting
 * another routine sets says so ("Set by Watch light") and is not ticked; a tap on it offers to add a case there.
 * After the first pick, "Often set together" offers the rest of its section.
 * [onDone] null: each tick is kept as it is made (a routine that exists), so no button.
 */
@Composable
fun SettingsPickerContent(
    choices: List<SettingChoice>,
    picked: List<String>,
    owned: Map<String, String>,
    onToggle: (String) -> Unit,
    onDone: (() -> Unit)?,
    onOwned: (String) -> Unit = {},
    /** The setting looked for ([PickerList]'s showFirst). */
    showFirst: String? = null,
) {
    val t = catalogStrings()
    val items = choices.map { c ->
        val owner = owned[c.setting.id]
        val on = c.setting.id in picked && owner == null
        // More than one at once: a box per setting, ticked when picked (a setting another routine sets keeps its arrow: it asks).
        PickItem(c.setting.id, t.eventTitle(c.setting), owner?.let { stringResource(R.string.wr_owned, it) } ?: t.subtitle(c.setting),
            // By Watch settings page: a page with more than 4 starts closed with its count, unless one of it is picked.
            group = c.category.id, groupName = t.title(c.category), selected = on,
            trailing = if (owner != null) null else ({
                androidx.compose.material3.Icon(
                    if (on) androidx.compose.material.icons.Icons.Filled.CheckBox else androidx.compose.material.icons.Icons.Filled.CheckBoxOutlineBlank,
                    contentDescription = if (on) stringResource(R.string.picker_selected) else null,
                    tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }))
    }
    val often = SettingChoices.often(choices, picked).filter { it.setting.id !in owned }
    PickerList(stringResource(R.string.wr_pick_title), items, { item -> if (item.id in owned) onOwned(item.id) else onToggle(item.id) }, SETTINGS_PICKER_TAGS, header = {
        Column(verticalArrangement = Arrangement.spacedBy(io.github.excusemi.pulsesquared.ui.design.Space.row)) {
            if (often.isNotEmpty()) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.wr_often, often.joinToString(", ") { t.title(it.setting) }), style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f))
                SwTextButton(stringResource(R.string.button_add), { often.forEach { onToggle(it.setting.id) } })
            }
        }
    }, footer = onDone?.let { done -> {
        // A new routine: made with the settings ticked; the button stays in sight under the list.
        SwButton(stringResource(R.string.nr_next), done, Modifier.fillMaxWidth().testTag(SETTINGS_DONE_TAG), kind = ButtonKind.FILLED, enabled = picked.isNotEmpty())
    } }, showFirst = showFirst)
}

/**
 * [SettingsPickerContent] in a sheet; [onOwned] offers "Add a case to <routine>" for a setting another routine sets.
 * [live]: each tick goes to [onDone] at once (the last one stays: a routine sets one setting at least); else [onDone]
 * once, by the button (a new routine).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsPickerSheet(
    choices: List<SettingChoice>, initial: List<String>, owned: Map<String, String>,
    onDone: (List<String>) -> Unit, onDismiss: () -> Unit, onAddCase: ((String) -> Unit)? = null, live: Boolean = false,
    showFirst: String? = null,
) {
    var picked by remember { mutableStateOf(initial.filter { it !in owned }) }
    var asking by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        SettingsPickerContent(choices, picked, owned, { id ->
            val next = if (id in picked) picked - id else picked + id
            if (!live) picked = next
            else if (next.isNotEmpty()) { picked = next; onDone(next) }
        }, if (live) null else ({ onDone(picked) }), { asking = it }, showFirst)
    }
    asking?.let { id ->
        val name = owned[id].orEmpty()
        // Without a way to that routine from here, only said.
        SwDialog(null, { asking = null }, confirm = if (onAddCase == null) stringResource(R.string.ok) else stringResource(R.string.wr_add_case_to, name),
            onConfirm = { asking = null; onAddCase?.invoke(id) }, dismiss = if (onAddCase == null) null else stringResource(R.string.cancel)) {
            Text(stringResource(R.string.wr_owned_body, name), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
