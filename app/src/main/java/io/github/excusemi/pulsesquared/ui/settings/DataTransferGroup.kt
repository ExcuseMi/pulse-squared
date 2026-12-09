package io.github.excusemi.pulsesquared.ui.settings

import io.github.excusemi.pulsesquared.search.searchTarget
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.backup.AppDataArchive
import io.github.excusemi.pulsesquared.backup.AppDataContent
import io.github.excusemi.pulsesquared.backup.AppDataFiles
import io.github.excusemi.pulsesquared.backup.ArchiveRead
import io.github.excusemi.pulsesquared.backup.ImportMode
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.SwChip
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/** What the Your data group shows over About: nothing, the preview of a picked file, or one message. */
private sealed interface DataStep {
    data object Idle : DataStep
    data object Busy : DataStep
    data class Preview(val content: AppDataContent) : DataStep
    data class Message(val text: String) : DataStep
}

/**
 * Settings > Your data: [healthConnect] first (its on/off switch), then Export data writes one file through Android's
 * picker, Import data reads one back.
 */
@Composable
fun DataTransferGroup(healthConnect: (@Composable () -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<DataStep>(DataStep.Idle) }
    val exported = stringResource(R.string.data_exported)
    val failed = stringResource(R.string.data_failed)
    val newer = stringResource(R.string.data_import_newer)
    val notOurs = stringResource(R.string.data_import_not_ours)
    val imported = stringResource(R.string.data_imported)

    fun run(block: suspend () -> DataStep) {
        step = DataStep.Busy
        scope.launch {
            step = try {
                withContext(Dispatchers.IO) { block() }
            } catch (t: Throwable) {
                Timber.w(t, "Export or import of the app data failed")
                DataStep.Message(failed.format(t.javaClass.simpleName))
            }
        }
    }

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(AppDataArchive.MIME)) { uri ->
        if (uri != null) run { AppDataFiles.export(context, uri); DataStep.Message(exported) }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run {
            when (val r = AppDataFiles.read(context, uri)) {
                is ArchiveRead.Ok -> DataStep.Preview(r.content)
                is ArchiveRead.Newer -> DataStep.Message(newer.format(r.format))
                ArchiveRead.NotOurs -> DataStep.Message(notOurs)
            }
        }
    }

    val busy = step == DataStep.Busy
    val noHistory = stringResource(R.string.history_export_none)
    val noWorkouts = stringResource(R.string.workouts_export_none)
    // The same share as on the tabs: nothing to share is said in the message.
    fun share(none: String, block: (Boolean) -> Boolean): (Boolean) -> Unit = { json -> if (!busy) run { if (block(json)) DataStep.Idle else DataStep.Message(none) } }
    // An import file (docs/IMPORT.md): its text goes to the preview over the app.
    val openSetup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            withContext(Dispatchers.IO) { runCatching { io.github.excusemi.pulsesquared.setupimport.SetupImport.read(context, uri) }.getOrNull() }
                ?.let(io.github.excusemi.pulsesquared.setupimport.SetupImport::offer)
        }
    }
    val clipboardEmpty = stringResource(R.string.si_clipboard_empty)
    val copied = stringResource(R.string.si_copied)
    var askingSetup by remember { mutableStateOf(false) }
    DataTransferRows(
        healthConnect = healthConnect,
        onExport = { if (!busy) create.launch(AppDataArchive.fileName(LocalDate.now().toString())) },
        onImport = { if (!busy) open.launch(arrayOf(AppDataArchive.MIME, "application/octet-stream")) },
        onExportHistory = share(noHistory) { io.github.excusemi.pulsesquared.ui.health.history.HistoryShare.share(context, it) },
        onExportWorkouts = share(noWorkouts) { io.github.excusemi.pulsesquared.ui.health.history.WorkoutShare.share(context, it) },
        onSetupImport = { askingSetup = true },
        onCopyDocLink = {
            val cm = context.getSystemService(android.content.ClipboardManager::class.java)
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("IMPORT.md", io.github.excusemi.pulsesquared.setupimport.SetupImport.DOC_URL))
            io.github.excusemi.pulsesquared.ui.common.AppSnackbar(copied)
        },
    )
    if (askingSetup) {
        val choices = listOf(stringResource(R.string.si_open_file), stringResource(R.string.si_paste))
        io.github.excusemi.pulsesquared.ui.design.ChoiceDialog(stringResource(R.string.si_row), choices, -1, { i ->
            askingSetup = false
            if (i == 0) openSetup.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            else {
                val clip = context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
                val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                if (io.github.excusemi.pulsesquared.setupimport.SetupLink.isLink(text) || text.startsWith("{")) io.github.excusemi.pulsesquared.setupimport.SetupImport.offer(text)
                else step = DataStep.Message(clipboardEmpty)
            }
        }, { askingSetup = false })
    }

    when (val s = step) {
        is DataStep.Preview -> ImportPreviewDialog(s.content, onCancel = { step = DataStep.Idle }) { modes ->
            run { AppDataFiles.import(context, s.content, modes); DataStep.Message(imported) }
        }
        is DataStep.Message -> SwDialog(null, onDismiss = { step = DataStep.Idle }, confirm = stringResource(R.string.ok), onConfirm = { step = DataStep.Idle }) {
            Text(s.text, style = MaterialTheme.typography.bodyMedium)
        }
        else -> Unit
    }
}

