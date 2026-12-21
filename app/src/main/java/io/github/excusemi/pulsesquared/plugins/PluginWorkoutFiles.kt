package io.github.excusemi.pulsesquared.plugins

import android.content.Context
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.WorkoutFiles
import io.github.excusemi.pulsesquared.history.WorkoutFormat
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.jsruntime.WorkoutFile
import io.github.excusemi.pulsesquared.plugin.jsruntime.WorkoutFileSource
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutDetail
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutRoutes
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutShare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZoneId

/**
 * `workoutFile` of JS plugins: a stored workout of a watch as the same FIT, GPX or TCX file Export and Save for
 * Strava make (the phone's route where there is one, else the watch's own positions). The runtime checks the plugin's
 * permission first.
 */
object PluginWorkoutFiles {
    fun source(context: Context): WorkoutFileSource = WorkoutFileSource { watch, id, format ->
        withContext(Dispatchers.IO) {
            val app = context.applicationContext
            read(app, watch, id, format) { w -> runCatching { app.appEntry().pluginHub().knowsWatch(w) }.getOrDefault(false) }
        }
    }

    /**
     * The file of workout [id] of [watch]; a watch the app does not know ([known], as the host's history and route
     * reads) is refused before its history database is opened: a plugin names the watch, and a made-up id would leave
     * a database, a store key and a ghost watch.
     */
    fun read(context: Context, watch: WatchId, id: String, format: String, known: (WatchId) -> Boolean): PluginResult<WorkoutFile> {
        val f = WorkoutFormat.entries.firstOrNull { it.ext == format && it != WorkoutFormat.CSV }
            ?: return PluginResult.Failed(FailReason.INVALID, "format one of fit, gpx, tcx")
        if (watch.key.isBlank() || !known(watch)) return PluginResult.Failed(FailReason.INVALID, "unknown watch")
        val dao = HistoryDb.forWatch(context, watch.key).dao()
        val w = dao.allWorkouts().firstOrNull { HistoryRecords.workoutId(it) == id }
            ?: return PluginResult.Failed(FailReason.INVALID, "no stored workout $id")
        val samples = dao.samplesOf(w.startMs, w.sport)
        val phone = runCatching { dao.routePointsOf(w) }.getOrDefault(emptyList())
        val route = runCatching { WorkoutRoutes.view(watch.key, w, phone, samples) }.getOrNull()
        val bytes = WorkoutFiles.bytes(f, WorkoutShare.track(WorkoutDetail(w, dao.lapsOf(w.startMs, w.sport), samples, route)))
            ?: return PluginResult.Failed(FailReason.NOT_SUPPORTED, "no route, so no GPX file (take fit or tcx)")
        return PluginResult.Ok(WorkoutFile(WorkoutFiles.name(w, f, ZoneId.systemDefault()), f.mime, bytes))
    }
}
