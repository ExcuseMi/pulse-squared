package io.github.excusemi.pulsesquared.ui.alarms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.smartalarm.FreeRule
import io.github.excusemi.pulsesquared.smartalarm.Mode
import io.github.excusemi.pulsesquared.ui.design.ChoiceDialog
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.RowValue
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SettingRowFrame
import io.github.excusemi.pulsesquared.ui.design.SettingTextRow
import io.github.excusemi.pulsesquared.ui.design.SettingTimeRow
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwChip
import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.TimeDialog
import io.github.excusemi.pulsesquared.wakeup.ChoiceRow
import io.github.excusemi.pulsesquared.wakeup.FirstAppointment
import io.github.excusemi.pulsesquared.wakeup.AlsoWhenUpRow
import io.github.excusemi.pulsesquared.wakeup.AwakeCheckRow
import io.github.excusemi.pulsesquared.wakeup.HeavySleeperRow
import io.github.excusemi.pulsesquared.wakeup.OneOff
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import io.github.excusemi.pulsesquared.wakeup.WakeLevel
import io.github.excusemi.pulsesquared.wakeup.WakeUpSettings
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.TextStyle
import kotlinx.coroutines.delay

/**
 * The edit sheet of one alarm: each change of an existing alarm is kept a moment after the last one (every keep plans
 * the alarms again, so a row of taps plans once), and at once when the sheet closes. A new alarm is kept only by its
 * Save ([onAdd]); closing the sheet another way creates nothing.
 * [onDelete] gets the alarm as last kept.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WakeAlarmSheet(alarm: WakeAlarm, isNew: Boolean, ui: AlarmsUi, events: AlarmsEvents, onDelete: (WakeAlarm?) -> Unit, onClose: () -> Unit,
    onOnce: () -> Unit = {}, onAdd: (WakeAlarm) -> Unit = {}, notice: String? = null) {
    var draft by remember(alarm) { mutableStateOf(alarm) }
    // What the store holds of this alarm.
    var kept by remember(alarm) { mutableStateOf(alarm) }
    var deleted by remember(alarm) { mutableStateOf(false) }
    val save by rememberUpdatedState(events.onSave)
    fun keep() { if (!isNew && !deleted && draft != kept) { save(draft); kept = draft } }
    LaunchedEffect(draft) { if (!isNew && draft != kept) { delay(SAVE_PAUSE_MS); keep() } }
    DisposableEffect(alarm) { onDispose { keep() } }
    ModalBottomSheet(onDismissRequest = { keep(); onClose() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background) {
        // Planned again with the page's state too ([ui]): a one-off day, days off, a calendar or the time moves the next wake-up.
        val next = remember(draft, ui) { events.nextOf(draft) }
        WakeAlarmEditor(draft, isNew, ui, next, { draft = it }, events.onOpenCalendars,
            onDelete = { deleted = true; onDelete(kept); onClose() }, onOnce = { keep(); onOnce() },
            onSave = { onAdd(draft); onClose() }, onCancel = onClose, notice = notice)
    }
}

/** How long the sheet waits after a change before it keeps it. */
internal const val SAVE_PAUSE_MS = 800L
const val WAKEALARM_DELETE_TAG = "wakealarm-delete"
const val WAKEALARM_SAVE_TAG = "wakealarm-save"
const val WAKEALARM_CANCEL_TAG = "wakealarm-cancel"
const val WAKEALARM_NAME_TAG = "wakealarm-name"

/** The alarm's name: the field starts with the name itself (empty when there is none); "None" is only its placeholder and the row's value. */
@Composable
internal fun WakeAlarmNameRow(name: String, onName: (String) -> Unit) =
    SettingTextRow(RowText(stringResource(R.string.wakealarm_name)), name, { onName(it.trim()) },
        placeholder = stringResource(R.string.wakealarm_name_none), modifier = Modifier.testTag(WAKEALARM_NAME_TAG))

/**
 * The three questions of an alarm: when, free days, how it wakes you, all open; on top a sentence of what the alarm
 * does and one of its next morning. Only rarely changed rows (calendars and earliest time; already up)
 * wait in named groups, closed until tapped.
 * Stateless, for the pictures.
 */
