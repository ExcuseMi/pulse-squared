package io.github.excusemi.pulsesquared.ui.settings

import io.github.excusemi.pulsesquared.search.searchTarget
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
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
    /** The full backup's warning and password, before the file is picked. */
    data object FullAsk : DataStep
    /** A full backup picked for a restore: its password first; [wrong] after a password that did not open it. */
    class Unlock(val locked: ArchiveRead.Locked, val wrong: Boolean = false) : DataStep
}

/**
 * Settings > Your data: [healthConnect] first (its on/off switch), then Export data writes one file through Android's
 * picker, Import data reads one back.
 */
/** Whether the document at [uri] is known to hold nothing (size 0); unknown counts as not empty. */
internal fun emptyDocument(context: android.content.Context, uri: android.net.Uri): Boolean = runCatching {
    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
        c.moveToFirst() && !c.isNull(0) && c.getLong(0) == 0L
    } ?: false
}.getOrDefault(false)

@Composable
fun DataTransferGroup(healthConnect: (@Composable () -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<DataStep>(DataStep.Idle) }
    val exported = stringResource(R.string.data_exported)
    val exportedSensitive = stringResource(R.string.data_exported_routines_sensitive)
    val failed = stringResource(R.string.data_failed)
    val newer = stringResource(R.string.data_import_newer)
    val notOurs = stringResource(R.string.data_import_not_ours)
    val imported = stringResource(R.string.data_imported)
    val fullExported = stringResource(R.string.data_full_exported)
    val passwordGone = stringResource(R.string.data_full_password_gone)
    // The password of the full backup between its dialog and the file picked; cleared once written.
    var fullPassword by remember { mutableStateOf<CharArray?>(null) }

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
        // Recipients or keyed links in the routines: said with the result, so the file is shared with care.
        if (uri != null) run { val m = AppDataFiles.export(context, uri); DataStep.Message(if (io.github.excusemi.pulsesquared.backup.RoutineRestore.INCLUDED in m.leftOut) "$exported\n\n$exportedSensitive" else exported) }
    }
    val createFull = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(io.github.excusemi.pulsesquared.backup.FullBackup.MIME)) { uri ->
        val password = fullPassword
        fullPassword = null
        if (uri != null && password != null) run {
            try { AppDataFiles.export(context, uri, password) } finally { password.fill(' ') }
            DataStep.Message(fullExported)
        } else if (uri != null) {
            // The app's process was ended while the file was picked (a rotation keeps the password: MainActivity handles
            // it itself): the password is gone, and it is said. Only a file this left empty goes; a backup picked to be
            // overwritten keeps its contents.
            if (emptyDocument(context, uri)) runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri) }
            step = DataStep.Message(passwordGone)
        } else password?.fill(' ')
    }
    fun readStep(r: ArchiveRead): DataStep = when (r) {
        is ArchiveRead.Ok -> DataStep.Preview(r.content)
        is ArchiveRead.Newer -> DataStep.Message(newer.format(r.format))
        ArchiveRead.NotOurs, ArchiveRead.WrongPassword -> DataStep.Message(notOurs)
        is ArchiveRead.Locked -> DataStep.Unlock(r)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run { readStep(AppDataFiles.read(context, uri)) }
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
        onFullExport = { if (!busy) step = DataStep.FullAsk },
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
        DataStep.FullAsk -> FullBackupDialog(onCancel = { step = DataStep.Idle }) { password ->
            fullPassword = password
            step = DataStep.Idle
            createFull.launch(io.github.excusemi.pulsesquared.backup.FullBackup.fileName(LocalDate.now().toString()))
        }
        is DataStep.Unlock -> UnlockDialog(s.wrong, onCancel = { step = DataStep.Idle }) { password ->
            run {
                val r = try { AppDataFiles.unlock(s.locked, password) } finally { password.fill(' ') }
                if (r == ArchiveRead.WrongPassword) DataStep.Unlock(s.locked, wrong = true) else readStep(r)
            }
        }
        is DataStep.Message -> SwDialog(null, onDismiss = { step = DataStep.Idle }, confirm = stringResource(R.string.ok), onConfirm = { step = DataStep.Idle }) {
            Text(s.text, style = MaterialTheme.typography.bodyMedium)
        }
        else -> Unit
    }
}

