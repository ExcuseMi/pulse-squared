package io.github.excusemi.pulsesquared.battery

import io.github.excusemi.pulsesquared.history.WorkoutRow
import java.time.LocalDate
import java.time.ZoneId

/** The workouts of a day or a period: how many and their minutes together. */
data class WorkoutUse(val count: Int, val minutes: Int) {
    operator fun plus(o: WorkoutUse) = WorkoutUse(count + o.count, minutes + o.minutes)

    companion object {
        /** By the day each began. */
        fun byDay(rows: List<WorkoutRow>, zone: ZoneId): Map<LocalDate, WorkoutUse> = rows.groupBy { BatteryRollup.dateOf(it.startMs, zone) }
            .mapValues { (_, l) -> WorkoutUse(l.size, l.sumOf { w -> (w.totalSec ?: w.endMs?.let { ((it - w.startMs) / 1000).toInt() } ?: 0) } / 60) }
    }
}

/** One day as the Battery page lists it; every null is not known and has no row. */
data class BatteryDayUse(
    val date: LocalDate,
    /** The points it fell, over [measuredMin] of the day; null: nothing measured, or ([measuredMin] over 0) under a step. */
    val used: Double?,
    val measuredMin: Int,
    /** (Nearly) the whole day, or today so far, was measured. */
    val whole: Boolean,
    val charged: Boolean,
    val hr: HrDay?,
    /** [hr] was worked out from the readings, not recorded. */
    val hrEstimated: Boolean,
    val workouts: WorkoutUse?,
    val buzzes: Int?,
    /** Minutes auto light was on, of [lightKnownMin]. */
    val lightMin: Int?,
    val lightKnownMin: Int,
    /** Light duration Long (true) or Short all day; null: not known or both. */
    val longLight: Boolean?,
    val connectedMin: Int?,
    /** [used] is this day's share of the fall over these days, first to last; null: it fell within the day. */
    val average: ClosedRange<LocalDate>? = null,
    /** When the level went up; empty with [charged]: that it did is known, not when (or it is told at the day it began). */
    val rises: List<BatteryRise> = emptyList(),
) {
    companion object {
        /** A day measured up to this short of its length counts as whole. */
        private const val SLACK_MIN = 60

        fun of(date: LocalDate, battery: BatteryDay?, use: DayUse, workouts: Map<LocalDate, WorkoutUse>, nowMs: Long, zone: ZoneId): BatteryDayUse {
            val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
            val length = ((minOf(nowMs, date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()) - start) / DayUse.MIN_MS).toInt()
            val used = battery?.drain?.takeIf { battery.drainMs > 0 && it > 0 }
            // The time the use was measured over; without one, the time read without a step down.
            val measured = ((if (used != null) battery.drainMs else battery?.measuredMs ?: 0L) / DayUse.MIN_MS).toInt()
            val counted = use.counted(date, zone)
            fun known(min: Int) = min > 0 && min >= length / 2
            return BatteryDayUse(
                date, used, measured, measured >= length - SLACK_MIN, battery?.charged == true,
                use.hr(date, nowMs, zone), use.estimated(date, nowMs, zone), workouts[date], counted?.buzzes,
                counted?.takeIf { known(it.lightKnown) }?.lightOn, counted?.lightKnown ?: 0,
                counted?.takeIf { known(it.longKnown) }?.let { if (it.longOn == it.longKnown) true else if (it.longOn == 0) false else null },
                counted?.connected,
                if (battery?.from != null && battery.to != null) LocalDate.parse(battery.from)..LocalDate.parse(battery.to) else null,
                battery?.rises.orEmpty(),
            )
        }
    }
}

/**
 * The averages of the last [n] days up to today. [perDay] and the two by heart rate sensor are weighed by the time
 * measured (points per 24 measured hours), so a day measured for a part counts for that part. Null: too little.
 */
