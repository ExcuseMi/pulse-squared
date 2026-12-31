package io.github.excusemi.pulsesquared.battery

import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Random
import kotlin.math.ceil
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The averages against the real use of made-up watches over 60 days, read every hour by day: any use, charged fully or not,
 * with days without readings, levels held by small charges, and days hardly worn.
 */
class BatterySimulationTest {
    private val zone = ZoneOffset.UTC
    private val start = LocalDate.of(2026, 1, 1)
    private val t0 = start.atStartOfDay(zone).toInstant().toEpochMilli()
    private val hour = 3_600_000L
    private val days = 60

    private class Tally(var all: Int = 0, var shown: Int = 0, var low: Int = 0, var high: Int = 0, var min: Double = 1.0, var max: Double = 1.0, var minAt: String = "", var maxAt: String = "")

    private fun watch(rnd: Random, kind: String): Triple<BatteryDays, DoubleArray, String> {
        fun <T> pick(vararg v: T) = v[rnd.nextInt(v.size)]
        fun between(a: Double, b: Double) = a + rnd.nextDouble() * (b - a)
        val use = pick(1.0, 1.5, 2.0, 3.0, 4.0, 6.0, 8.0, 12.0, 16.0)
        val every = pick(1, 2, 3, 5, 7, 10, 14, 30)
        val top = pick(100.0, 100.0, 100.0, 85.0, 70.0)
        val noise = pick(0.0, 0.3)
        val whole = rnd.nextBoolean()
        fun step(l: Double) = (if (whole) ceil(l / 100 * 6).toInt() else Math.round(l / 100 * 6).toInt()).coerceIn(1, 6)
        val used = DoubleArray(days * 24)
        var s = BatteryDays(steps = true)
        var level = between(40.0, 100.0)
        var next = between(0.0, every.toDouble())
        var factor = 1.0
        var gap = 0; var idle = 0; var held = 0; var hold = 0.0
        for (i in used.indices) {
            val h = i % 24
            if (h == 0) {
                factor = 1 + between(-noise, noise)
                if (kind in setOf("gaps", "gaps and held") && gap <= 0 && rnd.nextDouble() < 0.06) gap = pick(2, 3, 7) * 24
                if (kind in setOf("held", "gaps and held") && held <= 0 && rnd.nextDouble() < 0.05) { held = pick(5, 10, 15) * 24; hold = level }
                if (kind == "hardly worn" && idle <= 0 && rnd.nextDouble() < 0.04) idle = pick(5, 10) * 24
            }
            used[i] = use / 24 * factor * (if (idle > 0) 0.15 else 1.0)
            level = maxOf(1.0, level - used[i])
            var charged = false
            if (held > 0 && h == 14 && level < hold) { level = hold; charged = true }
            if ((i / 24.0 >= next || level < 18) && h in 9..21) { if (level < top) { level = top; charged = true }; next = i / 24.0 + every * between(0.7, 1.3) }
            gap--; idle--; held--
            if (gap > 0 || h !in 9..21) continue
            // The watch says CHG only when it is read on the cable.
            if (charged && rnd.nextDouble() < 0.5) s = BatteryRollup.charging(s, t0 + i * hour - hour / 2, zone)
            s = BatteryRollup.step(s, BatteryReading(t0 + i * hour, BatteryScale.percent(step(level))), zone).days
        }
        return Triple(s, used, "$use% a day, charged to ${top.toInt()} every $every days")
    }

    @Test fun shownAveragesAreCloseToTheRealUse() {
        val rnd = Random(520)
        val today = start.plusDays(days - 1L)
        for (kind in listOf("plain", "gaps", "held", "gaps and held", "hardly worn")) {
            val sum = Tally()
            repeat(800) {
                val (s, used, name) = watch(rnd, kind)
                val shown = BatteryRollup.shown(s, zone)
                for (n in listOf(7, 30, 60)) {
                    sum.all++
                    val real = used.takeLast(n * 24).sum() / n
                    val said = BatteryRollup.perDay(shown, today.minusDays(n - 1L), today) ?: continue
                    sum.shown++
                    val q = said / real
                    val text = "%s, %d days: said %.1f, real %.1f".format(java.util.Locale.ROOT, name, n, said, real)
                    if (q < 0.85) sum.low++
                    if (q > 1.15) sum.high++
                    if (q < sum.min) { sum.min = q; sum.minAt = text }
                    if (q > sum.max) { sum.max = q; sum.maxAt = text }
                }
            }
            println("SIM $kind: shown ${sum.shown} of ${sum.all}, over 15% low ${sum.low}, high ${sum.high}; lowest ${sum.minAt}; highest ${sum.maxAt}")
            assertTrue("$kind: something to say", sum.shown > sum.all / 10)
            // Use that changes a lot from week to week is hard to tell from steps.
            val allowed = if (kind == "hardly worn") 0.30 else 0.05
            assertTrue("$kind: ${sum.low} low and ${sum.high} high of ${sum.shown}", sum.low + sum.high <= allowed * sum.shown)
        }
    }
}
