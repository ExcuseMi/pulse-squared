package io.github.excusemi.pulsesquared.ui.sleep

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import androidx.compose.material.icons.filled.Bedtime
import io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow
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

    /** The recording hours: the block the automatic hours place. */
    val NIGHT = setOf("night_start", "night_end")

    /** What the automatic hours give the setting [id]: the block's start and end, the usual bedtime and wake-up. */
    fun planned(id: String, p: AutoNightWindow.Plan): Int = when (id) {
        "night_start" -> p.start
        "night_end" -> p.end
        "bedtime" -> p.bed
        else -> p.wake
    }

    /** How a time set automatically compares with the watch: the same, kept (within the change step), not on it, not read. */
    enum class AutoState { SAME, KEPT, NOT_ON_WATCH, NOT_READ }

    /** What a row shows while the hours are set automatically: the watch's time ([watch], "HH:MM") and how the plan's [plan] compares. */
    data class AutoShown(val minutes: Int, val plan: Int, val state: AutoState)

    /** What of a plan is not on the watch yet: the recording hours, or only the usual times. */
    enum class Pending { HOURS, USUAL }

    /** [Pending] of [p], by what the rows show ([shown] per setting id); null: the watch has it all, or was not read. */
    fun pending(p: AutoNightWindow.Plan, shown: (String) -> AutoShown): Pending? = when {
        NIGHT.any { shown(it).state == AutoState.NOT_ON_WATCH } -> Pending.HOURS
        (IDS - NIGHT).any { shown(it).state == AutoState.NOT_ON_WATCH } -> Pending.USUAL
        else -> null
    }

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

/**
 * The automatic hours' switch ([on]) and the block in use ([plan]), for the card; null: not offered. [wait]: what the
 * first block waits for while there is none.
 */
data class AutoWindowUi(
    val on: Boolean, val plan: AutoNightWindow.Plan?, val wait: AutoNightWindow.Wait = AutoNightWindow.Wait.NIGHTS,
) {
    /** Tapped to [on]: no block until the one placed next. */
    fun turned(on: Boolean, now: java.time.LocalDateTime) = AutoWindowUi(on, null, wait = AutoNightWindow.wait(now, null, quiet = false))

    companion object {
        /** The state of [watch] at [now]; [quiet]: its quiet night holds. */
        fun of(store: AutoNightWindow.Store, watch: String, now: java.time.LocalDateTime, quiet: Boolean): AutoWindowUi {
            val plan = store.plan(watch)
            return AutoWindowUi(store.on(watch), plan, AutoNightWindow.wait(now, store.day(watch), quiet))
        }
    }
}

/**
 * "Sleep recording hours" at the bottom of Sleep: Night starts, Night ends, Usual bedtime and Usual wake-up of Profile
 * and goals ([ui] is that category), written as there, with the values of the last read, the reading and the
 * connection states of every settings page. With the automatic hours offered their switch is the first row; while
 * they are on with a block, the four rows show the watch's times, not to be changed by hand and with no text of their
 * own: the recording hours are the block, the usual bedtime and wake-up the person's own usual times; what the watch
 * does not have yet is said once, under the switch. Nothing for a watch without them.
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
    fun shown(id: String, p: AutoNightWindow.Plan) = SleepWindow.autoShown(ui.saver.shown[id], SleepWindow.planned(id, p))
    val planned = auto?.plan?.takeIf { auto.on }
    io.github.excusemi.pulsesquared.ui.design.WatchWriteStatus({ it in SleepWindow.IDS })
    GroupCard(
        Modifier.testTag("sleep-window"), title = title, note = stringResource(R.string.sleep_window_note),
        // The switch first. Set automatically: read-only, the watch's own times, said once under the switch.
        rows = listOfNotNull(auto?.let { a -> @Composable { AutoWindowRow(a, planned?.let { p -> SleepWindow.pending(p) { id -> shown(id, p) } }, onAuto) } }) +
            (if (planned != null) rows.map { s -> @Composable { AutoTimeRow(s, shown(s.id, planned)) } }
            else if (hasValues) rows.map { s -> @Composable { SettingRow(s, ui, onChange) } } else listOf<@Composable () -> Unit>({
                InfoNote(stringResource(if (ui.load == Load.Reading) R.string.load_reading else R.string.load_connect_settings), Modifier.padding(horizontal = 12.dp, vertical = 12.dp))
            })),
        reading = ui.loading && hasValues,
    )
}

/** A time of the card while the automatic hours set it: the watch's time, read-only, no text of its own. */
@Composable
private fun AutoTimeRow(s: io.github.excusemi.pulsesquared.catalog.CatalogSetting, shown: SleepWindow.AutoShown) {
    val t = io.github.excusemi.pulsesquared.ui.catalog.catalogStrings()
    val h = io.github.excusemi.pulsesquared.i18n.hour24()
    androidx.compose.foundation.layout.Box(Modifier.searchTarget(io.github.excusemi.pulsesquared.search.SearchKeys.catalog(s.id))) {
        io.github.excusemi.pulsesquared.ui.design.SettingRowFrame(io.github.excusemi.pulsesquared.ui.design.RowText(t.title(s), null)) {
            io.github.excusemi.pulsesquared.ui.design.RowValue(io.github.excusemi.pulsesquared.i18n.ClockText.time(shown.minutes / 60, shown.minutes % 60, h))
        }
    }
}

