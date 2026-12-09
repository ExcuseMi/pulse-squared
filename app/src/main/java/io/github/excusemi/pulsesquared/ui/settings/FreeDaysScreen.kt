package io.github.excusemi.pulsesquared.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BeachAccess
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.notifications.HolidayText
import io.github.excusemi.pulsesquared.notifications.WeekendWindow
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SettingChoiceRow
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle

/** "Fri 18:00 to Mon 07:00" in the phone's clock. */
@Composable
fun weekendWords(w: WeekendWindow, is24h: Boolean): String {
    val locale = LocalConfiguration.current.locales[0] ?: java.util.Locale.getDefault()
    fun day(d: DayOfWeek) = d.getDisplayName(TextStyle.SHORT, locale).replace(".", "")
    fun time(minute: Int) = ClockText.time(minute / 60, minute % 60, is24h, locale)
    return stringResource(R.string.freedays_window, day(w.startDay), time(w.startMinute), day(w.endDay), time(w.endMinute))
}

/** "Holiday until Mon 30 Nov", "Holiday from Sat 28 Nov until Mon 30 Nov"; null for none. */
@Composable
fun holidayStatus(h: Holiday?, today: LocalDate): String? {
    val locale = LocalConfiguration.current.locales[0] ?: java.util.Locale.getDefault()
    return when {
        h == null -> null
        !h.from.isAfter(today) -> holidayLine(h)
        else -> h.until?.let { stringResource(R.string.holiday_line_from, HolidayText.day(h.from, locale), HolidayText.day(it, locale)) }
            ?: stringResource(R.string.holiday_line_from_open, HolidayText.day(h.from, locale))
    }
}

/** The one line under every "Weekends and holidays" link: the weekend, and the holiday when one is set. */
@Composable
fun freeDaysLine(weekend: WeekendWindow, is24h: Boolean, holiday: Holiday?, today: LocalDate): String =
    listOfNotNull(stringResource(R.string.freedays_weekend_line, weekendWords(weekend, is24h)), holidayStatus(holiday, today)).joinToString("\n")

/** The link to the page, the same row on Settings, "Apps that notify the watch" and Alarms. */
@Composable
fun FreeDaysRow(weekend: WeekendWindow, is24h: Boolean, holiday: Holiday?, today: LocalDate, onClick: () -> Unit) {
    SwListRow(stringResource(R.string.freedays_title), subtitle = freeDaysLine(weekend, is24h, holiday, today),
        icon = Icons.Filled.BeachAccess, onClick = onClick, modifier = Modifier.testTag("free-days"))
}

/** What the live rows read: the weekend of the connected (or last) watch and the phone's holiday. */
class FreeDaysNow(val weekend: WeekendWindow, val holiday: Holiday?, val today: LocalDate, val is24h: Boolean)

/** Read again each time the page comes back (the weekend and the holiday are changed on their own page). */
@Composable
fun freeDaysNow(): FreeDaysNow {
    val context = LocalContext.current
    var resumed by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        resumed++
        onPauseOrDispose { }
    }
    return remember(resumed) {
        val today = LocalDate.now()
        FreeDaysNow(
            runCatching { AppStores.phoneNotifications(context).weekend(CurrentWatch.keyOrLast(context)) }.getOrDefault(WeekendWindow()),
            runCatching { AppStores.holiday(context).current(today) }.getOrNull(), today, io.github.excusemi.pulsesquared.utils.AppClock.hour24(context),
        )
    }
}

/** The live link row. */
@Composable
fun FreeDaysLink(onClick: () -> Unit) {
    val now = freeDaysNow()
    FreeDaysRow(now.weekend, now.is24h, now.holiday, now.today, onClick)
}

/** What "Weekends and holidays" shows. [workApps]: how many apps are work apps. [alarms]: how many wake-up alarms follow free days. */
data class FreeDaysUi(
    val weekend: WeekendWindow = WeekendWindow(),
    val is24h: Boolean = true,
    val holiday: Holiday? = null,
    val today: LocalDate = LocalDate.now(),
    val workApps: Int = 0,
    val alarms: Int = 0,
)

class FreeDaysLinks(val workApps: () -> Unit = {}, val workCalendars: () -> Unit = {}, val smartAlarm: () -> Unit = {})

/**
 * Weekends and holidays in one place: the weekend (of the watch), the holiday (of the phone), and what follows them:
 * work apps, work calendars and the smart alarm, each a link to where it is set.
 */
