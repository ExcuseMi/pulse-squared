package io.github.excusemi.pulsesquared.ui.alarms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.search.searchTarget
import io.github.excusemi.pulsesquared.ui.catalog.CategoryLoadLine
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.catalog.CategoryViewModel
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.Load
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwScreen

/** The watch's countdown timer setting (seconds); it stays in the catalog's Alarms category, its page is its own. */
const val TIMER_SETTING = "countdown_timer"

/** The Timer page, from the Watch tab: the watch's countdown timer, apart from the alarms. */
@Composable
fun TimerPage(onBack: () -> Unit, vm: CategoryViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    LaunchedEffect(Unit) { vm.open(SettingsCatalog.ALARMS.id) }
    io.github.excusemi.pulsesquared.ui.design.WhileShown(vm.reread)
    TimerPageContent(ui, vm::change, onBack, onRefresh = vm::refresh)
}

@Composable
fun TimerPageContent(ui: CategoryUi, onChange: (String, Any) -> Unit, onBack: () -> Unit = {}, onRefresh: () -> Unit = {}) {
    val title = stringResource(R.string.alarms_timer_section)
    SwScreen(title, onBack = onBack, refreshing = ui.loading, onRefresh = onRefresh, readingLabel = stringResource(R.string.load_reading)) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.gap)) {
            io.github.excusemi.pulsesquared.ui.design.WatchWriteStatus({ id -> id == TIMER_SETTING })
            if (CategoryLoadLine(ui, onRetry = onRefresh)) TimerGroup(ui, onChange)
        }
    }
}

/** "10:00", "0:45": a timer start time in seconds as minutes and seconds. */
internal fun timerMinSec(seconds: Int): String = "%d:%02d".format(seconds / 60, seconds % 60)

/** The longest start time in minutes: the watch's timer runs up to a full hour. */
internal const val TIMER_MAX_MIN = 60

/** [seconds] with its minutes set to [minutes]; the full [TIMER_MAX_MIN] has no seconds. */
internal fun timerWithMinutes(seconds: Int, minutes: Int): Int = if (minutes >= TIMER_MAX_MIN) TIMER_MAX_MIN * 60 else minutes * 60 + seconds % 60

/** The quick start times under the timer's start time, in minutes. */
internal val TIMER_QUICK_MIN = listOf(1, 3, 5, 10, 15, 30, 60)

fun timerQuickTag(min: Int) = "alarms-timer-quick:$min"

/** The search key of the timer group (Watch, Timer). */
const val TIMER_SEARCH_KEY = "timer/start"

/** The wheels' wait after they stop before the start time is set: one write, not one per row. */
internal const val TIMER_WRITE_DELAY_MS = 1_000L

const val TIMER_MINUTES_TAG = "timer-wheel-minutes"
const val TIMER_SECONDS_TAG = "timer-wheel-seconds"
const val TIMER_SET_LINE_TAG = "timer-set-line"

/**
 * The watch's countdown timer on its page: what it is and that it starts on the watch, then [TimerControl]. Written
 * through the catalog (the setting queue and its checks), only while the watch is connected (no queued write).
 * Nothing while the watch has no timer setting or it was not read.
 */
@Composable
internal fun TimerGroup(smart: CategoryUi, onChange: (String, Any) -> Unit) {
    val s = SettingsCatalog.find(TIMER_SETTING) ?: return
    val p = io.github.excusemi.pulsesquared.catalog.Present.of(s, smart.context, SettingsCatalog.globalRules(s))
    if (!p.visible || smart.load != Load.Ready) return
    val value = (smart.saver.shown[s.id] as? Number)?.toInt()
    val t = io.github.excusemi.pulsesquared.ui.catalog.catalogStrings()
    val note = t.reason(smart.saver.errors[s.id]) ?: stringResource(R.string.alarms_timer_note)
    val settled = s.id !in smart.saver.checking && s.id !in smart.saver.waiting
    val confirmed = (smart.saver.confirmed[s.id] as? Number)?.toInt()?.takeIf { settled }
    val why = if (!smart.connected) stringResource(R.string.timer_connect) else null
    GroupCard(modifier = Modifier.testTag("alarms-countdown").searchTarget(TIMER_SEARCH_KEY), rows = listOf {
        if (value == null) {
            io.github.excusemi.pulsesquared.ui.watchhealth.ValueLine(stringResource(R.string.alarms_timer_start), stringResource(R.string.alarms_not_read), false, note = note)
        } else Column(Modifier.fillMaxWidth().padding(horizontal = Space.inner, vertical = 12.dp)) {
            Text(stringResource(R.string.alarms_timer_start), style = MaterialTheme.typography.titleMedium)
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.timer_start_on_watch), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TimerControl(value, p.enabled && smart.connected, Modifier.padding(top = 12.dp), disabledWhy = why, confirmed = confirmed) { onChange(s.id, it) }
        }
    })
}

/**
 * The countdown timer's start time, for any place that sets it: quick start times first (set at once), then two
 * wheels, minutes and seconds (0:01 to 59:59 and the full 60:00, the watch has no hours), [onSet] a second after both stand still with
 * no finger on them. [value] in seconds as the watch has it; [confirmed] the value the watch has read back, for the
 * "Set on the watch" line after a change here; [disabledWhy] says why it cannot be set now.
 */
