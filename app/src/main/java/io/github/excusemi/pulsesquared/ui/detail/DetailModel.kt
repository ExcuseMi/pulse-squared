package io.github.excusemi.pulsesquared.ui.detail

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.graphics.Color
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.NightEvening
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.theme.Sw
import java.text.NumberFormat
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The units a value is shown in: energy in kJ ([kj]) or kcal, distance in miles ([miles]) or km. */
data class DisplayUnits(val kj: Boolean = false, val miles: Boolean = false, /** The hour unit of the app's language ("h", "u" in Dutch). */ val hours: String = "h")

/**
 * A measure with a detail screen: the charts of Today's trends and of Sleep's nights. [nightly]: one value per night
 * (on its evening), else per day. [lines]: drawn as a line, else as bars.
 */
enum class Measure(@StringRes val title: Int, @StringRes val unit: Int, val nightly: Boolean = false, val lines: Boolean = false) {
    STEPS(R.string.today_steps_per_day, R.string.today_unit_steps),
    HEART(R.string.today_resting_and_highest_hr, R.string.detail_unit_bpm, lines = true),
    CARDIO(R.string.stats_load_chart, R.string.stats_load_unit, lines = true),
    ACTIVITY(R.string.today_day_per_day, R.string.detail_unit_min),
    SLEEP(R.string.sleep_hours_asleep, R.string.sleep_unit_hours, nightly = true),
    ENERGY(R.string.trend_energy_per_day, R.string.trend_unit_kcal),
    DISTANCE(R.string.trend_distance_per_day, R.string.trend_unit_km),
    SLEEP_SCORE(R.string.trend_sleep_score_per_night, R.string.trend_unit_score, nightly = true),
    NIGHT_HEART(R.string.trend_night_heart, R.string.detail_unit_bpm, nightly = true, lines = true),
    NIGHT_BREATHING(R.string.trend_night_breathing, R.string.trend_unit_breaths, nightly = true, lines = true),
    NIGHT_CHARGE(R.string.trend_night_charge, R.string.trend_unit_charge, nightly = true, lines = true);

    /** A counter of the day that runs until midnight: its average leaves today out, as the stats do ([io.github.excusemi.pulsesquared.history.Trends.days]). */
    val counter: Boolean get() = this == STEPS || this == ACTIVITY || this == ENERGY || this == DISTANCE

    @Composable
    fun color(): Color = when (this) {
        STEPS, ACTIVITY, ENERGY, DISTANCE -> Sw.colors.steps
        HEART, CARDIO, NIGHT_HEART -> Sw.colors.heart
        SLEEP, SLEEP_SCORE, NIGHT_BREATHING, NIGHT_CHARGE -> Sw.colors.sleep
    }

    /** The unit over the chart's axis: energy and distance in the units the person picked. */
    fun axisUnit(text: String, u: DisplayUnits): String = when (this) {
        ENERGY -> io.github.excusemi.pulsesquared.utils.Energy.unit(u.kj)
        DISTANCE -> io.github.excusemi.pulsesquared.utils.Distance.unit(u.miles)
        else -> text
    }

    /** A value of this measure as the list and the average write it ([v] already in the units of [u]). */
    fun text(v: Float, locale: Locale, u: DisplayUnits = DisplayUnits()): String = when (this) {
        STEPS -> NumberFormat.getIntegerInstance(locale).format(Math.round(v))
        HEART, NIGHT_HEART -> "${Math.round(v)} bpm"
        CARDIO -> String.format(locale, "%.1f", v)
        ACTIVITY -> "${Math.round(v)} min"
        SLEEP -> String.format(locale, "%.1f %s", v, u.hours)
        ENERGY -> NumberFormat.getIntegerInstance(locale).format(Math.round(v)) + " " + io.github.excusemi.pulsesquared.utils.Energy.unit(u.kj)
        DISTANCE -> String.format(locale, "%.2f %s", v, io.github.excusemi.pulsesquared.utils.Distance.unit(u.miles))
        SLEEP_SCORE -> "${Math.round(v)}"
        NIGHT_BREATHING -> String.format(locale, "%.1f /min", v)
        NIGHT_CHARGE -> (if (v > 0f) "+" else "") + String.format(locale, "%.1f", v)
    }

