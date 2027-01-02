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
    /** The watch's own day low, raw (a lone dip included); screens and health.hr_curve_min use HourlyHeart's steady low. */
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
    /**
     * The day's latest breathing exercise (version 14): its start (ISO local time), total time and the time in the
     * watch's "optimal", "very good" and "good" zones, seconds. Null when the watch sent none that day.
     */
    val breathingAt: String? = null,
    val breathingSec: Int? = null,
    val breathingOptimalSec: Int? = null,
    val breathingVeryGoodSec: Int? = null,
    val breathingGoodSec: Int? = null,
    /** The step goal the watch had that day (version 15); null for a day stored before or without one. */
    val stepGoal: Int? = null,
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
            stepGoal = stepGoal ?: old.stepGoal,
        ).let { merged ->
            // The breathing exercise as one unit: the later start wins, a gap keeps the old one.
            val newer = breathingAt != null && (old.breathingAt == null || breathingAt >= old.breathingAt)
            val b = if (newer) this else old
            merged.copy(
                breathingAt = b.breathingAt, breathingSec = b.breathingSec, breathingOptimalSec = b.breathingOptimalSec,
                breathingVeryGoodSec = b.breathingVeryGoodSec, breathingGoodSec = b.breathingGoodSec,
            )
        }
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

/** Still or moving per minute of [date] (section 0x56), as runs ([DayMinutes]). */
@Entity(tableName = "minute_day")
data class MinuteDayRow(
    @androidx.room.PrimaryKey val date: String,
    val runs: String,
)

/** One blood oxygen reading at its measurement [time] (ISO local date-time, watch local time); [date] is its day. */
@Entity(tableName = "spo2")
data class Spo2Row(
    @androidx.room.PrimaryKey val time: String,
    val date: String,
    val percent: Int,
)

/** Blood oxygen times: they were once stored as the watch sends them (UTC); now in the phone's clock. */
object Spo2Times {
    /** The UTC wall time a reading at [localIso] (the phone's clock in [zone]) had when stored as sent; null when it is the same. */
    fun asUtc(localIso: String, zone: java.time.ZoneId): String? {
        val t = runCatching { java.time.LocalDateTime.parse(localIso) }.getOrNull() ?: return null
        val utc = t.atZone(zone).withZoneSameInstant(java.time.ZoneOffset.UTC).toLocalDateTime()
            .format(java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME)
        return utc.takeIf { it != localIso }
    }
}

/**
 * Minutes awake from falling asleep to waking up: the time in bed minus the time asleep, every short wake included. The
 * watch's own number ([longWakes]) counts only wakes of 2 minutes or more; it stands in while the times or the sleep are not
 * known.
 */
