package io.github.excusemi.pulsesquared.ui.watchhealth

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.runlocation.textInWorkout
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.casio.ConnectionKeepAlive
import org.avmedia.gshockapi.io.ActivityItemCodec
import org.avmedia.gshockapi.io.ActivityListCodec
import org.avmedia.gshockapi.io.ActivityModels
import org.avmedia.gshockapi.io.HeartRateFlagsCodec
import org.avmedia.gshockapi.io.HeartRateSettingCodec
import org.avmedia.gshockapi.io.ProgramTimerCodec
import org.avmedia.gshockapi.io.RunMeasurementCodec
import org.avmedia.gshockapi.io.TrainingAlertCodec
import org.avmedia.gshockapi.io.StrideResetCodec
import org.avmedia.gshockapi.io.TimerNameCodec
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.watchmodes.LatestWrites

data class WorkoutListUi(
    val working: Boolean = false,
    /** The activities the watch shows (0x53), in order. */
    val activities: List<Int>? = null,
    val message: String? = null,
    /** "Use the phone's location": one watch-wide switch (bare 0x40) for Running and Walking; null when not read. */
    val phoneLocation: Boolean? = null,
) {
    /** No list shown (not read, or the last read failed): a return of the watch reads again. */
    val needsRead: Boolean get() = activities == null
}