    companion object {
        fun of(name: String?): Measure? = entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }
}

/** The lengths a detail period can have; [CUSTOM] is from and to dates the person picked. */
enum class DetailRange(val days: Int, @StringRes val label: Int) {
    WEEK(7, R.string.today_range_week),
    MONTH(30, R.string.today_range_month),
    QUARTER(91, R.string.detail_range_quarter),
    YEAR(365, R.string.detail_range_year),
    CUSTOM(0, R.string.detail_range_custom),
}

/** A period of a detail screen, [from] to [to] with both days in. */
data class DetailPeriod(val range: DetailRange, val from: LocalDate, val to: LocalDate) {
    val days: Int get() = (ChronoUnit.DAYS.between(from, to) + 1).toInt().coerceAtLeast(1)

    /** One period back ([dir] -1) or forward (+1), as long as this one. */
    fun step(dir: Int): DetailPeriod = copy(from = from.plusDays(dir.toLong() * days), to = to.plusDays(dir.toLong() * days))

    companion object {
        /** The period of [range] that ends on [end]. */
        fun of(range: DetailRange, end: LocalDate): DetailPeriod = DetailPeriod(range, end.minusDays(range.days - 1L), end)

        /** The month a detail opens with: the last one, or the one that ends on [day] when that is before it. */
        fun with(day: LocalDate?, today: LocalDate): DetailPeriod = of(DetailRange.MONTH, today).let { if (day == null || day >= it.from) it else of(DetailRange.MONTH, day) }

        fun custom(a: LocalDate, b: LocalDate): DetailPeriod = DetailPeriod(DetailRange.CUSTOM, minOf(a, b), maxOf(a, b))

        val Saver = listSaver<DetailPeriod, String>(
            save = { listOf(it.range.name, it.from.toString(), it.to.toString()) },
            restore = { DetailPeriod(DetailRange.valueOf(it[0]), LocalDate.parse(it[1]), LocalDate.parse(it[2])) },
        )
    }
}

/** One day of a detail: its date and value (null: nothing stored). */
data class DetailValue(val date: LocalDate, val value: Float?)

/** The values of a detail screen. Pure. */
object DetailModel {
    /** A picked custom period: both ends at today at the latest, so it never runs into the future. Pure. */
    fun picked(a: LocalDate, b: LocalDate, today: LocalDate): DetailPeriod = DetailPeriod.custom(minOf(a, today), minOf(b, today))

    /** Each day of [p] with the value of [m] in the units of [u]; a night counts on its evening. */
    fun values(m: Measure, days: List<DayRow>, nights: List<NightRow>, p: DetailPeriod, u: DisplayUnits = DisplayUnits()): List<DetailValue> =
        if (m.nightly) {
            val byEvening = NightEvening.byEvening(nights)
            dates(p).map { d -> DetailValue(d, byEvening[d]?.let { night(m, it) }) }
        } else series(if (m == Measure.HEART) io.github.excusemi.pulsesquared.history.RestHr.cleaned(days) else days, p) { pick(m, it, u) }.let { v -> dates(p).zip(v) { d, x -> DetailValue(d, x) } }

