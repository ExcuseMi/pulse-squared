package io.github.excusemi.pulsesquared.history

/** Every row of one watch's history: what Export data writes and Import data reads back ([HistoryDao.restore]). */
data class HistorySnapshot(
    val days: List<DayRow> = emptyList(),
    val hours: List<HourRow> = emptyList(),
    val nights: List<NightRow> = emptyList(),
    val hrSlots: List<HrSlotRow> = emptyList(),
    val spo2: List<Spo2Row> = emptyList(),
    val workouts: List<WorkoutRow> = emptyList(),
    val laps: List<WorkoutLapRow> = emptyList(),
    val samples: List<WorkoutSampleRow> = emptyList(),
    /** The phone's positions of workouts that used the phone's GPS (stored on their own, found by time). */
    val routePoints: List<RoutePointRow> = emptyList(),
) {
    /** The workouts with their own laps and samples, as [HistoryDao.upsert] takes them. */
    fun workoutBatches(): List<WorkoutBatch> {
        val lapsOf = laps.groupBy { it.startMs to it.sport }
        val samplesOf = samples.groupBy { it.startMs to it.sport }
        return workouts.map { w -> WorkoutBatch(w, lapsOf[w.startMs to w.sport].orEmpty(), samplesOf[w.startMs to w.sport].orEmpty()) }
    }
}