/** The Workout settings list: the activities the watch shows (0x53), which can be switched and put in order. */
@HiltViewModel
class WorkoutSettingsListViewModel @Inject constructor(
    private val access: WatchSettingsAccess,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    /** A read waits for the watch's health transfer ([WatchSettingsAccess.waiting]). */
    val waiting = access.waiting

    private val _ui = MutableStateFlow(WorkoutListUi())
    val ui: StateFlow<WorkoutListUi> = _ui.asStateFlow()

    /** The stride's trend and reset hint from the stored workouts (the phone's, not the watch's). */
    private val _stride = MutableStateFlow(io.github.excusemi.pulsesquared.history.StrideUi())
    val stride: StateFlow<io.github.excusemi.pulsesquared.history.StrideUi> = _stride.asStateFlow()

    /** The page's reads wait for the watch's setup of the link ([io.github.excusemi.pulsesquared.ui.design.PageReads]). */
    val reads = io.github.excusemi.pulsesquared.ui.design.PageReads.of(context, viewModelScope)

    init {
        refresh()
        loadStride()
    }

    private fun loadStride() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { _stride.value = StrideStore.load(context) }
    }

    /** Reads the list again; nothing while a read or write runs (its own read follows it). */
    fun refresh() {
        if (_ui.value.working) return
        _ui.update { it.copy(working = true) }
        viewModelScope.launch { if (reads.ready(::refresh)) readList(null) else _ui.update { it.copy(working = false) } }
    }

    private suspend fun readList(message: String?) {
        val frame = access.read(ActivityListCodec.CODE)
        val phoneLocation = access.read(RunMeasurementCodec.CODE)?.let { RunMeasurementCodec.parse(it)?.phoneLocation }
        _ui.value = (
            when {
                frame == null -> WorkoutListUi(message = context.getString(R.string.watchset_no_answer_connect))
                !ActivityListCodec.layoutOk(frame) -> {
                    // The bytes are for the App log only.
                    ConnectionKeepAlive.log("0x53 answer not understood by the app: ${ActivityListCodec.hex(frame)}")
                    WorkoutListUi(message = context.getString(R.string.workoutset_list_unknown))
                }
                else -> WorkoutListUi(activities = ActivityListCodec.parse(frame), message = message)
            }).copy(phoneLocation = phoneLocation)
    }

    /** The watch keeps this bit only on the bare 0x40 frame (watch-wide); in a workout's own 0x40 item it is dropped. */
    fun setPhoneLocation(on: Boolean) {
        if (_ui.value.working) return
        viewModelScope.launch {
            _ui.update { it.copy(working = true, message = null) }
            val result = access.update(RunMeasurementCodec.CODE, RunMeasurementCodec.FLAG_BYTES, { RunMeasurementCodec.withPhoneLocation(it, on) })
            readList(result.textInWorkout(context, context.getString(R.string.workoutset_phone_location)))
        }
    }

    /**
     * Resets the stride the watch learned (0x57 byte 1 = 2): the watch goes back to the stride worked out from the
     * height. The person's own action; the read-back compares all bytes but the command. Not checked on a watch yet.
     */
    fun resetStride() {
        if (_ui.value.working) return
        viewModelScope.launch {
            _ui.update { it.copy(working = true, message = null) }
            val result = access.update(StrideResetCodec.CODE, StrideResetCodec.BYTES, StrideResetCodec::withReset, matches = StrideResetCodec::matches)
            ConnectionKeepAlive.log("0x57 stride reset (not checked on a watch yet): $result")
            // Runs before the reset no longer count for the hint.
            if (result == org.avmedia.gshockapi.io.SettingWriteResult.Done) { StrideStore.markReset(context); loadStride() }
            readList(result.textInWorkout(context, context.getString(R.string.workoutset_stride_reset)))
        }
    }

    fun setEnabled(code: Int, on: Boolean) = change(R.string.workoutset_activity_list) { ActivityListCodec.toggle(it, code, on) }

    fun move(code: Int, delta: Int) = change(R.string.workoutset_activity_order) { ActivityListCodec.move(it, code, delta) { c -> c in ActivityModels.offered(ActivityModels.H5600) } }

    private fun change(@StringRes what: Int, edit: (List<Int>) -> List<Int>) {
        val now = _ui.value
        val current = now.activities ?: return
        if (now.working) return
        val wanted = edit(current)
        if (wanted == current) return
        if (wanted.isEmpty()) {
            _ui.update { it.copy(message = context.getString(R.string.workoutset_keep_one)) }
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(working = true, message = null) }
            val touched = (1..ActivityListCodec.MAX).toSet()
            val result = access.update(
                ActivityListCodec.CODE, touched,
                { frame ->
                    ActivityListCodec.encode(frame, wanted).also { out ->
                        ConnectionKeepAlive.log("0x53 read ${ActivityListCodec.hex(frame)}; to write ${out?.let { ActivityListCodec.hex(it) } ?: "nothing (refused)"}")
                    }
                },
                matches = ActivityListCodec::sameSlots,
            )
            ConnectionKeepAlive.log("0x53 result: $result")
            readList(result.textInWorkout(context, context.getString(what)))
        }
    }
}

data class WorkoutActivityUi(
    val activity: Int = 0,
    val working: Boolean = false,
    val message: String? = null,
    val run: RunMeasurementCodec.Setting? = null,
    val heartRate: HeartRateSettingCodec.Setting? = null,
    val heartRateFlags: HeartRateFlagsCodec.Flags? = null,
    val alerts: TrainingAlertCodec.Setting? = null,
    /** The Interval timer's repeat and five timers (0x2A); read on the Interval timer page only. */
    val programTimer: ProgramTimerCodec.Setting? = null,
    /** The five timers' names as the watch has them (0x44), by timer number; a timer not read is missing. */
    val timerNames: Map<Int, String> = emptyMap(),
    /** The person's new names not yet confirmed by the watch (written now, or waiting for it), by timer number. */
    val nameDrafts: Map<Int, String> = emptyMap(),
    /** A read of this activity has finished (with or without an answer). */
    val read: Boolean = false,
) {
    /** The watch answered at least one part. */
    val hasData: Boolean get() = run != null || heartRate != null || heartRateFlags != null || alerts != null || programTimer != null

    /** Nothing shown (not read, or the last read failed): a return of the watch reads again. */
    val needsRead: Boolean get() = !hasData

    /** Timer [n]'s name as typed (empty: the watch's default); the person's new one first; null when not read. */
    fun timerName(n: Int): String? = nameDrafts[n] ?: timerNames[n]

    /** Timer [n]'s name as the watch shows it: its default while empty; null when not read. */
    fun timerNameShown(n: Int): String? = timerName(n)?.ifEmpty { TimerNameCodec.default(n) }
}

