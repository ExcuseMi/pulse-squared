package io.github.excusemi.pulsesquared.ui.sleep

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import androidx.compose.material.icons.filled.Bedtime
import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.catalog.Present
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.catalog.SettingRow
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.Load
import io.github.excusemi.pulsesquared.ui.design.TrackSave
import io.github.excusemi.pulsesquared.ui.design.TrackWork

/**
 * The watch's sleep recording hours (the hours it reads sleep in) and the usual bedtime and wake-up: their one home is
 * the Sleep page. They live in Profile and goals in the catalog.
 */
object SleepWindow {
    val IDS = listOf("night_start", "night_end", "bedtime", "wake_time")

    /** The ones the automatic hours set to the start of the window. */
    val STARTS = setOf("night_start", "bedtime")

    /** The pair shown while the hours are set automatically (the other pair holds the same times). */
    val NIGHT = setOf("night_start", "night_end")

    /** How a time set automatically compares with the watch: the same, kept (within the change step), not on it, not read. */
    enum class AutoState { SAME, KEPT, NOT_ON_WATCH, NOT_READ }

    /** What a row shows while the hours are set automatically: the watch's time ([watch], "HH:MM") and how the plan's [plan] compares. */
    data class AutoShown(val minutes: Int, val plan: Int, val state: AutoState)

    fun autoShown(watch: Any?, plan: Int): AutoShown {
        val now = io.github.excusemi.pulsesquared.utils.HhMm.minutes(watch as? String)
            ?: return AutoShown(plan, plan, AutoState.NOT_READ)
        val d = Math.abs(now - plan).let { minOf(it, 1440 - it) }
        val state = when {
            d == 0 -> AutoState.SAME
            d < io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.CHANGE_MIN -> AutoState.KEPT
            else -> AutoState.NOT_ON_WATCH
        }
        return AutoShown(now, plan, state)
    }
}

const val SLEEP_TIMES_LINK_TAG = "sleep-times-link"

/** Profile and goals > Sleep: the usual bedtime and wake-up are on the Sleep page; one row that opens it. */
@Composable
fun SleepTimesLink(onOpen: () -> Unit) {
    GroupCard(title = stringResource(R.string.sleep_times_group), rows = listOf {
        io.github.excusemi.pulsesquared.ui.design.SwListRow(stringResource(R.string.sleep_times_link), Modifier.testTag(SLEEP_TIMES_LINK_TAG),
            subtitle = stringResource(R.string.sleep_times_link_sub), icon = androidx.compose.material.icons.Icons.Filled.Bedtime, opens = true, onClick = onOpen)
    })
}

/** The automatic hours' switch ([on]) and its last plan, for the card; null: not offered. */
data class AutoWindowUi(val on: Boolean, val plan: io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Plan?)

/**
 * "Sleep recording hours" at the bottom of Sleep: Night starts, Night ends, Usual bedtime and Usual wake-up of Profile
 * and goals ([ui] is that category), written as there, with the values of the last read, the reading and the
 * connection states of every settings page. While the automatic hours are on with a plan, Night starts and Night ends
 * show the watch's times with "Set automatically", not to be changed by hand (the usual times are the same, not shown);
 * the plan is named in the row's text when the watch has another time.
 * Nothing for a watch without them.
 */
@Composable
fun SleepWindowCard(ui: CategoryUi, auto: AutoWindowUi? = null, onAuto: (Boolean) -> Unit = {}, onChange: (String, Any) -> Unit) {
    val rows = SettingsCatalog.HEALTH.settings.filter { s ->
        s.id in SleepWindow.IDS && io.github.excusemi.pulsesquared.catalog.available(s, ui.capabilities) &&
            Present.of(s, ui.context, SettingsCatalog.globalRules(s)).visible
    }.sortedBy { SleepWindow.IDS.indexOf(it.id) }
    if (rows.isEmpty()) return
    val title = stringResource(R.string.sleep_window_title)
    // The status line has little room: the short name there.
    val short = stringResource(R.string.sleep_window_work)
    TrackWork(ui.loading, stringResource(R.string.load_reading))
    TrackSave(ui.saver.save, stringResource(R.string.work_saving, short))
    val hasValues = rows.any { ui.saver.shown[it.id] != null }
    val planned = auto?.plan?.takeIf { auto.on }
    io.github.excusemi.pulsesquared.ui.design.WatchWriteStatus({ it in SleepWindow.IDS })
    GroupCard(
        Modifier.testTag("sleep-window"), title = title, note = stringResource(R.string.sleep_window_note),
        // Set automatically, the usual bedtime and wake-up are the night's start and end: one pair, read-only.
        rows = (if (planned != null) rows.filter { it.id in SleepWindow.NIGHT }.ifEmpty { rows }
            .map { s -> @Composable { AutoTimeRow(s, SleepWindow.autoShown(ui.saver.shown[s.id], if (s.id in SleepWindow.STARTS) planned.start else planned.end)) } }
        else if (hasValues) rows.map { s -> @Composable { SettingRow(s, ui, onChange) } } else listOf<@Composable () -> Unit>({
            InfoNote(stringResource(if (ui.load == Load.Reading) R.string.load_reading else R.string.load_connect_settings), Modifier.padding(horizontal = 12.dp, vertical = 12.dp))
        })) + listOfNotNull(auto?.let { a -> @Composable { AutoWindowRow(a, onAuto) } }),
        reading = ui.loading && hasValues,
    )
}

