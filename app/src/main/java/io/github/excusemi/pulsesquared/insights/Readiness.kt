package io.github.excusemi.pulsesquared.insights

import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.NightRow
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.roundToInt

/** What pulls a readiness score down besides the time asleep and the resting heart rate, for its one-line why. */
enum class Drag { AWAKE, STAGES, SLEEP_SCORE, HEAVY_DAY }

/** Where the resting heart rate of a readiness comes from: the night's heart rate, else the watch's resting value of the day. */
enum class HrSource { NIGHT, DAY }

/** This morning's readiness, or why there is none. */
sealed interface ReadinessResult {
    /** No night for this morning is stored (not read yet, or only a nap). */
    data object NoNight : ReadinessResult

    /** Too few earlier nights to know what is usual: [nights] of [needed]. */
    data class NotEnough(val asleepMin: Int, val nights: Int, val needed: Int) : ReadinessResult

    /**
     * [score] 0 to 100. [usualMin] the person's own usual time asleep (the median, the score keeps it within 6 to 9 h); [hrDelta] this morning's resting heart
     * rate minus its baseline (null: no heart rate, or too few days for a baseline). [drag] the biggest other reason
     * for a lower score, null when nothing else stands out. [phoneSleep]: the watch kept no night, the time asleep is the
     * phone's ([PhoneNight]).
     */
    data class Score(
        val score: Int,
        val asleepMin: Int,
        val usualMin: Int,
        val hrDelta: Int? = null,
        val hrSource: HrSource? = null,
        val awakeMin: Int? = null,
        val drag: Drag? = null,
        val phoneSleep: Boolean = false,
    ) : ReadinessResult
}

/**
 * Morning readiness from last night and the 14 days before. Pure. Five parts, each 0 to 100, weighted; a part without
 * data is left out and the others share its weight:
 * - time asleep against the usual (the median of the earlier nights, kept within 6 to 9 h): 100 at or above it,
 *   minus 2 points for each 1 % short (75 % of usual is 50);
 * - resting heart rate against its 14-day mean: 100 up to 1 bpm above it, minus 10 per bpm more;
 * - deep + REM share of the time asleep: 100 at 40 % or more, in proportion below;
 * - the watch's own sleep score as it is;
 * - minutes awake in the night: 100 up to 15 min, 0 at 75 min.
 * The day before: a cardio load ratio (the watch's) above 1.3 takes off up to 10 points.
 * Without the watch's night of this morning the phone's ([phone], [PhoneNight]) stands in: its time asleep only, so
 * the score is the time asleep and the day's resting heart rate.
 */
object Readiness {
    const val WINDOW_DAYS = 14
    const val MIN_NIGHTS = 5
    const val MIN_HR_DAYS = 5
    const val W_SLEEP = 35
    const val W_HR = 25
    const val W_STAGES = 15
    const val W_SCORE = 15
    const val W_AWAKE = 10
    const val USUAL_MIN_FLOOR = 6 * 60
    const val USUAL_MIN_CEIL = 9 * 60
    const val STAGE_SHARE_FULL = 0.40
    const val AWAKE_OK = 15
    const val AWAKE_ZERO = 75
    const val LOAD_HIGH = 1.3f
    const val LOAD_MAX_PENALTY = 10
    /** A part below this, and below its usual, is worth naming in the why line. */
    const val DRAG_BELOW = 60

    fun compute(nights: List<NightRow>, days: List<DayRow>, today: LocalDate, phone: PhoneNight? = null): ReadinessResult {
        val main = mainNights(nights)
        val night = main[today] ?: phone?.let {
            NightRow(today.minusDays(1).toString(), fellAsleep = it.from.toString(), wokeUp = it.until.toString(), totalMin = it.minutes)
        } ?: return ReadinessResult.NoNight
        val fromPhone = main[today] == null
        val asleep = night.totalMin!!
        val prior = (1..WINDOW_DAYS).mapNotNull { main[today.minusDays(it.toLong())] }
        if (prior.size < MIN_NIGHTS) return ReadinessResult.NotEnough(asleep, prior.size, MIN_NIGHTS)

        // The score measures against the median kept within 6 to 9 h; the why line says the person's own median.
        val ownUsual = median(prior.map { it.totalMin!! })
        val usual = ownUsual.coerceIn(USUAL_MIN_FLOOR, USUAL_MIN_CEIL)
        val parts = mutableListOf<Pair<Int, Int>>()
        parts += W_SLEEP to sleepPart(asleep, usual)

        val hr = restingHr(night, prior, days, today)
        hr?.let { parts += W_HR to hrPart(it.first) }

        val stages = stagesPart(night)
        stages?.let { parts += W_STAGES to it }
        val watchScore = night.score?.coerceIn(0, 100)
        watchScore?.let { parts += W_SCORE to it }
        val awake = night.awakeMin?.let(::awakePart)
        awake?.let { parts += W_AWAKE to it }

        val penalty = loadPenalty(days.firstOrNull { it.date == today.minusDays(1).toString() }?.cardioRatio)
        val score = (parts.sumOf { it.first * it.second }.toDouble() / parts.sumOf { it.first } - penalty).roundToInt().coerceIn(0, 100)

        // A part is named only when it is low and also below its usual: the median of the earlier nights' same part.
        fun usualOf(d: Drag): Int? = prior.mapNotNull { p ->
            when (d) {
                Drag.AWAKE -> p.awakeMin?.let(::awakePart)
                Drag.STAGES -> stagesPart(p)
                Drag.SLEEP_SCORE -> p.score?.coerceIn(0, 100)
                Drag.HEAVY_DAY -> null
            }
        }.takeIf { it.isNotEmpty() }?.let(::median)
        val drag = listOfNotNull(awake?.let { Drag.AWAKE to it }, stages?.let { Drag.STAGES to it }, watchScore?.let { Drag.SLEEP_SCORE to it })
            .filter { (d, v) -> v < DRAG_BELOW && usualOf(d).let { u -> u == null || v < u } }.minByOrNull { it.second }?.first
            ?: Drag.HEAVY_DAY.takeIf { penalty > 0 }
        return ReadinessResult.Score(score, asleep, ownUsual, hr?.first, hr?.second, night.awakeMin, drag, fromPhone)
    }