    /** The value of a per-day measure on [d], in the units of [u]; null when the watch sent none. */
    fun pick(m: Measure, d: DayRow, u: DisplayUnits = DisplayUnits()): Float? = when (m) {
        Measure.STEPS -> d.steps?.toFloat()
        Measure.HEART -> d.hrRest?.toFloat()
        Measure.CARDIO -> d.cardioRatio?.takeIf { it.isFinite() }
        Measure.ACTIVITY -> d.activeMin?.takeIf { it > 0 }?.toFloat()
        Measure.ENERGY -> d.kcal?.takeIf { it > 0 }?.let { io.github.excusemi.pulsesquared.utils.Energy.value(it.toDouble(), u.kj).toFloat() }
        Measure.DISTANCE -> d.distanceM?.takeIf { it > 0 }?.let { io.github.excusemi.pulsesquared.utils.Distance.value(it / 1000.0, u.miles).toFloat() }
        else -> null
    }

    /** The value of a per-night measure for [n]; null when the watch sent none (or one out of range). */
    fun night(m: Measure, n: NightRow): Float? = when (m) {
        Measure.SLEEP -> n.totalMin?.takeIf { it > 0 }?.let { it / 60f }
        Measure.SLEEP_SCORE -> n.score?.takeIf { it in 1..100 }?.toFloat()
        Measure.NIGHT_HEART -> n.hr?.takeIf { it in 25..200 }?.toFloat()
        Measure.NIGHT_BREATHING -> n.breathing?.takeIf { it.isFinite() && it > 0f && it < 60f }
        // As the recovery card has it: -10 to +10, cut to one decimal.
        Measure.NIGHT_CHARGE -> io.github.excusemi.pulsesquared.ui.sleep.RecoveryModel.of(n)?.charge
        else -> null
    }

    fun dates(p: DetailPeriod): List<LocalDate> = (0 until p.days).map { p.from.plusDays(it.toLong()) }

    fun series(days: List<DayRow>, p: DetailPeriod, pick: (DayRow) -> Float?): List<Float?> {
        val by = days.associateBy { it.date }
        return dates(p).map { d -> by[d.toString()]?.let(pick) }
    }

    /** The mean of the days with a value; null without one. */
    fun average(v: List<DetailValue>): Float? = v.mapNotNull { it.value }.takeIf { it.isNotEmpty() }?.average()?.toFloat()

    /**
     * The period's average as its Trends card has it: for a day counter ([Measure.counter]) of a period that reaches
     * [today], without today (its counter is still running, [averagedPeriod]); else of the period's days. Null when
     * that leaves no day.
     */
    fun average(m: Measure, days: List<DayRow>, nights: List<NightRow>, p: DetailPeriod, today: LocalDate, u: DisplayUnits = DisplayUnits()): Float? =
        averagedPeriod(m, p, today)?.let { average(values(m, days, nights, it, u)) }

    /**
     * The days [average] is of: [p]; for a day counter reaching [today], a preset range (week, month, ...) as many full
     * days before today ([fullDays]), a custom range its own days before today. Null when that leaves no day.
     */
    fun averagedPeriod(m: Measure, p: DetailPeriod, today: LocalDate): DetailPeriod? = when {
        !m.counter || p.to.isBefore(today) -> p
        p.range != DetailRange.CUSTOM -> fullDays(p.days, today)
        p.from.isBefore(today) -> p.copy(to = today.minusDays(1))
        else -> null
    }

    /** The [n] full days before [today]. */
    fun fullDays(n: Int, today: LocalDate): DetailPeriod = DetailPeriod(DetailRange.CUSTOM, today.minusDays(n.toLong()), today.minusDays(1))

    /** The oldest day the store has for [m]; null when it has none. */
    fun oldest(m: Measure, days: List<DayRow>, nights: List<NightRow>): LocalDate? = when {
        m.nightly -> nights.filter { night(m, it) != null }.mapNotNull { NightEvening.of(it) }.minOrNull()
        else -> days.filter { pick(m, it) != null }.mapNotNull { runCatching { LocalDate.parse(it.date) }.getOrNull() }.minOrNull()
    }

    /** A date label every so many days, so a long period keeps about six. */
    fun labelEvery(n: Int): Int = when {
        n <= 7 -> 1
        n <= 31 -> 5
        else -> (n / 6).coerceAtLeast(5)
    }
}
