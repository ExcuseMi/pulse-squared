package io.github.excusemi.pulsesquared.ui.today

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.HourlyHeart
import io.github.excusemi.pulsesquared.history.HrRange
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.SleepTimeline
import io.github.excusemi.pulsesquared.history.TodayHours
import org.avmedia.gshockapi.model.HeartRateSlot

/**
 * One hour of the day chart: the steps of the hour, the heart rate of its 2-minute slots (mean, lowest, highest; the
 * stored hour's one value when it has no slot) and the minutes asleep in it. Null is no value, never 0.
 */
data class DayHour(
    val hour: Int, val steps: Int? = null, val hr: Int? = null, val hrLow: Int? = null, val hrHigh: Int? = null, val sleepMin: Int = 0,
    /** The hour's heart rate is only of values the watch does not trust ([io.github.excusemi.pulsesquared.history.HrTrust]): drawn dimmed. */
    val hrDim: Boolean = false,
    /** The energy of the hour in kcal, rest included, as stored from the reads; null when none was read. */
    val kcal: Int? = null,
)

/** A stretch asleep, minutes after midnight of the day (0 to 1440). */
data class SleepSpan(val startMin: Int, val endMin: Int)

/**
 * "Your day, hour by hour": 24 [hours], the [sleep] in the day, [nowMin] (null for a day that is over) and the moments the
 * watch gave its step reminder ([reminders], minutes after midnight, watch local time).
 */
data class DayTimeline(
    val hours: List<DayHour>, val sleep: List<SleepSpan>, val nowMin: Int?, val reminders: List<Int> = emptyList(),
    /** The day's low as the Today tile has it ([HourlyHeart.steadyLowest]): its hour to its bpm; null without one. */
    val hrSteadyLow: Pair<Int, Int>? = null,
) {
    val hasSteps: Boolean get() = hours.any { (it.steps ?: 0) > 0 }
    val hasHeart: Boolean get() = hours.any { it.hr != null }
    val hasKcal: Boolean get() = hours.any { (it.kcal ?: 0) > 0 }
    val totalSteps: Int get() = hours.sumOf { it.steps ?: 0 }

    /**
     * The hours of the day's highest and lowest trusted heart rate (high to low); null without one. The low's hour is
     * that of [hrSteadyLow] when there is one.
     */
    val hrHighLow: Pair<Int, Int>?
        get() = HourlyHeart.highLow(hours.map { h -> h.hr?.let { HrRange(h.hrLow ?: it, h.hrHigh ?: it, it, h.hrDim) } })
            ?.let { (hi, lo) -> hi to (hrSteadyLow?.first ?: lo) }

    /** The day's low bpm, as on the Today tile: [hrSteadyLow], else the lowest hour's low; null without one. */
    val hrDayLow: Int?
        get() = hrSteadyLow?.second ?: hrHighLow?.let { hours[it.second].hrLow }
}

/** Builds [DayTimeline]. Pure. */
object DayTimelineModel {
    private const val DAY_MIN = 24 * 60

    /** Step reminder times as stored ([io.github.excusemi.pulsesquared.history.DayRow.stepReminders]: "HH:mm,HH:mm"). */
    fun reminders(stored: String?): List<java.time.LocalTime> =
        stored?.split(',')?.mapNotNull { runCatching { java.time.LocalTime.parse(it.trim()) }.getOrNull() }.orEmpty()