/** A time of the card while the automatic hours set it: the watch's time, read-only; the plan in the text when it differs. */
@Composable
private fun AutoTimeRow(s: io.github.excusemi.pulsesquared.catalog.CatalogSetting, shown: SleepWindow.AutoShown) {
    val t = io.github.excusemi.pulsesquared.ui.catalog.catalogStrings()
    val h = io.github.excusemi.pulsesquared.i18n.hour24()
    fun clock(m: Int) = io.github.excusemi.pulsesquared.i18n.ClockText.time(m / 60, m % 60, h)
    val time = clock(shown.minutes)
    val sub = when (shown.state) {
        SleepWindow.AutoState.SAME -> stringResource(R.string.sleep_auto_window_row)
        SleepWindow.AutoState.KEPT -> stringResource(R.string.sleep_auto_window_row_kept, clock(shown.plan))
        SleepWindow.AutoState.NOT_ON_WATCH -> stringResource(R.string.sleep_auto_window_row_not_on_watch, clock(shown.plan))
        SleepWindow.AutoState.NOT_READ -> stringResource(R.string.sleep_auto_window_row_not_read)
    }
    androidx.compose.foundation.layout.Box(Modifier.searchTarget(io.github.excusemi.pulsesquared.search.SearchKeys.catalog(s.id))) {
        io.github.excusemi.pulsesquared.ui.design.SettingRowFrame(io.github.excusemi.pulsesquared.ui.design.RowText(t.title(s), sub)) {
            io.github.excusemi.pulsesquared.ui.design.RowValue(time)
        }
    }
}

/** "Set the hours automatically": the switch, and when on what it set last (or that it waits for nights). */
@Composable
private fun AutoWindowRow(auto: AutoWindowUi, onAuto: (Boolean) -> Unit) {
    val h = io.github.excusemi.pulsesquared.i18n.hour24()
    fun t(m: Int) = io.github.excusemi.pulsesquared.i18n.ClockText.time(m / 60, m % 60, h)
    val status = if (!auto.on) null else auto.plan?.let { p ->
        // Tonight's kind first, then the nights it went by; a plan from before kinds says only the nights.
        val tonight = when (p.kind) {
            io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Kind.WORK -> stringResource(R.string.sleep_auto_window_tonight_work)
            io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Kind.FREE -> stringResource(R.string.sleep_auto_window_tonight_free)
            null -> null
        }
        val nights = androidx.compose.ui.res.pluralStringResource(
            if (p.byKind) R.plurals.sleep_auto_window_status_kind else R.plurals.sleep_auto_window_status, p.nights, p.nights, t(p.asleep), t(p.up),
        )
        val alarm = p.alarm?.takeIf { p.alarmEnd }?.let { stringResource(R.string.sleep_auto_window_alarm, t(it)) }
        listOfNotNull(tonight, "$nights.".takeIf { tonight != null } ?: nights, alarm).joinToString(" ")
    } ?: stringResource(R.string.sleep_auto_window_waiting)
    androidx.compose.foundation.layout.Column(Modifier.testTag("auto-night-window")) {
        io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow(
            io.github.excusemi.pulsesquared.ui.design.RowText(stringResource(R.string.sleep_auto_window), stringResource(R.string.sleep_auto_window_sub)),
            auto.on, onAuto,
        )
        // What it set, in full: longer than a row's status line.
        status?.let { InfoNote(it, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) }
    }
}