/** The rows of Your data: Health Connect, Back up, Restore, then the exports of the history and the workouts (null: not shown). */
@Composable
internal fun DataTransferRows(
    onExport: () -> Unit, onImport: () -> Unit,
    onExportHistory: ((json: Boolean) -> Unit)? = null, onExportWorkouts: ((json: Boolean) -> Unit)? = null,
    onSetupImport: (() -> Unit)? = null, onCopyDocLink: (() -> Unit)? = null,
    healthConnect: (@Composable () -> Unit)? = null,
) {
    // One Export row: it asks what (history or workouts) and how (CSV or JSON).
    var asking by remember { mutableStateOf(false) }
    val choices = listOfNotNull(
        onExportHistory?.let { e -> stringResource(R.string.rt_export_history_csv) to { e(false) } },
        onExportHistory?.let { e -> stringResource(R.string.rt_export_history_json) to { e(true) } },
        onExportWorkouts?.let { e -> stringResource(R.string.rt_export_workouts_csv) to { e(false) } },
        onExportWorkouts?.let { e -> stringResource(R.string.rt_export_workouts_json) to { e(true) } },
    )
    GroupCard(title = stringResource(R.string.data_section), rows = listOfNotNull<@Composable () -> Unit>(
        healthConnect,
        { SwListRow(stringResource(R.string.data_export), subtitle = stringResource(R.string.data_export_line), icon = androidx.compose.material.icons.Icons.Filled.Backup, onClick = onExport, modifier = Modifier.searchTarget("settings/backup")) },
        { SwListRow(stringResource(R.string.data_import), subtitle = stringResource(R.string.data_import_line), icon = androidx.compose.material.icons.Icons.Filled.Restore, onClick = onImport, modifier = Modifier.searchTarget("settings/restore")) },
        onSetupImport?.let { go -> {
            SwListRow(stringResource(R.string.si_row), subtitle = stringResource(R.string.si_row_line), icon = androidx.compose.material.icons.Icons.Filled.PlaylistAdd,
                onClick = go, modifier = Modifier.testTag(SETUP_IMPORT_ROW_TAG).searchTarget("settings/setup-import"),
                trailing = onCopyDocLink?.let { copy -> { io.github.excusemi.pulsesquared.ui.design.SwTextButton(stringResource(R.string.si_copy_link), copy) } })
        } },
        if (choices.isEmpty()) null else ({
            SwListRow(stringResource(R.string.rt_export), subtitle = stringResource(R.string.rt_export_sub), icon = androidx.compose.material.icons.Icons.Filled.FileUpload,
                onClick = { asking = true }, modifier = Modifier.testTag(EXPORT_ROW_TAG).searchTarget("settings/export"))
        }),
    ))
    if (asking) io.github.excusemi.pulsesquared.ui.design.ChoiceDialog(stringResource(R.string.rt_export), choices.map { it.first }, -1,
        { i -> asking = false; choices[i].second() }, { asking = false })
}

const val EXPORT_ROW_TAG = "export-data"
const val SETUP_IMPORT_ROW_TAG = "setup-import"

