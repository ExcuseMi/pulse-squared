package io.github.excusemi.pulsesquared.conditions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.SettingTimeRow
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwChip
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import java.time.format.TextStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RowSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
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
        if (cond is Condition.Asleep) io.github.excusemi.pulsesquared.ui.design.InfoNote(stringResource(R.string.when_asleep_about))
        if (cond is Condition.FreeDay) io.github.excusemi.pulsesquared.ui.design.InfoNote(io.github.excusemi.pulsesquared.ui.settings.weekendLine(ui.weekend))
        WhenPicker.source(cond.kind)?.takeIf { it in ui.sourcesOff }?.let { Box(Modifier.padding(top = 8.dp)) { NeedLine(it, ui) } }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            SwTextButton(stringResource(R.string.when_remove), onRemove, Modifier.testTag(REMOVE_TAG), color = MaterialTheme.colorScheme.onSurface)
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
            // From equal to To is refused, and said so under the To row (the row keeps its old time).
            var same by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            rows += { SettingTimeRow(RowText(stringResource(R.string.when_t_from)), cond.startMinute / 60 to cond.startMinute % 60) { h, m ->
                same = h * 60 + m == cond.endMinute
                (h * 60 + m).takeIf { it != cond.endMinute }?.let { set(cond.copy(startMinute = it)) } } }
            rows += { SettingTimeRow(RowText(stringResource(R.string.when_t_to), error = if (same) stringResource(R.string.when_t_same) else null), cond.endMinute / 60 to cond.endMinute % 60) { h, m ->
                same = h * 60 + m == cond.startMinute
                (h * 60 + m).takeIf { it != cond.startMinute }?.let { set(cond.copy(endMinute = it)) } } }
        }
        is Condition.Days -> rows += {
            val locale = LocalConfiguration.current.locales[0]
            // Taking off the last day is refused, and said so.
            var lastDay by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.inner, vertical = 10.dp)) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    io.github.excusemi.pulsesquared.i18n.WeekDays.ALL.forEach { day ->
                        SwChip(day.getDisplayName(TextStyle.SHORT, locale).replace(".", ""), day in cond.days) {
                            val next = if (day in cond.days) cond.days - day else cond.days + day
                            lastDay = next.isEmpty()
                            if (next.isNotEmpty()) set(cond.copy(days = next))
                        }
                    }
                }
                if (lastDay) Text(stringResource(R.string.when_days_one), style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 6.dp).testTag(DAYS_ONE_TAG))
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
            rows += { MinutesRow(R.string.rules_t_before, cond.beforeMin, listOf(0, 30, 60, 90, 120, 180), anyText = stringResource(R.string.rules_v_not_before)) { set(cond.copy(beforeMin = it)) } }
            rows += { MinutesRow(R.string.rules_t_after, cond.afterMin, listOf(0, 30, 60, 120, 180, 240), anyText = stringResource(R.string.rules_v_not_after)) { set(cond.copy(afterMin = it)) } }
        }
        is Condition.AfterWaking -> rows += {
            MinutesRow(R.string.rules_t_within, cond.minutes, listOf(30, 60, 90, 120, 180, 0), anyText = stringResource(R.string.rules_v_any_time)) { set(cond.copy(minutes = it)) }
        }
        is Condition.SleepLeft -> rows += {
            MinutesRow(R.string.rules_t_less_than, cond.minutes, io.github.excusemi.pulsesquared.sleepleft.SleepLeftTrigger.CHOICES,
                sub = stringResource(R.string.rt_p_sleep_left_help)) { set(cond.copy(minutes = it)) }
        }
        is Condition.HeartRateHigh -> {
            rows += { io.github.excusemi.pulsesquared.ui.design.SettingStepperRow(RowText(stringResource(R.string.rules_t_hr_high)), cond.high, 80..200, {
                set(cond.copy(high = it, back = cond.back.coerceAtMost(it - 1))) }, 5) }
            rows += { io.github.excusemi.pulsesquared.ui.design.SettingStepperRow(RowText(stringResource(R.string.rules_t_hr_back)), cond.back, 60..(cond.high - 1).coerceAtMost(190), {
                set(cond.copy(back = it)) }, 5) }
            rows += {
                val opts = Condition.HeartRateHigh.RECENT_CHOICES.let { if (cond.recentMin in it) it else (it + cond.recentMin).sorted() }
                SettingChoiceRow(RowText(stringResource(R.string.rules_t_hr_recent), stringResource(R.string.rules_t_hr_recent_sub)),
                    opts.map { if (it == 0) stringResource(R.string.rules_v_any_age) else durationText(it) }, opts.indexOf(cond.recentMin)) { set(cond.copy(recentMin = opts[it])) }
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

/** The line "Pick at least one day" under the days. */
const val DAYS_ONE_TAG = "when-days-one"

/** A choice of durations; 0 reads [anyText] where given, else "None". */
@Composable
private fun MinutesRow(title: Int, value: Int, options: List<Int>, anyText: String? = null, sub: String? = null, set: (Int) -> Unit) {
    val opts = if (value in options) options else (options + value).sorted()
    val labels = opts.map { if (it == 0) anyText ?: stringResource(R.string.rules_v_none) else durationText(it) }
    SettingChoiceRow(RowText(stringResource(title), sub), labels, opts.indexOf(value)) { set(opts[it]) }
}

/** Day and Night as two chips, [night] the one picked; [onSet] gets the one tapped. Tags "<tag>:day", "<tag>:night". */
@Composable
fun DayNightChips(night: Boolean, tag: String, onSet: (Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(false to R.string.when_dark_day, true to R.string.when_dark_night).forEach { (n, label) ->
            Box(Modifier.testTag("$tag:" + if (n) "night" else "day")) { SwChip(stringResource(label), night == n) { if (night != n) onSet(n) } }
        }
    }
}

@Composable
internal fun AddRow(tag: String = ADD_TAG, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = Space.inner, vertical = 14.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.when_add), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** "Needs Sleep on under Phone events": a link to it where the app gives one; none for one not in this build. */
@Composable
internal fun NeedLine(s: PhoneSource, ui: WhenUi) {
    val link = LocalWhenLinks.current.phoneEvents?.takeIf { s !in ui.notInBuild }
    Text(needText(s, ui), style = MaterialTheme.typography.bodySmall,
        color = if (link != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.then(if (link != null) Modifier.clickable(onClick = link) else Modifier).testTag(NEED_TAG + s.name))
}
