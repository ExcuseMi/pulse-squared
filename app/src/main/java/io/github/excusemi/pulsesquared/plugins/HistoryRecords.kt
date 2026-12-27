package io.github.excusemi.pulsesquared.plugins


import io.github.excusemi.pulsesquared.history.trusted
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.SleepCheck
import io.github.excusemi.pulsesquared.history.SleepTimeline
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.DayRecord
import io.github.excusemi.pulsesquared.plugin.api.HeartRateSample
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.HistoryRecord
import io.github.excusemi.pulsesquared.plugin.api.HourRecord
import io.github.excusemi.pulsesquared.plugin.api.NightRecord
import io.github.excusemi.pulsesquared.plugin.api.OxygenReading
import io.github.excusemi.pulsesquared.plugin.api.SleepStage
import io.github.excusemi.pulsesquared.plugin.api.WorkoutRecord

/** The stored rows of one watch, as the plugin interface's records ([DataKind]), filtered by range. Android-free. */
object HistoryRecords {
    /** What a store gives for [HistoryRecords.read]. */
    interface Rows {
        fun days(): List<DayRow>
        fun hours(): List<HourRow>
        fun hrSlots(date: String): List<HrSlotRow>
        fun nights(): List<NightRow>
        fun workouts(): List<WorkoutRow>
        fun spo2(): List<io.github.excusemi.pulsesquared.history.Spo2Row> = emptyList()
        /** The food entries in a range ([FoodBook.records]): the app's, of no watch. */
        fun food(range: HistoryRange): List<io.github.excusemi.pulsesquared.plugin.api.FoodRecord> = emptyList()
        /** The eaten kcal per day ([FoodBook.dayTotals]). */
        fun eaten(first: LocalDate, last: LocalDate): Map<LocalDate, Int> = emptyMap()
    }

    /** Field names of a workout whose unit is likely but not proven: none since distance (km) and energy (kcal) were checked on the watch. */
    val unconfirmedWorkoutFields: Set<String> = emptySet()

    @Suppress("UNCHECKED_CAST")
    fun <T : HistoryRecord> read(rows: Rows, kind: DataKind<T>, range: HistoryRange, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): List<T> =
        when (kind) {
            // A day's resting heart rate far from the days around it is left out ([io.github.excusemi.pulsesquared.history.RestHr]).
            DataKind.Days -> withEaten(io.github.excusemi.pulsesquared.history.RestHr.cleaned(rows.days()).mapNotNull(::day).filter { inDays(it.date, range) }, rows, range)
            DataKind.Hours -> rows.hours().mapNotNull(::hour).filter { range.contains(it.start) }
            // The plugins get the values the watch trusts ([io.github.excusemi.pulsesquared.history.HrTrust]); all stay stored.
            DataKind.HeartRate -> datesOf(range).flatMap { d -> rows.hrSlots(d.toString()).filter { it.trusted }.map { heartRate(d, it) } }.filter { range.contains(it.time) }
            DataKind.Nights -> rows.nights().mapNotNull(::night).filter { inDays(it.date, range) }
            DataKind.Workouts -> rows.workouts().map(::workout).filter { range.contains(LocalDateTime.ofInstant(it.start, zone)) }.sortedBy { it.start }
            DataKind.Oxygen -> rows.spo2().mapNotNull(::oxygen).filter { range.contains(it.time) }
            DataKind.Food -> rows.food(range)
        }.sortedWith(compareBy { key(it) }) as List<T>

    private fun key(r: HistoryRecord): String = when (r) {
        is DayRecord -> r.date.toString()
        is HourRecord -> r.start.toString()
        is HeartRateSample -> r.time.toString()
        is NightRecord -> r.date.toString()
        is WorkoutRecord -> r.start.toString()
        is OxygenReading -> r.time.toString()
        is io.github.excusemi.pulsesquared.plugin.api.FoodRecord -> r.time.toEpochMilli().toString().padStart(15, '0') + r.id
    }

    /**
     * [days] with the day's eaten kcal ([DayRecord.eatenKcal]); a day with food but no watch data is a record of its
     * own. The host leaves the field out for a plugin without the food read ([AccessGuard.record]).
     */
    private fun withEaten(days: List<DayRecord>, rows: Rows, range: HistoryRange): List<DayRecord> {
        val last = range.to.minusNanos(1).toLocalDate()
        val eaten = rows.eaten(range.from.toLocalDate(), last).filterKeys { inDays(it, range) }
        if (eaten.isEmpty()) return days
        val byDate = days.associateBy { it.date }
        return (days.map { d -> eaten[d.date]?.let { d.copy(eatenKcal = it) } ?: d } + eaten.filterKeys { it !in byDate }.map { (d, k) -> DayRecord(d, eatenKcal = k) })
    }

