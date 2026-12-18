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
import io.github.excusemi.pulsesquared.watch.AppStores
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

/** "Holiday until Sun 30 Nov" for the Device tab. */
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
    val today = LocalDate.now()
    var holiday by remember { mutableStateOf(settings.current(today)) }
    HolidayCardContent(holiday, today) { h ->
        if (h == null) settings.clear() else settings.set(h, today)
        holiday = settings.current(today)
        HolidaySync.run(context)
        // The wake-up alarms follow the holiday: the phone and the watch are planned again.
        runCatching { io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.replan(context, why = "the holiday changed") }
        onChanged()
    }
}

@Composable
fun HolidayCardContent(holiday: Holiday?, today: LocalDate, onChange: (Holiday?) -> Unit) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0] ?: java.util.Locale.getDefault()
    fun day(d: LocalDate) = HolidayText.day(d, locale)
    fun pick(from: LocalDate, min: LocalDate? = null, set: (LocalDate) -> Unit) =
        android.app.DatePickerDialog(context, { _, y, m, d -> set(LocalDate.of(y, m + 1, d)) }, from.year, from.monthValue - 1, from.dayOfMonth).apply {
            min?.let { datePicker.minDate = it.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }
        }.show()
    GroupCard(rows = buildList {
        add {
            SettingSwitchRow(RowText(stringResource(R.string.holiday_title), holidayWords(holiday, today)), holiday != null) { on ->
                onChange(if (on) Holiday(today, today.plusDays(6)) else null)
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