    fun sleepPart(asleepMin: Int, usualMin: Int): Int {
        val r = asleepMin.toDouble() / usualMin
        return if (r >= 1) 100 else ((1 - (1 - r) * 2) * 100).roundToInt().coerceAtLeast(0)
    }

    fun hrPart(delta: Int): Int = if (delta <= 1) 100 else (100 - (delta - 1) * 10).coerceAtLeast(0)

    fun stagesPart(n: NightRow): Int? {
        val deep = n.deepMin ?: return null
        val rem = n.remMin ?: return null
        val asleep = n.totalMin?.takeIf { it > 0 } ?: return null
        return ((deep + rem).toDouble() / asleep / STAGE_SHARE_FULL * 100).roundToInt().coerceIn(0, 100)
    }

    fun awakePart(awakeMin: Int): Int =
        if (awakeMin <= AWAKE_OK) 100 else (100 - (awakeMin - AWAKE_OK) * 100 / (AWAKE_ZERO - AWAKE_OK)).coerceAtLeast(0)

    fun loadPenalty(ratio: Float?): Int =
        if (ratio == null || ratio <= LOAD_HIGH) 0 else ((ratio - LOAD_HIGH) * 25).roundToInt().coerceIn(1, LOAD_MAX_PENALTY)

    /**
     * This morning's resting heart rate minus its baseline, and where it came from: the night's heart rate against the
     * earlier nights', else the day's resting value (today's, else yesterday's) against the days before it. Null when
     * neither has [MIN_HR_DAYS] earlier values.
     */
    fun restingHr(night: NightRow, prior: List<NightRow>, days: List<DayRow>, today: LocalDate): Pair<Int, HrSource>? {
        val nightBase = prior.mapNotNull { it.hr?.takeIf { hr -> hr > 0 } }
        if (night.hr != null && night.hr > 0 && nightBase.size >= MIN_HR_DAYS) return (night.hr - nightBase.average().roundToInt()) to HrSource.NIGHT
        val byDate = io.github.excusemi.pulsesquared.history.RestHr.cleaned(days).associateBy { it.date }
        val day = listOf(today, today.minusDays(1)).firstOrNull { (byDate[it.toString()]?.hrRest ?: 0) > 0 } ?: return null
        val base = (1..WINDOW_DAYS).mapNotNull { byDate[day.minusDays(it.toLong()).toString()]?.hrRest?.takeIf { hr -> hr > 0 } }
        if (base.size < MIN_HR_DAYS) return null
        return (byDate[day.toString()]!!.hrRest!! - base.average().roundToInt()) to HrSource.DAY
    }

    /** The main sleep of each morning: nights with a time asleep, naps left out, the longest when a morning has two. */
    fun mainNights(nights: List<NightRow>): Map<LocalDate, NightRow> =
        nights.filter { (it.totalMin ?: 0) > 0 && !isNap(it) }
            .mapNotNull { n -> morningOf(n)?.let { it to n } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, list) -> list.maxBy { it.totalMin!! } }

    /** The morning a night ends on: the day it woke up, else its stored date. */
    fun morningOf(n: NightRow): LocalDate? =
        time(n.wokeUp)?.toLocalDate() ?: runCatching { LocalDate.parse(n.date) }.getOrNull()

    /** Asleep between 10:00 and 18:00 for less than 4 h: a nap, not a night. */
    fun isNap(n: NightRow): Boolean {
        val start = time(n.fellAsleep) ?: return false
        return start.hour in 10..17 && (n.totalMin ?: 0) < 4 * 60
    }

    fun time(iso: String?): LocalDateTime? = iso?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }

    fun median(values: List<Int>): Int {
        val s = values.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else ((s[s.size / 2 - 1] + s[s.size / 2]) / 2.0).roundToInt()
    }
}
