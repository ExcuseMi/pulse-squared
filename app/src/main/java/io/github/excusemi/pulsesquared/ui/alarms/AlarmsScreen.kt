package io.github.excusemi.pulsesquared.ui.alarms

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BeachAccess
import androidx.compose.material.icons.filled.EventRepeat
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import io.github.excusemi.pulsesquared.smartalarm.FreeRule
import io.github.excusemi.pulsesquared.smartalarm.Mode
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.catalog.catalogStrings
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.settings.holidayStatus
import io.github.excusemi.pulsesquared.ui.settings.weekendWords
import io.github.excusemi.pulsesquared.wakeup.Morning
import io.github.excusemi.pulsesquared.wakeup.Mornings
import io.github.excusemi.pulsesquared.wakeup.NextWakeChange
import io.github.excusemi.pulsesquared.wakeup.OneOff
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import io.github.excusemi.pulsesquared.wakeup.WakeAlarmBy
import io.github.excusemi.pulsesquared.wakeup.WakeLevel
import io.github.excusemi.pulsesquared.wakeup.WakePlanner
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import kotlinx.coroutines.launch
import io.github.excusemi.pulsesquared.wakeup.WakeUpSectionHost
import io.github.excusemi.pulsesquared.wakeup.WakeUpSettings
import io.github.excusemi.pulsesquared.wakeup.WakeUpSettingsHolder
import io.github.excusemi.pulsesquared.wakeup.WakeUpStore
import io.github.excusemi.pulsesquared.wakeup.WakeWeek
import io.github.excusemi.pulsesquared.wakeup.wakeWeek
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZonedDateTime
import io.github.excusemi.pulsesquared.i18n.DateText
import java.time.format.TextStyle

/** The words after a save of alarm [alarmId] ("Next wake-up stays Fri 08:00; 11:00 applies from Sat"); [seq] tells two alike apart. */
data class SaveNotice(val alarmId: String, val text: String, val seq: Int)

/** A calendar the "first appointment" rule can read (shared with plugins on the Calendars page). */
data class CalendarChoice(val id: String, val name: String)

/** What the Alarms page shows: the wake-up alarms first, then free days and one-off days. */
data class AlarmsUi(
    val alarms: List<WakeAlarm> = emptyList(),
    /** Each alarm's next wake-up, by id. */
    val next: Map<String, ZonedDateTime> = emptyMap(),
    /** The one-off days from today on, as the planner reads them. */
    val oneOffs: List<OneOff> = emptyList(),
    val free: FreeDays = FreeDays(),
    val today: LocalDate = LocalDate.now(),
    /** The last write of the watch's alarms failed. */
    val failed: Boolean = false,
    val calendars: List<CalendarChoice> = emptyList(),
    /** The last morning ("Up at 06:52 (alarm 06:45)"), null when none. */
    val last: String? = null,
    val week: WakeWeek = WakeWeek(0, 0, null),
    /** The one-off days still to come, as the page shows them: today's only while its time has not passed. */
    val shownOneOffs: List<OneOff> = oneOffs,
    /** The record of the last mornings, newest first ([Mornings]). */
    val mornings: List<Morning> = emptyList(),
    /** Heart rate sensor's choice; null when not known. */
    val hrSensor: HrSensor.Mode? = null,
    /** Android does not allow exact alarms: the wake-up may be late (shown at the top of the page). */
    val late: Boolean = false,
    /** When the phone rings after the watch ([WakeUpSettings.phoneMinutes]), for the alarm sheet's sentences. */
    val phoneMinutes: Int = WakeUpSettings().phoneMinutes,
    /** The phone's clock when the page was read: which morning comes next (the alarm sheet's days-off note). */
    val now: java.time.LocalDateTime = today.atTime(12, 0),
)

