package io.github.excusemi.pulsesquared.history

import androidx.room.Entity

/**
 * One workout of the watch. Key = start (UTC millis) and sport: the same workout read again is the same row.
 * A null column is a gap (the watch gave no value), never 0. Distance km, pace s/km, speed km/h, cadence steps/min; the stride unit is unconfirmed.
 */
@Entity(tableName = "workout", primaryKeys = ["startMs", "sport"])
data class WorkoutRow(
    val startMs: Long,
    val sport: Int,
    val sportName: String,
    val endMs: Long? = null,
    val utcOffsetRaw: Int = 0,
    val hasGps: Boolean = false,
    val totalSec: Int? = null,
    val distance: Double? = null,
    val avgPace: Int? = null,
    val avgSpeed: Double? = null,
    val kcal: Long? = null,
    val hrAvg: Int? = null,
    val hrMax: Int? = null,
    val hrMin: Int? = null,
    val ascent: Long? = null,
    val descent: Long? = null,
    val cadenceAvg: Int? = null,
    val lapCount: Int? = null,
    /** Warnings of the decoder, one per line; null = none. */
    val warnings: String? = null,
    val savedAtMs: Long = 0,
    /** The workout's cardio load: the real value, also above the 999 the watch's whole number stops at. */
    val cardioLoad: Int? = null,
    /** The highest heart rate set on the watch when the workout was recorded (its heart rate zones follow from it). */
    val hrHighestSet: Int? = null,
    /** The energy from carbohydrate, protein and fat in %; all 0 when the watch worked none out. */
    val fuelCarb: Int? = null,
    val fuelProtein: Int? = null,
    val fuelFat: Int? = null,
    /** The running index (1 to 99) and its rating (1 very low to 7 elite, 0 none). */
    val runIndex: Int? = null,
    val runRating: Int? = null,
    /** The average stride, likely cm (unconfirmed). */
    val strideAvg: Int? = null,
    /** How much the workout loaded the heart (training effect): 1 very low to 5 very high, 0 none. */
    val loadFeedback: Int? = null,
    /** The best (fastest) pace of the workout in s/km and the highest cadence in steps/min, as the watch's summary has them. */
    val bestPace: Int? = null,
    val cadenceMax: Int? = null,
)

@Entity(tableName = "workout_lap", primaryKeys = ["startMs", "sport", "idx"])
data class WorkoutLapRow(
    val startMs: Long,
    val sport: Int,
    val idx: Int,
    val lapSec: Int? = null,
    val manual: Boolean = false,
    val distance: Double? = null,
    val pace: Int? = null,
    val speed: Double? = null,
    val hrAvg: Int? = null,
    val hrMax: Int? = null,
    val hrMin: Int? = null,
    val ascent: Int? = null,
    val descent: Int? = null,
    val cadence: Int? = null,
) {
    companion object {
        /**
         * The one-minute laps of a walking workout share this table: stored with [idx] from this number on, so they
         * travel with the workout (joins, deletes) and the laps of [HistoryDao.lapsOf] stay the watch's laps.
         */
        const val MINUTE_IDX_BASE = 100_000
    }
}

@Entity(tableName = "workout_sample", primaryKeys = ["startMs", "sport", "idx"])
data class WorkoutSampleRow(
    val startMs: Long,
    val sport: Int,
    val idx: Int,
    val elapsedSec: Int? = null,
    val paused: Boolean = false,
    val pace: Int? = null,
    val hr: Int? = null,
    val altitude: Int? = null,
    val cadence: Int? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val speed: Double? = null,
    val totalDistance: Double? = null,
)

/**
 * One phone position kept during a workout that used the phone's GPS ([io.github.excusemi.pulsesquared.runlocation.RouteRecorder]).
 * Not keyed to a workout: a workout finds its positions by time ([WorkoutRoute]). [stretchMs] is the time of the first
 * position of its stretch (a start, a resume or a link back starts a new one): stretches are never joined by a line.
 * Kept on the phone only.
 */
@Entity(tableName = "route_point", primaryKeys = ["timeMs"])
data class RoutePointRow(
    val timeMs: Long,
    val stretchMs: Long,
    val lat: Double,
    val lon: Double,
    val accuracyM: Float? = null,
)

/** A workout with its laps and samples, as one decoded transfer adds it. */
class WorkoutBatch(val workout: WorkoutRow, val laps: List<WorkoutLapRow>, val samples: List<WorkoutSampleRow>)