fun awakeInNight(inBed: Int?, asleep: Int?, longWakes: Int?): Int? =
    if (inBed == null || asleep == null) longWakes else maxOf(inBed - asleep, longWakes ?: 0)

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
    // Minutes from falling asleep to waking up counted on the watch's UTC times (version 14): right on a clock-change
    // night, where the two stored local times are an hour off from the time that passed.
    val inBedMin: Int? = null,
) {
    /**
     * [fellAsleep] and [wokeUp] as instants of [zone] ([ZoneTimes]): the wake-up taken after falling asleep where a clock
     * change makes a wall time happen twice. Null without both times or when waking up is not after falling asleep.
     */
    fun bedInstants(zone: java.time.ZoneId = SleepTimeline.zone()): Pair<java.time.Instant, java.time.Instant>? {
        val a = fellAsleep?.let { runCatching { java.time.LocalDateTime.parse(it) }.getOrNull() } ?: return null
        val b = wokeUp?.let { runCatching { java.time.LocalDateTime.parse(it) }.getOrNull() } ?: return null
        val from = ZoneTimes.at(a, zone)
        val to = ZoneTimes.at(b, zone, from)
        return if (to.isAfter(from)) from to to else null
    }

    /**
     * Minutes from [fellAsleep] to [wokeUp]: the watch's own count when stored, else the time passed between the two in
     * [zone] ([bedInstants]). Null without both times.
     */
    fun inBedMinutes(zone: java.time.ZoneId = SleepTimeline.zone()): Int? =
        inBedMin ?: bedInstants(zone)?.let { (a, b) -> java.time.Duration.between(a, b).toMinutes().toInt() }

    /** The minutes awake in the night as shown everywhere ([awakeInNight]); [awakeMin] is the watch's own number, of longer wakes only. */
    fun awakeAllMin(): Int? = awakeInNight(inBedMinutes(), totalMin, awakeMin)

    /** Whether this row and [old] each have their own times and start apart: two records of the watch, not one sent again. */
    private fun otherRecord(old: NightRow): Boolean =
        fellAsleep != null && wokeUp != null && old.fellAsleep != null && fellAsleep != old.fellAsleep

    /**
     * The newest read of a night wins field by field; a gap keeps what an earlier read had (a part sent again, stages and
     * times that came in two reads). Another record of the same date ([otherRecord]) takes its place whole: a night's
     * values never come from two records.
     */
    fun over(old: NightRow?): NightRow {
        if (old == null || otherRecord(old)) return this
        return NightRow(
            date, score ?: old.score, rechargeStatus ?: old.rechargeStatus, rechargeLevel ?: old.rechargeLevel,
            fellAsleep ?: old.fellAsleep, wokeUp ?: old.wokeUp, totalMin ?: old.totalMin, deepMin ?: old.deepMin,
            lightMin ?: old.lightMin, remMin ?: old.remMin, awakeMin ?: old.awakeMin, hr ?: old.hr,
            breathing ?: old.breathing, stages ?: old.stages,
            ansCharge ?: old.ansCharge, ansFeedback ?: old.ansFeedback, hrBaseline ?: old.hrBaseline,
            beatMs ?: old.beatMs, beatBaselineMs ?: old.beatBaselineMs, hrv ?: old.hrv, hrvBaseline ?: old.hrvBaseline,
            breathingBaseline ?: old.breathingBaseline, sleepFeedback ?: old.sleepFeedback,
            tipSleep ?: old.tipSleep, tipExercise ?: old.tipExercise, tipVitality ?: old.tipVitality,
            // The watch's count belongs to the times it came with: kept only when both times come from the same row.
            inBedMin = when {
                fellAsleep != null && wokeUp != null -> inBedMin
                fellAsleep == null && wokeUp == null -> old.inBedMin
                else -> null
            },
        )
    }
}

/**
 * Step reminder times stored before version 17, each with its hour and minute the wrong way round ("03:18" for 18:03),
 * put right. Every one of them is a time that way too; anything else stays as it is. Only for what is known to be from
 * before: done twice it is wrong again.
 */
internal fun remindersPutRight(stored: String?): String? =
    stored?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        ?.map { t -> t.split(':').takeIf { it.size == 2 }?.let { (a, b) -> "$b:$a" }?.takeIf { io.github.excusemi.pulsesquared.utils.HhMm.minutes(it) != null } ?: t }
        ?.distinct()?.sorted()?.joinToString(",")?.ifEmpty { null }

/**
 * Step reminder times stored before version 18, in UTC as the watch keeps them, as the local times of their day [date] in
 * [zone]: the same conversion a read makes now, so a later read of the day gives equal times. What is no time or has no
 * readable date stays as it is. Only for what is known to be from before, after [remindersPutRight] where that is due too.
 */
internal fun remindersToLocal(date: String, stored: String?, zone: java.time.ZoneId): String? {
    val day = runCatching { java.time.LocalDate.parse(date) }.getOrNull() ?: return stored
    return stored?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        ?.map { t -> runCatching { java.time.LocalTime.parse(t) }.getOrNull()?.let { org.avmedia.gshockapi.io.H5600CurrentValues.localTime(it, day, zone).toString() } ?: t }
        ?.distinct()?.sorted()?.joinToString(",")?.ifEmpty { null }
}

/** The step reminder times of two reads of a day together: a later read of the day holds the earlier ones too, but a lost one stays. */
private fun reminders(a: String?, b: String?): String? =
    listOfNotNull(a, b).flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
        .joinToString(",").ifEmpty { null }

private fun big(a: Int?, b: Int?): Int? = if (a == null) b else if (b == null) a else maxOf(a, b)
private fun small(a: Int?, b: Int?): Int? = if (a == null) b else if (b == null) a else minOf(a, b)
