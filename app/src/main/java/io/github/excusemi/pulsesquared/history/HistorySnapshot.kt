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
    /** Still or moving per minute of the last days ([DayMinutes]). */
    val minuteDays: List<MinuteDayRow> = emptyList(),
) {
    /** The workouts with their own laps and samples, as [HistoryDao.upsert] takes them. */
    fun workoutBatches(): List<WorkoutBatch> {
        val lapsOf = laps.groupBy { it.startMs to it.sport }
        val samplesOf = samples.groupBy { it.startMs to it.sport }
        return workouts.map { w -> WorkoutBatch(w, lapsOf[w.startMs to w.sport].orEmpty(), samplesOf[w.startMs to w.sport].orEmpty()) }
    }

    /** The rows of an export from before version 17 of the history, its step reminder times put right ([remindersPutRight]). */
    fun remindersPutRight(): HistorySnapshot = copy(days = days.map { it.copy(stepReminders = remindersPutRight(it.stepReminders)) })

    /** The rows of an export from before version 18 of the history, its step reminder times moved from UTC to [zone] ([remindersToLocal]). */
    fun remindersToLocal(zone: java.time.ZoneId): HistorySnapshot = copy(days = days.map { it.copy(stepReminders = remindersToLocal(it.date, it.stepReminders, zone)) })

    /** Every row. */
    fun rowCount(): Int = days.size + hours.size + nights.size + hrSlots.size + spo2.size + workouts.size + laps.size + samples.size + routePoints.size + minuteDays.size

    /**
     * The rows of this history that [to] has no row of (by each table's key): a day, hour or night [to] lacks, a heart
     * rate slot, a blood oxygen reading, a phone position, a day of minutes, a workout [to] lacks with its laps and samples. Laid into
     * [to], they change none of its rows. Pure.
     */
    fun missingFrom(to: HistorySnapshot): HistorySnapshot {
        val haveDays = to.days.mapTo(HashSet()) { it.date }
        val haveHours = to.hours.mapTo(HashSet()) { it.date to it.hour }
        val haveNights = to.nights.mapTo(HashSet()) { it.date }
        val haveSlots = to.hrSlots.mapTo(HashSet()) { it.date to it.minute }
        val haveSpo2 = to.spo2.mapTo(HashSet()) { it.time }
        val haveWorkouts = to.workouts.mapTo(HashSet()) { it.startMs to it.sport }
        val havePoints = to.routePoints.mapTo(HashSet()) { it.timeMs }
        val haveMinutes = to.minuteDays.mapTo(HashSet()) { it.date }
        val newWorkouts = workouts.filter { (it.startMs to it.sport) !in haveWorkouts }
        val newKeys = newWorkouts.mapTo(HashSet()) { it.startMs to it.sport }
        return HistorySnapshot(
            days = days.filter { it.date !in haveDays },
            hours = hours.filter { (it.date to it.hour) !in haveHours },
            nights = nights.filter { it.date !in haveNights },
            hrSlots = hrSlots.filter { (it.date to it.minute) !in haveSlots },
            spo2 = spo2.filter { it.time !in haveSpo2 },
            workouts = newWorkouts,
            laps = laps.filter { (it.startMs to it.sport) in newKeys },
            samples = samples.filter { (it.startMs to it.sport) in newKeys },
            routePoints = routePoints.filter { it.timeMs !in havePoints },
            minuteDays = minuteDays.filter { it.date !in haveMinutes },
        )
    }
}