@Composable
fun WakeAlarmEditor(
    a: WakeAlarm,
    isNew: Boolean,
    ui: AlarmsUi,
    next: ZonedDateTime?,
    onChange: (WakeAlarm) -> Unit,
    onOpenCalendars: () -> Unit = {},
    onDelete: () -> Unit = {},
    /** Opens the one-off days (Exceptions). */
    onOnce: () -> Unit = {},
    /** A new alarm: keeps it (its Save) or leaves it (Cancel). */
    onSave: () -> Unit = {},
    onCancel: () -> Unit = {},
    modifier: Modifier = Modifier,
    /** The words after the last save ("Next wake-up stays Fri 08:00; 11:00 applies from Sat"), under the days off. */
    notice: String? = null,
) {
    val is24 = hour24()
    fun time(t: LocalTime) = ClockText.time(t.hour, t.minute, is24)
    // The title row (with Save on a new alarm) stays in place; the rest scrolls under it.
    Column(modifier.fillMaxWidth()) {
    Box(Modifier.padding(horizontal = Space.gutter).padding(bottom = Space.gap)) {
        if (isNew) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.wakealarm_new), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            SwTextButton(stringResource(R.string.cancel), onCancel, Modifier.testTag(WAKEALARM_CANCEL_TAG))
            SwButton(stringResource(R.string.wakealarm_save), onSave, Modifier.testTag(WAKEALARM_SAVE_TAG), kind = ButtonKind.FILLED)
        } else Text(stringResource(R.string.wakealarm_edit), style = MaterialTheme.typography.titleMedium)
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.gutter).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(Space.gap)) {
        // First what the alarm does, from its settings; then what happens on its next morning.
        Text(summaryText(a), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag(WAKEALARM_SUMMARY_TAG))
        // In ink and full size: the one place that says when the next morning really rings.
        Text(sayText(a, next, a.heavy, ui.phoneMinutes), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("wakealarm-says"))

        SectionLabel(stringResource(R.string.wakealarm_q_when))
        val ap = a.appointment
        GroupCard(rows = buildList {
            add { WakeAlarmNameRow(a.name) { onChange(a.copy(name = it)) } }
            add {
                val modes = listOf(stringResource(R.string.wakealarm_at_time), stringResource(R.string.wakealarm_before_first))
                ChoiceRow(stringResource(R.string.wakealarm_rings), modes[if (ap == null) 0 else 1], modes, if (ap == null) 0 else 1) {
                    onChange(a.copy(appointment = if (it == 0) null else ap ?: FirstAppointment()))
                }
            }
            if (ap == null) add {
                SettingTimeRow(RowText(stringResource(R.string.wakealarm_time)), a.time.hour to a.time.minute) { h, m -> onChange(a.copy(time = LocalTime.of(h, m))) }
            } else {
                add {
                    // Any number of minutes: the quick picks, or Other.
                    val title = stringResource(R.string.wakealarm_before)
                    io.github.excusemi.pulsesquared.ui.design.SettingMinutesRow(RowText(title), io.github.excusemi.pulsesquared.conditions.durationText(ap.before)) { close ->
                        io.github.excusemi.pulsesquared.ui.design.MinutesDialog(title, listOf(ap.before),
                            io.github.excusemi.pulsesquared.ui.design.MinutesSpec(WakeAlarm.BEFORE_RANGE, max = 1, quick = WakeAlarm.BEFORE),
                            { io.github.excusemi.pulsesquared.conditions.durationText(it) }, stringResource(R.string.wakealarm_before_pick),
                            onConfirm = { list, _ -> close(); list.firstOrNull()?.let { onChange(a.copy(appointment = ap.copy(before = it))) } },
                            onDismiss = close)
                    }
                }
                add { FallbackRow(ap.fallback, a.time) { on, t -> onChange(a.copy(time = t, appointment = ap.copy(fallback = on))) } }
            }
            add { DaysRow(a.days, onPreset = { onChange(a.withPreset(it)) }) { onChange(a.copy(days = it)) } }
            // The one-off days (Exceptions on the Alarms page): opens that list, where "Add a day" starts at the coming morning.
            // A new alarm gets them once it is saved.
            if (!isNew) add {
                val first = ui.shownOneOffs.filter { it.alarmId == a.id || it.alarmId == null }.minByOrNull { it.date }
                SettingRowFrame(RowText(stringResource(R.string.wakealarm_once), stringResource(R.string.wakealarm_once_sub)), onClick = onOnce,
                    modifier = Modifier.testTag(WAKEALARM_ONCE_TAG)) {
                    RowValue(first?.let { o -> "${dateText(o.date)}: " + (o.time?.let { time(it) } ?: stringResource(R.string.wakeup_once_off)) } ?: "+", action = first == null)
                }
            }
        })
        // Which calendars and how early: set once, closed until tapped.
        if (ap != null) {
            val cal = calendarsValue(ap, ui.calendars)
            val sub = ap.earliest?.let { stringResource(R.string.wakealarm_group_calendars_sub, cal, time(it)) }
                ?: stringResource(R.string.wakealarm_group_calendars_sub_none, cal)
            ClosedGroup(stringResource(R.string.wakealarm_group_calendars), sub, WAKEALARM_GROUP_CALENDARS_TAG, listOf(
                { CalendarsRow(ap, ui.calendars, onOpenCalendars) { onChange(a.copy(appointment = ap.copy(calendars = it))) } },
                { EarliestRow(ap.earliest) { onChange(a.copy(appointment = ap.copy(earliest = it))) } },
            ))
        }

        SectionLabel(stringResource(R.string.wakealarm_q_free))
        GroupCard(rows = buildList {
            add { SmartRuleRow(stringResource(R.string.wakealarm_free_row), a.free) { onChange(a.copy(free = it)) } }
            a.holiday?.let { h -> add { HolidayRuleRow(h) { onChange(a.copy(holiday = it)) } } }
        }, note = dayOffNote(ui, a, next))
        notice?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag(WAKEALARM_NOTICE_TAG)) }

        SectionLabel(stringResource(R.string.wakealarm_q_how))
        GroupCard(rows = buildList {
            add {
                val levels = WakeLevel.entries
                ChoiceRow(stringResource(R.string.wakealarm_wakes), levelText(a.level), levels.map { levelText(it) }, levels.indexOf(a.level),
                    subtitle = when {
                        a.level == WakeLevel.WATCH -> stringResource(R.string.wakealarm_level_watch_sub)
                        ui.phoneMinutes == WakeUpSettings.NEVER -> stringResource(R.string.wakealarm_level_phone_never_sub)
                        else -> stringResource(R.string.wakealarm_level_phone_sub, ui.phoneMinutes)
                    },
                    modifier = Modifier.testTag("wakealarm-level")) { onChange(a.copy(level = levels[it])) }
            }
            add {
                val n = WakeAlarm.WINDOWS
                ChoiceRow(stringResource(R.string.wakealarm_window), minutesText(a.window), n.map { minutesText(it) }, n.indexOf(a.window),
                    subtitle = stringResource(R.string.wakealarm_window_sub)) { onChange(a.copy(window = n[it])) }
            }
            if (a.level == WakeLevel.WATCH_THEN_PHONE) add { HeavySleeperRow(a.heavy) { onChange(a.copy(heavy = it)) } }
            // Every level: right below the heavy sleeper (where it would be for the watch alone).
            add { AwakeCheckRow(a.awakeCheck) { onChange(a.copy(awakeCheck = it)) } }
        })

        // Rarely changed: whether it rings when you are already up. Closed until tapped.
        ClosedGroup(stringResource(R.string.wakealarm_group_up),
            stringResource(if (a.alsoWhenUp) R.string.wakealarm_group_up_on else R.string.wakealarm_group_up_off),
            WAKEALARM_GROUP_UP_TAG, listOf { AlsoWhenUpRow(a.alsoWhenUp) { onChange(a.copy(alsoWhenUp = it)) } })

        // Each change of an existing alarm is kept as it is made: no button to keep them, only the way to delete.
        if (!isNew) GroupCard(rows = listOf {
            SwListRow(stringResource(R.string.wakealarm_delete), icon = Icons.Filled.Delete, iconTint = MaterialTheme.colorScheme.error,
                onClick = onDelete, trailing = {}, modifier = Modifier.testTag(WAKEALARM_DELETE_TAG))
        })
    }
    }
}