/**
 * "Track my nights automatically": the switch, and when on one note: the hours on the watch and why, or ([pending])
 * the hours or usual times that still go to it; the app's own night; when the hours last moved. No block yet: what
 * that waits for.
 */
@Composable
private fun AutoWindowRow(auto: AutoWindowUi, pending: SleepWindow.Pending?, onAuto: (Boolean) -> Unit) {
    val h = io.github.excusemi.pulsesquared.i18n.hour24()
    fun t(m: Int) = io.github.excusemi.pulsesquared.i18n.ClockText.time(m / 60, m % 60, h)
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val status = if (!auto.on) null else auto.plan?.let { p ->
        // What the watch does not have yet, then when it gets it: the next run is after FROM_HOUR with the watch connected.
        val hours = when (pending) {
            SleepWindow.Pending.HOURS -> stringResource(R.string.sleep_auto_pending_hours, t(p.start), t(p.end))
            SleepWindow.Pending.USUAL -> stringResource(R.string.sleep_auto_pending_usual, t(p.bed), t(p.wake))
            null -> if (p.full) stringResource(R.string.sleep_auto_hours_full, t(p.start), t(p.end))
                else stringResource(R.string.sleep_auto_hours_short, t(p.start), t(p.end), spanText(p.length))
        }
        val usual = if (pending == null) null else when (auto.wait) {
            AutoNightWindow.Wait.WATCH -> stringResource(R.string.sleep_auto_pending_connect)
            AutoNightWindow.Wait.SLEEP -> stringResource(R.string.sleep_auto_pending_read)
            else -> stringResource(R.string.sleep_auto_pending_after, t(AutoNightWindow.FROM_HOUR * 60))
        }
        val own = stringResource(R.string.sleep_auto_own_night, t(p.own)).takeIf { p.early }
        val day = p.day?.let { java.time.format.DateTimeFormatter.ofPattern("d MMM", locale).format(it).trimEnd('.') }
        val moved = day?.let {
            when (p.moved) {
                AutoNightWindow.Moved.FIRST -> stringResource(R.string.sleep_auto_moved_first, it)
                AutoNightWindow.Moved.RHYTHM -> stringResource(R.string.sleep_auto_moved_rhythm, it)
                AutoNightWindow.Moved.ALARM -> stringResource(R.string.sleep_auto_moved_alarm, it)
                AutoNightWindow.Moved.ALARM_OVER -> stringResource(R.string.sleep_auto_moved_alarm_over, it)
                AutoNightWindow.Moved.LENGTH -> stringResource(R.string.sleep_auto_moved_length, it)
            }
        }
        listOfNotNull(hours, usual, own, moved.takeIf { pending == null }).joinToString(" ")
    } ?: when (auto.wait) {
        AutoNightWindow.Wait.NIGHTS -> stringResource(R.string.sleep_auto_window_waiting)
        AutoNightWindow.Wait.AFTERNOON -> stringResource(R.string.sleep_auto_window_next, t(AutoNightWindow.FROM_HOUR * 60))
        AutoNightWindow.Wait.SLEEP -> stringResource(R.string.sleep_auto_window_until_read)
        AutoNightWindow.Wait.WATCH -> stringResource(R.string.sleep_auto_window_on_connect)
    }
    androidx.compose.foundation.layout.Column(Modifier.testTag("auto-night-window")) {
        io.github.excusemi.pulsesquared.ui.design.SettingSwitchRow(
            io.github.excusemi.pulsesquared.ui.design.RowText(stringResource(R.string.sleep_auto_window), stringResource(R.string.sleep_auto_window_sub)),
            auto.on, onAuto,
        )
        // What it set, in full: longer than a row's status line.
        status?.let { InfoNote(it, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) }
    }
}

/** Minutes as "10 h" or "10 h 15 min" in the app's language. */
@Composable
internal fun spanText(minutes: Int): String =
    if (minutes % 60 == 0) androidx.compose.ui.res.pluralStringResource(R.plurals.sleep_auto_span_h, minutes / 60, minutes / 60) else stringResource(R.string.sleep_auto_span_h_min, minutes / 60, minutes % 60)