/** What a picked file holds, from which app version and date; per watch merge or replace; then Import. */
@Composable
internal fun ImportPreviewDialog(content: AppDataContent, onCancel: () -> Unit, onImport: (Map<String, ImportMode>) -> Unit) {
    val m = content.manifest
    var modes by remember(content) { mutableStateOf(m.watches.associate { it.id to ImportMode.MERGE }) }
    val date = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].let { l -> DateTimeFormatter.ofPattern(io.github.excusemi.pulsesquared.i18n.DateText.patternText(l, io.github.excusemi.pulsesquared.i18n.DateText.DAY_MONTH_YEAR) + ", " + io.github.excusemi.pulsesquared.i18n.ClockText.pattern(io.github.excusemi.pulsesquared.i18n.hour24()), l) }.format(Instant.ofEpochMilli(m.createdAt).atZone(ZoneId.systemDefault()))
    SwDialog(
        title = stringResource(R.string.data_import),
        onDismiss = onCancel,
        confirm = stringResource(R.string.data_import_confirm),
        onConfirm = { onImport(modes) },
        dismiss = stringResource(R.string.cancel),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.data_import_from, m.app, date), style = MaterialTheme.typography.bodyMedium)
            if (m.watches.isNotEmpty()) Text(stringResource(R.string.data_import_modes_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
            m.watches.forEach { w ->
                // A watch that was never named is no raw id ("gshock-112233445566"): its last four characters tell two apart.
                Text(w.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.data_import_unnamed, w.id.takeLast(4)), style = MaterialTheme.typography.labelLarge)
                Text(stringResource(R.string.data_import_watch, pluralStringResource(R.plurals.data_import_days, w.days, w.days),
                    pluralStringResource(R.plurals.data_import_nights, w.nights, w.nights),
                    pluralStringResource(R.plurals.data_import_workouts, w.workouts, w.workouts)) +
                    (if (w.firstDate != null) ", " + importRange(w.firstDate, w.lastDate, locale).let { (from, to) -> stringResource(R.string.data_import_range, from, to) } else ""),
                    style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SwChip(stringResource(R.string.data_merge), modes[w.id] == ImportMode.MERGE) { modes = modes + (w.id to ImportMode.MERGE) }
                    SwChip(stringResource(R.string.data_replace), modes[w.id] == ImportMode.REPLACE) { modes = modes + (w.id to ImportMode.REPLACE) }
                }
            }
            Text(stringResource(R.string.data_import_settings, pluralStringResource(R.plurals.data_import_settings_count, m.settings, m.settings),
                pluralStringResource(R.plurals.data_import_js_plugins, m.jsPlugins, m.jsPlugins)), style = MaterialTheme.typography.bodySmall)
            if (m.food > 0) Text(pluralStringResource(R.plurals.data_import_food, m.food, m.food), style = MaterialTheme.typography.bodySmall)
            if (m.leftOut.isNotEmpty()) {
                val names = androidx.compose.runtime.remember { io.github.excusemi.pulsesquared.plugins.PluginNames.all() }
                Text(stringResource(R.string.data_import_reenter, m.leftOut.joinToString(", ") { leftOutLine(it, names) }), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * The days a watch's data covers as the rest of the app writes dates: "27 Apr" and "24 Nov 2026", the first with its
 * year only when the two differ. A date that is no ISO date stays as it is.
 */
internal fun importRange(first: String, last: String?, locale: java.util.Locale): Pair<String, String> {
    val a = runCatching { LocalDate.parse(first) }.getOrNull()
    val b = last?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val full = io.github.excusemi.pulsesquared.i18n.DateText.pattern(locale, io.github.excusemi.pulsesquared.i18n.DateText.DAY_MONTH_YEAR)
    val short = io.github.excusemi.pulsesquared.i18n.DateText.pattern(locale, io.github.excusemi.pulsesquared.i18n.DateText.DAY_MONTH)
    val from = a?.format(if (b != null && a.year == b.year) short else full) ?: first
    return from to (b?.format(full) ?: last.orEmpty())
}

/**
 * A secret to enter again ("home_assistant_mqtt: ha.token", [io.github.excusemi.pulsesquared.backup.ExportRules.describe])
 * as the person knows it: the plugin's name and the last part of the key ("Home Assistant: token").
 */
internal fun leftOutLine(entry: String, names: Map<String, String>): String {
    val id = entry.substringBefore(": ", "")
    if (id.isEmpty()) return entry
    return "${names[id] ?: id}: ${entry.substringAfter(": ").substringAfterLast('.')}"
}
