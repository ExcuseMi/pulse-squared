package io.github.excusemi.pulsesquared.history

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One day of the watch, key = ISO date. A null column is a gap (the watch gave no value), never 0.
 * Walk, run and still are seconds as the watch counts them.
 */
@Entity(tableName = "day")
data class DayRow(
    @PrimaryKey val date: String,
    val steps: Int? = null,
    val distanceM: Int? = null,
    val kcal: Int? = null,
    val activeMin: Int? = null,
    val walkSec: Int? = null,
    val runSec: Int? = null,
    /** No longer written (the watch's still seconds mean nothing as a time) nor read; the column stays, no migration. */
    val stillSec: Int? = null,
    val hrRest: Int? = null,
    val hrMin: Int? = null,
    val hrMax: Int? = null,
    val spo2: Int? = null,
    val stairsUp: Int? = null,
    val stairsDown: Int? = null,
    /** The watch's own cardio load of the day: load of the last days against the usual load ([cardioRatio] 0 to 9.99), both loads 0 to 999. */
    val cardioRatio: Float? = null,
    val cardioStrain: Int? = null,
    val cardioTolerance: Int? = null,
    /** The watch's cycling and other active time of the day (walking, running, cycling and other make up its active time); null before version 8. */
    val cycleSec: Int? = null,
    val otherSec: Int? = null,
    /** The watch's word on the cardio load, 1 (detraining) to 4 (overreaching); null before version 9. */
    val cardioFeedback: Int? = null,
    /** The times the watch gave its step reminder that day, "HH:mm" joined by ","; null when none is known. */
    val stepReminders: String? = null,
) {
    /**
     * This row (new) laid over [old]: counters that only grow keep the larger value (a partial transfer must not
     * lower a day), the heart-rate extremes keep the extreme, everything else takes the new value, and a gap
     * in the new row keeps the old value.
     */
    fun over(old: DayRow?): DayRow {
        if (old == null) return this
        return DayRow(
            date, steps = big(steps, old.steps), distanceM = big(distanceM, old.distanceM), kcal = big(kcal, old.kcal),
            activeMin = big(activeMin, old.activeMin), walkSec = big(walkSec, old.walkSec), runSec = big(runSec, old.runSec),
            stillSec = big(stillSec, old.stillSec), hrRest = hrRest ?: old.hrRest,
            hrMin = small(hrMin, old.hrMin), hrMax = big(hrMax, old.hrMax), spo2 = spo2 ?: old.spo2,
            stairsUp = stairsUp ?: old.stairsUp, stairsDown = stairsDown ?: old.stairsDown,
            cardioRatio = cardioRatio ?: old.cardioRatio, cardioStrain = cardioStrain ?: old.cardioStrain,
            cardioTolerance = cardioTolerance ?: old.cardioTolerance,
            cycleSec = big(cycleSec, old.cycleSec), otherSec = big(otherSec, old.otherSec),
            cardioFeedback = cardioFeedback ?: old.cardioFeedback, stepReminders = reminders(stepReminders, old.stepReminders),
        )
    }
}

/**
 * One hour of one day: steps, the heart rate seen in that hour (only where the transfer carried one) and the energy of
 * the hour in kcal, rest included ([kcal]: the hour's total so far, the reads of that hour added up by [HourKcal]).
 */
@Entity(tableName = "hour", primaryKeys = ["date", "hour"])
data class HourRow(
    val date: String,
    val hour: Int,
    val steps: Int? = null,
    val hr: Int? = null,
    val kcal: Int? = null,
) {
    fun over(old: HourRow?): HourRow =
        if (old == null) this else HourRow(date, hour, big(steps, old.steps), hr ?: old.hr, kcal ?: old.kcal)
}

/**
 * One heart rate value of section 0x52: [date] and the start of its 2-minute slot as minutes after midnight (watch local
 * time), and the watch's [reliability] of it (0 to 100; null: stored before it was read, counts as trusted, [HrTrust]).
 */
@Entity(tableName = "hr_slot", primaryKeys = ["date", "minute"])
data class HrSlotRow(
    val date: String,
    val minute: Int,
    val bpm: Int,
    val reliability: Int? = null,
)

/** One blood oxygen reading at its measurement [time] (ISO local date-time, watch local time); [date] is its day. */
@Entity(tableName = "spo2")
data class Spo2Row(
    @androidx.room.PrimaryKey val time: String,
    val date: String,
    val percent: Int,
)

/** One night, key = ISO date the night belongs to. [stages] is the timeline as "ISO time,stage" lines, null = none read. */
@Entity(tableName = "night")
data class NightRow(
    @PrimaryKey val date: String,
    val score: Int? = null,
    val rechargeStatus: Int? = null,
    val rechargeLevel: Int? = null,
    val fellAsleep: String? = null,
    val wokeUp: String? = null,
    val totalMin: Int? = null,
    val deepMin: Int? = null,
    val lightMin: Int? = null,
    val remMin: Int? = null,
    val awakeMin: Int? = null,
    val hr: Int? = null,
    val breathing: Float? = null,
    val stages: String? = null,
    // Night recovery detail (version 9): the nervous system's charge (-10 to +10) and feedback, the usual values the
    // watch compares the night with, the sleep feedback and the codes of the day's three tips.
    val ansCharge: Float? = null,
    val ansFeedback: Int? = null,
    val hrBaseline: Int? = null,
    val beatMs: Int? = null,
    val beatBaselineMs: Int? = null,
    val hrv: Int? = null,
    val hrvBaseline: Int? = null,
    val breathingBaseline: Float? = null,
    val sleepFeedback: Int? = null,
    val tipSleep: Int? = null,
    val tipExercise: Int? = null,
    val tipVitality: Int? = null,
) {
    /** The newest read of a night wins field by field; a gap keeps what an earlier read had. */
    fun over(old: NightRow?): NightRow {
        if (old == null) return this
        return NightRow(
            date, score ?: old.score, rechargeStatus ?: old.rechargeStatus, rechargeLevel ?: old.rechargeLevel,
            fellAsleep ?: old.fellAsleep, wokeUp ?: old.wokeUp, totalMin ?: old.totalMin, deepMin ?: old.deepMin,
            lightMin ?: old.lightMin, remMin ?: old.remMin, awakeMin ?: old.awakeMin, hr ?: old.hr,
            breathing ?: old.breathing, stages ?: old.stages,
            ansCharge ?: old.ansCharge, ansFeedback ?: old.ansFeedback, hrBaseline ?: old.hrBaseline,
            beatMs ?: old.beatMs, beatBaselineMs ?: old.beatBaselineMs, hrv ?: old.hrv, hrvBaseline ?: old.hrvBaseline,
            breathingBaseline ?: old.breathingBaseline, sleepFeedback ?: old.sleepFeedback,
            tipSleep ?: old.tipSleep, tipExercise ?: old.tipExercise, tipVitality ?: old.tipVitality,
        )
    }
}

/** The step reminder times of two reads of a day together: a later read of the day holds the earlier ones too, but a lost one stays. */
private fun reminders(a: String?, b: String?): String? =
    listOfNotNull(a, b).flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
        .joinToString(",").ifEmpty { null }

private fun big(a: Int?, b: Int?): Int? = if (a == null) b else if (b == null) a else maxOf(a, b)
private fun small(a: Int?, b: Int?): Int? = if (a == null) b else if (b == null) a else minOf(a, b)