class AlarmsEvents(
    val onSave: (WakeAlarm) -> Unit = {},
    /** A new alarm saved: its next wake-up when it now wakes you before every other alarm, else null. */
    val onAdd: (WakeAlarm) -> ZonedDateTime? = { null },
    val onDelete: (String) -> Unit = {},
    /** Undo of a delete: the alarm back at its place in the list, with its one-off days. */
    val onRestore: (WakeAlarm, Int, List<OneOff>) -> Unit = { _, _, _ -> },
    val onOneOffs: (List<OneOff>) -> Unit = {},
    val onOpenFreeDays: () -> Unit = {},
    val onOpenCalendars: () -> Unit = {},
    /** The next wake-up of an alarm being edited, for the sheet's sentence. */
    val nextOf: (WakeAlarm) -> ZonedDateTime? = { null },
    /** Opens the page of a catalog setting ("phone_hr_sensor"). */
    val onOpenSetting: (String) -> Unit = {},
    /** Opens the system page that allows exact alarms (Alarms and reminders). */
    val onAllowExact: () -> Unit = {},
)

/**
 * The Alarms page with its state: the alarms and exceptions in the phone, planned (phone and watch) on each change;
 * the alarms stored on the watch are read with the page.
 */
@Composable
fun AlarmsScreen(onBack: () -> Unit, onOpenFreeDays: () -> Unit = {}, onOpenCalendars: () -> Unit = {}, onOpenSetting: (String) -> Unit = {},
    onOpenWatchAlarms: () -> Unit = {}) {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        revision++
        runCatching { WakeUpRuntime.replan(context, why = "the Alarms page opened") }
        onPauseOrDispose { }
    }
    val holder = remember { WakeUpSettingsHolder(context) }
    // Read again each minute too: "Next" and "Last" move on while the page stays open (an alarm's time, midnight, a
    // change by a routine or Watch controls).
    val minute = io.github.excusemi.pulsesquared.ui.common.rememberNowMs() / 60_000L
    val ui = remember(revision, minute) { alarmsUi(context) }
    var notice by remember { mutableStateOf<SaveNotice?>(null) }
    var noticeSeq by remember { mutableIntStateOf(0) }
    val is24 = hour24()
    fun saved(alarms: List<WakeAlarm>) {
        WakeUpStore(context).saveAlarms(alarms, WakeAlarmBy.HAND)
        WakeUpRuntime.replan(context, why = "the wake-up alarms changed")
        revision++
    }
    AlarmsContent(ui, AlarmsEvents(
        // From the store, not the page: the sheet keeps its changes as they come, before the page has read them again.
        onSave = { a ->
            // Each save says its own: words only for this save, none left from an earlier one.
            notice = saveWakeAlarm(context, a)?.let { SaveNotice(a.id, staysText(context, it, is24), ++noticeSeq) }
            revision++
        },
        onAdd = { a ->
            val before = nextAll(context)
            saved(WakeUpStore(context).alarms().filter { it.id != a.id } + a)
            wakesFirst(before, nextAll(context), a.id)
        },
        onDelete = { id ->
            WakeUpStore(context).let { s -> s.saveOneOffs(s.oneOffs().filter { it.alarmId != id }) }
            saved(WakeUpStore(context).alarms().filter { it.id != id })
        },
        onRestore = { a, at, days ->
            val all = WakeUpStore(context).alarms().filter { it.id != a.id }
            WakeUpStore(context).let { s -> s.saveOneOffs(s.oneOffs() + days) }
            saved(all.toMutableList().also { it.add(at.coerceIn(0, it.size), a) })
        },
        onOneOffs = { list -> WakeUpStore(context).saveOneOffs(list); WakeUpRuntime.replan(context, why = "the one-off days changed"); revision++ },
        onOpenFreeDays = onOpenFreeDays, onOpenCalendars = onOpenCalendars, onOpenSetting = onOpenSetting,
        onAllowExact = { runCatching { context.startActivity(io.github.excusemi.pulsesquared.wakeup.LateAlarmNotice.settingsIntent(context).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } },
        nextOf = { a ->
            val now = ZonedDateTime.now()
            val i = runCatching { WakeUpRuntime.inputs(context, now) }.getOrNull()
            i?.let { WakePlanner.nextOf(now, listOf(a), it.oneOffs, it.free, if (a.appointment != null) WakeUpRuntime.appointments(now) else emptyList())[a.id]?.at }
        },
    ), onBack, notice = notice, phone = { WakeUpSectionHost(holder, ui.alarms.any { it.level == WakeLevel.WATCH_THEN_PHONE }, revision) },
        watch = { val managed = ui.alarms.any { it.on }; WatchAlarmsRow(managed, rememberWatchSlotsCount(managed, revision), onOpenWatchAlarms) })
}

