package io.github.excusemi.pulsesquared.ui.activities

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.UploadSite
import io.github.excusemi.pulsesquared.history.WorkoutFormat
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutUploads
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwDialog
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.health.history.UploadNote
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutText
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import io.github.excusemi.pulsesquared.ui.health.history.savedFor
import io.github.excusemi.pulsesquared.ui.recent.recentWords

const val WORKOUT_ROW_TAG = "workout-row-"
const val WORKOUTS_ACTIONS_TAG = "workouts-actions"
const val WORKOUTS_NOT_SAVED_TAG = "workouts-not-saved"
const val WORKOUTS_CLOSE_SELECTION_TAG = "workouts-close-selection"
const val WORKOUT_SAVE_TAG = "workout-save-"
const val WORKOUT_FORMAT_TAG = "workout-format-"
const val WORKOUT_SAVED_NOTE_TAG = "workout-saved-note"
const val WORKOUTS_SELECT_LIST_TAG = "workouts-select-list"

/** "Saved for Strava": the sites a workout was saved for; null when none. */
@Composable
fun savedLine(w: WorkoutRow, saved: Map<UploadSite, Set<String>>): String? {
    val sites = savedFor(w, saved)
    return when (sites.size) {
        0 -> null
        1 -> stringResource(R.string.workout_saved_for, sites[0].folder)
        else -> stringResource(R.string.workout_saved_for_both, sites[0].folder, sites[1].folder)
    }
}

const val WORKOUT_EFFORT_TAG = "workout-effort"

