package io.github.excusemi.pulsesquared.history

import com.google.gson.GsonBuilder

/** The whole history as text for the share sheet. Gaps are empty cells in the CSV and null in the JSON, never 0. */
object HistoryExport {
    private val gson = GsonBuilder().serializeNulls().setPrettyPrinting().create()

    private val DAY_COLS = listOf("date", "steps", "step_goal", "distance_m", "kcal", "active_min", "walk_sec", "run_sec", "cycle_sec", "other_sec", "hr_rest", "hr_min", "hr_max", "spo2", "stairs_up", "stairs_down", "cardio_ratio", "cardio_strain", "cardio_tolerance", "cardio_feedback", "step_reminders")
    private val HOUR_COLS = listOf("date", "hour", "steps", "hr", "kcal")
    private val NIGHT_COLS = listOf(
        "date", "score", "recharge_status", "recharge_level", "fell_asleep", "woke_up", "total_min", "deep_min", "light_min",
        "rem_min", "awake_min", "hr", "breathing", "stages", "ans_charge", "ans_feedback", "hr_baseline", "beat_ms",
        "beat_baseline_ms", "hrv_ms", "hrv_baseline_ms", "breathing_baseline", "sleep_feedback", "tip_sleep", "tip_exercise", "tip_vitality",
    )

    /** Three tables in one file, each led by a "# name" line and its header, a blank line between them. */
    fun csv(days: List<DayRow>, hours: List<HourRow>, nights: List<NightRow>): String = buildString {
        // hrMin is the watch's raw day low, a lone dip included; the screens show HourlyHeart's steady low.
        table("days", DAY_COLS, days.map { listOf(it.date, it.steps, it.stepGoal, it.distanceM, it.kcal, it.activeMin, it.walkSec, it.runSec, it.cycleSec, it.otherSec, it.hrRest, it.hrMin, it.hrMax, it.spo2, it.stairsUp, it.stairsDown, it.cardioRatio, it.cardioStrain, it.cardioTolerance, it.cardioFeedback, it.stepReminders) })
        append('\n')
        table("hours", HOUR_COLS, hours.map { listOf(it.date, it.hour, it.steps, it.hr, it.kcal) })
        append('\n')
        table("nights", NIGHT_COLS, nights.map {
            listOf(it.date, it.score, it.rechargeStatus, it.rechargeLevel, it.fellAsleep, it.wokeUp, it.totalMin, it.deepMin, it.lightMin, it.remMin, it.awakeMin, it.hr, it.breathing, it.stages,
                it.ansCharge, it.ansFeedback, it.hrBaseline, it.beatMs, it.beatBaselineMs, it.hrv, it.hrvBaseline, it.breathingBaseline,
                it.sleepFeedback, it.tipSleep, it.tipExercise, it.tipVitality)
        })
    }

    fun json(days: List<DayRow>, hours: List<HourRow>, nights: List<NightRow>): String =
        gson.toJson(linkedMapOf("days" to daysJson(days), "hours" to hours, "nights" to nights))

    /** The days without the watch's still seconds: they rise off the wrist and asleep too, so they mean nothing as a time. */
    private fun daysJson(days: List<DayRow>) = gson.toJsonTree(days).asJsonArray.onEach { it.asJsonObject.remove("stillSec") }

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
