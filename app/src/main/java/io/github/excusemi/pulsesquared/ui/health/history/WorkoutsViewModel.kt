package io.github.excusemi.pulsesquared.ui.health.history

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.excusemi.pulsesquared.history.UploadSite
import io.github.excusemi.pulsesquared.history.WorkoutFit
import io.github.excusemi.pulsesquared.history.WorkoutFormat
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutSelection
import io.github.excusemi.pulsesquared.history.WorkoutUploadMarks
import io.github.excusemi.pulsesquared.history.WorkoutUploads
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class WorkoutsViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
    /** The key of the watch whose workouts are shown ([ShownHistory]): a watch known later, or another one opened, moves it. */
    private val key = kotlinx.coroutines.flow.MutableStateFlow(io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(context))
    private val dao get() = ShownHistory.dao(context, key.value)
    private val _ui = MutableStateFlow(WorkoutsUi(loaded = false))
    val ui: StateFlow<WorkoutsUi> = _ui

    val events = WorkoutEvents(
        onSelect = ::select,
        onExportWorkout = { exportOne(it, _ui.value.selected) },
        onStartSelection = { w -> _ui.update { it.copy(selection = WorkoutSelection.start(w)) } },
        onToggle = { w -> _ui.update { u -> u.copy(selection = u.selection?.let { WorkoutSelection.toggle(it, w) }) } },
        onSelectNotSaved = { site -> _ui.update { u -> u.copy(selection = WorkoutSelection.addNotSaved(u.selection.orEmpty(), u.workouts, u.saved[site].orEmpty())) } },
        onCloseSelection = { _ui.update { it.copy(selection = null) } },
        onPage = { page -> _ui.update { it.copy(page = page, selection = null) } },
        onSaveFor = { saveFor(it, targets()) },
        onSaveLast = { site -> saveFor(site, listOfNotNull(_ui.value.workouts.firstOrNull())) },
        onExportLast = { f -> _ui.value.workouts.firstOrNull()?.let { w -> exportOne(f, _ui.value.last?.takeIf { it.workout == w }) } },
        onExportSelected = ::exportSelected,
    )

    /** The workouts a save or export is for: the chosen ones in selection mode, else the opened one. */
    private fun targets(): List<WorkoutRow> {
        val u = _ui.value
        return u.selection?.let { WorkoutSelection.of(it, u.workouts) } ?: listOfNotNull(u.selected?.workout)
    }

    /** One workout with its laps, samples and route, as its page has it. Blocking. */
    private fun detailOf(w: WorkoutRow, log: Boolean = false): WorkoutDetail {
        val samples = dao.samplesOf(w.startMs, w.sport)
        val phone = runCatching { dao.routePointsOf(w) }.getOrDefault(emptyList())
        val watch = key.value
        val route = runCatching { WorkoutRoutes.view(watch, w, phone, samples) }.getOrNull()
        if (log) AppLog.log(LogSource.Workouts, "Workout route: ${phone.size} phone positions in its time, route parts: phone=${route?.phoneRoute?.size ?: 0} watch=${route?.watchRoute?.size ?: 0}")
        return WorkoutDetail(w, dao.lapsOf(w.startMs, w.sport), samples, route, dao.minuteLapsOf(w.startMs, w.sport))
    }

    private fun saveFor(site: UploadSite, list: List<WorkoutRow>) {
        if (list.isEmpty() || _ui.value.busy) return
        val zone = _ui.value.zone
        _ui.update { it.copy(busy = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val names = WorkoutUploads.fileNames(list, WorkoutFormat.FIT, zone)
            val note = runCatching {
                val files = list.mapIndexed { i, w -> names[i] to WorkoutFit.write(WorkoutShare.track(detailOf(w))) }
                val folder = WorkoutDownloads.save(context, WorkoutUploads.folderName(site, System.currentTimeMillis(), zone), files)
                WorkoutUploadMarks.mark(context, site, list.map(WorkoutUploads::key))
                AppLog.log(LogSource.Workouts, "Save for ${site.folder}: ${files.size} FIT files in $folder")
                UploadNote(site, files.size, folder)
            }.getOrElse {
                if (it is kotlinx.coroutines.CancellationException) throw it
                AppLog.log(LogSource.Workouts, "Save for ${site.folder}: failed: ${it.javaClass.simpleName} ${it.message}")
                UploadNote(site, 0, "", failed = SaveFailure.of(it))
            }
            _ui.update { it.copy(busy = false, uploadNote = note, selection = if (note.failed == null) null else it.selection) }
            if (note.failed == null) {
                val opened = WorkoutDownloads.open(context, site.url)
                AppLog.log(LogSource.Workouts, "Save for ${site.folder}: upload page ${if (opened) "opened" else "not opened, no browser"}")
            }
        }
    }

    private fun exportSelected(format: WorkoutFormat) {
        val list = targets()
        if (list.isEmpty() || _ui.value.busy) return
        val zone = _ui.value.zone
        _ui.update { it.copy(busy = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val n = runCatching { WorkoutShare.shareMany(context, list.map { detailOf(it) }, format, zone) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; AppLog.log(LogSource.Workouts, "Workout export: ${list.size} as ${format.name} failed: ${it.message}") }
                .getOrDefault(0)
            AppLog.log(LogSource.Workouts, "Workout export: $n of ${list.size} as ${format.name} to the share sheet")
            _ui.update { it.copy(busy = false, selection = if (n > 0) null else it.selection) }
        }
    }

    private fun exportOne(format: io.github.excusemi.pulsesquared.history.WorkoutFormat, d: WorkoutDetail?) {
        d ?: return
        val zone = _ui.value.zone
        viewModelScope.launch(Dispatchers.IO) {
            val log = io.github.excusemi.pulsesquared.log.LogSource.Workouts
            runCatching { WorkoutShare.shareOne(context, d, format, zone) }
                .onSuccess { io.github.excusemi.pulsesquared.log.AppLog.log(log, "Workout export: ${format.name} ${if (it) "to the share sheet" else "nothing to write"}") }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; io.github.excusemi.pulsesquared.log.AppLog.log(log, "Workout export: ${format.name} failed: ${it.message}") }
        }
    }

    private fun select(w: WorkoutRow?) {
        _ui.update { it.copy(uploadNote = null) }
        if (w == null) { _ui.update { it.copy(selected = null) }; return }
        viewModelScope.launch {
            val d = withContext(Dispatchers.IO) { detailOf(w, log = true) }
            _ui.update { it.copy(selected = d) }
        }
    }

    /** The clock for "this month" and "the last 30 days" (a test seam). */
    internal var clock: () -> Long = System::currentTimeMillis

    /** The tab shows again: "this month" and "the last 30 days" are counted from now, not from when the tab was made. */
    fun resumed() = _ui.update { it.copy(nowMs = clock(), zone = java.time.ZoneId.systemDefault()) }

    init {
        viewModelScope.launch(Dispatchers.IO) {
            WorkoutUploadMarks.flow(context).collect { m -> if (m != null) _ui.update { it.copy(saved = m) } }
        }
        viewModelScope.launch(Dispatchers.IO) {
            ShownHistory.keys(context).collect { k ->
                // Another watch: its own workouts from the start, nothing of the one before (the upload marks stay).
                if (k != key.value) { _ui.update { WorkoutsUi(loaded = false, saved = it.saved) }; key.value = k }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            key.flatMapLatest { ShownHistory.dao(context, it).watchWorkouts() }.collect { list ->
                _ui.update { it.copy(workouts = list, loaded = true, nowMs = clock()) }
                // The newest workout's samples and route for the tab's first card.
                val newest = list.firstOrNull()
                if (newest != null && _ui.value.last?.workout != newest) {
                    val d = runCatching { detailOf(newest) }.getOrNull()
                    _ui.update { it.copy(last = d) }
                }
                val hint = io.github.excusemi.pulsesquared.ui.watchhealth.StrideStore.load(context).hint
                _ui.update { it.copy(strideHint = hint) }
            }
        }
    }
}