/**
 * What will happen, in one or two sentences: "The watch wakes you between 06:30 and 07:00. If you sleep through it,
 * the phone rings loud at 07:05."
 */
@Composable
internal fun sayText(a: WakeAlarm, next: ZonedDateTime?, heavy: Boolean, phoneMinutes: Int = WakeUpSettings().phoneMinutes): String {
    if (!a.on) return stringResource(R.string.wakealarm_says_off)
    if (next == null) return stringResource(R.string.wakealarm_next_none)
    val is24 = hour24()
    fun t(z: ZonedDateTime) = ClockText.time(z.hour, z.minute, is24)
    val day = dayName(next.toLocalDate())
    val from = t(next.minusMinutes(a.window.toLong()))
    // "Never, only the watch": the phone does not ring loud after the watch, as for a watch-only alarm.
    if (a.level == WakeLevel.WATCH || phoneMinutes == WakeUpSettings.NEVER) return stringResource(R.string.wakealarm_says_watch, day, from, t(next))
    return stringResource(if (heavy) R.string.wakealarm_says_phone_heavy else R.string.wakealarm_says_phone,
        day, from, t(next), t(next.plusMinutes(phoneMinutes.toLong())))
}

/**
 * What the alarm does, from its settings, in one sentence: "Wakes you 45 min before your first appointment on workdays
 * (8:00 AM on a day without one), at 9:00 AM on days off."
 */