/** One workout's row of the list: tap opens it, a long press starts choosing; in selection mode a tap chooses. */
@Composable
internal fun WorkoutListRow(w: WorkoutRow, ui: WorkoutsUi, events: WorkoutEvents, miles: Boolean,
    /** The effort bar and Record mark; null: none (selection mode). */
    marks: WorkoutMarks? = null) {
    val locale = LocalConfiguration.current.locales[0]
    val selecting = ui.selection != null
    val chosen = ui.selection?.contains(WorkoutUploads.key(w)) == true
    // The date, small at the end of the title's line; the time only when another workout is on the same day.
    val days = androidx.compose.runtime.remember(ui.workouts, ui.zone) {
        ui.workouts.groupingBy { java.time.Instant.ofEpochMilli(it.startMs).atZone(ui.zone).toLocalDate() }.eachCount()
    }
    val withTime = (days[java.time.Instant.ofEpochMilli(w.startMs).atZone(ui.zone).toLocalDate()] ?: 0) > 1
    val day: @Composable () -> Unit = {
        Text(WorkoutText.day(w.startMs, ui.zone, locale, io.github.excusemi.pulsesquared.i18n.hour24(), withTime, java.time.LocalDate.now(ui.zone)),
            style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
    val notes = listOfNotNull(marks?.takeIf { !selecting }?.let { recordMark(it.record(w)) }, savedLine(w, ui.saved))
    SwListRow(
        title = io.github.excusemi.pulsesquared.i18n.LibraryNames.sport(w.sport, w.sportName),
        subtitle = notes.joinToString("\n").ifEmpty { null },
        subtitleLines = 3,
        icon = sportIcon(w.sportName).takeIf { !selecting },
        iconTint = sportColor(w.sportName),
        leading = if (selecting) ({ Checkbox(checked = chosen, onCheckedChange = null) }) else null,
        onClick = { if (selecting) events.onToggle(w) else events.onSelect(w) },
        onLongClick = { if (selecting) events.onToggle(w) else events.onStartSelection(w) },
        titleEnd = day,
        trailing = {},
        below = {
            WorkoutColumns(w, miles)
            marks?.share(w)?.takeIf { !selecting }?.let { share ->
                io.github.excusemi.pulsesquared.ui.design.ProgressBar(share, sportColor(w.sportName), Modifier.padding(top = 6.dp).testTag(WORKOUT_EFFORT_TAG))
            }
        },
        // While choosing, the row says to accessibility what it is: a checkbox, chosen or not.
        modifier = Modifier.testTag(WORKOUT_ROW_TAG + WorkoutUploads.key(w)).then(if (selecting) Modifier.semantics {
            role = androidx.compose.ui.semantics.Role.Checkbox
            toggleableState = androidx.compose.ui.state.ToggleableState(chosen)
            selected = chosen
        } else Modifier),
    )
}

/** A row's figures in three fixed columns, the same in every row so they line up: time, distance ("-" without), energy; the unit small under each. */
@Composable
internal fun WorkoutColumns(w: WorkoutRow, miles: Boolean) {
    val locale = LocalConfiguration.current.locales[0]
    val kj = io.github.excusemi.pulsesquared.utils.Energy.kilojoulesNow()
    val dist = io.github.excusemi.pulsesquared.utils.Distance
    val energy = io.github.excusemi.pulsesquared.utils.Energy
    val cells = listOf(
        Triple(FigureIcon.TIME, WorkoutText.duration(w.totalSec, recentWords()).takeIf { w.totalSec != null }, stringResource(R.string.activities_time)),
        Triple(FigureIcon.DISTANCE, w.distance?.takeIf { it > 0.0 }?.let { "%.2f".format(locale, dist.value(it, miles)) }, dist.unit(miles)),
        Triple(FigureIcon.ENERGY, w.kcal?.let { java.text.NumberFormat.getIntegerInstance(locale).format(Math.round(energy.value(it.toDouble(), kj))) }, energy.unit(kj)),
    )
    androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        cells.forEach { (icon, value, unit) ->
            Column(Modifier.weight(1f)) {
                Text(value ?: "-", style = SwType.value, maxLines = 1)
                FigureLabel(icon, unit, SwType.small)
            }
        }
    }
}

/**
 * The list in selection mode: the count in the top bar with "Select not yet saved" (per site) and close; under the
 * list the Share button ([WorkoutShareSheet]). [startSheet]: tests open the sheet at once.
 */
@Composable
internal fun WorkoutSelectionContent(ui: WorkoutsUi, events: WorkoutEvents, miles: Boolean, startSheet: Boolean = false) {
    val selection = ui.selection.orEmpty()
    var sheet by rememberSaveable { mutableStateOf(startSheet) }
    var menu by rememberSaveable { mutableStateOf(false) }
    SwScreen(
        pluralStringResource(R.plurals.workouts_selected, selection.size, selection.size),
        scroll = false,
        actions = {
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.testTag(WORKOUTS_NOT_SAVED_TAG)) {
                    Icon(Icons.Filled.DoneAll, contentDescription = stringResource(R.string.workouts_select_not_saved))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    UploadSite.entries.forEach { site ->
                        DropdownMenuItem(text = { Text(stringResource(R.string.workouts_not_saved_for, site.folder)) },
                            onClick = { menu = false; events.onSelectNotSaved(site) })
                    }
                }
            }
            IconButton(onClick = events.onCloseSelection, modifier = Modifier.testTag(WORKOUTS_CLOSE_SELECTION_TAG)) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.workouts_close_selection))
            }
        },
    ) {
        // Every stored workout, composed as it scrolls in: what can be chosen ("Select not yet saved" too) is all shown.
        // Opened on the first chosen workout (a long press far down the list stays in view).
        val first = androidx.compose.runtime.remember { ui.workouts.indexOfFirst { WorkoutUploads.key(it) in selection }.coerceAtLeast(0) }
        Column(Modifier.weight(1f).fillMaxWidth()) {
            io.github.excusemi.pulsesquared.ui.design.LazyGroupCard(ui.workouts, Modifier.weight(1f, fill = false),
                hairlineStart = io.github.excusemi.pulsesquared.ui.design.ListRowTextStart, listTag = WORKOUTS_SELECT_LIST_TAG, initialIndex = first) { w -> WorkoutListRow(w, ui, events, miles) }
        }
        SwButton(stringResource(R.string.workout_share), { sheet = true }, Modifier.fillMaxWidth().testTag(WORKOUTS_ACTIONS_TAG),
            kind = ButtonKind.FILLED, enabled = selection.isNotEmpty(), busy = ui.busy)
    }
    if (sheet && selection.isNotEmpty()) {
        WorkoutShareSheet(selection.size, true, onSave = { sheet = false; events.onSaveFor(it) }, onExport = { sheet = false; events.onExportSelected(it) },
            onDismiss = { sheet = false })
    }
}