@Composable
fun FreeDaysScreen(onBack: () -> Unit, links: FreeDaysLinks = FreeDaysLinks()) {
    val context = LocalContext.current
    val watch = remember { CurrentWatch.keyOrLast(context) }
    val settings = remember { AppStores.phoneNotifications(context) }
    var weekend by remember { mutableStateOf(settings.weekend(watch)) }
    // The holiday card changes the next wake-up: the smart alarm line is read again after it.
    var changed by remember { mutableIntStateOf(0) }
    val today = LocalDate.now()
    val holiday = remember(changed) { AppStores.holiday(context).current(today) }
    val alarms = remember(changed, weekend) { runCatching { io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.alarms(context).size }.getOrDefault(0) }
    val workApps = remember { runCatching { settings.work(watch).size }.getOrDefault(0) }
    FreeDaysContent(
        FreeDaysUi(weekend, io.github.excusemi.pulsesquared.utils.AppClock.hour24(context), holiday, today, workApps, alarms),
        onBack = onBack,
        // Off the main thread: the store waits for its disk write, the planning reads the calendars.
        onWeekend = { w ->
            weekend = w
            io.github.excusemi.pulsesquared.utils.StoreWrites.launch("weekend") {
                settings.setWeekend(watch, w)
                weekend = settings.weekend(watch)
                io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime.replan(context.applicationContext)
            }
        },
        links = links,
        holidayCard = { HolidayCard(onChanged = { changed++ }) },
    )
}

@Composable
fun FreeDaysContent(
    ui: FreeDaysUi,
    onBack: () -> Unit = {},
    onWeekend: (WeekendWindow) -> Unit = {},
    links: FreeDaysLinks = FreeDaysLinks(),
    /** The live Holiday card; null shows [FreeDaysUi.holiday] (previews and tests). */
    holidayCard: (@Composable () -> Unit)? = null,
) {
    SwScreen(stringResource(R.string.freedays_title), onBack = onBack) {
        SectionLabel(stringResource(R.string.freedays_weekend))
        WeekendCard(ui.weekend, ui.is24h, onWeekend)
        SectionLabel(stringResource(R.string.holiday_title))
        if (holidayCard != null) holidayCard() else HolidayCardContent(ui.holiday, ui.today) {}
        SectionLabel(stringResource(R.string.freedays_follows))
        GroupCard(rows = buildList {
            add {
                SwListRow(stringResource(R.string.freedays_work_apps),
                    subtitle = if (ui.workApps == 0) stringResource(R.string.freedays_work_apps_none) else pluralStringResource(R.plurals.freedays_work_apps_n, ui.workApps, ui.workApps),
                    icon = Icons.Filled.Notifications, onClick = links.workApps, modifier = Modifier.testTag("free-work-apps"))
            }
            add {
                SwListRow(stringResource(R.string.freedays_work_calendars), subtitle = stringResource(R.string.freedays_work_calendars_sub),
                    icon = Icons.Filled.CalendarMonth, onClick = links.workCalendars, modifier = Modifier.testTag("free-work-calendars"))
            }
            add {
                SwListRow(stringResource(R.string.wakealarm_title),
                    subtitle = if (ui.alarms == 0) stringResource(R.string.freedays_smart_sub) else pluralStringResource(R.plurals.freedays_alarms_n, ui.alarms, ui.alarms),
                    icon = Icons.Filled.Alarm, onClick = links.smartAlarm, modifier = Modifier.testTag("free-smart-alarm"))
            }
        })
    }
}

/** The weekend in the phone's clock; a tap opens the four values to change. */
@Composable
fun WeekendCard(weekend: WeekendWindow, is24h: Boolean, onChange: (WeekendWindow) -> Unit) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0] ?: java.util.Locale.getDefault()
    var editing by remember { mutableStateOf(false) }
    fun day(d: DayOfWeek) = d.getDisplayName(TextStyle.SHORT, locale).replace(".", "")
    fun time(minute: Int) = ClockText.time(minute / 60, minute % 60, is24h, locale)
    fun pickTime(minute: Int, set: (Int) -> Unit) =
        android.app.TimePickerDialog(context, { _, h, m -> set(h * 60 + m) }, minute / 60, minute % 60, is24h).show()
    val days = io.github.excusemi.pulsesquared.i18n.WeekDays.of(io.github.excusemi.pulsesquared.i18n.WeekDays.firstDay)
    GroupCard(note = stringResource(R.string.freedays_weekend_note), rows = buildList {
        add {
            SwListRow(weekendWords(weekend, is24h), subtitle = stringResource(R.string.freedays_tap_to_change), onClick = { editing = !editing }, modifier = Modifier.testTag("weekend"))
        }
        if (editing) {
            add { SettingChoiceRow(RowText(stringResource(R.string.settings2_pn_weekend_start_day)), days.map(::day), days.indexOf(weekend.startDay)) { onChange(weekend.copy(startDay = days[it])) } }
            add { SwListRow(stringResource(R.string.settings2_pn_weekend_start_time), onClick = { pickTime(weekend.startMinute) { onChange(weekend.copy(startMinute = it)) } }, trailing = { Text(time(weekend.startMinute)) }) }
            add { SettingChoiceRow(RowText(stringResource(R.string.settings2_pn_weekend_end_day)), days.map(::day), days.indexOf(weekend.endDay)) { onChange(weekend.copy(endDay = days[it])) } }
            add { SwListRow(stringResource(R.string.settings2_pn_weekend_end_time), onClick = { pickTime(weekend.endMinute) { onChange(weekend.copy(endMinute = it)) } }, trailing = { Text(time(weekend.endMinute)) }) }
        }
    })
}
