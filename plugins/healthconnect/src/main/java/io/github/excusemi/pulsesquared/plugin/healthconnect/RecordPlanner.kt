package io.github.excusemi.pulsesquared.plugin.healthconnect

import io.github.excusemi.pulsesquared.plugin.api.DayRecord
import io.github.excusemi.pulsesquared.plugin.api.HeartRateSample
import io.github.excusemi.pulsesquared.plugin.api.HourRecord
import io.github.excusemi.pulsesquared.plugin.api.NightRecord
import io.github.excusemi.pulsesquared.plugin.api.OxygenReading
import io.github.excusemi.pulsesquared.plugin.api.RoutePosition
import io.github.excusemi.pulsesquared.plugin.api.WorkoutRecord
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Maps the host's stored records to [Planned] records. A null field is a gap and is never written as 0. Values with a
 * unit that is not proven ([WorkoutRecord.unconfirmed], [NightRecord.stagesConfirmed]) are left out.
 */
class RecordPlanner(private val zone: ZoneId, private val now: () -> Instant = Instant::now) {

    fun instant(t: LocalDateTime): Instant = t.atZone(zone).toInstant()

    fun steps(hours: List<HourRecord>): List<Planned> = hours.mapNotNull { h ->
        val count = h.steps?.toLong() ?: return@mapNotNull null
        if (count !in 1..MAX_STEPS_PER_HOUR) return@mapNotNull null
        // The hour still running ends now: Health Connect refuses a record that ends in the future.
        val start = instant(h.start)
        val end = minOf(instant(h.start.plusHours(1)), now())
        if (!start.isBefore(end)) return@mapNotNull null
        PlannedSteps("steps/${h.start}", start, end, count)
    }

    /**
     * One record per 10 minutes on the clock ([HR_PIECE]) with that piece's samples; none for a piece without. Short, as
     * Health Connect gives another app no average over a workout from a record that began before it. [clock] gives each
     * its moment: one still to come is left out (Health Connect refuses it), and so is a time the clock shows again
     * after a flight west.
     */
    fun heartRate(samples: List<HeartRateSample>, clock: LocalClock = LocalClock(zone)): List<PlannedHeartRate> {
        val latest = now()
        return PlannedHeartRate.of(
            samples.filter { it.bpm in 1..300 && !clock.repeated(it.time) }.sortedBy { it.time }
                .map { PlacedSample(clock.instant(it.time), clock.offset(it.time), it.bpm.toLong()) }.filter { it.time <= latest }.distinctBy { it.time },
            clock,
        )
    }

    /**
     * Resting heart rate and blood oxygen of finished days ([today] and later are still changing). The day's blood
     * oxygen only for a day without its readings ([withReadings]: those are written at their own times, [oxygen]).
     */
    fun days(days: List<DayRecord>, today: LocalDate, withReadings: Set<LocalDate> = emptySet()): List<Planned> = days.filter { it.date.isBefore(today) }.flatMap { d ->
        val at = instant(d.date.atTime(23, 59, 59))
        listOfNotNull(
            d.hrRest?.takeIf { it in 1..300 }?.let { PlannedRestingHeartRate("rhr/${d.date}", at, it.toLong()) },
            d.spo2?.takeIf { it in 1..100 && d.date !in withReadings }?.let { PlannedOxygen(dayOxygenKey(d.date), at, it.toDouble()) },
        )
    }

    /** Each blood oxygen reading at its measurement time; none still to come (after a flight west: when it has). */
    fun oxygen(readings: List<OxygenReading>): List<Planned> = readings.filter { it.percent in 1..100 && instant(it.time) <= now() }.distinctBy { it.time }
        .map { PlannedOxygen("spo2/${it.time}", instant(it.time), it.percent.toDouble()) }

    /**
     * The session when both ends are known; its stages only when they are proven for this night and every one is
     * understood; none that ends in the time to come. With the night's breathing rate, one respiratory rate at the middle of the session.
     */
    fun night(n: NightRecord): List<Planned> {
        val asleep = n.fellAsleep ?: return emptyList()
        val woke = n.wokeUp ?: return emptyList()
        if (!asleep.isBefore(woke)) return emptyList()
        val start = instant(asleep)
        val end = instant(woke)
        if (end > now()) return emptyList()
        val session = PlannedSleep(nightKey(n.date), start, end, if (n.stagesConfirmed) stages(n, asleep, woke) else emptyList())
        val rate = n.breathing?.toDouble()?.takeIf { it in BREATHS_PER_MINUTE }
            ?.let { PlannedRespiratoryRate("resp/${n.date}", start.plusMillis(Duration.between(start, end).toMillis() / 2), it) }
        return listOfNotNull(session, rate)
    }

