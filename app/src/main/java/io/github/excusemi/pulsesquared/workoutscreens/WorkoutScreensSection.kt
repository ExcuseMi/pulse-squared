package io.github.excusemi.pulsesquared.workoutscreens

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.i18n.LibraryNames
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.watchkept.readAt
import io.github.excusemi.pulsesquared.ui.design.ChoiceDialog
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.watchhealth.ValueLine
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import io.github.excusemi.pulsesquared.ui.watchhealth.text
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.io.ActivityFaceCodec
import org.avmedia.gshockapi.io.ActivityModels
import org.avmedia.gshockapi.io.ActivityScreenListCodec
import org.avmedia.gshockapi.io.SettingWriteResult

/** What the workout screens of one activity show. */
data class WorkoutScreensUi(
    val activity: Int = 0,
    /** As the watch has them (read now or kept from the last read); null: never read. */
    val onWatch: WorkoutScreens.Screens? = null,
    val readAtMs: Long = 0L,
    /** The person's last change while it is being written; null: none. */
    val draft: WorkoutScreens.Screens? = null,
    /** The change that waits for the watch in the setting queue; null: none. */
    val waiting: WorkoutScreens.Screens? = null,
    /** False after a write the watch did not keep: the page says the screens are what it has now. */
    val kept: Boolean = true,
    val checked: Boolean = WorkoutScreens.CHECKED,
    val reading: Boolean = false,
    /** The last read on this page gave the screens; false before it, or when the watch did not answer. */
    val readOk: Boolean = false,
    val saving: Boolean = false,
    /** How the last change ended, in the reader's language; null: none yet. */
    val message: String? = null,
    val nowMs: Long = System.currentTimeMillis(),
) {
    /** The screens shown: the person's change, else the waiting one, else the watch's. */
    val shown: WorkoutScreens.Screens? get() = draft ?: waiting ?: onWatch

    /** No screens shown, or not read from the watch on this page (opened away, or the last read failed): its return reads again. */
    val needsRead: Boolean get() = onWatch == null || !readOk

    /** The page may change something now; also while a write runs, the change goes in one write after it. */
    val canChange: Boolean get() = !reading
}

