package io.github.excusemi.pulsesquared.ui.watchreset

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.Words
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.session.ScreenWatch
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwTextButton
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watchreset.WatchResetRunner
import io.github.excusemi.pulsesquared.watchreset.WatchResets
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val WATCH_RESET_TAG = "watch-reset"
const val WATCH_RESET_ALL_TAG = "watch-reset-all"
const val WATCH_RESET_PUT_TAG = "watch-reset-put"
const val WATCH_RESET_KEEP_TAG = "watch-reset-keep"
const val WATCH_RESET_CLOSE_TAG = "watch-reset-close"

/** One setting of the list: its name, the value of before and the present one. */
data class WatchResetRow(val name: String, val old: String, val now: String)

/** What the card shows: [rows] while it asks ([asks]), else what still waits ([night], [link]) or was refused ([failed]: name to reason). */
data class WatchResetUi(
    val rows: List<WatchResetRow> = emptyList(), val asks: Boolean = true, val busy: Boolean = false,
    val night: List<String> = emptyList(), val link: List<String> = emptyList(), val failed: List<Pair<String, String>> = emptyList(),
) {
    companion object {
        /** How many settings show before "Show all". */
        const val SHORT = 4

        /** The card for the case [c] with its [items]; null when there is nothing to show. Pure but for [night]. */
        fun of(c: WatchResets.Case?, items: List<WatchResets.Item>, busy: Boolean, w: Words, reason: (String) -> String, night: (String) -> Boolean,
            alerts: WatchResetRow = WatchResetRow("Alerts per event", "As you chose", "Every event")): WatchResetUi? {
            if (c?.trippedAt == null || c.answer == WatchResets.Answer.KEEP) return null
            // What only says that a value was set by hand has no row of its own: the value's row says it.
            fun named(key: String) = key == WatchResets.ALERTS || SettingsCatalog.find(key)?.let { s -> s.id !in SettingsCatalog.MEASURED_BY_WATCH.values } == true
            fun name(key: String) = if (key == WatchResets.ALERTS) alerts.name else w.settingTitle(key)
            val left = items.filter { it.state == WatchResets.State.RESET && named(it.key) }
            if (c.answer == null) {
                if (left.isEmpty()) return null
                return WatchResetUi(left.map { if (it.key == WatchResets.ALERTS) alerts else WatchResetRow(w.settingTitle(it.key), w.settingValue(it.key, it.old), w.settingValue(it.key, it.now)) })
            }
            val (held, link) = left.filter { it.key !in c.failed }.partition { night(it.key) }
            // Also what was not read since the reset: whether it needs its old value back is not known yet.
            val unread = c.known.keys.filter { it !in c.failed && named(it) }
            val refused = c.failed.filterKeys(::named)
            if (!busy && left.isEmpty() && unread.isEmpty() && refused.isEmpty()) return null
            return WatchResetUi(asks = false, busy = busy, night = held.map { name(it.key) }, link = (link.map { it.key } + unread).map(::name),
                failed = refused.map { (k, why) -> name(k) to reason(why) })
        }
    }
}

/** The card for the watch the screens show, live; nothing without a reset. */
@Composable
fun WatchResetHost() {
    val context = LocalContext.current
    val opened by OpenedWatch.address.collectAsState()
    val address = remember(opened) { ScreenWatch.address { LocalDataStorage.get(context, "LastDeviceAddress", "").orEmpty() } }
    if (address.isBlank()) return
    val watch = remember(address) { WatchIds.of(address) }
    val cases by WatchResets.cases.collectAsState()
    val c = cases[watch]
    LaunchedEffect(address, c?.trippedAt) { withContext(Dispatchers.IO) { WatchResets.of(watch); WatchResetRunner.readForList(address) } }
    val scope = rememberCoroutineScope()
    val done by WatchResets.done.collectAsState()
    val words = recentWords()
    done[watch]?.let { check -> return WatchResetDoneCard(check.map(words::settingTitle)) { scope.launch(Dispatchers.IO) { WatchResets.closeDone(watch) } } }
    if (c?.trippedAt == null || c.answer == WatchResets.Answer.KEEP) return
    val ctx by Events.context.collectAsState()
    val working by WatchResetRunner.working.collectAsState()
    val catalog = io.github.excusemi.pulsesquared.ui.catalog.catalogStrings()
    val ui = WatchResetUi.of(c, WatchResets.items(watch, c, ctx), watch in working, recentWords(),
        { catalog.reason(SettingReasons.forRow(it)).orEmpty() }, { WatchResetRunner.heldAtNight(watch, it) },
        WatchResetRow(stringResource(R.string.watch_reset_alerts), stringResource(R.string.watch_reset_alerts_old), stringResource(R.string.watch_reset_alerts_now))) ?: return
    // Each answer is written to the phone's store: not on the main thread.
    WatchResetCard(ui, { scope.launch(Dispatchers.IO) { WatchResetRunner.putBack(address) } }, { scope.launch(Dispatchers.IO) { WatchResets.keep(watch) } })
}