/**
 * Share: Strava and Garmin Connect (FIT files in Downloads, then the site's upload page opens), then each file format
 * to the share sheet. [count] workouts (the chosen ones, or the one opened); [hasRoute] only for one workout: GPX
 * only with a route. Several workouts get every format, GPX with the line that only those with a route have one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkoutShareSheet(count: Int, hasRoute: Boolean, onSave: (UploadSite) -> Unit, onExport: (WorkoutFormat) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            Text(if (count > 1) pluralStringResource(R.plurals.activities_workouts_count, count, count) else stringResource(R.string.workout_share),
                style = MaterialTheme.typography.titleMedium)
            GroupCard(rows = UploadSite.entries.map<UploadSite, @Composable () -> Unit> { site ->
                {
                    SwListRow(site.folder, subtitle = stringResource(R.string.workout_save_for_sub), icon = Icons.Filled.UploadFile,
                        onClick = { onSave(site) }, modifier = Modifier.testTag(WORKOUT_SAVE_TAG + site.id))
                }
            })
            if (WorkoutUploads.overBatch(UploadSite.STRAVA, count)) InfoNote(stringResource(R.string.workout_strava_batch))
            val formats = if (count > 1) WorkoutFormat.entries else WorkoutFormat.offered(hasRoute)
            GroupCard(title = stringResource(R.string.workout_as_file), rows = formats.map<WorkoutFormat, @Composable () -> Unit> { f ->
                {
                    SwListRow(formatName(f), subtitle = if (count > 1 && f == WorkoutFormat.GPX) stringResource(R.string.workout_export_gpx_route_only) else null,
                        icon = Icons.Filled.Share, onClick = { onExport(f) }, modifier = Modifier.testTag(WORKOUT_FORMAT_TAG + f.name))
                }
            })
        }
    }
}

@Composable
internal fun formatName(f: WorkoutFormat): String = when (f) {
    WorkoutFormat.GPX -> stringResource(R.string.workout_export_gpx)
    WorkoutFormat.TCX -> stringResource(R.string.workout_export_tcx)
    WorkoutFormat.FIT -> stringResource(R.string.workout_export_fit)
    WorkoutFormat.CSV -> stringResource(R.string.export_csv)
}

/** After a save: where the files are (the site's upload page opened at once), or why nothing was written. One line. */
@Composable
internal fun UploadNoteLine(note: UploadNote) {
    if (note.failed != null) {
        io.github.excusemi.pulsesquared.ui.design.ProblemText(stringResource(when (note.failed) {
            io.github.excusemi.pulsesquared.ui.health.history.SaveFailure.NO_SPACE -> R.string.workout_save_failed_space
            io.github.excusemi.pulsesquared.ui.health.history.SaveFailure.FOLDER -> R.string.workout_save_failed_folder
            io.github.excusemi.pulsesquared.ui.health.history.SaveFailure.OTHER -> R.string.workout_save_failed_other
        }))
        return
    }
    InfoNote(pluralStringResource(R.plurals.workout_saved_files, note.count, note.count, note.folder.replace("/", " > "), note.site.folder),
        Modifier.testTag(WORKOUT_SAVED_NOTE_TAG))
}
