package io.github.excusemi.pulsesquared.runlocation

import android.content.Context
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.data.repository.Watches
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.ui.watchhealth.text
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.io.SettingWriteResult
import org.avmedia.gshockapi.driver.WatchEvent
import org.avmedia.gshockapi.io.H5600WorkoutReader
import org.avmedia.gshockapi.model.WorkoutSession

/**
 * What the app knows of a workout running on the watch, from the watch's own signals:
 * - its link going and coming back, and each workout it saved, go to [PhoneDistance] (the GPS ends with the workout);
 * - "busy, reason 4" (the watch refuses a transfer while a workout runs or has just ended) marks a workout as running
 *   for [BUSY_FOR_MS], and a workout read stopped by it is tried again by itself ([retryAfterBusy]).
 * [active] tells the workout settings that the watch keeps its old values for now.
 */
object WatchWorkout {
    /** How long "busy, reason 4" counts as a workout running. */
    const val BUSY_FOR_MS = 10 * 60_000L

    /** A workout read that found the watch busy is tried again after the library's own wait after a failure, and a little. */
    const val RETRY_AFTER_BUSY_MS = H5600WorkoutReader.RETRY_AFTER_FAIL_MS + 15_000L

    /** At most this many tries in a row after "busy" (a long workout keeps the watch busy). */
    const val MAX_BUSY_RETRIES = 6

    @Volatile var clock: () -> Long = System::currentTimeMillis
    @Volatile private var busyAtMs: Long? = null
    @Volatile private var retries = 0
    private var retry: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Wired once when the app starts (with [PhoneDistanceService.install]). */
    fun install() {
        scope.launch {
            runCatching {
                Watches.events().collect { (w, e) -> onEvent(w.key, e) }
            }.onFailure { AppLog.log(LogSource.Workouts, "Phone distance: the watch's link and workouts are not followed (${it.javaClass.simpleName})") }
        }
        val before = AppLog.librarySink
        org.avmedia.gshockapi.log.LibraryLog.sink = org.avmedia.gshockapi.log.LibraryLogSink { source, text ->
            before.log(source, text)
            runCatching { onLibraryLine(text) }
        }
    }

    /** One driver event of the watch with the link [key]. */
    fun onEvent(key: String, e: WatchEvent) {
        when (e) {
            WatchEvent.Connected -> PhoneDistance.onLink(key, up = true)
            WatchEvent.Disconnected -> PhoneDistance.onLink(key, up = false)
            is WatchEvent.Data -> when {
                e.kind == "workout" -> (e.value as? WorkoutSession)?.let { PhoneDistance.onWorkoutSaved(key, it.endUtcMillis) }
                e.kind == org.avmedia.gshockapi.driver.Keys.WATCH_DATA -> (e.value as? org.avmedia.gshockapi.io.WatchDataTap.Read)
                    ?.takeIf { it.kind == "condition" || it.kind == "notice" }
                    ?.let { r -> waitingOf(r.raw)?.let { PhoneDistance.onWorkoutsWaiting(key, it) } }
                else -> Unit
            }
            else -> Unit
        }
    }

    /** Whether a 0x28 frame (code first) says a workout waits to be read (index 6 is 1 or 2); null when too short. */
    fun waitingOf(frame: ByteArray): Boolean? = org.avmedia.gshockapi.io.WatchCondition.activityWaiting(frame)

    /** True while a workout runs on the watch, as far as the app can tell. */
    fun active(): Boolean {
        if (PhoneDistance.state.value.phase != PhoneDistance.Phase.IDLE) return true
        val busy = busyAtMs ?: return false
        return clock() - busy < BUSY_FOR_MS
    }

    /** A line of the library's log: the busy answers and the workout read's end. */
    fun onLibraryLine(text: String) {
        if (text.contains("reason 4")) busyAtMs = clock()
        when {
            text.startsWith("Workout read stopped: the watch stayed busy") -> retryAfterBusy()
            text.startsWith("Workout read done") -> synchronized(this) { retry?.cancel(); retry = null; retries = 0 }
        }
    }

    /** The workout read found the watch busy (a workout runs or has just ended): one more read later, by itself. */
    private fun retryAfterBusy() = synchronized(this) {
        if (retry?.isActive == true) return
        if (retries >= MAX_BUSY_RETRIES) {
            AppLog.log(LogSource.Workouts, "Workout read: the watch stayed busy $retries times in a row; the next link or the button reads")
            retries = 0
            return
        }
        retries++
        AppLog.log(LogSource.Workouts, "Workout read: the watch was busy (a workout runs or has just ended), it is read again in ${RETRY_AFTER_BUSY_MS / 60_000} min (try $retries of $MAX_BUSY_RETRIES)")
        retry = scope.launch {
            delay(RETRY_AFTER_BUSY_MS)
            synchronized(this@WatchWorkout) { retry = null }
            for (w in Watches.all()) {
                if (w.workoutSink == null || w.isWorkoutReadActive) continue
                AppLog.log(LogSource.Workouts, "Workout read: trying again after the watch was busy")
                @Suppress("DEPRECATION")
                runCatching { w.downloadWorkouts(userAsked = false) }
            }
        }
    }

    /** Only for tests. */
    internal fun resetForTest() { busyAtMs = null; retries = 0; retry?.cancel(); retry = null }
}

/** [text], except that a change the watch did not keep while a workout runs says so: it keeps them until the workout ends. */
fun SettingWriteResult.textInWorkout(context: Context, what: String): String =
    if ((this is SettingWriteResult.Failed || this == SettingWriteResult.Unconfirmed) && WatchWorkout.active())
        context.getString(R.string.workoutset_kept_during_workout)
    else text(context, what)
