package io.github.excusemi.pulsesquared.battery

import java.time.LocalDate
import io.github.excusemi.pulsesquared.i18n.DateText
import java.util.Locale

/** How a watch that light keeps charged is doing. */
enum class SolarStatus {
    /** "Kept charged by light". */
    STEADY,
    /** The level went down over the last one to two weeks: "Lower than usual: give it some light". */
    TRENDING_DOWN,
    /** At or below the watch's own LOW mark. */
    LOW,
}

/**
 * The battery of a watch that light keeps charged (solar, or solar and a cable): its level moves with light, not with
 * use, so there is no drain and no days left, only how the level stands against the last two weeks. Android-free.
 */
object SolarBattery {
    /** The days looked at for a trend. */
    const val TREND_DAYS = 14
    /** Readings spanning fewer days than this say nothing about a trend: steady. */
    const val MIN_SPAN_DAYS = 7
    /** Points the level must have come down, now and on average lately, from the first days of the window. */
    const val DROP = 10

    /** The LOW mark: the watch's own ([io.github.excusemi.pulsesquared.catalog.FamilyBattery.low]), else the app's amber step. */
    fun lowMark(watchLow: Int?): Int = watchLow ?: BatteryLevel.LOW_AT

    /**
     * Whether an H5600 (light and a cable) is kept charged by light, as far as its steps tell; when in doubt it is not.
     * Over the last [MIN_SPAN_DAYS] days: read for that long, never High (light alone does not get it there), not lower
     * now than at their start, its last change no fall, and no cable: a rise of two steps between two readings or
     * within a day.
     */
    fun keptByLight(readings: List<BatteryReading>, nowMs: Long): Boolean {
        val valid = readings.filter { it.percent in 1..100 && it.atMs <= nowMs }.sortedBy { it.atMs }.map { it.atMs to BatteryScale.step(it.percent) }
        val from = nowMs - MIN_SPAN_DAYS * BatteryHistoryStore.DAY_MS
        val start = valid.indexOfLast { it.first <= from }
        if (start < 0) return false
        val week = valid.drop(start)
        val last = week.last().second
        if (week.any { it.second == BatteryScale.HIGH } || last < week.first().second) return false
        if (week.lastOrNull { it.second != last }?.let { it.second > last } == true) return false
        return week.indices.none { i ->
            (i + 1..week.lastIndex).any { j ->
                week[j].second - week[i].second >= 2 && (j == i + 1 || week[j].first - week[i].first <= BatteryHistoryStore.DAY_MS)
            }
        }
    }

    /**
     * [SolarStatus.LOW] at or below [lowMark]. [SolarStatus.TRENDING_DOWN] when the readings of the last [TREND_DAYS]
     * days span at least [MIN_SPAN_DAYS] days, and both the last reading and the average of the last third of that
     * span are [DROP] points or more under the average of its first third (a watch that reports coarse steps and swings
     * one step with the light each day stays steady). Else [SolarStatus.STEADY]. Null without a reading.
     */
    fun status(readings: List<BatteryReading>, nowMs: Long, lowMark: Int): SolarStatus? {
        val valid = readings.filter { it.percent in 1..100 && it.atMs <= nowMs }.sortedBy { it.atMs }
        val last = valid.lastOrNull() ?: return null
        if (last.percent <= lowMark) return SolarStatus.LOW
        val recent = valid.filter { it.atMs >= nowMs - TREND_DAYS * BatteryHistoryStore.DAY_MS }
        val first = recent.firstOrNull() ?: return SolarStatus.STEADY
        val span = nowMs - first.atMs
        if (span < MIN_SPAN_DAYS * BatteryHistoryStore.DAY_MS) return SolarStatus.STEADY
        val early = recent.filter { it.atMs <= first.atMs + span / 3 }.map { it.percent }.average()
        val late = recent.filter { it.atMs >= nowMs - span / 3 }.map { it.percent }.ifEmpty { listOf(last.percent) }.average()
        return if (early - last.percent >= DROP && early - late >= DROP) SolarStatus.TRENDING_DOWN else SolarStatus.STEADY
    }
}

/**
 * The level over time of a solar watch: one value a day over the last [n] days up to [today] (the day's last reading,
 * held over days without one, none before the first) and the [labels]. With [steps] (the H5600 family) each value is
 * the watch's own step 1..6 ([BatteryScale.step]), not a percent.
 */
data class BatteryLevelChart(val level: List<Float?>, val labels: List<String?>) {
    companion object {
        fun of(days: List<BatteryDay>, today: LocalDate, n: Int, locale: Locale, steps: Boolean = false): BatteryLevelChart? {
            val by = days.associateBy { it.date }
            val from = today.minusDays(n - 1L)
            var held = days.filter { it.last != null && LocalDate.parse(it.date).isBefore(from) }.maxByOrNull { it.date }?.last
                ?.let { (if (steps) BatteryScale.step(it) else it).toFloat() }
            val level = List(n) { i ->
                by[from.plusDays(i.toLong()).toString()]?.last?.let { held = (if (steps) BatteryScale.step(it) else it).toFloat() }
                held
            }
            if (level.count { it != null } < 2 || days.none { d -> d.last != null && !LocalDate.parse(d.date).isBefore(from) }) return null
            val format = DateText.pattern(locale, DateText.DAY_MONTH)
            val every = when { n <= 30 -> 7; n <= 90 -> 30; else -> 91 }
            val labels = List(n) { i -> if ((n - 1 - i) % every == 0) from.plusDays(i.toLong()).format(format).trimEnd('.') else null }
            return BatteryLevelChart(level, labels)
        }
    }
}
