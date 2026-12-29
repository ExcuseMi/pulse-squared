package io.github.excusemi.pulsesquared.ui.settings

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.notifications.HolidaySync
import io.github.excusemi.pulsesquared.notifications.HolidayText
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.ui.alarms.movedText
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.wakeup.NextWakeChange
import java.time.LocalDate

/** The words under "Holiday" and in the Device line: on until a day, until turned off, or still to come. */
@Composable
fun holidayWords(h: Holiday?, today: LocalDate): String {
    val locale = LocalConfiguration.current.locales[0] ?: java.util.Locale.getDefault()
    fun day(d: LocalDate) = HolidayText.day(d, locale)
    return when {
        h == null -> stringResource(R.string.holiday_off_sub)
        h.from.isAfter(today) -> h.until?.let { stringResource(R.string.holiday_sub_from, day(h.from), day(it)) } ?: stringResource(R.string.holiday_sub_from_open, day(h.from))
        else -> h.until?.let { stringResource(R.string.holiday_sub_until, day(it)) } ?: stringResource(R.string.holiday_sub_open)
    }
}

/** "Holiday until Sun 30 Nov" for the Routines tab. */
@Composable
fun holidayLine(h: Holiday): String {
    val locale = LocalConfiguration.current.locales[0] ?: java.util.Locale.getDefault()
    return h.until?.let { stringResource(R.string.holiday_line_until, HolidayText.day(it, locale)) } ?: stringResource(R.string.holiday_line_open)
}

/**
 * Holiday: a switch, then the first and last day (both inside) or "Until I turn it off". Work apps and work calendars are
 * quiet while it is on. One for the phone; on the "Weekends and holidays" page ([FreeDaysScreen]).
 */
@Composable
fun HolidayCard(onChanged: () -> Unit = {}) {
    val context = LocalContext.current
    val settings = remember { AppStores.holiday(context) }
    val shownToday = LocalDate.now()
    var holiday by remember { mutableStateOf(settings.current(shownToday)) }
    // What the change did to the next wake-ups ("Opstaan: next wake-up is now Fri 08:00 (was 10:00)"), under the card.
    var notice by remember { mutableStateOf<String?>(null) }
    // Ending a holiday that still holds a wake-up today: now, or after today.
    var ending by remember { mutableStateOf<List<NextWakeChange.AlarmMove>>(emptyList()) }
    val is24 = io.github.excusemi.pulsesquared.i18n.hour24()
    // Each change reads the clock when it is made (a page left open past midnight), once for the store and the plan.
    fun change(set: (LocalDate) -> Holiday?, afterToday: Boolean = false) {
        val now = java.time.ZonedDateTime.now()
        val moves = holidayChange(context, now) {
            val h = set(now.toLocalDate())
            if (h == null) settings.clear() else settings.set(h, now.toLocalDate())
        }
        holiday = settings.current(now.toLocalDate())
        AppLog.log(LogSource.App, HolidayLog.line(holiday))
        HolidaySync.run(context)
        // The wake-up alarms follow the holiday: the phone and the watch are planned again.
        runCatching { io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.replan(context, now, why = "the holiday changed") }
        notice = movedText(context, moves, is24) ?: if (afterToday) context.getString(R.string.holiday_ends_after_today) else null
        onChanged()
    }
    HolidayCardContent(holiday, shownToday, notice, again = settings::again) { h ->
        val on = holiday
        val now = java.time.ZonedDateTime.now()
        // Turned off while it holds a wake-up still to come today: ask whether today still counts.
        if (h == null && on != null && on.isOn(now.toLocalDate())) {
            val moves = runCatching {
                NextWakeChange.endingToday(now, io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.plan(context, now))
            }.getOrDefault(emptyList())
            if (moves.isNotEmpty()) { ending = moves; return@HolidayCardContent }
        }
        change({ h })
    }
    if (ending.isNotEmpty()) {
        fun t(z: java.time.ZonedDateTime) = io.github.excusemi.pulsesquared.i18n.ClockText.time(z.hour, z.minute, is24)
        fun line(pick: (NextWakeChange.AlarmMove) -> java.time.ZonedDateTime?): String = ending.joinToString(", ") { m ->
            val name = io.github.excusemi.pulsesquared.ui.alarms.alarmName(context, m.alarm, is24)
            pick(m)?.takeIf { it.toLocalDate() == LocalDate.now() }?.let { context.getString(R.string.holiday_end_line_at, name, t(it)) }
                ?: context.getString(R.string.holiday_end_line_none, name)
        }
        val options = listOf(stringResource(R.string.holiday_end_now), stringResource(R.string.holiday_end_after_today))
        // A last day of today keeps today a holiday (what the stored last day already means); Cancel changes nothing.
        io.github.excusemi.pulsesquared.ui.design.ChoiceDialog(stringResource(R.string.holiday_end_title), options, -1, { i ->
            ending = emptyList()
            if (i == 0) change({ null }) else change({ today -> holiday?.copy(until = today) }, afterToday = true)
        }, { ending = emptyList() }, lines = listOf(line { it.now }, line { it.was }))
    }
}