@Composable
internal fun summaryText(a: WakeAlarm): String {
    val is24 = hour24()
    fun t(h: Int, m: Int) = ClockText.time(h, m, is24)
    fun t(x: LocalTime) = t(x.hour, x.minute)
    fun t(r: FreeRule) = t(r.minutes / 60, r.minutes % 60)
    val parts = mutableListOf<String>()
    if (a.days.isEmpty()) {
        parts += if (a.free.mode == Mode.OTHER) stringResource(R.string.wakealarm_sum_free_only, t(a.free)) else stringResource(R.string.wakealarm_sum_never)
    } else {
        val days = when (a.days) {
            WakeAlarm.EVERY_DAY -> stringResource(R.string.wakealarm_sum_days_every)
            WakeAlarm.WORK_DAYS -> stringResource(R.string.wakealarm_sum_days_work)
            WakeAlarm.WEEKEND -> stringResource(R.string.wakealarm_sum_days_weekend)
            else -> stringResource(R.string.wakealarm_sum_days_list, daysText(a.days))
        }
        val ap = a.appointment
        parts += if (ap == null) stringResource(R.string.wakealarm_sum_time, t(a.time), days) else
            stringResource(R.string.wakealarm_sum_appt, io.github.excusemi.pulsesquared.conditions.durationText(ap.before), days) +
                // The limit goes with the appointment: a day without one may ring earlier.
                (ap.earliest?.let { ", " + stringResource(R.string.wakealarm_sum_earliest, t(it)) } ?: "") + " " +
                (if (ap.fallback) stringResource(R.string.wakealarm_sum_fallback_time, t(a.time)) else stringResource(R.string.wakealarm_sum_fallback_off))
        when (a.free.mode) {
            Mode.OTHER -> parts += stringResource(R.string.wakealarm_sum_free_time, t(a.free))
            Mode.OFF -> parts += stringResource(R.string.wakealarm_sum_free_off)
            else -> Unit
        }
    }
    a.holiday?.let { h ->
        when (h.mode) {
            Mode.OTHER -> parts += stringResource(R.string.wakealarm_sum_holiday_time, t(h))
            Mode.OFF -> parts += stringResource(R.string.wakealarm_sum_holiday_off)
            else -> Unit
        }
    }
    return parts.joinToString(", ") + "."
}

/**
 * A named group of rarely changed rows, closed until tapped: its name and what its rows hold now, then the rows.
 * Named by what is in it, never "Advanced" or "More".
 */