/** How long a value the watch cannot take (0:00) stays on the timer's wheels unwritten. */
const val TIMER_PENDING_IDLE_MS = 10_000L

@Composable
fun TimerControl(value: Int, enabled: Boolean, modifier: Modifier = Modifier, disabledWhy: String? = null, confirmed: Int? = null,
    /** Every position of the chips and wheels at once, 0:00 too (a dialog's OK reads it; [onSet] waits for the wheels to stop). */
    onMove: ((Int) -> Unit)? = null,
    onSet: (Int) -> Unit) {
    // What was picked here and is shown until the watch's value changes; the wheels' pick waits for them to stop.
    var local by remember { mutableStateOf<Int?>(null) }
    var picked by remember { mutableStateOf<Int?>(null) }
    var movingMin by remember { mutableStateOf(false) }
    var movingSec by remember { mutableStateOf(false) }
    var lastSet by remember { mutableStateOf<Int?>(null) }
    // Where each wheel stands while it moves (a finger, fling or snap), before it settles: what [onMove] reports.
    var liveMin by remember { mutableStateOf<Int?>(null) }
    var liveSec by remember { mutableStateOf<Int?>(null) }
    val setNow by androidx.compose.runtime.rememberUpdatedState(onSet)
    val moveNow by androidx.compose.runtime.rememberUpdatedState(onMove)
    fun set(v: Int) { lastSet = v; setNow(v) }
    val current by androidx.compose.runtime.rememberUpdatedState(value)
    LaunchedEffect(value) { local = null; liveMin = null; liveSec = null }
    val moving = movingMin || movingSec
    LaunchedEffect(picked, moving) {
        val v = picked ?: return@LaunchedEffect
        if (moving) return@LaunchedEffect
        kotlinx.coroutines.delay(TIMER_WRITE_DELAY_MS)
        if (v != current && v in org.avmedia.gshockapi.io.CountdownTimerCodec.RANGE) set(v)
        picked = null
    }
    // A value the watch cannot take (0:00) stays on the wheels, unwritten, so the next pick builds on it (minutes to 0,
    // then seconds to 30: 0:30). Left alone that long, the wheels go back to the watch's value; leaving the page drops it.
    LaunchedEffect(local, moving) {
        val v = local ?: return@LaunchedEffect
        if (moving || v in org.avmedia.gshockapi.io.CountdownTimerCodec.RANGE) return@LaunchedEffect
        kotlinx.coroutines.delay(TIMER_PENDING_IDLE_MS)
        local = null; liveMin = null; liveSec = null
        moveNow?.invoke(current)
    }
    val shown = local ?: value
    fun live() = (liveMin ?: (shown / 60)) * 60 + (liveSec ?: (shown % 60))
    Column(modifier.fillMaxWidth(), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
        TimerQuickChips(shown, enabled) { v -> picked = null; local = v; liveMin = null; liveSec = null; moveNow?.invoke(v); set(v) }
        androidx.compose.foundation.layout.Row(Modifier.padding(top = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            // 0 to 60 minutes: the full 60 is 60:00, whatever the seconds were.
            TimerWheel(TIMER_MAX_MIN + 1, shown / 60, enabled, stringResource(R.string.timer_wheel_minutes), TIMER_MINUTES_TAG, { movingMin = it },
                { liveMin = it; moveNow?.invoke(live()) }) { m ->
                liveMin = m; timerWithMinutes(shown, m).let { local = it; picked = it; if (m == TIMER_MAX_MIN) liveSec = 0 }; moveNow?.invoke(live()) }
            Text(":", style = MaterialTheme.typography.headlineMedium)
            TimerWheel(60, shown % 60, enabled, stringResource(R.string.timer_wheel_seconds), TIMER_SECONDS_TAG, { movingSec = it },
                { liveSec = it; moveNow?.invoke(live()) }) { sec ->
                liveSec = sec; (shown / 60 * 60 + sec).let { local = it; picked = it }; moveNow?.invoke(live()) }
        }
        val done = lastSet
        val line = when {
            !enabled && disabledWhy != null -> disabledWhy
            done != null && confirmed == done && picked == null -> stringResource(R.string.timer_set_on_watch, timerMinSec(done))
            else -> null
        }
        line?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag(TIMER_SET_LINE_TAG)) }
    }
}

/**
 * The quick start times as chips, [shown] (seconds) selected; a tap on another one gives its seconds to [onPick] at
 * once. The Timer page and Watch controls use them.
 */
@Composable
fun TimerQuickChips(shown: Int?, enabled: Boolean, modifier: Modifier = Modifier, onPick: (Int) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(modifier.fillMaxWidth(),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
        TIMER_QUICK_MIN.forEach { m ->
            androidx.compose.material3.FilterChip(selected = shown == m * 60, enabled = enabled,
                onClick = { if (enabled && shown != m * 60) onPick(m * 60) },
                colors = io.github.excusemi.pulsesquared.ui.design.swChipColors(), modifier = Modifier.testTag(timerQuickTag(m)),
                label = { Text(stringResource(R.string.alarms_timer_quick_min, m), maxLines = 1, style = MaterialTheme.typography.labelMedium) })
        }
    }
}