/** The screens of one activity: read with the page, each change goes to the setting queue at once. */
@HiltViewModel
class WorkoutScreensViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val access: WatchSettingsAccess,
) : ViewModel() {
    private val _ui = MutableStateFlow(WorkoutScreensUi())
    val ui: StateFlow<WorkoutScreensUi> = _ui.asStateFlow()

    private val queue get() = context.appEntry().catalog().queue

    private val writes = io.github.excusemi.pulsesquared.watchmodes.LatestWrites<Pair<Int, WorkoutScreens.Screens>>(viewModelScope) { (activity, s) -> write(activity, s) }

    private fun key(): String = io.github.excusemi.pulsesquared.session.ScreenWatch.key()

    private fun kept() = WorkoutScreens.Kept(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(context))

    private fun waiting(activity: Int): WorkoutScreens.Screens? =
        runCatching { WorkoutScreens.decode(queue.of()[WorkoutScreens.queueId(activity)]?.value as? String) }.getOrNull()

    private fun loadKept() {
        val activity = _ui.value.activity
        val last = runCatching { kept().last(key(), activity) }.getOrNull()
        _ui.update { it.copy(onWatch = last?.first, readAtMs = last?.second ?: 0L, waiting = waiting(activity)) }
    }

    private var follows: kotlinx.coroutines.Job? = null

    fun load(activity: Int, connected: Boolean) {
        if (_ui.value.activity != activity) {
            _ui.value = WorkoutScreensUi(activity = activity)
            // One collector for the view model's life: it reads the activity shown, so a new activity needs no other.
            if (follows == null) follows = viewModelScope.launch { runCatching { queue.waiting.collect { _ui.update { u -> u.copy(waiting = waiting(u.activity)) } } } }
        }
        loadKept()
        if (connected) refresh()
    }

    /** The page's reads wait for the watch's setup of the link ([io.github.excusemi.pulsesquared.ui.design.PageReads]). */
    val reads = io.github.excusemi.pulsesquared.ui.design.PageReads.of(context, viewModelScope)

    /**
     * Reads the activity's screens; nothing while a read runs. On the watch's way back the read waits for its setup of
     * the link; no page on screen any more: it reads once one shows.
     */
    fun refresh() {
        if (_ui.value.reading) return
        _ui.update { it.copy(reading = true) }
        viewModelScope.launch { readNow() }
    }

    private suspend fun readNow() {
        if (!reads.ready(::refresh)) { _ui.update { it.copy(reading = false) }; return }
        val read = WorkoutScreens.read(context, access, _ui.value.activity)
        loadKept()
        _ui.update { it.copy(reading = false, readOk = read != null, nowMs = System.currentTimeMillis()) }
    }

    /** Screen [code] on or off in the list. */
    fun show(code: Int, on: Boolean) = change { s ->
        s.screens?.let { s.copy(screens = WorkoutScreens.toggled(_ui.value.activity, it, code, on)) }
    }

    /** [item] in [area] of measurement screen [screen] (0 to 2). */
    fun setItem(screen: Int, area: Int, item: Int) = change { s ->
        s.items?.let { items -> s.copy(items = items.mapIndexed { i, row -> if (i == screen) row.toMutableList().also { it[area] = item } else row }) }
    }

    /** The person's change: shown at once, written when the watch is there (else it waits for it), one write after the one that runs now. */
    private fun change(edit: (WorkoutScreens.Screens) -> WorkoutScreens.Screens?) {
        val now = _ui.value
        if (!now.canChange) return
        val from = now.shown ?: return
        val wanted = edit(from)?.takeIf { it != from } ?: return
        if (WorkoutScreens.refusal(now.activity, wanted, now.onWatch) != null) return
        _ui.update { it.copy(draft = wanted, kept = true, message = null) }
        writes.offer(now.activity to wanted)
    }

    private suspend fun write(activity: Int, wanted: WorkoutScreens.Screens) {
        AppLog.log(LogSource.App, "Workout screens: ${ActivityModels.name(ActivityModels.H5600, activity)}: picked ${WorkoutScreens.describe(wanted)}")
        _ui.update { it.copy(saving = true) }
        val was = _ui.value.takeIf { it.activity == activity }?.onWatch
        val out = runCatching { queue.changeValue(WorkoutScreens.queueId(activity), WorkoutScreens.encode(wanted), was?.let(WorkoutScreens::encode)) }
            .getOrElse { WriteOutcome.Failed(it.message ?: "") }
        if (_ui.value.activity != activity) return
        loadKept()
        val what = context.getString(R.string.workoutscreens_title)
        _ui.update {
            it.copy(
                saving = false,
                // A newer change stays shown: it is written next.
                draft = it.draft.takeIf { d -> d != wanted },
                kept = !(out is WriteOutcome.Failed && out.reason == io.github.excusemi.pulsesquared.watchvalues.SettingReasons.NOT_KEPT),
                nowMs = System.currentTimeMillis(),
                message = when (out) {
                    WriteOutcome.Done -> SettingWriteResult.Done.text(context, what)
                    WriteOutcome.Waiting -> null
                    is WriteOutcome.Failed -> SettingWriteResult.Failed(io.github.excusemi.pulsesquared.watchvalues.SettingReasons.forRow(out.reason)).text(context, what)
                },
            )
        }
    }

    fun cancel() {
        runCatching { queue.cancel(WorkoutScreens.queueId(_ui.value.activity)) }
        _ui.update { it.copy(waiting = waiting(it.activity)) }
    }
}

/** The name of workout screen [code] (0x58) in the reader's language. */
@Composable
fun screenName(code: Int): String = when (code) {
    ActivityScreenListCodec.MEASUREMENT_1, ActivityScreenListCodec.MEASUREMENT_2, ActivityScreenListCodec.MEASUREMENT_3 ->
        stringResource(R.string.workoutscreens_measurement_n, code)
    ActivityScreenListCodec.CURRENT_TIME -> stringResource(R.string.workoutscreens_current_time)
    ActivityScreenListCodec.HEART_RATE -> stringResource(R.string.workoutscreens_heart_rate)
    ActivityScreenListCodec.ALMANAC -> stringResource(R.string.workoutscreens_almanac)
    ActivityScreenListCodec.INTERVAL_TIMER -> stringResource(R.string.workoutscreens_interval)
    else -> ActivityScreenListCodec.name(code)
}

/**
 * The screens of one workout on the watch: which ones it shows during the workout (the first fixed, the others with a
 * switch, in the watch's own order) and, per measurement screen shown, its main and second value from the items this
 * activity offers. Each change is written at once (or waits for the watch) and the page shows what the watch read back.
 */