@Composable
private fun ClosedGroup(title: String, values: String, tag: String, rows: List<@Composable () -> Unit>) {
    var open by androidx.compose.runtime.saveable.rememberSaveable(tag) { mutableStateOf(false) }
    val state = stringResource(if (open) R.string.wakealarm_group_close else R.string.wakealarm_group_open)
    GroupCard(rows = listOf<@Composable () -> Unit>({
        SettingRowFrame(RowText(title, values), onClick = { open = !open },
            modifier = Modifier.testTag(tag).semantics { stateDescription = state }) {
            Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }) + if (open) rows else emptyList())
}

const val WAKEALARM_SUMMARY_TAG = "wakealarm-summary"
const val WAKEALARM_GROUP_CALENDARS_TAG = "wakealarm-group-calendars"
const val WAKEALARM_GROUP_UP_TAG = "wakealarm-group-up"
const val WAKEALARM_ONCE_TAG = "wakealarm-once"
const val WAKEALARM_NOTICE_TAG = "wakealarm-notice"

/**
 * Whether the coming morning (today until the alarm's time today, else tomorrow) is a day off: "Tomorrow is not a day
 * off. Next day off: Sat", "Today is a day off", "Holiday until Sun 21 Dec: every day is a day off".
 */
@Composable
internal fun dayOffNote(ui: AlarmsUi, a: WakeAlarm, next: ZonedDateTime?): String {
    val today = ui.now.toLocalDate()
    val todayAt = next?.takeIf { it.toLocalDate() == today }?.toLocalTime() ?: a.time
    return when (val n = io.github.excusemi.pulsesquared.wakeup.DayOffNote.of(ui.now, todayAt, ui.free)) {
        is io.github.excusemi.pulsesquared.wakeup.DayOffNote.Holiday ->
            n.until?.let { stringResource(R.string.wakealarm_dayoff_holiday_until, dateText(it)) } ?: stringResource(R.string.wakealarm_dayoff_holiday_open)
        is io.github.excusemi.pulsesquared.wakeup.DayOffNote.Off -> stringResource(if (n.today) R.string.wakealarm_dayoff_today else R.string.wakealarm_dayoff_tomorrow)
        is io.github.excusemi.pulsesquared.wakeup.DayOffNote.Work -> {
            val first = stringResource(if (n.today) R.string.wakealarm_dayoff_today_not else R.string.wakealarm_dayoff_tomorrow_not)
            // Within the week its name; later its date.
            n.next?.let { d -> first + " " + stringResource(R.string.wakealarm_dayoff_next, if (d <= today.plusDays(6)) dayName(d) else dateText(d)) } ?: first
        }
    }
}

/** The holiday apart from the weekends (kept from older settings): "As weekends" (null) ends that, or same, off, another time. */
@Composable
private fun HolidayRuleRow(rule: FreeRule, onChange: (FreeRule?) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val title = stringResource(R.string.wakealarm_holiday_row)
    val options = listOf(stringResource(R.string.wakealarm_holiday_as_free), stringResource(R.string.smartalarm_same), stringResource(R.string.smartalarm_off), stringResource(R.string.smartalarm_other))
    val shown = if (rule.mode == Mode.OTHER) ClockText.time(rule.minutes / 60, rule.minutes % 60, hour24()) else options[rule.mode.ordinal + 1]
    SettingRowFrame(RowText(title), onClick = { choosing = true }, modifier = Modifier.testTag("wakealarm-holiday")) { RowValue(shown) }
    if (choosing) ChoiceDialog(title, options, rule.mode.ordinal + 1, { i ->
        choosing = false
        when (i) {
            0 -> onChange(null)
            3 -> picking = true
            else -> onChange(rule.copy(mode = Mode.entries[i - 1]))
        }
    }, { choosing = false })
    if (picking) TimeDialog(rule.minutes / 60, rule.minutes % 60, { h, m -> picking = false; onChange(FreeRule(Mode.OTHER, h * 60 + m)) }, { picking = false })
}

@Composable
internal fun minutesText(n: Int): String = pluralStringResource(R.plurals.wakealarm_minutes, n, n)

/** The weekdays: one of the presets ([onPreset]), or chips for each day. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DaysRow(days: Set<DayOfWeek>, onPreset: (Set<DayOfWeek>) -> Unit, onChange: (Set<DayOfWeek>) -> Unit) {
    val presets = listOf(WakeAlarm.EVERY_DAY, WakeAlarm.WORK_DAYS, WakeAlarm.WEEKEND)
    var choose by remember { mutableStateOf(days !in presets) }
    val options = presets.map { daysText(it) } + stringResource(R.string.wakealarm_days_choose)
    val selected = if (choose) 3 else presets.indexOf(days)
    ChoiceRow(stringResource(R.string.wakealarm_days), if (choose) daysText(days) else options[selected], options, selected) {
        if (it == 3) choose = true else { choose = false; onPreset(presets[it]) }
    }
    if (choose) {
        val locale = LocalConfiguration.current.locales[0]
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = Space.inner).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            io.github.excusemi.pulsesquared.i18n.WeekDays.ALL.forEach { d ->
                SwChip(d.getDisplayName(TextStyle.SHORT, locale).replace(".", ""), d in days) { onChange(if (d in days) days - d else days + d) }
            }
        }
    }
}

/** "All shared", "1 calendar", or that one must be shared first. */
@Composable
private fun calendarsValue(ap: FirstAppointment, calendars: List<CalendarChoice>): String = when {
    calendars.isEmpty() -> stringResource(R.string.wakealarm_calendars_none)
    ap.calendars.isEmpty() -> stringResource(R.string.wakealarm_calendars_all)
    else -> pluralStringResource(R.plurals.wakealarm_calendars_n, ap.calendars.size, ap.calendars.size)
}

/** Which calendars the first appointment comes from: all shared ones, or the ones ticked. */
@Composable
private fun CalendarsRow(ap: FirstAppointment, calendars: List<CalendarChoice>, onOpenCalendars: () -> Unit, onChange: (Set<String>) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val value = calendarsValue(ap, calendars)
    SettingRowFrame(RowText(stringResource(R.string.wakealarm_calendars)), onClick = { if (calendars.isEmpty()) onOpenCalendars() else open = true }) { RowValue(value) }
    if (open) {
        var picked by remember { mutableStateOf(ap.calendars.ifEmpty { calendars.map { it.id }.toSet() }) }
        SwDialog(stringResource(R.string.wakealarm_calendars), { open = false }, confirm = stringResource(R.string.ok),
            onConfirm = { open = false; onChange(if (picked.size == calendars.size) emptySet() else picked) }, dismiss = stringResource(R.string.cancel)) {
            Column {
                calendars.forEach { c ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = c.id in picked, onCheckedChange = { on -> picked = if (on) picked + c.id else picked - c.id })
                        Text(c.name, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                SwListRow(stringResource(R.string.wakealarm_calendars_more), opens = true, onClick = { open = false; onOpenCalendars() })
            }
        }
    }
}

@Composable
private fun EarliestRow(earliest: LocalTime?, onChange: (LocalTime?) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val none = stringResource(R.string.wakealarm_earliest_none)
    val title = stringResource(R.string.wakealarm_earliest)
    SettingRowFrame(RowText(title), onClick = { choosing = true }) { RowValue(earliest?.let { ClockText.time(it.hour, it.minute, hour24()) } ?: none) }
    if (choosing) ChoiceDialog(title, listOf(none, stringResource(R.string.wakeup_set_time)), if (earliest == null) 0 else 1, { i ->
        choosing = false
        if (i == 0) onChange(null) else picking = true
    }, { choosing = false })
    if (picking) TimeDialog(earliest?.hour ?: 6, earliest?.minute ?: 0, { h, m -> picking = false; onChange(LocalTime.of(h, m)) }, { picking = false })
}

/** A day without an appointment: the alarm's own time, or no alarm. */
@Composable
private fun FallbackRow(on: Boolean, time: LocalTime, onChange: (Boolean, LocalTime) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val title = stringResource(R.string.wakealarm_fallback)
    val off = stringResource(R.string.wakeup_once_off)
    SettingRowFrame(RowText(title), onClick = { choosing = true }) { RowValue(if (on) ClockText.time(time.hour, time.minute, hour24()) else off) }
    if (choosing) ChoiceDialog(title, listOf(stringResource(R.string.wakeup_set_time), off), if (on) 0 else 1, { i ->
        choosing = false
        if (i == 1) onChange(false, time) else picking = true
    }, { choosing = false })
    if (picking) TimeDialog(time.hour, time.minute, { h, m -> picking = false; onChange(true, LocalTime.of(h, m)) }, { picking = false })
}

/** The one-off days of every alarm: a tap changes it, the bin removes it; "Add a day" asks the date, the alarm, and another time or no alarm. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OneOffSheet(ui: AlarmsUi, onChange: (List<OneOff>) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.background) {
        OneOffList(ui, onChange)
    }
}

/** The list of [OneOffSheet]. Stateless but for its dialogs, for the pictures. Cancelling a dialog adds nothing. */
@Composable
fun OneOffList(ui: AlarmsUi, onChange: (List<OneOff>) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var adding by remember { mutableStateOf<LocalDate?>(null) }
    // The day whose "another time or no alarm" is asked, then the one whose time is.
    var choosing by remember { mutableStateOf<OneOff?>(null) }
    var picking by remember { mutableStateOf<OneOff?>(null) }
    fun name(id: String?) = ui.alarms.firstOrNull { it.id == id }
    Column(modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(Space.gap)) {
        Text(stringResource(R.string.wakeup_once_title), style = MaterialTheme.typography.titleMedium)
        val allText = stringResource(R.string.wakealarm_all_alarms)
        val offText = stringResource(R.string.wakealarm_oneoff_alarm_off)
        val labels = ui.alarms.map { alarmLabel(it) }
        GroupCard(rows = ui.shownOneOffs.sortedBy { it.date }.map { o ->
            @Composable {
                val what = o.time?.let { ClockText.time(it.hour, it.minute, hour24()) } ?: stringResource(R.string.wakeup_once_off)
                val alarm = name(o.alarmId)
                // A day of an alarm that is off does not ring: said on its row.
                SettingRowFrame(RowText(dateText(o.date), alarm?.let { alarmLabel(it) } ?: allText, status = offText.takeIf { alarm?.on == false }), onClick = { choosing = o }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RowValue(what)
                        IconButton(onClick = { onChange(ui.oneOffs - o) }, modifier = Modifier.testTag("oneoff-remove:${o.date}")) {
                            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.wakealarm_oneoff_remove, dateText(o.date)), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        } + listOf<@Composable () -> Unit>({
            SettingRowFrame(RowText(stringResource(R.string.wakeup_once_add)), onClick = {
                // Today while a wake-up today is still to come (04:31, alarm at 08:00), else tomorrow.
                val from = io.github.excusemi.pulsesquared.wakeup.OneOffDefault.date(ui.today, ui.next.values)
                io.github.excusemi.pulsesquared.ui.design.datePickerDialog(context, from, min = ui.today) { adding = it }.show()
            }) { RowValue("+", action = true) }
        }), note = stringResource(R.string.wakealarm_oneoffs_note))
        adding?.let { d ->
            if (ui.alarms.size <= 1) { choosing = OneOff(d, ui.alarms.firstOrNull()?.id, null); adding = null }
            else ChoiceDialog(dateText(d), labels + allText, -1, { i -> choosing = OneOff(d, ui.alarms.getOrNull(i)?.id, null); adding = null }, { adding = null },
                lines = if (ui.alarms.all { it.on }) null else ui.alarms.map { if (it.on) "" else offText } + "")
        }
        fun kept(o: OneOff) = ui.oneOffs.firstOrNull { it.date == o.date && it.alarmId == o.alarmId }
        fun keep(o: OneOff) = onChange(ui.oneOffs.filterNot { it.date == o.date && it.alarmId == o.alarmId } + o)
        choosing?.let { o ->
            val now = kept(o)
            ChoiceDialog(dateText(o.date), listOf(stringResource(R.string.wakeup_once_other), stringResource(R.string.wakeup_once_off)),
                if (now == null) -1 else if (now.time != null) 0 else 1,
                { i -> choosing = null; if (i == 0) picking = o else keep(o.copy(time = null)) }, { choosing = null },
                hint = offText.takeIf { name(o.alarmId)?.on == false })
        }
        picking?.let { o ->
            val start = o.time ?: kept(o)?.time ?: name(o.alarmId)?.time ?: LocalTime.of(7, 0)
            TimeDialog(start.hour, start.minute, { h, m ->
                picking = null
                keep(o.copy(time = LocalTime.of(h, m)))
            }, { picking = null })
        }
    }
}

/** An alarm's name, or its time when it has none. */
@Composable
internal fun alarmLabel(a: WakeAlarm): String = a.name.ifBlank { null } ?: if (a.appointment != null) whenText(a) else ClockText.time(a.time.hour, a.time.minute, hour24())