/** Everything is back, until the person closes it: with what the app does not keep, so cannot put back, and what it could not tell ([check]). */
@Composable
fun WatchResetDoneCard(check: List<String> = emptyList(), onClose: () -> Unit) {
    SwCard(Modifier.testTag(WATCH_RESET_TAG)) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.watch_reset_done_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.watch_reset_done_line), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (check.isNotEmpty()) Text(stringResource(R.string.watch_reset_done_check, check.joinToString(", ")), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SwTextButton(stringResource(R.string.watch_reset_done_close), onClose, Modifier.testTag(WATCH_RESET_CLOSE_TAG))
            }
        }
    }
}

/** The question after a reset of the watch, with the old values beside the present ones; after the answer what still waits. */
@Composable
fun WatchResetCard(ui: WatchResetUi, onPutBack: () -> Unit, onKeep: () -> Unit) {
    var all by rememberSaveable { mutableStateOf(false) }
    var sure by rememberSaveable { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    SwCard(Modifier.testTag(WATCH_RESET_TAG)) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = Sw.colors.signal, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(if (ui.asks) R.string.watch_reset_title else if (ui.busy) R.string.watch_reset_busy_title else R.string.watch_reset_wait_title),
                    style = MaterialTheme.typography.titleSmall)
                if (ui.asks) {
                    Text(stringResource(R.string.watch_reset_line), style = MaterialTheme.typography.bodySmall, color = muted)
                    for (r in if (all) ui.rows else ui.rows.take(WatchResetUi.SHORT)) Column(Modifier.fillMaxWidth()) {
                        Text(r.name, style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.watch_reset_row, r.old, r.now), style = MaterialTheme.typography.bodySmall, color = muted)
                    }
                    if (ui.rows.size > WatchResetUi.SHORT) SwTextButton(
                        if (all) stringResource(R.string.watch_reset_fewer) else stringResource(R.string.watch_reset_all, ui.rows.size),
                        { all = !all }, Modifier.testTag(WATCH_RESET_ALL_TAG))
                    Text(stringResource(R.string.watch_reset_more_later), style = MaterialTheme.typography.bodySmall, color = muted)
                } else if (!ui.busy) {
                    if (ui.night.isNotEmpty()) Text(stringResource(R.string.watch_reset_wait_night, ui.night.joinToString(", ")), style = MaterialTheme.typography.bodySmall, color = muted)
                    if (ui.link.isNotEmpty()) Text(stringResource(R.string.watch_reset_wait_link, ui.link.joinToString(", ")), style = MaterialTheme.typography.bodySmall, color = muted)
                    ui.failed.forEach { (name, why) -> Text(stringResource(R.string.watch_reset_failed, name, why.trimEnd('.')), style = MaterialTheme.typography.bodySmall, color = muted) }
                }
                if (ui.asks || ui.busy) SwButton(stringResource(R.string.watch_reset_put_back), onPutBack, Modifier.testTag(WATCH_RESET_PUT_TAG), ButtonKind.FILLED, busy = ui.busy)
                else if (ui.failed.isNotEmpty() || ui.link.isNotEmpty()) SwButton(stringResource(R.string.watch_reset_again), onPutBack, Modifier.testTag(WATCH_RESET_PUT_TAG))
                if (!ui.busy) SwTextButton(stringResource(R.string.watch_reset_keep), { sure = true }, Modifier.testTag(WATCH_RESET_KEEP_TAG))
            }
        }
    }
    if (sure) SwDialog(stringResource(R.string.watch_reset_keep_title), { sure = false }, stringResource(R.string.watch_reset_keep_do), { sure = false; onKeep() },
        dismiss = stringResource(R.string.cancel)) { Text(stringResource(R.string.watch_reset_keep_body)) }
}