@Composable
fun WorkoutScreensGroups(
    ui: WorkoutScreensUi,
    onShow: (Int, Boolean) -> Unit = { _, _ -> },
    onItem: (Int, Int, Int) -> Unit = { _, _, _ -> },
    onCancel: () -> Unit = {},
) {
    val family = ActivityModels.H5600
    val activity = ui.activity
    val shown = ui.shown
    val can = ui.canChange
    if (shown == null) {
        GroupCard(Modifier.testTag("workoutscreens-list"), title = stringResource(R.string.workoutscreens_title), reading = ui.reading, rows = listOf {
            EmptyLine(stringResource(R.string.workoutscreens_not_read))
        })
        if (!ui.checked) InfoNote(stringResource(R.string.workoutscreens_not_checked), Modifier.testTag("workoutscreens-not-checked"))
        return
    }
    val note = ui.readAtMs.takeIf { it > 0 }?.let { stringResource(R.string.classic_read_at, readAt(it, ui.nowMs)) }
    val list = shown.screens
    val first = ActivityScreenListCodec.first(activity)
    GroupCard(Modifier.testTag("workoutscreens-list"), title = stringResource(R.string.workoutscreens_title), note = note, reading = ui.reading,
        rows = if (list == null) listOf<@Composable () -> Unit>({ EmptyLine(stringResource(R.string.workoutscreens_list_not_read)) })
        else {
            // The fixed first screen, then the others in the watch's own order, on or off; "Screen N" is the place in the list.
            val extras = ActivityModels.extraScreens(family, activity)
            val order = WorkoutScreens.ordered(activity, (list + extras).distinct()).filter { it != first }
            listOf<@Composable () -> Unit>({
                SwListRow(screenName(first), subtitle = stringResource(R.string.workoutscreens_first), modifier = Modifier.testTag("workoutscreens-screen:$first"))
            }) + order.map<Int, @Composable () -> Unit> { code ->
                {
                    val name = screenName(code)
                    val on = code in list
                    val full = !on && list.size >= ActivityScreenListCodec.MAX_USED
                    SwListRow(name, subtitle = if (on) stringResource(R.string.workoutscreens_place, list.indexOf(code) + 1) else stringResource(R.string.workoutscreens_off),
                        modifier = Modifier.testTag("workoutscreens-screen:$code"), trailing = {
                            Switch(checked = on, onCheckedChange = { onShow(code, it) }, enabled = can && !full && (on || code in extras),
                                modifier = Modifier.semantics { contentDescription = name })
                        })
                }
            }
        })
    var picking by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val items = shown.items
    if (WorkoutScreens.hasItems(activity) && items != null) {
        for (screen in 0 until ActivityFaceCodec.SCREENS) {
            if (!shown.measurementShown(screen + 1)) continue
            val row = items.getOrNull(screen) ?: continue
            GroupCard(Modifier.testTag("workoutscreens-items:${screen + 1}"), title = stringResource(R.string.workoutscreens_measurement_n, screen + 1), rows = listOf(
                { ValueLine(stringResource(R.string.workoutscreens_main), LibraryNames.screenItem(row[ActivityFaceCodec.MAIN]), can) { picking = screen to ActivityFaceCodec.MAIN } },
                { ValueLine(stringResource(R.string.workoutscreens_second), LibraryNames.screenItem(row[ActivityFaceCodec.SUB1]), can) { picking = screen to ActivityFaceCodec.SUB1 } },
            ))
        }
    } else if (WorkoutScreens.hasItems(activity)) {
        InfoNote(stringResource(R.string.workoutscreens_items_not_read))
    }
    // The one status of watch writes: waiting, or when the watch last took a change.
    if (ui.waiting == null) io.github.excusemi.pulsesquared.ui.design.WatchWriteStatus({ it == WorkoutScreens.queueId(activity) })
    if (ui.waiting != null && !ui.saving) {
        androidx.compose.foundation.layout.Box(Modifier.testTag("workoutscreens-waits")) {
            io.github.excusemi.pulsesquared.ui.design.WatchWriteStatusLine(io.github.excusemi.pulsesquared.ui.design.WatchWriteState(listOf(stringResource(R.string.workoutscreens_title))))
        }
        GroupCard(rows = listOf {
            SwListRow(stringResource(R.string.workoutscreens_cancel), icon = Icons.Filled.Close, onClick = onCancel, modifier = Modifier.testTag("workoutscreens-cancel"))
        })
    }
    ui.message?.let { InfoNote(it) }
    if (!ui.kept) InfoNote(stringResource(R.string.workoutscreens_kept), Modifier.testTag("workoutscreens-kept"), signal = true)
    if (!ui.checked) InfoNote(stringResource(R.string.workoutscreens_not_checked), Modifier.testTag("workoutscreens-not-checked"))
    picking?.let { (screen, area) ->
        val current = items?.getOrNull(screen)?.getOrNull(area) ?: return@let
        val values = itemChoices(activity, screen, area, current)
        ChoiceDialog(
            stringResource(R.string.workoutscreens_measurement_n, screen + 1) + ": " +
                stringResource(if (area == ActivityFaceCodec.MAIN) R.string.workoutscreens_main else R.string.workoutscreens_second),
            values.map { LibraryNames.screenItem(it) }, values.indexOf(current),
            { picking = null; onItem(screen, area, values[it]) }, { picking = null },
        )
    }
}

/** The items offered in [area] of measurement screen [screen]: the activity's, the watch's own value kept; screen 1 always has a main value. */
internal fun itemChoices(activity: Int, screen: Int, area: Int, current: Int): List<Int> {
    val offered = ActivityModels.screenItems(ActivityModels.H5600, activity)
        .filter { !(screen == 0 && area == ActivityFaceCodec.MAIN && it == ActivityFaceCodec.EMPTY) }
    return if (current in offered) offered else offered + current
}