/**
 * Restore from a backup as Settings > Your data > Restore does it (pick the file, its preview, Import), from another
 * page: returns what starts it; its dialogs show where this is called. [onImported] after an import.
 */
@Composable
fun rememberRestoreFromBackup(onImported: () -> Unit = {}): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<DataStep>(DataStep.Idle) }
    val failed = stringResource(R.string.data_failed)
    val newer = stringResource(R.string.data_import_newer)
    val notOurs = stringResource(R.string.data_import_not_ours)
    val imported = stringResource(R.string.device_restore_first_done)
    fun run(block: suspend () -> DataStep) {
        step = DataStep.Busy
        scope.launch {
            step = try {
                withContext(Dispatchers.IO) { block() }
            } catch (t: Throwable) {
                Timber.w(t, "Restore of the app data failed")
                DataStep.Message(failed.format(t.javaClass.simpleName))
            }
        }
    }
    fun readStep(r: ArchiveRead): DataStep = when (r) {
        is ArchiveRead.Ok -> DataStep.Preview(r.content)
        is ArchiveRead.Newer -> DataStep.Message(newer.format(r.format))
        ArchiveRead.NotOurs, ArchiveRead.WrongPassword -> DataStep.Message(notOurs)
        is ArchiveRead.Locked -> DataStep.Unlock(r)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run { readStep(AppDataFiles.read(context, uri)) }
    }
    when (val s = step) {
        is DataStep.Preview -> ImportPreviewDialog(s.content, onCancel = { step = DataStep.Idle }) { modes ->
            run { AppDataFiles.import(context, s.content, modes); onImported(); DataStep.Message(imported) }
        }
        is DataStep.Unlock -> UnlockDialog(s.wrong, onCancel = { step = DataStep.Idle }) { password ->
            run {
                val r = try { AppDataFiles.unlock(s.locked, password) } finally { password.fill(' ') }
                if (r == ArchiveRead.WrongPassword) DataStep.Unlock(s.locked, wrong = true) else readStep(r)
            }
        }
        is DataStep.Message -> SwDialog(null, onDismiss = { step = DataStep.Idle }, confirm = stringResource(R.string.ok), onConfirm = { step = DataStep.Idle }) {
            Text(s.text, style = MaterialTheme.typography.bodyMedium)
        }
        else -> Unit
    }
    return { if (step != DataStep.Busy) open.launch(arrayOf(AppDataArchive.MIME, "application/octet-stream")) }
}