    fun oxygen(r: io.github.excusemi.pulsesquared.history.Spo2Row): OxygenReading? = time(r.time)?.let { OxygenReading(it, r.percent) }

    /** A day record is in [range] when its day overlaps it ([HistoryRange.to] is exclusive). */
    fun inDays(d: LocalDate, range: HistoryRange) = range.from.isBefore(range.to) && d.atStartOfDay().isBefore(range.to) && d.plusDays(1).atStartOfDay().isAfter(range.from)

    private fun datesOf(range: HistoryRange): List<LocalDate> {
        val out = ArrayList<LocalDate>()
        var d = range.from.toLocalDate()
        while (d.atStartOfDay().isBefore(range.to) && out.size < 401) { out += d; d = d.plusDays(1) }
        return out
    }

    // hrMin stays the watch's raw day low in the raw records, as in the export; the screens' low is HourlyHeart's steady one.
    fun day(r: DayRow): DayRecord? = runCatching { LocalDate.parse(r.date) }.getOrNull()?.let { d ->
        DayRecord(d, r.steps, r.distanceM, r.kcal, r.activeMin, r.walkSec, r.runSec, r.hrRest, r.hrMin, r.hrMax, r.spo2, r.stairsUp, r.stairsDown,
            cycleSec = r.cycleSec, otherSec = r.otherSec)
    }

    fun hour(r: HourRow): HourRecord? = runCatching { LocalDate.parse(r.date) }.getOrNull()
        ?.takeIf { r.hour in 0..23 }?.let { HourRecord(it.atTime(r.hour, 0), r.steps, r.hr, r.kcal) }

    fun heartRate(date: LocalDate, r: HrSlotRow): HeartRateSample = HeartRateSample(date.atStartOfDay().plusMinutes(r.minute.toLong()), r.bpm)

    fun night(row: NightRow): NightRecord? = SleepTimeline.anchored(row).let { r -> runCatching { LocalDate.parse(r.date) }.getOrNull()?.let { d ->
        NightRecord(
            d, r.score, time(r.fellAsleep), time(r.wokeUp), r.totalMin, r.deepMin, r.lightMin, r.remMin, r.awakeAllMin(), r.hr, r.breathing,
            stages = r.stages.orEmpty().lines().mapNotNull { line ->
                val t = time(line.substringBefore(',', ""))
                val s = line.substringAfter(',', "").trim()
                if (t == null || s.isEmpty()) null else SleepStage(t, s)
            },
            // Proven per night: the timeline fits the night's stage totals.
            stagesConfirmed = SleepCheck.matches(r),
            hrv = r.hrv?.takeIf { it > 0 },
            hrvUsual = r.hrvBaseline?.takeIf { it > 0 },
            rechargeLevel = r.rechargeLevel?.takeIf { it in 0..100 },
            ansCharge = r.ansCharge?.takeIf { it.isFinite() && it in -10f..10f },
        )
    } }

    /** A workout's id for plugins: its start (epoch ms) and sport, stable while it is stored (`workoutFile` takes it). */
    fun workoutId(r: WorkoutRow): String = "${r.startMs}-${r.sport}"

    fun workout(r: WorkoutRow): WorkoutRecord = WorkoutRecord(
        id = workoutId(r),
        start = Instant.ofEpochMilli(r.startMs),
        end = r.endMs?.let(Instant::ofEpochMilli),
        sport = r.sport,
        sportName = r.sportName,
        totalSec = r.totalSec,
        distance = r.distance,
        // The watch always sends km (checked against its own display, also with miles set on the watch).
        distanceM = r.distance?.takeIf { WorkoutRecord.DISTANCE !in unconfirmedWorkoutFields }?.let { it * 1000.0 },
        kcal = r.kcal,
        hrAvg = r.hrAvg,
        hrMax = r.hrMax,
        hrMin = r.hrMin,
        ascent = r.ascent,
        descent = r.descent,
        unconfirmed = unconfirmedWorkoutFields,
    )

    private fun time(s: String?): LocalDateTime? = s?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
}