/**
 * One activity's settings: 0x40, 0x41 and 0x55 through the 0x54 wrapper. Its screens (0x4E, 0x58) are
 * [io.github.excusemi.pulsesquared.workoutscreens.WorkoutScreensViewModel]'s.
 * Only proven fields are written; each write is read, changed in its bytes only, written and read back.
 */
@HiltViewModel
class WorkoutActivityViewModel @Inject constructor(
    private val access: WatchSettingsAccess,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val waiting = access.waiting

    private val _ui = MutableStateFlow(WorkoutActivityUi())
    val ui: StateFlow<WorkoutActivityUi> = _ui.asStateFlow()

    /** The page's reads wait for the watch's setup of the link ([io.github.excusemi.pulsesquared.ui.design.PageReads]). */
    val reads = io.github.excusemi.pulsesquared.ui.design.PageReads.of(context, viewModelScope)

    fun load(activity: Int) {
        if (_ui.value.activity == activity) return
        _ui.value = WorkoutActivityUi(activity = activity)
        refresh()
    }

    /** Reads the activity again; nothing while a read or write runs (its own read follows it). */
    fun refresh() {
        if (_ui.value.working) return
        _ui.update { it.copy(working = true) }
        viewModelScope.launch {
            if (reads.ready(::refresh)) readAll()
            _ui.update { it.copy(working = false, read = true) }
        }
    }

    private suspend fun inner(activity: Int, cls: Int): ByteArray? {
        val frame = access.readItem(activity, cls) ?: return null
        val item = ActivityItemCodec.parse(frame, activity, cls) ?: return null
        return ActivityItemCodec.inner(frame, item)
    }

    private suspend fun readAll() {
        val activity = _ui.value.activity
        val run = inner(activity, ActivityItemCodec.RUN)?.let { RunMeasurementCodec.parse(it) }
        val hrFrame = inner(activity, ActivityItemCodec.HEART_RATE)
        val alerts = inner(activity, ActivityItemCodec.TRAINING_ALERT)?.let { TrainingAlertCodec.parse(it) }
        val programTimer = if (WorkoutActivities.hasProgramTimer(activity)) access.read(ProgramTimerCodec.CODE)?.let { ProgramTimerCodec.parse(it) } else null
        val names = if (programTimer != null) readNames() else emptyMap()
        _ui.update {
            it.copy(
                run = run,
                heartRate = hrFrame?.let { f -> HeartRateSettingCodec.parse(f) },
                heartRateFlags = hrFrame?.let { f -> HeartRateFlagsCodec.parse(f) },
                alerts = alerts,
                programTimer = programTimer,
                timerNames = names.ifEmpty { it.timerNames },
                nameDrafts = it.nameDrafts.filter { (n, d) -> names[n] != d.ifEmpty { TimerNameCodec.default(n) } || waitingName(n) != null },
                // A read that works clears the note of a failed one (and only that note).
                message = if (listOf(run, hrFrame, alerts, programTimer).all { v -> v == null }) context.getString(R.string.workoutset_activity_no_answer)
                    else it.message.takeUnless { m -> m == context.getString(R.string.workoutset_activity_no_answer) },
            )
        }
    }

    fun setAutoLap(on: Boolean) = item(R.string.workoutset_auto_lap, ActivityItemCodec.RUN, RunMeasurementCodec.FLAG_BYTES) { RunMeasurementCodec.withAutoLap(it, on) }

    fun setLapDistance(tenthsKm: Int) = item(R.string.workoutset_lap_distance, ActivityItemCodec.RUN, RunMeasurementCodec.LAP_BYTES) { RunMeasurementCodec.withLapDistance(it, tenthsKm) }

    fun setTrainingAlerts(on: Boolean) = item(R.string.workoutset_alerts_on, ActivityItemCodec.RUN, RunMeasurementCodec.FLAG_BYTES) { RunMeasurementCodec.withTrainingAlerts(it, on) }

    fun setAutoPause(on: Boolean) = item(R.string.workoutset_auto_pause, ActivityItemCodec.RUN, RunMeasurementCodec.FLAG_BYTES) { RunMeasurementCodec.withAutoPause(it, on) }

    /** The zone alert off ([zone] null), or on for [zone]: one write of the alert and its zone. */
    fun setZoneAlertTo(zone: Int?) = item(R.string.workoutset_zone_alert, ActivityItemCodec.HEART_RATE,
        if (zone == null) HeartRateFlagsCodec.FLAG_BYTES else HeartRateFlagsCodec.FLAG_BYTES + HeartRateFlagsCodec.ZONE_BYTES) { f ->
        if (zone == null) HeartRateFlagsCodec.withZoneAlert(f, false) else HeartRateFlagsCodec.withZone(f, zone)?.let { HeartRateFlagsCodec.withZoneAlert(it, true) }
    }

    fun setDistanceRepeat(value: Int) = item(R.string.workoutset_distance_alert, ActivityItemCodec.TRAINING_ALERT, TrainingAlertCodec.DISTANCE_BYTES) { TrainingAlertCodec.withDistanceRepeat(it, value) }

    /** The time alert's repeat (0x55 byte 0); each write is logged. */
    fun setTimeRepeat(value: Int) = item(R.string.workoutset_time_alert, ActivityItemCodec.TRAINING_ALERT, TrainingAlertCodec.TIME_BYTES) { f ->
        TrainingAlertCodec.withTimeRepeat(f, value).also { ConnectionKeepAlive.log("0x55 time alert repeat $value on activity ${_ui.value.activity}") }
    }

    /** Time alert interval [n] (1 or 2) in minutes (0x55 bytes 1-2 or 3-4); each write is logged. */
    fun setTimeInterval(n: Int, minutes: Int) =
        item(if (n == 1) R.string.workoutset_time_interval_1 else R.string.workoutset_time_interval_2, ActivityItemCodec.TRAINING_ALERT, TrainingAlertCodec.timeIntervalBytes(n)) { f ->
            TrainingAlertCodec.withTimeInterval(f, n, minutes).also { ConnectionKeepAlive.log("0x55 time alert interval $n = $minutes min on activity ${_ui.value.activity}") }
        }

    fun setCaloriesRepeat(value: Int) = item(R.string.workoutset_calories_alert, ActivityItemCodec.TRAINING_ALERT, TrainingAlertCodec.CALORIES_BYTES) { TrainingAlertCodec.withCaloriesRepeat(it, value) }

    fun setIntervalRepeat(repeat: Int) = timer(context.getString(R.string.workoutset_interval_repeat), ProgramTimerCodec.REPEAT_BYTES) { ProgramTimerCodec.withRepeat(it, repeat) }

    fun setIntervalTimer(n: Int, minutes: Int, seconds: Int) =
        timer(context.getString(R.string.workoutset_interval_timer_n, n), ProgramTimerCodec.timerBytes(n)) { ProgramTimerCodec.withTimer(it, n, minutes, seconds) }

    private suspend fun readNames(): Map<Int, String> =
        (1..TimerNameCodec.TIMERS).mapNotNull { n -> TimerNames.read(access, n)?.let { n to it.name } }.toMap()

    private val queue get() = context.appEntry().catalog().queue

    private fun waitingName(n: Int): String? = runCatching { queue.of()[TimerNames.queueId(n)]?.value as? String }.getOrNull()

    /** One writer per timer: a timer's newest name waits while one is written, no timer's change drops another's. */
    private val nameWrites = (1..TimerNameCodec.TIMERS).associateWith { n -> LatestWrites<String>(viewModelScope) { writeName(n, it) } }

    /**
     * Timer [n]'s name (A to Z, 0 to 9, `/+-_?&`, at most 14; empty: the watch's default): shown at once, written
     * through the setting queue (it waits for the watch, or while the watch asks not to be changed).
     */
    fun setTimerName(n: Int, name: String) {
        val clean = TimerNameCodec.clean(name)
        if (n !in 1..TimerNameCodec.TIMERS || clean != name.trim().uppercase()) return
        if (clean == _ui.value.timerName(n)) return
        _ui.update { it.copy(nameDrafts = it.nameDrafts + (n to clean), message = null) }
        nameWrites.getValue(n).offer(clean)
    }

    private suspend fun writeName(n: Int, name: String) {
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Timer names: timer $n picked ${TimerNames.logName(n, name)}")
        val was = _ui.value.timerNames[n]
        val out = runCatching { queue.changeValue(TimerNames.queueId(n), name, was) }.getOrElse { WriteOutcome.Failed(it.message ?: "") }
        val back = if (out == WriteOutcome.Waiting) null else TimerNames.read(access, n)
        val what = context.getString(R.string.workoutset_timer_name)
        _ui.update {
            it.copy(
                timerNames = if (back != null) it.timerNames + (n to back.name) else it.timerNames,
                // A newer name stays shown: it is written next; a waiting one stays until the watch has it.
                nameDrafts = if (out == WriteOutcome.Waiting || it.nameDrafts[n] != name) it.nameDrafts else it.nameDrafts - n,
                message = when (out) {
                    WriteOutcome.Done -> org.avmedia.gshockapi.io.SettingWriteResult.Done.text(context, what)
                    WriteOutcome.Waiting -> null
                    is WriteOutcome.Failed -> org.avmedia.gshockapi.io.SettingWriteResult.Failed(io.github.excusemi.pulsesquared.watchvalues.SettingReasons.forRow(out.reason)).text(context, what)
                },
            )
        }
    }

    /** The program timer (0x2A) is one bare frame for the watch: read, change only [touched], write at its read length, read back. */
    private fun timer(what: String, touched: Set<Int>, change: (ByteArray) -> ByteArray?) {
        if (_ui.value.working) return
        viewModelScope.launch {
            _ui.update { it.copy(working = true, message = null) }
            val result = access.update(ProgramTimerCodec.CODE, touched, change)
            readAll()
            _ui.update { it.copy(working = false, message = result.textInWorkout(context, what)) }
        }
    }

    private fun item(@StringRes what: Int, cls: Int, touched: Set<Int>, change: (ByteArray) -> ByteArray?) {
        if (_ui.value.working) return
        viewModelScope.launch {
            _ui.update { it.copy(working = true, message = null) }
            val result = access.updateItem(_ui.value.activity, cls, touched, change)
            readAll()
            _ui.update { it.copy(working = false, message = result.textInWorkout(context, context.getString(what))) }
        }
    }
}

/** Auto lap, auto pause and the distance alert exist on the GBX-H5600 for Running (01), Walking (02) and Biking (03) only; the watch drops them elsewhere. */
object WorkoutActivities {
    private val AUTO_PAUSE = setOf(0x01, 0x02, 0x03)

    fun hasAutoPause(activity: Int): Boolean = activity in AUTO_PAUSE

    /** A distance alert needs a distance: Gym workout and Interval timer have none (the watch drops it there). */
    fun hasDistance(activity: Int): Boolean = activity in AUTO_PAUSE

    /** The Interval timer (0x0E) has its own repeat and five timers (0x2A). */
    const val INTERVAL_TIMER = 0x0E

    fun hasProgramTimer(activity: Int): Boolean = activity == INTERVAL_TIMER
}