/** The rows of Your data: Health Connect, Back up, Restore, then the exports of the history and the workouts (null: not shown). */
@Composable
internal fun DataTransferRows(
    onExport: () -> Unit, onImport: () -> Unit,
    onExportHistory: ((json: Boolean) -> Unit)? = null, onExportWorkouts: ((json: Boolean) -> Unit)? = null,
    onSetupImport: (() -> Unit)? = null, onCopyDocLink: (() -> Unit)? = null,
    healthConnect: (@Composable () -> Unit)? = null,
    onFullExport: (() -> Unit)? = null,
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
        onFullExport?.let { go -> {
            SwListRow(stringResource(R.string.data_full_export), subtitle = stringResource(R.string.data_full_export_line), icon = androidx.compose.material.icons.Icons.Filled.Lock,
                onClick = go, modifier = Modifier.testTag(FULL_BACKUP_ROW_TAG).searchTarget("settings/full-backup"))
        } },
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
const val FULL_BACKUP_ROW_TAG = "full-backup"

/**
 * Full backup: what the file holds (passwords and links, so a restore needs nothing entered again) and a password
 * typed twice that seals it. The password goes to [onGo] once both are the same and long enough.
 */
@Composable
internal fun FullBackupDialog(onCancel: () -> Unit, onGo: (CharArray) -> Unit) {
    var first by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    SwDialog(
        title = stringResource(R.string.data_full_title), onDismiss = onCancel,
        confirm = stringResource(R.string.data_full_go), onConfirm = { onGo(first.toCharArray()) }, confirmEnabled = fullPasswordOk(first, again),
        dismiss = stringResource(R.string.cancel),
    ) { FullBackupForm(first, { first = it }, again, { again = it }) }
}

/** The full backup's password may seal the file: long enough and typed the same twice. Pure. */
internal fun fullPasswordOk(first: String, again: String): Boolean =
    first.length >= io.github.excusemi.pulsesquared.backup.FullBackup.MIN_PASSWORD && again == first

/** The full backup dialog's body: the warning, what a restore brings back, the password twice. */
@Composable
internal fun FullBackupForm(first: String, onFirst: (String) -> Unit, again: String, onAgain: (String) -> Unit) {
    val short = first.length < io.github.excusemi.pulsesquared.backup.FullBackup.MIN_PASSWORD
    Column(Modifier.verticalScroll(rememberScrollState()).testTag("full-backup-dialog"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WarningLine(stringResource(R.string.data_full_warning))
        Text(stringResource(R.string.data_full_what), style = MaterialTheme.typography.bodySmall)
        PasswordField(first, onFirst, stringResource(R.string.data_full_password), "full-password",
            stringResource(R.string.data_full_password_short).takeIf { short && first.isNotEmpty() })
        PasswordField(again, onAgain, stringResource(R.string.data_full_password_again), "full-password-again",
            stringResource(R.string.data_full_password_differ).takeIf { again.isNotEmpty() && again != first })
    }
}

/** A full backup picked for a restore: its password; [wrong] after one that did not open it. */
@Composable
internal fun UnlockDialog(wrong: Boolean, onCancel: () -> Unit, onOpen: (CharArray) -> Unit) {
    var password by remember { mutableStateOf("") }
    SwDialog(
        title = stringResource(R.string.data_full_unlock_title), onDismiss = onCancel,
        confirm = stringResource(R.string.data_full_open), onConfirm = { onOpen(password.toCharArray()) }, confirmEnabled = password.isNotEmpty(),
        dismiss = stringResource(R.string.cancel),
    ) { UnlockForm(password, { password = it }, wrong) }
}

/** The restore's password dialog body; [wrong] says the last one did not open the file. */
@Composable
internal fun UnlockForm(password: String, onChange: (String) -> Unit, wrong: Boolean) {
    Column(Modifier.testTag("full-unlock-dialog"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.data_full_unlock_note), style = MaterialTheme.typography.bodyMedium)
        PasswordField(password, onChange, stringResource(R.string.data_full_password), "full-unlock-password",
            stringResource(R.string.data_full_wrong).takeIf { wrong })
    }
}

/** A warning in words: the mark in the error colour, the text in ink. */
@Composable
private fun WarningLine(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Warning, contentDescription = null,
            tint = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 2.dp).size(18.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** A password field; [problem] under it in ink with a warning mark. */
@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, label: String, tag: String, problem: String?) {
    androidx.compose.material3.OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag(tag),
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password),
        // The problem in ink with a warning mark; the field itself keeps its colours (text carries no colour).
        supportingText = problem?.let { { WarningLine(it) } },
    )
}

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
            Text(stringResource(if (content.full) R.string.data_full_import_settings else R.string.data_import_settings, pluralStringResource(R.plurals.data_import_settings_count, m.settings, m.settings),
                pluralStringResource(R.plurals.data_import_js_plugins, m.jsPlugins, m.jsPlugins)), style = MaterialTheme.typography.bodySmall)
            if (content.full) Text(stringResource(R.string.data_full_import_note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("full-import-note"))
            else Text(stringResource(R.string.data_import_note), style = MaterialTheme.typography.bodySmall)
            if (m.food > 0) Text(pluralStringResource(R.plurals.data_import_food, m.food, m.food), style = MaterialTheme.typography.bodySmall)
            RoutinesPreview(content)
            val reenter = io.github.excusemi.pulsesquared.backup.RoutineRestore.reenter(m.leftOut)
            if (reenter.isNotEmpty()) {
                val names = androidx.compose.runtime.remember { io.github.excusemi.pulsesquared.plugins.PluginNames.all() }
                val context = androidx.compose.ui.platform.LocalContext.current
                Text(stringResource(R.string.data_import_reenter, reenter.map { leftOutLine(it, names, context::getString) }.distinct().joinToString(", ")), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** The file's routines: how many take the place of the ones here, those left out, a format that keeps the ones here, recipients in them. */
@Composable
internal fun RoutinesPreview(content: AppDataContent) {
    val plan = remember(content) { io.github.excusemi.pulsesquared.backup.RoutineRestore.plan(content.routines) } ?: return
    val context = androidx.compose.ui.platform.LocalContext.current
    val here = remember(content) { runCatching { io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(context.applicationContext).all.value.size }.getOrDefault(0) }
    Column(Modifier.testTag("import-routines"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (plan.keepHere) {
            WarningLine(pluralStringResource(R.plurals.data_import_routines_kept, plan.inFile, plan.inFile))
            return@Column
        }
        Text(pluralStringResource(R.plurals.data_import_routines, plan.read.size, plan.read.size, here), style = MaterialTheme.typography.bodySmall)
        if (plan.unread > 0) WarningLine(pluralStringResource(R.plurals.data_import_routines_unread, plan.unread, plan.unread))
        if (plan.sensitive) WarningLine(stringResource(R.string.data_import_routines_sensitive))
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
 * as the person knows it: whose it is and what it is called on its page ("Home Assistant: Access token", "Nextcloud
 * Talk: App password", "Calendar links"), in the app's language ([text]). An unknown one keeps the last part of its key.
 */
internal fun leftOutLine(entry: String, names: Map<String, String>, text: (Int) -> String): String {
    val id = entry.substringBefore(": ", "")
    if (id.isEmpty()) return entry
    val key = entry.substringAfter(": ")
    val last = key.substringAfterLast('.')
    val what = when (last) {
        "token" -> text(R.string.ntfy_token)
        "password" -> text(R.string.ntfy_password)
        "url", "webhook" -> text(R.string.data_left_address)
        "secret", "watch_secret" -> text(R.string.data_left_secrets)
        else -> last.replace('_', ' ')
    }
    return when (id) {
        io.github.excusemi.pulsesquared.messages.MessagesRunner.SECRETS -> when (key) {
            io.github.excusemi.pulsesquared.messages.MessagesStore.TALK_PASSWORD -> "${text(R.string.msg_way_talk)}: ${text(R.string.msg_talk_password)}"
            io.github.excusemi.pulsesquared.messages.MessagesStore.TELEGRAM_TOKEN -> "${text(R.string.msg_way_telegram)}: ${text(R.string.msg_telegram_token)}"
            else -> what
        }
        io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner.SECRETS -> "${text(R.string.msg_way_ntfy)}: $what"
        io.github.excusemi.pulsesquared.providers.builtin.email.EmailRunner.SECRETS -> "${text(R.string.msg_way_email)}: ${text(R.string.email_password)}"
        // The runtime of the JS plugins keeps the calendar links and each JS plugin's own secrets: "calendar.link.<id>.secret_url", "<plugin>.secret".
        "jsruntime" -> if (key.startsWith("calendar.link.")) text(R.string.data_left_calendar_links) else "${key.removePrefix("pack.").substringBefore('.')}: $what"
        else -> "${names[id] ?: id}: $what"
    }
}
