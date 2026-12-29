package io.github.excusemi.pulsesquared.battery

import android.content.res.Resources
import io.github.excusemi.pulsesquared.R

/**
 * The H5600 family's own battery scale: a step 0..6 (CHG, LOW, 1 to 4 bars, HIGH; the watch sends 1..7), kept as 0..100
 * percent ([io.github.excusemi.pulsesquared.watchvalues.WatchDecoders.Condition.batteryPercent]). A person reads the
 * step as the watch shows it, never the percent.
 */
object BatteryScale {
    private val MODELS = setOf("DW-H5600", "GBX-H5600", "GM-H5600", "DW-GH5600")
    const val HIGH = 6
    const val LOW = 1

    /** A watch of the H5600 family by its Bluetooth name ("CASIO GBX-H5600"). */
    fun isH5600(watchName: String?): Boolean =
        !watchName.isNullOrBlank() && WatchCharging.modelOf(watchName).uppercase() in MODELS

    /** The percent kept for a step 0..6. */
    fun percent(step: Int): Int = Math.round(step * 100f / HIGH)

    /** The step 0..6 of a kept percent. */
    fun step(percent: Int): Int = Math.round(percent * HIGH / 100f).coerceIn(0, HIGH)

    /** "High", "4 bars" .. "1 bar", "Low", "Charging". */
    fun label(res: Resources, percent: Int): String = when (val s = step(percent)) {
        HIGH -> res.getString(R.string.battery_step_high)
        LOW -> res.getString(R.string.battery_step_low)
        0 -> res.getString(R.string.battery_step_charging)
        else -> res.getQuantityString(R.plurals.battery_step_bars, s - 1, s - 1)
    }

    /** The chart axis at [step]: "High", "4" .. "1", "Low". */
    fun axis(res: Resources, step: Int): String = when (step) {
        HIGH -> res.getString(R.string.battery_step_high)
        LOW -> res.getString(R.string.battery_step_low)
        in 2 until HIGH -> (step - 1).toString()
        else -> ""
    }

    /** The bars the watch draws in its gauge: 4 slots, "1 bar" to "4 bars" filled. */
    const val BARS = 4

    /**
     * The battery glyph of an H5600 step: [bars] filled of [BARS] with a gap between them, so the count can be read;
     * High is the whole gauge solid ([full]), set apart from 4 bars as the watch sets it apart with its own word; Low a
     * thin [sliver]; Charging (step 0) nothing.
     */
    data class Gauge(val bars: Int, val full: Boolean = false, val sliver: Boolean = false)

    fun gauge(percent: Int): Gauge = when (val s = step(percent)) {
        HIGH -> Gauge(BARS, full = true)
        LOW -> Gauge(0, sliver = true)
        0 -> Gauge(0)
        else -> Gauge(s - 1)
    }

    /** A level for a log line, in English: "1 bar (33 %)" for an H5600 ([steps]), else "33 %". */
    fun log(percent: Int, steps: Boolean): String = if (!steps) "$percent %" else when (val s = step(percent)) {
        HIGH -> "High"
        LOW -> "Low"
        0 -> "charging"
        2 -> "1 bar"
        else -> "${s - 1} bars"
    } + " ($percent %)"

    /** [label] for an H5600 ([steps]), else "60%". */
    fun text(res: Resources, percent: Int, steps: Boolean): String =
        if (steps) label(res, percent) else res.getString(R.string.battery_percent, percent)
}

/** The colour of a battery level, on the glyph's fill and the Battery page's line: good, warning, critical. */
enum class BatteryTone {
    GOOD, WARNING, CRITICAL;

    companion object {
        /** An H5600 ([steps]): High to 3 bars good, 2 bars warning, 1 bar and Low critical. Else by [BatteryLevel]. */
        fun of(percent: Int, steps: Boolean, watchLow: Int? = null): BatteryTone =
            if (steps) when (BatteryScale.step(percent)) {
                in 4..BatteryScale.HIGH -> GOOD
                3 -> WARNING
                else -> CRITICAL
            } else when (BatteryLevel.of(percent, watchLow)) {
                BatteryLevel.NORMAL -> GOOD
                BatteryLevel.LOW -> WARNING
                BatteryLevel.CRITICAL -> CRITICAL
            }

        /**
         * The tones up a chart's axis, from the bottom: each up to the value halfway to the next level of another tone
         * (a step 0..6 with [steps], else a percent), the last one without an end. From [of], so a line and the glyph agree.
         */
        fun ranges(steps: Boolean, watchLow: Int? = null): List<Pair<Float, BatteryTone>> {
            val tones = if (steps) (0..BatteryScale.HIGH).map { of(BatteryScale.percent(it), true) } else (0..100).map { of(it, false, watchLow) }
            return tones.indices.filter { it == tones.lastIndex || tones[it] != tones[it + 1] }
                .map { (if (it == tones.lastIndex) Float.POSITIVE_INFINITY else it + 0.5f) to tones[it] }
        }
    }
}