/**
 * Saves a change of [a] in its place in the wake-up alarms and plans them again: the Alarms page and Watch controls.
 * An alarm removed meanwhile (the page or sheet still showed it) is not saved back; the caller reads the store again.
 */
fun saveWakeAlarm(context: Context, a: WakeAlarm): NextWakeChange.Stays? {
    val old = WakeUpStore(context).alarms().firstOrNull { it.id == a.id }
    if (!WakeUpStore(context).saveChanged(a, WakeAlarmBy.HAND)) {
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
            "Wake-up alarm not saved: ${io.github.excusemi.pulsesquared.wakeup.WakeAlarmLog.describe(a)} was removed meanwhile, the screen showed an old list")
        return null
    }
    WakeUpRuntime.replan(context, why = "a wake-up alarm changed")
    // A days-off time changed but the next morning is a work day: say so, so the new time is not taken for the next one.
    return old?.let {
        runCatching {
            val now = ZonedDateTime.now()
            val i = WakeUpRuntime.inputs(context, now)
            NextWakeChange.daysOffStays(now, it, a, i.oneOffs, i.free, i.appts)
        }.getOrNull()
    }
}

/** "Next wake-up stays Fri 08:00; 11:00 applies from Sat". */
internal fun staysText(context: Context, s: NextWakeChange.Stays, is24: Boolean): String {
    val locale = context.resources.configuration.locales[0]
    val next = "${dayNameOf(s.next.toLocalDate(), locale)} ${ClockText.time(s.next.hour, s.next.minute, is24)}"
    val from = dayNameOf(s.from, locale)
    return s.time?.let { context.getString(R.string.wakealarm_stays_time, next, ClockText.time(it.hour, it.minute, is24), from) }
        ?: context.getString(R.string.wakealarm_stays_off, next, from)
}

/**
 * "Opstaan: next wake-up is now Fri 08:00 (was 10:00)", one line per alarm that moved; the day of the old one only when
 * it was another day. Null when none moved.
 */
internal fun movedText(context: Context, moves: List<NextWakeChange.AlarmMove>, is24: Boolean): String? {
    val locale = context.resources.configuration.locales[0]
    fun t(z: ZonedDateTime) = ClockText.time(z.hour, z.minute, is24)
    return moves.joinToString("\n") { m ->
        val name = alarmName(context, m.alarm, is24)
        val now = m.now?.let { "${dayNameOf(it.toLocalDate(), locale)} ${t(it)}" }
        val was = m.was?.let { w -> if (m.now != null && w.toLocalDate() == m.now.toLocalDate()) t(w) else "${dayNameOf(w.toLocalDate(), locale)} ${t(w)}" }
        when {
            now == null -> context.getString(R.string.wakealarm_moved_none, name, was.orEmpty())
            was == null -> context.getString(R.string.wakealarm_moved_new, name, now)
            else -> context.getString(R.string.wakealarm_moved, name, now, was)
        }
    }.ifEmpty { null }
}

