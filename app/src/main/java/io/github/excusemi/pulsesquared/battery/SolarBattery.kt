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

    /** A cable charge: the level rose [CABLE_RISE] points or more in a day to [CABLE_FULL] % or more. */
    const val CABLE_RISE = 25
    const val CABLE_FULL = 90

    /**
     * The days the watch was charged by cable, from the daily summaries: a day that counts as charged, reached
     * [CABLE_FULL] % and rose [CABLE_RISE] points or more from the lower of its own lowest reading and the day before's
     * last. Light lifts a solar watch a few points over hours; a cable lifts it tens of points in an hour or two.
     */
    fun cableCharges(days: List<BatteryDay>): List<LocalDate> {
        val sorted = days.sortedBy { it.date }
        return sorted.mapIndexedNotNull { i, d ->
            val max = d.max ?: return@mapIndexedNotNull null
            val before = sorted.subList(0, i).lastOrNull { it.last != null }?.last
            val from = listOfNotNull(d.min, before).minOrNull() ?: return@mapIndexedNotNull null
            LocalDate.parse(d.date).takeIf { d.charged && max >= CABLE_FULL && max - from >= CABLE_RISE }
        }
    }
}

/**
 * The level over time of a solar watch: one value a day over the last [n] days up to [today] (the day's last reading,
 * held over days without one, none before the first), the [labels], and the days charged by cable ([cable]: index and the day's highest level).
 */
data class BatteryLevelChart(val level: List<Float?>, val labels: List<String?>, val cable: List<Pair<Int, Float>>) {
    companion object {
        fun of(days: List<BatteryDay>, today: LocalDate, n: Int, locale: Locale, withCable: Boolean): BatteryLevelChart? {
            val by = days.associateBy { it.date }
            val from = today.minusDays(n - 1L)
            var held = days.filter { it.last != null && LocalDate.parse(it.date).isBefore(from) }.maxByOrNull { it.date }?.last?.toFloat()
            val level = List(n) { i ->
                by[from.plusDays(i.toLong()).toString()]?.last?.let { held = it.toFloat() }
                held
            }
            if (level.count { it != null } < 2 || days.none { d -> d.last != null && !LocalDate.parse(d.date).isBefore(from) }) return null
            val format = DateText.pattern(locale, DateText.DAY_MONTH)
            val every = when { n <= 30 -> 7; n <= 90 -> 30; else -> 91 }
            val labels = List(n) { i -> if ((n - 1 - i) % every == 0) from.plusDays(i.toLong()).format(format).trimEnd('.') else null }
            val cable = if (!withCable) emptyList() else SolarBattery.cableCharges(days)
                .map { java.time.temporal.ChronoUnit.DAYS.between(from, it).toInt() to (by[it.toString()]?.max ?: 100).toFloat() }
                .filter { it.first in 0 until n }
            return BatteryLevelChart(level, labels, cable)
        }
    }
}
