package io.github.excusemi.pulsesquared.ui.settings

import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.DeleteSweep
import AppText
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.health.HealthLogShare
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogLine
import io.github.excusemi.pulsesquared.log.LogSource

/** The lines to show: newest first, only [filter]'s source when one is chosen (all lines, raw frames included). */
fun visibleLogLines(raw: List<String>, filter: LogSource?): List<LogLine> =
    AppLogModel { raw }.apply { load() }.page(filter, showRaw = true, limit = Int.MAX_VALUE).map { it.line }

/** Settings > Troubleshooting > App log: the app's own lines (its own log store, else logcat), newest first in pages, a filter by source, raw frames on demand, Share and Clear. */
@Composable
fun AppLogScreen(onBack: () -> Unit, onOpenRoutine: (String) -> Unit = {}, onOpenRun: (String) -> Unit = {}) {
    val names = io.github.excusemi.pulsesquared.ui.routine.rememberRoutineNames()
    androidx.compose.runtime.CompositionLocalProvider(
        io.github.excusemi.pulsesquared.ui.activity.LocalRoutineLinks provides io.github.excusemi.pulsesquared.ui.activity.RoutineLinks(onOpenRoutine, onOpenRun, names)) {
        AppLogPage(onBack)
    }
}

@Composable
private fun AppLogPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val model = remember { AppLogModel() }
    var loaded by remember { mutableStateOf(0) }
    var filter by remember { mutableStateOf<LogSource?>(null) }
    var showRaw by remember { mutableStateOf(false) }
    var limit by remember { mutableStateOf(AppLogModel.PAGE) }
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(reload) { withContext(Dispatchers.Default) { model.load() }; loaded++ }
    var lines by remember { mutableStateOf<List<ShownLine>>(emptyList()) }
    var paged by remember { mutableStateOf(false) }
    var sources by remember { mutableStateOf<Set<LogSource>?>(null) }
    LaunchedEffect(loaded, filter, showRaw, limit) { lines = withContext(Dispatchers.Default) { model.page(filter, showRaw, limit) }; sources = model.sources(); if (loaded > 0) paged = true }
    AppLogContent(
        shown = lines,
        filter = filter,
        onFilter = { filter = it; limit = AppLogModel.PAGE },
        showRaw = showRaw,
        onShowRaw = { showRaw = it; limit = AppLogModel.PAGE },
        onMore = { if (lines.size >= limit) limit += AppLogModel.PAGE },
        onShare = { HealthLogShare.share(context) },
        onClear = { AppLog.clear(); reload++ },
        onBack = onBack,
        loading = !paged,
        sources = sources,
    )
}

const val APP_LOG_CLEAR_TAG = "app-log-clear"

/** For previews and screenshots: plain lines, ids by position. */
@Composable
internal fun AppLogContent(
    lines: List<LogLine>,
    filter: LogSource?,
    onFilter: (LogSource?) -> Unit,
    onShare: () -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit,
) = AppLogContent(
    lines.mapIndexed { i, l -> ShownLine(i, l, AppLogModel.isRawFrame(l)) }, filter, onFilter, true, {}, {}, onShare, onClear, onBack,
)