    private fun stages(n: NightRecord, asleep: LocalDateTime, woke: LocalDateTime): List<PlannedStage> {
        val points = n.stages.sortedBy { it.start }.filter { !it.start.isBefore(asleep) && it.start.isBefore(woke) }
        val kinds = points.map { sleepKind(it.stage) ?: return emptyList() }
        return points.indices.mapNotNull { i ->
            val end = points.getOrNull(i + 1)?.start ?: woke
            if (!points[i].start.isBefore(end)) null else PlannedStage(instant(points[i].start), instant(end), kinds[i])
        }
    }

    /** The session (sport, start, end), its energy and its distance, each only when its unit is proven. */
    fun workout(w: WorkoutRecord, route: List<RoutePosition> = emptyList()): List<Planned> {
        val end = endOf(w) ?: return emptyList()
        if (!w.start.isBefore(end)) return emptyList()
        val session = PlannedExercise(workoutKey(w.id), w.start, end, SportTypes.exerciseType(w.sportName), w.sportName, route(route, w.start, end))
        val kcal = w.kcal?.takeIf { it in 1..MAX_WORKOUT_KCAL && WorkoutRecord.KCAL !in w.unconfirmed }
            ?.let { PlannedCalories("kcal/${w.id}", w.start, end, it.toDouble()) }
        val distance = w.distanceM?.takeIf { it > 0 && it <= MAX_WORKOUT_M && WorkoutRecord.DISTANCE !in w.unconfirmed }
            ?.let { PlannedDistance("distance/${w.id}", w.start, end, it) }
        return listOfNotNull(session, kcal, distance)
    }

    /**
     * The route of a session from [start] up to [end] (not included): positions in that time only (Health Connect
     * refuses a route with one outside), in time order, one per time, with a real position.
     */
    fun route(positions: List<RoutePosition>, start: Instant, end: Instant): List<PlannedLocation> =
        positions.filter { !it.time.isBefore(start) && it.time.isBefore(end) && it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 }
            .sortedBy { it.time }.distinctBy { it.time }
            .map { PlannedLocation(it.time, it.latitude, it.longitude, it.accuracyM?.takeIf { a -> a >= 0 }) }

    companion object {
        /** How long a heart rate record is at most. */
        val HR_PIECE: Duration = Duration.ofMinutes(10)

        /** The begin of the 10 minutes [t] is in. */
        fun pieceOf(t: LocalDateTime): LocalDateTime = t.toLocalDate().atTime(t.hour, t.minute / 10 * 10)

        /** The key of a day's heart rate as one record, as it was written before the pieces. */
        fun dailyHeartRateKey(d: LocalDate): String = "hr/$d"

        /** The end of [w]: its own, else start plus its duration; null when neither is known. */
        fun endOf(w: WorkoutRecord): Instant? = w.end ?: w.totalSec?.let { w.start.plusSeconds(it.toLong()) }

        const val MAX_STEPS_PER_HOUR = 100_000L
        const val MAX_WORKOUT_KCAL = 20_000L
        const val MAX_WORKOUT_M = 1_000_000.0

        /** A breathing rate a sleeping person can have; anything else is a gap or a fault, not written. */
        val BREATHS_PER_MINUTE = 4.0..60.0

        /** The key of a day's blood oxygen written at 23:59:59 (before the readings had their times). */
        fun dayOxygenKey(d: LocalDate): String = "spo2/$d"

        /** The key of a night's sleep session; the app's Sleep page asks the ledger whether it was sent. */
        fun nightKey(d: LocalDate): String = "sleep/$d"

        /** The key of a workout's session ([WorkoutRecord.id]); the app's workout page asks the ledger the same. */
        fun workoutKey(id: String): String = "exercise/$id"

        /** The first and last moment of [p] (for the log). */
        fun span(p: Planned): Pair<Instant, Instant> = when (p) {
            is PlannedSteps -> p.start to p.end
            is PlannedHeartRate -> p.start to p.end
            is PlannedRestingHeartRate -> p.time to p.time
            is PlannedOxygen -> p.time to p.time
            is PlannedSleep -> p.start to p.end
            is PlannedExercise -> p.start to p.end
            is PlannedCalories -> p.start to p.end
            is PlannedDistance -> p.start to p.end
            is PlannedRespiratoryRate -> p.time to p.time
            is PlannedNutrition -> p.time to p.time
        }

        fun sleepKind(stage: String): SleepKind? = when (stage.trim().lowercase()) {
            "awake", "wake" -> SleepKind.AWAKE
            "light" -> SleepKind.LIGHT
            "deep" -> SleepKind.DEEP
            "rem" -> SleepKind.REM
            else -> null
        }
    }
}
