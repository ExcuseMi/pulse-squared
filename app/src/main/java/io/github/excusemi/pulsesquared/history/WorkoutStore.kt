package io.github.excusemi.pulsesquared.history

import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import android.content.Context
import org.avmedia.gshockapi.model.WorkoutSession
import timber.log.Timber

/**
 * Keeps downloaded workouts in [HistoryDb]; the Home Assistant sensors read the newest stored one ([newest]).
 * The watch is told "fetched" only when [save] returned true, so a failed save is read again next time.
 */
object WorkoutStore {
    /** The newest stored workout (also one read in an earlier app session); null when none is stored or the database fails. */
    suspend fun newest(context: Context, watch: String? = null): WorkoutRow? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching { (watch?.let { HistoryDb.forWatch(context, it) } ?: HistoryDb.get(context)).dao().newestWorkout() }
            .onFailure { Timber.w(it, "Reading the newest workout failed") }.getOrNull()
    }

    /** Called after each workout stored for the first time (starts the Home Assistant push); a repeat does not call it. */
    @Volatile var onDownloaded: ((watch: String) -> Unit)? = null

    /** Stores [session]; true when it is in the database (also when it was there already). */
    suspend fun save(context: Context, session: WorkoutSession, watch: String? = null): Boolean {
        val isNew = try {
            // [watch]: the watch whose link read it (a second watch's); else the connected (or last) watch.
            val db = watch?.let { HistoryDb.forWatch(context, it) } ?: HistoryDb.get(context)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { db.dao().upsert(WorkoutMapper.map(session)) }
        } catch (t: Throwable) {
            Timber.w(t, "Saving the workout failed")
            AppLog.failure(LogSource.Workouts, "Saving the workout failed", t)
            return false
        }
        if (isNew) {
            val key = watch ?: io.github.excusemi.pulsesquared.watch.CurrentWatch.key()
            io.github.excusemi.pulsesquared.events.Events.emit(
                io.github.excusemi.pulsesquared.events.EventKind.WATCH_WORKOUT_RECEIVED, io.github.excusemi.pulsesquared.events.Actor.watch(key),
                mapOf(io.github.excusemi.pulsesquared.log.EventText.SPORT to io.github.excusemi.pulsesquared.events.EventField(session.sportName)), watch = key,
            )
            runCatching { onDownloaded?.invoke(key) }
            // A workout followed live from the app ends when the watch hands it over.
            runCatching { io.github.excusemi.pulsesquared.zones.LiveZones.onWorkoutStored(session.startUtcMillis ?: 0L) }
        }
        return true
    }
}
