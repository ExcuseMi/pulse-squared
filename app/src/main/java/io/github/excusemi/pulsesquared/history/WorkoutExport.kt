package io.github.excusemi.pulsesquared.history

import com.google.gson.GsonBuilder
import io.github.excusemi.pulsesquared.watchvalues.WorkoutUnconfirmed

/** Workouts as text for the share sheet. Gaps are empty cells in the CSV and null in the JSON, never 0. */
object WorkoutExport {
    private val gson = GsonBuilder().serializeNulls().setPrettyPrinting().create()

    private val WORKOUT_COLS = listOf(
        "start_utc_ms", "sport", "sport_name", "end_utc_ms", "total_sec", "distance_km", "avg_pace_s_per_km", "best_pace_s_per_km",
        "avg_speed_kmh", "kcal", "hr_avg", "hr_max", "hr_min", "ascent", "descent", "cadence_avg_spm", "cadence_max_spm", "laps", "has_gps", "cardio_load", "hr_highest_set",
    )
    private val LAP_COLS = listOf(
        "start_utc_ms", "sport", "lap", "lap_sec", "manual", "distance_km", "pace_s_per_km", "speed_kmh",
        "hr_avg", "hr_max", "hr_min", "ascent", "descent", "cadence_spm",
    )
    private val SAMPLE_COLS = listOf(
        "start_utc_ms", "sport", "n", "elapsed_sec", "paused_unconfirmed", "pace_s_per_km", "hr", "altitude", "cadence_spm",
        "latitude", "longitude", "speed_kmh", "total_distance_km",
    )

    /** Three tables in one file, each led by a "# name" line and its header. Column names carry the unit, or "unconfirmed" where it is not proven. */
    fun csv(workouts: List<WorkoutRow>, laps: List<WorkoutLapRow>, samples: List<WorkoutSampleRow>): String = buildString {
        table("workouts", WORKOUT_COLS, workouts.map {
            listOf(it.startMs, it.sport, it.sportName, it.endMs, it.totalSec, it.distance, it.avgPace, it.bestPace, it.avgSpeed, it.kcal, it.hrAvg, it.hrMax, it.hrMin, it.ascent, it.descent, it.cadenceAvg, it.cadenceMax, it.lapCount, it.hasGps, it.cardioLoad, it.hrHighestSet)
        })
        val (watchLaps, minuteLaps) = split(laps)
        fun lapRow(it: WorkoutLapRow) = listOf(it.startMs, it.sport, it.idx, it.lapSec, it.manual, it.distance, it.pace, it.speed, it.hrAvg, it.hrMax, it.hrMin, it.ascent, it.descent, it.cadence)
        append('\n')
        table("laps", LAP_COLS, watchLaps.map(::lapRow))
        append('\n')
        table("minute_laps", LAP_COLS, minuteLaps.map(::lapRow))
        append('\n')
        table("samples", SAMPLE_COLS, samples.map {
            listOf(it.startMs, it.sport, it.idx, it.elapsedSec, it.paused, it.pace, it.hr, it.altitude, it.cadence, it.latitude, it.longitude, it.speed, it.totalDistance)
        })
    }

    fun json(workouts: List<WorkoutRow>, laps: List<WorkoutLapRow>, samples: List<WorkoutSampleRow>): String = split(laps).let { (watchLaps, minuteLaps) ->
        gson.toJson(linkedMapOf("unconfirmed" to WorkoutUnconfirmed.UNITS, "workouts" to workouts, "laps" to watchLaps, "minuteLaps" to minuteLaps, "samples" to samples))
    }

    /**
     * The stored laps as the watch's laps and the one-minute laps of walking workouts, the latter numbered from 0 again
     * ([WorkoutLapRow.MINUTE_IDX_BASE]).
     */
    fun split(laps: List<WorkoutLapRow>): Pair<List<WorkoutLapRow>, List<WorkoutLapRow>> {
        val (minute, watch) = laps.partition { it.idx >= WorkoutLapRow.MINUTE_IDX_BASE }
        return watch to minute.map { it.copy(idx = it.idx - WorkoutLapRow.MINUTE_IDX_BASE) }
    }

    private fun StringBuilder.table(name: String, cols: List<String>, rows: List<List<Any?>>) {
        append("# ").append(name).append('\n').append(cols.joinToString(",")).append('\n')
        rows.forEach { r -> append(r.joinToString(",") { cell(it) }).append('\n') }
    }

    private fun cell(v: Any?): String = when (v) {
        null -> ""
        is String -> if (v.any { it == ',' || it == '"' || it == '\n' }) "\"" + v.replace("\"", "\"\"") + "\"" else v
        else -> v.toString()
    }
}
