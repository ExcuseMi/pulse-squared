package io.github.excusemi.pulsesquared.catalog

/**
 * The measurements: values the watch gathers (not settings), the same for every watch. Which family has which, and
 * how it is gathered, is in the family profiles ([FamilyProfiles]). [values] are the watch value keys
 * ([io.github.excusemi.pulsesquared.watchvalues.WatchVariables]) that hold each one.
 */
data class Measurement(val id: String, val title: String, val unit: String?, val kind: MeasurementKind, val values: List<String>)

enum class MeasurementKind { INSTANT, DAY_TOTAL, PER_NIGHT, PER_ACTIVITY, STATUS }

object Measurements {
    private fun m(id: String, title: String, unit: String?, kind: MeasurementKind, vararg values: String) = Measurement(id, title, unit, kind, values.toList())
    private fun h(vararg names: String) = names.map { "health.$it" }.toTypedArray()

    val ALL: List<Measurement> = listOf(
        m("heart_rate", "Heart rate", "bpm", MeasurementKind.INSTANT, *h("hr_recent_avg", "hr_recent_min", "hr_recent_max", "hr_by_slot", "hr_curve_max", "hr_curve_min", "hr_max_at", "hr_min_at")),
        m("heart_rate_day", "Lowest and highest heart rate", "bpm", MeasurementKind.DAY_TOTAL, *h("hr_min", "hr_max")),
        m("resting_heart_rate", "Resting heart rate", "bpm", MeasurementKind.DAY_TOTAL, *h("hr_rest")),
        m("steps", "Steps", "steps", MeasurementKind.DAY_TOTAL, *h("steps_today", "slots", "steps_by_hour", "closed_day_date", "closed_day_steps")),
        m("active_time", "Active time", "min", MeasurementKind.DAY_TOTAL, *h("active_seconds", "active_minutes", "walk_seconds", "run_seconds", "cycle_seconds", "sitting_seconds", "other_seconds", "closed_day_active_seconds")),
        m("energy", "Energy", "kcal", MeasurementKind.DAY_TOTAL, *h("kcal_today", "energy_total_kcal", "energy_resting_kcal", "energy_active_kcal")),
        m("distance", "Distance", "m", MeasurementKind.DAY_TOTAL, *h("distance_m")),
        m("blood_oxygen", "Blood oxygen", "%", MeasurementKind.INSTANT, *h("spo2", "spo2_at")),
        m("breathing_exercise", "Breathing exercise", null, MeasurementKind.PER_ACTIVITY, *h("breathing_exercise_at")),
        m("sleep", "Sleep", "min", MeasurementKind.PER_NIGHT, *h("sleep_date", "sleep_score", "sleep_fell_asleep", "sleep_woke_up", "sleep_total_min", "sleep_deep_min", "sleep_light_min", "sleep_rem_min", "sleep_awake_min", "sleep_stages", "sleep_hr")),
        m("nightly_recharge", "Nightly Recharge", null, MeasurementKind.PER_NIGHT, *h("recharge_status", "recharge_level", "sleep_hrv", "sleep_hrv_usual")),
        m("breathing_rate", "Breathing rate in the night", "breaths/min", MeasurementKind.PER_NIGHT, *h("sleep_breathing")),
        m("cardio_load", "Cardio load", null, MeasurementKind.STATUS, *h("cardio_load_ratio", "cardio_date", "cardio_feedback", "cardio_strain", "cardio_tolerance")),
        m("floors", "Floors", "floors", MeasurementKind.DAY_TOTAL, *h("stairs_up", "stairs_down")),
        m("workouts", "Workouts", null, MeasurementKind.PER_ACTIVITY, "workout.sport", "workout.start", "workout.duration_seconds", "workout.distance", "workout.kcal", "workout.hr_avg", "workout.hr_max"),
        m("battery", "Battery", "%", MeasurementKind.STATUS, "watch.battery", "watch.battery_level", "watch.battery_label"),
        m("temperature", "Temperature", "°C", MeasurementKind.STATUS, "watch.temperature"),
    )

    /** Watch data values that are no measurement: a time stamp or state of the read, a setting, a note on units. */
    val NOT_MEASUREMENTS: Set<String> = setOf("health.recorded_at", "health.read_at", "health.lifelog_pending", "health.slot_minutes", "health.step_goal", "workout.unconfirmed")

    private val BY_VALUE: Map<String, Measurement> = ALL.flatMap { m -> m.values.map { it to m } }.toMap()

    fun find(id: String): Measurement? = ALL.firstOrNull { it.id == id }

    /** The measurement holding value key [key], or null. */
    fun ofValue(key: String): Measurement? = BY_VALUE[key]
}