/** An alarm's name, or its time when it has none ("before the first appointment" for one by the calendar). */
internal fun alarmName(context: Context, a: WakeAlarm, is24: Boolean): String = a.name.ifBlank { null }
    ?: if (a.appointment != null) context.getString(R.string.wakealarm_appt_short) else ClockText.time(a.time.hour, a.time.minute, is24)

/** "Sat" in [locale], as [dayName]. */
internal fun dayNameOf(date: LocalDate, locale: java.util.Locale): String =
    DateText.pattern(locale, DateText.WEEKDAY).format(date).let(DateText::noDots).replaceFirstChar { it.titlecase(locale) }

/** Each alarm's next wake-up as planned now, by id. */
internal fun nextAll(context: Context): Map<String, ZonedDateTime> = runCatching {
    val now = ZonedDateTime.now()
    val i = WakeUpRuntime.inputs(context, now)
    WakePlanner.nextOf(now, i.alarms, i.oneOffs, i.free, i.appts).mapValues { it.value.at }
}.getOrDefault(emptyMap())

/**
 * The next wake-up of the alarm [id] just added, when it now comes before every other alarm's that was already planned
 * ([before]); null when it does not, or when no other alarm wakes you.
 */
internal fun wakesFirst(before: Map<String, ZonedDateTime>, after: Map<String, ZonedDateTime>, id: String): ZonedDateTime? {
    val mine = after[id] ?: return null
    val others = before.filterKeys { it != id }.values.minOrNull() ?: return null
    return mine.takeIf { it < others && after.values.all { t -> t >= mine } }
}

/** "Tomorrow you wake at 07:00 by Opstaan": which alarm now wakes you first. */
internal fun wakesFirstText(context: Context, at: ZonedDateTime, a: WakeAlarm, today: LocalDate, is24: Boolean): String {
    val time = ClockText.time(at.hour, at.minute, is24)
    val name = a.name.ifBlank { context.getString(R.string.wakealarm_first_unnamed) }
    return when (at.toLocalDate()) {
        today -> context.getString(R.string.wakealarm_first_today, time, name)
        today.plusDays(1) -> context.getString(R.string.wakealarm_first_tomorrow, time, name)
        else -> {
            val locale = context.resources.configuration.locales[0]
            val day = DateText.pattern(locale, DateText.WEEKDAY).format(at.toLocalDate()).let(DateText::noDots).replaceFirstChar { it.titlecase(locale) }
            context.getString(R.string.wakealarm_first_day, day, time, name)
        }
    }
}

private fun alarmsUi(context: Context): AlarmsUi {
    val now = ZonedDateTime.now()
    // Guarded as nextOf and nextAll are: a calendar that cannot be read leaves out the appointments, not the page.
    val i = runCatching { WakeUpRuntime.inputs(context, now) }.getOrElse {
        timber.log.Timber.w(it, "Alarms page: the wake-up inputs could not be read whole")
        WakeUpRuntime.Inputs(WakeUpRuntime.alarms(context), WakeUpStore(context).oneOffs(now.toLocalDate()), SmartAlarmRunner.freeNow(context, now.toLocalDate()), emptyList())
    }
    val history = WakeUpStore(context).history()
    val calendars = runCatching { JsRuntimePlugin.appCalendars?.calendars() }.getOrNull().orEmpty()
        .map { CalendarChoice(it.id, it.name) }
    return AlarmsUi(i.alarms, runCatching { WakePlanner.nextOf(now, i.alarms, i.oneOffs, i.free, i.appts).mapValues { it.value.at } }.getOrDefault(emptyMap()), i.oneOffs, i.free, now.toLocalDate(),
        SmartAlarmRunner.state(context).failed, calendars,
        history.lastOrNull()?.let { WakeUpRuntime.recordLine(context, it) }, wakeWeek(history, now),
        WakePlanner.shown(i.oneOffs, now.toLocalDateTime()),
        Mornings.shown(WakeUpStore(context).mornings(now.toInstant()), now.toInstant()),
        HrSensor.mode.value,
        late = i.alarms.any { it.on } && !WakeUpRuntime.canSchedule(context),
        phoneMinutes = WakeUpStore(context).load().phoneMinutes, now = now.toLocalDateTime())
}

