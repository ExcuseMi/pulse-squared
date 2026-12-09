package io.github.excusemi.pulsesquared.ui.health.history

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.WorkoutExport
import io.github.excusemi.pulsesquared.history.WorkoutFiles
import io.github.excusemi.pulsesquared.history.WorkoutFormat
import io.github.excusemi.pulsesquared.history.WorkoutTrack

/** Writes all workouts, or one in a sports format, to a file in the share folder and hands it to the Android share sheet. Nothing is uploaded. */
internal object WorkoutShare {
    /** Call off the main thread. Returns false when there is nothing to share yet. */
    fun share(context: Context, json: Boolean): Boolean {
        val dao = HistoryDb.get(context).dao()
        val workouts = dao.allWorkouts()
        if (workouts.isEmpty()) return false
        val laps = dao.allLaps()
        val samples = dao.allSamples()
        val name = if (json) "workouts.json" else "workouts.csv"
        val text = if (json) WorkoutExport.json(workouts, laps, samples) else WorkoutExport.csv(workouts, laps, samples)
        val folder = File(context.cacheDir, "health-log-share").apply { mkdirs() }
        val file = File(folder, name).apply { writeText(text) }
        send(context, file, if (json) "application/json" else "text/csv")
        return true
    }

    /** One workout as [format] (GPX, TCX, FIT, CSV), to the share sheet. Call off the main thread; false when the format has nothing to write (GPX without a route). */
    fun shareOne(context: Context, d: WorkoutDetail, format: WorkoutFormat, zone: java.time.ZoneId): Boolean {
        val bytes = WorkoutFiles.bytes(format, track(d)) ?: return false
        val folder = File(context.cacheDir, "health-log-share").apply { mkdirs() }
        val file = File(folder, WorkoutFiles.name(d.workout, format, zone)).apply { writeBytes(bytes) }
        send(context, file, format.mime)
        return true
    }

    /**
     * Several workouts as [format], one file each, to the share sheet in one go. Call off the main thread. Returns how
     * many were handed over; GPX leaves out the workouts without a route.
     */
    fun shareMany(context: Context, details: List<WorkoutDetail>, format: WorkoutFormat, zone: java.time.ZoneId): Int {
        val names = io.github.excusemi.pulsesquared.history.WorkoutUploads.fileNames(details.map { it.workout }, format, zone)
        val folder = File(context.cacheDir, "health-log-share").apply { mkdirs() }
        val files = details.mapIndexedNotNull { i, d ->
            WorkoutFiles.bytes(format, track(d))?.let { File(folder, names[i]).apply { writeBytes(it) } }
        }
        if (files.isEmpty()) return 0
        if (files.size == 1) { send(context, files[0], format.mime); return 1 }
        val uris = ArrayList(files.map { FileProvider.getUriForFile(context, "${context.packageName}.healthlog", it) })
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = format.mime
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            clipData = android.content.ClipData.newRawUri(null, uris[0]).also { c -> uris.drop(1).forEach { c.addItem(android.content.ClipData.Item(it)) } }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return files.size
    }

    /** The workout's time line: the phone's route where there is one, else the watch's own positions. */
    fun track(d: WorkoutDetail): WorkoutTrack =
        WorkoutTrack.of(d.workout, d.laps, d.samples, d.route?.phoneRoute?.takeIf { it.isNotEmpty() } ?: d.route?.watchRoute.orEmpty())

    private fun send(context: Context, file: File, mime: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.healthlog", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