data class BatterySummary(
    val n: Int,
    val perDay: Double?,
    /** The time and the days [perDay] rests on. */
    val measuredHours: Int,
    val measuredDays: Int,
    /** The same number of days before, and which way it went. */
    val before: Double?,
    val direction: BatteryDirection?,
    /** Days the sensor was Always on, of [hrKnown] days that are known (today not counted: it is not over). */
    val hrAlways: Int,
    val hrKnown: Int,
    /** The use on days with it Always on and on days without; both or neither. */
    val withHr: Double?,
    val withoutHr: Double?,
    val buzzes: Double?,
    val workouts: WorkoutUse?,
) {
    val isEmpty: Boolean get() = perDay == null && measuredDays == 0 && hrKnown == 0 && buzzes == null && workouts == null

    companion object {
        /** Fewer known days are no "x of y" and no average. */
        const val MIN_DAYS = 3
        /**
         * Each kind needs this many clean days with a fall (and [BatteryRollup.MIN_MEASURED_MS] of them measured) to be compared: one
         * step of the watch is 17 points, so fewer days say more about the step than about the sensor.
         */
        const val MIN_KIND_DAYS = 5

        fun of(battery: List<BatteryDay>, use: DayUse, workouts: Map<LocalDate, WorkoutUse>, n: Int, nowMs: Long, zone: ZoneId): BatterySummary {
            val today = BatteryRollup.dateOf(nowMs, zone)
            val from = today.minusDays(n - 1L)
            val days = battery.filter { LocalDate.parse(it.date) in from..today }
            val trend = BatteryTrend.of(battery, today, n)
            val past = generateSequence(from) { it.plusDays(1) }.takeWhile { it < today }.toList()
            val hr = past.mapNotNull { use.hr(it, nowMs, zone) }
            val with = kind(days, HrDay.ALWAYS, use, nowMs, zone)
            val without = kind(days, HrDay.NOT, use, nowMs, zone)
            // Side by side they say which is more: only when that holds whatever is hidden.
            val both = with != null && without != null && with.against(without) != null
            val counted = past.mapNotNull { use.counted(it, zone) }
            // What the average rests on: the time of the steps, not a level that only stood. Without an average, what was read.
            fun ms(d: BatteryDay) = if (trend != null) d.drainMs else d.measuredMs
            val measured = days.filter { ms(it) > 0 }
            return BatterySummary(
                n, trend?.now, Math.round(measured.sumOf { ms(it) } / 3_600_000.0).toInt(), measured.size, trend?.before, trend?.direction,
                hr.count { it == HrDay.ALWAYS }, hr.size.takeIf { it >= MIN_DAYS } ?: 0,
                with?.high.takeIf { both }, without?.high.takeIf { both },
                counted.takeIf { it.size >= MIN_DAYS }?.let { l -> l.sumOf { it.buzzes }.toDouble() / l.size },
                workouts.filterKeys { it in from..today }.values.reduceOrNull(WorkoutUse::plus),
            )
        }

        /** The use per day over the days of [kind] whose drop belongs to that kind alone; null with too few. */
        private fun kind(days: List<BatteryDay>, kind: HrDay, use: DayUse, nowMs: Long, zone: ZoneId): BatteryRollup.Known? {
            val clean = days.filter { it.measuredMs > 0 && clean(it, kind) { d -> use.hr(d, nowMs, zone) } }
            return if (clean.count { it.drainMs > 0 } < MIN_KIND_DAYS) null else BatteryRollup.known(clean)
        }

        /**
         * A drop is shared by the days it took. When those are known ([BatteryDay.from]) all of them must be of [kind];
         * for a day without them (one drop inside the day, or from an earlier version) the day before and after may
         * not be of another kind.
         */
        internal fun clean(day: BatteryDay, kind: HrDay, hr: (LocalDate) -> HrDay?): Boolean {
            val date = LocalDate.parse(day.date)
            if (hr(date) != kind) return false
            val from = day.from?.let(LocalDate::parse) ?: date
            val to = day.to?.let(LocalDate::parse) ?: date
            if (day.from == null && day.to == null) return listOf(date.minusDays(1), date.plusDays(1)).all { d -> hr(d).let { it == null || it == kind } }
            return generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }.all { hr(it) == kind }
        }
    }
}
