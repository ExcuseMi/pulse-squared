package io.github.excusemi.pulsesquared.history

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A site that takes FIT files by hand: the app writes the files into a folder in Downloads and opens the site's upload
 * page; the person picks the files there. No login, no API: the app never knows whether they were uploaded.
 */
enum class UploadSite(val id: String, val folder: String, val url: String) {
    STRAVA("strava", "Strava", "https://www.strava.com/upload/select"),
    GARMIN("garmin", "Garmin Connect", "https://connect.garmin.com/modern/import-data");

    companion object {
        /** Strava's upload page takes this many files at a time (fewer without a subscription, [STRAVA_FREE]). */
        const val STRAVA_BATCH = 25
        const val STRAVA_FREE = 15
    }
}

/** Keys, names and choices for saving workouts for an [UploadSite]. Pure. */
object WorkoutUploads {
    private val FOLDER_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm", Locale.US)

    /** A workout's key in the marks and the selection: its start and sport, as the history keys it. */
    fun key(w: WorkoutRow): String = "${w.startMs}:${w.sport}"

    /** "Strava 2026-12-06 1430": the folder under Download/Pulse Squared for one save. */
    fun folderName(site: UploadSite, nowMs: Long, zone: ZoneId): String =
        "${site.folder} ${FOLDER_TIME.format(Instant.ofEpochMilli(nowMs).atZone(zone))}"

    /** The workouts not saved for a site before, in the list's order. */
    fun notSaved(workouts: List<WorkoutRow>, saved: Set<String>): List<WorkoutRow> = workouts.filter { key(it) !in saved }

    /** Whether the batch is more than the site takes at once (Strava only). */
    fun overBatch(site: UploadSite, count: Int): Boolean = site == UploadSite.STRAVA && count > UploadSite.STRAVA_BATCH

    /** File names for [workouts] in one folder: [WorkoutFiles.name], with "-2", "-3" where two would be the same. */
    fun fileNames(workouts: List<WorkoutRow>, format: WorkoutFormat, zone: ZoneId): List<String> {
        val seen = HashMap<String, Int>()
        return workouts.map { w ->
            val name = WorkoutFiles.name(w, format, zone)
            val n = (seen[name] ?: 0) + 1
            seen[name] = n
            if (n == 1) name else name.removeSuffix(".${format.ext}") + "-$n.${format.ext}"
        }
    }
}

/** The workouts chosen on the Workouts list, by [WorkoutUploads.key]. Pure. */
object WorkoutSelection {
    fun start(w: WorkoutRow): Set<String> = setOf(WorkoutUploads.key(w))

    fun toggle(selection: Set<String>, w: WorkoutRow): Set<String> =
        WorkoutUploads.key(w).let { k -> if (k in selection) selection - k else selection + k }

    /** "Select not yet saved": every workout not in [saved] (one site's marks), the ones chosen already kept. */
    fun addNotSaved(selection: Set<String>, workouts: List<WorkoutRow>, saved: Set<String>): Set<String> =
        selection + WorkoutUploads.notSaved(workouts, saved).map(WorkoutUploads::key)

    /** The chosen workouts in the list's order. */
    fun of(selection: Set<String>, workouts: List<WorkoutRow>): List<WorkoutRow> = workouts.filter { WorkoutUploads.key(it) in selection }
}