/**
 * The page: the wake-up alarms (a tap edits one), right under them the row to the alarms stored on the watch
 * ([watch]), their history, one-off days and days off, and the phone part.
 */
@Composable
fun AlarmsContent(ui: AlarmsUi, events: AlarmsEvents = AlarmsEvents(), onBack: () -> Unit = {},
    /** The words after the last save: in the alarm's sheet while it is open, else over the page. */
    notice: SaveNotice? = null,
    phone: (@Composable () -> Unit)? = null,
    /** Open with this alarm's sheet (the pictures). */
    editing: WakeAlarm? = null,
    /** Reads the watch's alarms again. */
    onRefresh: (() -> Unit)? = null,
    refreshing: Boolean = false,
    watch: (@Composable () -> Unit)? = null) {
    var edit by remember { mutableStateOf(editing) }
    var oneOffs by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val deletedText = stringResource(R.string.wakealarm_deleted)
    val context = LocalContext.current
    val is24 = hour24()
    val undoText = stringResource(R.string.sg_undo)
    // A save the sheet kept as it closed: its words over the page (an open sheet shows them itself).
    androidx.compose.runtime.LaunchedEffect(notice) {
        if (notice != null && edit?.id != notice.alarmId) snackbar.showSnackbar(notice.text, duration = SnackbarDuration.Long)
    }
    Box(Modifier.fillMaxSize()) {
        SwScreen(stringResource(R.string.alarms_title), onBack = onBack, refreshing = refreshing, onRefresh = onRefresh,
            readingLabel = stringResource(R.string.load_reading)) {
            // First on the page: without exact alarms the wake-up may come late.
            if (ui.late) InfoNote(stringResource(R.string.wakeup_late_title) + ". " + stringResource(R.string.wakeup_late_text), signal = true,
                modifier = Modifier.testTag(LATE_TAG).clickable(onClick = events.onAllowExact))
            val rows = ui.alarms.map { a -> @Composable { AlarmRow(a, ui.next[a.id], { edit = a }) { on -> events.onSave(a.copy(on = on)) } } } +
                listOf<@Composable () -> Unit>({
                    SwListRow(stringResource(R.string.wakealarm_add), icon = Icons.Filled.Add, modifier = Modifier.testTag("wakealarm-add"),
                        onClick = { edit = WakeAlarm(newId(ui.alarms), days = WakeAlarm.WORK_DAYS, free = FreeRule(Mode.OFF)) })
                })
            GroupCard(rows = rows, note = if (ui.alarms.isEmpty()) stringResource(R.string.wakealarm_none) else null, modifier = Modifier.testTag("wakealarms"))
            // The watch's own alarms right under the wake-up alarms (these set them), above the history.
            watch?.invoke()
            if (ui.alarms.isNotEmpty()) historyNote(ui)?.let { InfoNote(it, Modifier.testTag(HISTORY_TAG)) }
            if (ui.alarms.isNotEmpty()) ui.hrSensor?.let { HrLine(it) { events.onOpenSetting(HrSensor.SETTING_ID) } }
            if (ui.failed) InfoNote(stringResource(R.string.wakealarm_not_written), signal = true)
            GroupCard(rows = listOf(
                { SwListRow(stringResource(R.string.wakeup_once_title), subtitle = oneOffsLine(ui), icon = Icons.Filled.EventRepeat,
                    onClick = { oneOffs = true }, modifier = Modifier.testTag("wakealarm-oneoffs")) },
                // Weekends and holidays are set in one place (App settings); here one line of what they are now.
                { SwListRow(stringResource(R.string.freedays_title), subtitle = daysOffLine(ui), icon = Icons.Filled.BeachAccess,
                    opens = true, onClick = events.onOpenFreeDays, modifier = Modifier.testTag("free-days")) },
            ))
            MorningsSection(ui.mornings)
            phone?.invoke()
        }
        // The Undo of a delete, over the page.
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(Space.gutter).testTag(UNDO_TAG))
    }
    edit?.let { a ->
        // New: kept only by the sheet's Save.
        val isNew = remember(a) { ui.alarms.none { it.id == a.id } }
        // Only the words of a save made while this sheet is open.
        val seenSeq = remember(a) { notice?.seq ?: 0 }
        WakeAlarmSheet(a, isNew, ui, events, notice = notice?.takeIf { it.alarmId == a.id && it.seq > seenSeq }?.text, onDelete = { last ->
            if (last == null) return@WakeAlarmSheet
            val at = ui.alarms.indexOfFirst { it.id == last.id }
            val days = ui.oneOffs.filter { it.alarmId == last.id }
            events.onDelete(last.id)
            scope.launch {
                if (snackbar.showSnackbar(deletedText, undoText, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed)
                    events.onRestore(last, if (at < 0) ui.alarms.size else at, days)
            }
        }, onClose = { edit = null }, onOnce = { oneOffs = true }, onAdd = { added ->
            events.onAdd(added)?.let { at ->
                val text = wakesFirstText(context, at, added, ui.today, is24)
                scope.launch { snackbar.showSnackbar(text, duration = SnackbarDuration.Long) }
            }
        })
    }
    if (oneOffs) OneOffSheet(ui, events.onOneOffs) { oneOffs = false }
}

