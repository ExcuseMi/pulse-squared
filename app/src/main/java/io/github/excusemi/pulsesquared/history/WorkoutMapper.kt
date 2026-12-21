package io.github.excusemi.pulsesquared.history

import org.avmedia.gshockapi.model.WorkoutSession

/** Turns one decoded workout into history rows. */
object WorkoutMapper {
    /** The key time: the start; when the watch's start time was invalid the end; else a negative number from the slot. */
    fun keyMs(s: WorkoutSession): Long = s.startUtcMillis ?: s.endUtcMillis ?: -(1L + s.slot)

    /**
     * The cardio load to show: the watch's whole number stops at 999, its float has the real value. The float rounded
     * down, as the watch's whole number is (2.93 is 2), while it is a number from 0 to 99999; else the whole number.
     */
    fun cardioLoad(whole: Int?, real: Double?): Int? =
        real?.takeIf { it.isFinite() && it >= 0.0 && it <= 99_999.0 }?.let { kotlin.math.floor(it).toInt() } ?: whole

    fun map(s: WorkoutSession, nowMs: Long = System.currentTimeMillis()): WorkoutBatch {
        val key = keyMs(s)
        val m = s.summary
        val row = WorkoutRow(
            startMs = key, sport = s.sport, sportName = s.sportName, endMs = s.endUtcMillis, utcOffsetRaw = s.utcOffsetRaw,
            hasGps = s.hasGps, totalSec = m.totalSeconds, distance = m.distance, avgPace = m.avgPace, avgSpeed = m.avgSpeed,
            kcal = m.kcal, hrAvg = m.hrAvg, hrMax = m.hrMax, hrMin = m.hrMin, ascent = m.ascent, descent = m.descent,
            cadenceAvg = m.cadenceAvg, lapCount = m.lapCount ?: s.laps.size,
            warnings = s.warnings.joinToString("\n").ifEmpty { null }, savedAtMs = nowMs,
            cardioLoad = cardioLoad(m.cardioLoad, m.cardioLoadFloat), hrHighestSet = m.profile["hrHighest"]?.takeIf { it in 100..240 },
            fuelCarb = m.fuel?.getOrNull(0), fuelProtein = m.fuel?.getOrNull(1), fuelFat = m.fuel?.getOrNull(2),
            runIndex = m.runningIndex, runRating = m.runningRating, strideAvg = m.strideAvg, loadFeedback = m.loadFeedback,
            bestPace = m.fastestPace, cadenceMax = m.cadenceMax,
        )
        val laps = s.laps.map { l ->
            WorkoutLapRow(
                key, s.sport, l.index, l.lapSeconds, l.manual, l.distance, l.pace, l.speed, l.hrAvg, l.hrMax, l.hrMin,
                l.ascent, l.descent, l.cadence,
            )
        }
        // The one-minute laps of a walking workout, after the laps (see [WorkoutLapRow.MINUTE_IDX_BASE]).
        val minuteLaps = s.minuteLaps.map { l ->
            WorkoutLapRow(
                key, s.sport, WorkoutLapRow.MINUTE_IDX_BASE + l.index, l.lapSeconds, l.manual, l.distance, l.pace, l.speed, l.hrAvg, l.hrMax, l.hrMin,
                l.ascent, l.descent, l.cadence,
            )
        }
        val samples = s.samples.mapIndexed { i, p ->
            WorkoutSampleRow(
                key, s.sport, i, p.elapsedSeconds, p.paused, p.pace, p.heartRate, p.altitude, p.cadence, p.latitude,
                p.longitude, p.speed, p.totalDistance,
            )
        }
        return WorkoutBatch(row, laps + minuteLaps, samples)
    }
}