@Composable
internal fun AppLogContent(
    shown: List<ShownLine>,
    filter: LogSource?,
    onFilter: (LogSource?) -> Unit,
    showRaw: Boolean,
    onShowRaw: (Boolean) -> Unit,
    onMore: () -> Unit,
    onShare: () -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit,
    /** The log is still being read: said in place of "nothing logged". */
    loading: Boolean = false,
    /** Send logs automatically (Settings > About > App log); none in the pictures that do not show it. */
    upload: (@Composable () -> Unit)? = null,
    /** The sources with lines: a filter only for those (and the one picked); null: every source. */
    sources: Set<LogSource>? = null,
) {
    var askClear by remember { mutableStateOf(false) }
    io.github.excusemi.pulsesquared.ui.design.SwScreen(stringResource(R.string.settings2_app_log), onBack = onBack, scroll = false, actions = {
        androidx.compose.material3.IconButton(onClick = onShare) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Share, contentDescription = stringResource(R.string.settings2_share))
        }
        androidx.compose.material3.IconButton(onClick = { askClear = true }, enabled = shown.isNotEmpty(), modifier = Modifier.testTag(APP_LOG_CLEAR_TAG)) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.DeleteSweep, contentDescription = stringResource(R.string.settings2_clear))
        }
    }) {
        // Clear sits next to Share: asked first, so a slip does not hide the lines a bug report needs.
        if (askClear) io.github.excusemi.pulsesquared.ui.design.SwDialog(stringResource(R.string.settings2_clear_ask), { askClear = false },
            confirm = stringResource(R.string.settings2_clear), onConfirm = { askClear = false; onClear() }, dismiss = stringResource(R.string.cancel), destructive = true) {
            Text(stringResource(R.string.settings2_clear_ask_body), style = MaterialTheme.typography.bodyMedium)
        }
        io.github.excusemi.pulsesquared.ui.design.InfoNote(stringResource(R.string.settings2_log_note))
        if (upload != null) {
            // Taller than the screen on a small phone: it scrolls and the log keeps its place below.
            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) { upload() }
        }
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            FilterChip(selected = filter == null, onClick = { onFilter(null) }, label = { Text(stringResource(R.string.settings2_all)) }, colors = io.github.excusemi.pulsesquared.ui.design.swChipColors(), modifier = Modifier.padding(end = 6.dp))
            LogSource.entries.filter { sources == null || it in sources || it == filter }.forEach { s ->
                FilterChip(selected = filter == s, onClick = { onFilter(s) }, label = { Text(sourceName(s)) }, colors = io.github.excusemi.pulsesquared.ui.design.swChipColors(), modifier = Modifier.padding(end = 6.dp))
            }
            FilterChip(selected = showRaw, onClick = { onShowRaw(!showRaw) }, label = { Text(stringResource(R.string.settings2_raw)) }, colors = io.github.excusemi.pulsesquared.ui.design.swChipColors(), modifier = Modifier.padding(end = 6.dp))
        }
        if (shown.isEmpty() && loading) {
            io.github.excusemi.pulsesquared.ui.design.StoredLoadLine(true)
        } else if (shown.isEmpty()) {
            io.github.excusemi.pulsesquared.ui.design.EmptyLine(stringResource(R.string.settings2_nothing_logged))
        } else {
            val listState = rememberLazyListState()
            val nearEnd by remember { derivedStateOf { (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= listState.layoutInfo.totalItemsCount - 50 } }
            LaunchedEffect(nearEnd, shown.size) { if (nearEnd) onMore() }
            androidx.compose.material3.Surface(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    items(shown, key = { it.id }) { s -> LogRow(s.line) }
                }
            }
        }
    }
}

@Composable
private fun LogRow(l: LogLine) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Text(listOfNotNull(l.time.takeIf { it.isNotEmpty() }, l.source?.let { sourceName(it) }).joinToString("  "),
            style = io.github.excusemi.pulsesquared.theme.SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // The routine's name now, shown only here: the line itself keeps the ids (no personal text in the log).
        io.github.excusemi.pulsesquared.ui.routine.RoutineLogName(l.text)
        Text(l.text, style = MaterialTheme.typography.bodyMedium)
        // A line of a routine: one tap to its run's why page, or to the routine.
        io.github.excusemi.pulsesquared.ui.routine.RoutineLogLinkRow(l.text)
    }
}

/** A source's name in the app's language, for the filter and the line's heading; the log file keeps [LogSource.label]. */
@Composable
private fun sourceName(source: LogSource): String = when (source) {
    LogSource.Watch -> stringResource(R.string.recent_family_watch)
    LogSource.Health -> stringResource(R.string.recent_source_health)
    LogSource.Workouts -> stringResource(R.string.today_workouts)
    LogSource.App -> stringResource(R.string.recent_family_app)
    LogSource.HomeAssistant -> source.label
}