    /**
     * The day [day] up to [now]: the hourly steps of the stored hours with the shown (merged) day laid over them
     * ([TodayHours.overlay]; [liveHours] only when [liveDay] is [day], a read carries only the recent hours), the heart rate
     * of [slots] per hour (mean, lowest and highest of the hour's 2-minute slots of 30 to 220 bpm), the sleep of the
     * nights around it cut to the day, and the [reminders] up to now. Null when there is nothing to draw.
     */
    fun of(
        day: LocalDate,
        now: LocalDateTime,
        liveHours: List<Int?>,
        liveDay: LocalDate?,
        stored: List<HourRow>,
        slots: List<HeartRateSlot>,
        nights: List<NightRow>,
        reminders: List<java.time.LocalTime> = emptyList(),
    ): DayTimeline? {
        val steps = TodayHours.overlay(if (liveDay == day) liveHours else emptyList(), stored, day, now)
        val storedHr = stored.filter { it.date == day.toString() }.associate { it.hour to it.hr }
        val storedKcal = stored.filter { it.date == day.toString() }.associate { it.hour to it.kcal }
        val heart = HourlyHeart.hours(slots, day, now)
        val end = when {
            day.isBefore(now.toLocalDate()) -> DAY_MIN
            day == now.toLocalDate() -> now.hour * 60 + now.minute
            else -> 0
        }
        val sleep = sleep(day, nights, end)
        val hours = List(24) { h ->
            // The values the watch trusts ([io.github.excusemi.pulsesquared.history.HourlyHeart]); an hour with none of those shows the others, dimmed.
            val r = heart[h]
            val hr = r?.avg ?: storedHr[h]?.takeIf { h * 60 < end }
            DayHour(
                h, steps = steps.getOrNull(h), hr = hr, hrLow = r?.low ?: hr, hrHigh = r?.high ?: hr,
                sleepMin = sleep.sumOf { (minOf(it.endMin, h * 60 + 60) - maxOf(it.startMin, h * 60)).coerceAtLeast(0) },
                hrDim = r?.dim ?: false, kcal = storedKcal[h]?.takeIf { h * 60 < end },
            )
        }
        val marks = reminders.map { it.hour * 60 + it.minute }.filter { it <= end }.distinct().sorted()
        val steadyLow = HourlyHeart.steadyLowest(slots.filter { it.time.toLocalDate() == day && !it.time.isAfter(now) })?.let { it.time.hour to it.bpm }
        val t = DayTimeline(hours, sleep, end.takeIf { day == now.toLocalDate() }, marks, steadyLow)
        return t.takeIf { it.hasSteps || it.hasHeart || sleep.isNotEmpty() }
    }

    /**
     * The stretches asleep (any stage but awake) of the nights dated the day before to the day after, cut to [day] and
     * to minute [end]; a night without a readable timeline counts from falling asleep to waking up. Touching stretches join.
     */
    fun sleep(day: LocalDate, nights: List<NightRow>, end: Int = DAY_MIN): List<SleepSpan> {
        val from = day.atStartOfDay()
        val near = (-1L..1L).map { day.plusDays(it).toString() }.toSet()
        fun min(t: LocalDateTime) = Duration.between(from, t).toMinutes().coerceIn(0L, end.toLong()).toInt()
        // Placed by wall clock (the hours of the axis), as long as the time that passed (a clock change repeats or skips an hour).
        val raw = nights.filter { it.date in near }.flatMap { n ->
            val st = SleepTimeline.night(SleepTimeline.anchored(n))
            if (st.isNotEmpty()) st.filter { it.stage != "awake" }.map { it.start to it.seconds / 60 }
            else listOfNotNull(window(n))
        }.map { (a, minutes) ->
            val from0 = Duration.between(from, a).toMinutes()
            SleepSpan(min(a), (from0 + minutes).coerceIn(0L, end.toLong()).toInt())
        }.filter { it.endMin > it.startMin }.sortedBy { it.startMin }
        return raw.fold(mutableListOf()) { acc, s ->
            val last = acc.lastOrNull()
            if (last != null && s.startMin <= last.endMin) acc[acc.lastIndex] = last.copy(endMin = maxOf(last.endMin, s.endMin)) else acc += s
            acc
        }
    }

    /** Falling asleep and the minutes to waking up, counted as time passed ([NightRow.inBedMinutes]). */
    private fun window(n: NightRow): Pair<LocalDateTime, Long>? {
        val a = n.fellAsleep?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() } ?: return null
        val minutes = n.inBedMinutes()?.takeIf { it > 0 } ?: return null
        return a to minutes.toLong()
    }

    /**
     * The top of the steps axis: the smallest 1, 2, 2.5 or 5 times a power of ten (at least 100) that holds [max], so its
     * half is a round number too.
     */
    fun stepsTop(max: Int): Int {
        var p = 100
        while (true) {
            for (m in listOf(1.0, 2.0, 2.5, 5.0)) {
                val v = (p * m).toInt()
                if (v >= max) return v
            }
            p *= 10
        }
    }

    /** The heart rate axis as (low, high), both multiples of 10 and high - low a multiple of 20 (a round middle line). */
    fun hrRange(low: Int, high: Int): Pair<Int, Int> {
        val lo = ((low - 5).coerceAtLeast(0) / 10) * 10
        var hi = ((high + 5 + 9) / 10) * 10
        if ((hi - lo) % 20 != 0) hi += 10
        return lo to maxOf(hi, lo + 20)
    }
}