const val UNDO_TAG = "alarms-undo"

const val WATCH_ALARMS_TAG = "alarms-on-watch"
const val LATE_TAG = "alarms-late"
const val HISTORY_TAG = "alarms-history"

/**
 * What the wake-up sees of you by Heart rate sensor: heart rate and steps with Always on, heart rate during
 * the sleep recording hours with Activity & night time, steps only with Off; the last two with a tap to the setting.
 */
@Composable
private fun HrLine(mode: HrSensor.Mode, onOpen: () -> Unit) {
    val heart = mode == HrSensor.Mode.ALWAYS
    val text = if (heart) stringResource(R.string.wakealarm_hr_always)
    else if (mode == HrSensor.Mode.WORKOUTS) stringResource(R.string.wakealarm_hr_night) else {
        val value = SettingsCatalog.find(HrSensor.SETTING_ID)
            ?.let { catalogStrings().option(it, mode.id) } ?: mode.id
        stringResource(R.string.wakealarm_hr_sensor_steps, value)
    }
    val tap = if (heart) Modifier else Modifier.clickable(onClick = onOpen)
    InfoNote(text, Modifier.testTag("wakealarm-hr").then(tap))
}

/** One line of the days off: the holiday while one is set, else the weekend ("Weekend: Fri 6:00 PM to Mon 7:00 AM"). */
@Composable
private fun daysOffLine(ui: AlarmsUi): String =
    holidayStatus(ui.free.holiday, ui.today)
        ?: stringResource(R.string.freedays_weekend_line, weekendWords(ui.free.weekend, hour24()))

/** "Last: up at 06:52 (alarm 06:45)" and "This week: on average 6 min after the alarm", short; null before the first morning. */
@Composable
private fun historyNote(ui: AlarmsUi): String? {
    val week = when {
        ui.week.mornings == 0 -> null
        ui.week.averageMinutes == null -> stringResource(R.string.wakealarm_week_none)
        else -> pluralStringResource(R.plurals.wakealarm_week, ui.week.averageMinutes.toInt(), ui.week.averageMinutes.toInt())
    }
    return listOfNotNull(ui.last?.let { stringResource(R.string.wakealarm_last, it) }, week).joinToString("\n").ifEmpty { null }
}