/**
 * A holiday change by hand ([write] stores it) and what it does to each alarm's next wake-up: the plan read before it
 * and the days read after it, at the one [now], as the scheduler counts them.
 */
internal fun holidayChange(context: android.content.Context, now: java.time.ZonedDateTime, write: () -> Unit): List<NextWakeChange.AlarmMove> {
    // The change is stored whatever the reading does: a plan that cannot be read only leaves out the words.
    val before = runCatching { io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.plan(context, now) }
        .onFailure { timber.log.Timber.w(it, "Holiday: the wake-up plan could not be read before the change") }.getOrNull()
    write()
    return before?.let { b ->
        runCatching { NextWakeChange.byFree(now, b, io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner.freeNow(context, now.toLocalDate())) }.getOrNull()
    }.orEmpty()
}

/** The log line of a holiday change by hand: turned off, or its dates. Pure. */
object HolidayLog {
    fun line(h: Holiday?): String = when {
        h == null -> "Holiday turned off by hand"
        h.until == null -> "Holiday set by hand: from ${h.from}, until turned off"
        else -> "Holiday set by hand: from ${h.from} to ${h.until}"
    }
}

@Composable
fun HolidayCardContent(
    holiday: Holiday?, today: LocalDate, notice: String? = null,
    again: (LocalDate) -> Holiday = { Holiday(it, it.plusDays(6)) },
    onChange: (Holiday?) -> Unit,
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0] ?: java.util.Locale.getDefault()
    fun day(d: LocalDate) = HolidayText.day(d, locale)
    fun pick(from: LocalDate, min: LocalDate? = null, set: (LocalDate) -> Unit) =
        android.app.DatePickerDialog(context, { _, y, m, d -> set(LocalDate.of(y, m + 1, d)) }, from.year, from.monthValue - 1, from.dayOfMonth).apply {
            min?.let { datePicker.minDate = it.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }
        }.show()
    GroupCard(note = notice, rows = buildList {
        add {
            SettingSwitchRow(RowText(stringResource(R.string.holiday_title), holidayWords(holiday, today)), holiday != null) { on ->
                onChange(if (on) again(today) else null)
            }
        }
        if (holiday != null) {
            add {
                SwListRow(stringResource(R.string.holiday_first_day), modifier = Modifier.testTag("holiday-first"),
                    onClick = { pick(holiday.from) { d -> onChange(HolidayPick.first(holiday, d)) } },
                    trailing = { Text(day(holiday.from)) })
            }
            if (holiday.until != null) add {
                SwListRow(stringResource(R.string.holiday_last_day), modifier = Modifier.testTag("holiday-last"),
                    onClick = { pick(holiday.until, min = today) { d -> onChange(HolidayPick.last(holiday, d)) } }, trailing = { Text(day(holiday.until)) })
            }
            add {
                SettingSwitchRow(RowText(stringResource(R.string.holiday_open)), holiday.until == null) { open ->
                    onChange(holiday.copy(until = if (open) null else maxOf(today, holiday.from).plusDays(6)))
                }
            }
        }
    })
}

/** The holiday after a day picked. Pure. */
object HolidayPick {
    /** A new first day: a last day before it moves along to it. */
    fun first(h: Holiday, d: LocalDate): Holiday = h.copy(from = d, until = h.until?.let { u -> if (u.isBefore(d)) d else u })

    /**
     * A new last day: one before the first day moves the first day back to it (20 to 26 Dec, last day 18 Dec picked first
     * on the way to 15 to 18: the holiday stays, 18 to 18), never an end before the start that would delete the holiday.
     */
    fun last(h: Holiday, d: LocalDate): Holiday = h.copy(from = if (d.isBefore(h.from)) d else h.from, until = d)
}
