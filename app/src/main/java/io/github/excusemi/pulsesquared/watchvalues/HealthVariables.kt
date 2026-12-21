package io.github.excusemi.pulsesquared.watchvalues

import io.github.excusemi.pulsesquared.plugin.api.ContextNames
import io.github.excusemi.pulsesquared.ui.health.resolveDistanceKm
import java.time.LocalDate
import org.avmedia.gshockapi.model.ActivitySeconds
import org.avmedia.gshockapi.model.H5600HealthData
import org.avmedia.gshockapi.model.HeartRateSamples
import org.avmedia.gshockapi.model.HeartRateSummary
import org.avmedia.gshockapi.model.StepCounterData

/**
 * Maps a decoded DW-H5600 LifeLog ([StepCounterData] with `h5600`) to the `health.*` variable values.
 * Values come from the last LifeLog transfer (see H5600Session); nothing here talks to the watch.
 */
object HealthVariables {
    private const val UNCONFIRMED_STEPS = "UNCONFIRMED: header step total, not verified on every day"

    /**
     * The closed-day values come from section 0x63, which the watch sends with the first read after a day ends (one
     * record per closed day, the newest is used). The watch sends no resting energy: those two stay empty, kept for
     * automations that name them.
     */
    private const val CLOSED_DAY = "of the last day the watch closed (section 0x63, sent with the first read after midnight); empty on other reads"
    private const val NO_RESTING = "always empty: the watch sends no resting energy; kept for older automations"

    /** name to description, in display order. */
    val DESCRIPTIONS: Map<String, String> = linkedMapOf(
        "health.steps_today" to "Steps today ($UNCONFIRMED_STEPS)",
        "health.recorded_at" to "When the LifeLog read was recorded, watch local time, ISO 8601 without offset; every health value is of that read, and the values of today are empty while it is of an earlier day",
        "health.kcal_today" to "Energy today so far, kcal (the watch's total, resting included)",
        "health.energy_total_kcal" to "Total energy, kcal, $CLOSED_DAY",
        "health.energy_resting_kcal" to "Resting energy, kcal ($NO_RESTING)",
        "health.energy_active_kcal" to "Active energy, kcal ($NO_RESTING)",
        "health.closed_day_date" to "Date of the last day the watch closed, ISO 8601 (YYYY-MM-DD); empty on reads without it",
        "health.closed_day_steps" to "Steps $CLOSED_DAY",
        "health.closed_day_active_seconds" to "Active time, seconds, $CLOSED_DAY",
        "health.hr_rest" to "Resting heart rate of the day, bpm",
        "health.hr_min" to "Lowest heart rate of the day, bpm",
        "health.hr_max" to "Highest heart rate of the day, bpm",
        "health.hr_recent_avg" to "Average heart rate of the last few minutes of the transfer, bpm (the latest single sample is not available)",
        "health.hr_recent_min" to "Lowest heart rate of the last few minutes of the transfer, bpm",
        "health.hr_recent_max" to "Highest heart rate of the last few minutes of the transfer, bpm",
        "health.active_seconds" to "Active time today (running + walking + cycling + sitting + other), seconds",
        "health.active_minutes" to "Active time today, whole minutes",
        "health.walk_seconds" to "Walking time today, seconds",
        "health.run_seconds" to "Running time today, seconds",
        "health.cycle_seconds" to "Cycling time today, as detected by the watch, seconds",
        "health.sitting_seconds" to "Sitting time today as the watch counts it in its active time, seconds (0 on the watches seen so far)",
        "health.other_seconds" to "Other activity time today, seconds",
        "health.distance_m" to "Distance today, metres (estimate: the watch sends none; steps times 0.73 m, as on the Health screen)",
        "health.step_goal" to "Daily step goal set on the watch",
        "health.lifelog_pending" to "True when the watch still has LifeLog data it has not transferred",
        "health.slot_minutes" to "Length of one entry of health.slots, minutes",
        "health.slots" to "Steps per 5-minute slot, newest first (entry i ends i * 5 minutes before health.recorded_at); null = slot skipped as implausible",
        "health.steps_by_hour" to "Steps per hour of today (24 entries: stored hours of the day merged with the newest transfer; null = no data or after now)",
    ) + HeartRateDayVariables.DESCRIPTIONS + SleepVariables.DESCRIPTIONS