private fun newId(alarms: List<WakeAlarm>): String = generateSequence(alarms.size + 1) { it + 1 }.map { "wake-$it" }.first { id -> alarms.none { it.id == id } }

/** One alarm: its time large, what it follows and how it wakes, its next wake-up; on or off at the right. */
@Composable
private fun AlarmRow(a: WakeAlarm, next: ZonedDateTime?, onEdit: () -> Unit, onToggle: (Boolean) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().clickable(onClick = onEdit).padding(horizontal = Space.inner, vertical = 10.dp).testTag("wakealarm:${a.id}"),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val big = if (a.appointment != null) next?.let { ClockText.time(it.hour, it.minute, hour24()) } ?: stringResource(R.string.wakealarm_appt_short)
                else ClockText.time(a.time.hour, a.time.minute, hour24())
            Text(big, style = SwType.medium, color = if (a.on) MaterialTheme.colorScheme.onSurface else muted)
            Text(listOfNotNull(a.name.ifBlank { null }, whenText(a)).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOf(levelText(a.level), if (!a.on) stringResource(R.string.wakeup_off) else nextLine(next)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = a.on, onCheckedChange = onToggle)
    }
}

/** "Next: Sat 07:00", or that there is none in the next two weeks. */
@Composable
internal fun nextLine(next: ZonedDateTime?): String =
    next?.let { stringResource(R.string.wakealarm_next, "${dayName(it.toLocalDate())} ${ClockText.time(it.hour, it.minute, hour24())}") }
        ?: stringResource(R.string.wakealarm_next_none)

@Composable
internal fun levelText(l: WakeLevel): String = stringResource(if (l == WakeLevel.WATCH) R.string.wakealarm_level_watch else R.string.wakealarm_level_phone)

/** "Mon to Fri", "60 min before 1st appointment". */
@Composable
internal fun whenText(a: WakeAlarm): String = a.appointment?.let { pluralStringResource(R.plurals.wakealarm_before_appt, it.before, it.before) } ?: daysText(a.days)

@Composable
internal fun daysText(days: Set<DayOfWeek>): String = when (days) {
    WakeAlarm.EVERY_DAY -> stringResource(R.string.wakealarm_days_every)
    WakeAlarm.WORK_DAYS -> stringResource(R.string.wakealarm_days_work)
    WakeAlarm.WEEKEND -> stringResource(R.string.wakealarm_days_weekend)
    emptySet<DayOfWeek>() -> stringResource(R.string.wakealarm_days_free_only)
    else -> {
        val locale = LocalConfiguration.current.locales[0]
        days.sortedBy { io.github.excusemi.pulsesquared.i18n.WeekDays.of(io.github.excusemi.pulsesquared.i18n.WeekDays.firstDay).indexOf(it) }.joinToString(", ") { it.getDisplayName(TextStyle.SHORT, locale).replace(".", "") }
    }
}

/** "Sat" in the page's language. */
@Composable
internal fun dayName(date: LocalDate): String = dayNameOf(date, LocalConfiguration.current.locales[0])

/** "Sat 28 Nov" in the page's language. */
@Composable
internal fun dateText(date: LocalDate): String {
    val locale = LocalConfiguration.current.locales[0]
    return DateText.pattern(locale, DateText.WEEKDAY_DAY_MONTH).format(date).let(DateText::noDots).replaceFirstChar { it.titlecase(locale) }
}

@Composable
private fun oneOffsLine(ui: AlarmsUi): String {
    val shown = ui.shownOneOffs
    val first = shown.minByOrNull { it.date } ?: return stringResource(R.string.wakealarm_oneoffs_none)
    val what = first.time?.let { ClockText.time(it.hour, it.minute, hour24()) } ?: stringResource(R.string.wakeup_once_off)
    val line = "${dateText(first.date)}: $what"
    return if (shown.size == 1) line else pluralStringResource(R.plurals.wakealarm_oneoffs_more, shown.size - 1, line, shown.size - 1)
}