    val NAMES: List<String> = DESCRIPTIONS.keys.toList()

    /**
     * The values of [data]. Of a read recorded before [today] (the watch's date, as the phone's) the values that count
     * today ([ContextNames.HEALTH_TODAY]) are empty: yesterday's energy is not today's after midnight.
     */
    fun values(
        data: StepCounterData?,
        today: LocalDate = LocalDate.now(),
        rest: io.github.excusemi.pulsesquared.history.RestHr.Source = io.github.excusemi.pulsesquared.history.RestHrSources.current(),
    ): Map<String, Any?> {
        val h = data?.h5600
        val hr = h?.heartRate
        val recent = h?.recentHeartRate
        val act = h?.activity
        val slots = data?.hourlyIntervals.orEmpty().let { intervals ->
            if (intervals.isEmpty()) null
            else {
                val byIndex = intervals.associate { it.index to it.steps }
                (0..intervals.maxOf { it.index }).map { byIndex[it] }
            }
        }
        val all = base(data, h, hr, recent, act, slots, rest) + HeartRateDayVariables.values(data) + SleepVariables.values(data)
        val day = data?.timestamp?.toLocalDate()
        return if (day == null || !day.isBefore(today)) all else all.mapValues { (k, v) -> if (k in ContextNames.HEALTH_TODAY) null else v }
    }

    private fun base(
        data: StepCounterData?,
        h: H5600HealthData?,
        hr: HeartRateSummary?,
        recent: HeartRateSamples?,
        act: ActivitySeconds?,
        slots: List<Int?>?,
        rest: io.github.excusemi.pulsesquared.history.RestHr.Source,
    ): Map<String, Any?> {
        val closed = h?.closedDays?.lastOrNull()
        return linkedMapOf(
            "health.steps_today" to data?.currentDaySteps,
            "health.recorded_at" to data?.timestamp?.format(java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME),
            "health.kcal_today" to h?.energyKcal,
            "health.energy_total_kcal" to closed?.energyKcal,
            "health.energy_resting_kcal" to null,
            "health.energy_active_kcal" to null,
            "health.closed_day_date" to closed?.date?.toString(),
            "health.closed_day_steps" to closed?.steps,
            "health.closed_day_active_seconds" to closed?.activity?.activeSeconds,
            // The watch's profile value, not a measurement, while that is unknown or set by hand.
            "health.hr_rest" to io.github.excusemi.pulsesquared.history.RestHr.watchValue(hr?.restingBpm, rest),
            "health.hr_min" to hr?.minBpm,
            "health.hr_max" to hr?.maxBpm,
            "health.hr_recent_avg" to recent?.averageBpm,
            "health.hr_recent_min" to recent?.minBpm,
            "health.hr_recent_max" to recent?.maxBpm,
            "health.active_seconds" to act?.activeSeconds,
            "health.active_minutes" to act?.activeSeconds?.div(60),
            "health.walk_seconds" to act?.walkSeconds,
            "health.run_seconds" to act?.runSeconds,
            "health.cycle_seconds" to act?.cycleSeconds,
            "health.sitting_seconds" to act?.sittingSeconds,
            "health.other_seconds" to act?.otherSeconds,
            "health.distance_m" to data?.takeIf { it.currentDaySteps != null }
                ?.let { Math.round(resolveDistanceKm(it) * 1000f) },
            "health.step_goal" to h?.stepGoal,
            "health.lifelog_pending" to h?.lifeLogPending,
            "health.slot_minutes" to if (slots != null) 5 else null,
            "health.slots" to slots,
            "health.steps_by_hour" to data?.hourlyByHour?.takeIf { it.isNotEmpty() },
        )
    }
}
