package io.github.excusemi.pulsesquared.autolight

import io.github.excusemi.pulsesquared.events.ContextState
import io.github.excusemi.pulsesquared.events.StateNames
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.plugin.api.ContextNames
import io.github.excusemi.pulsesquared.plugin.api.ContextScope
import io.github.excusemi.pulsesquared.utils.HhMm
import io.github.excusemi.pulsesquared.utils.NightGuard
import java.time.Instant
import java.time.ZoneId

/**
 * When the watch is set to measure the heart rate: its hr_measurement ([mode], null: not known) and its night hours,
 * as it has them since [sinceMs]. A heart rate that stops says something about the wrist only while the watch was to
 * measure. Pure.
 */
data class HrMeasuring(val mode: String?, val sinceMs: Long = 0, val night: NightGuard.Span? = null, val zone: ZoneId = ZoneId.systemDefault()) {
    /** Whether the watch was to measure all along between [from] and [to]: Always on, or inside one night of its night hours. */
    fun allAlong(from: Long, to: Long): Boolean = sinceMs <= from && when (mode) {
        HrSensor.ALWAYS -> true
        HrSensor.ACTIVITIES -> nightOf(from).let { it != null && it == nightOf(to) }
        else -> false
    }

    private fun nightOf(ms: Long) = night?.let { NightGuard.startOf(Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime(), listOf(it)) }

    companion object {
        val ALWAYS = HrMeasuring(HrSensor.ALWAYS)

        /** The settings of the watch with key [watch] as [state] keeps them (what was read or written last; no watch read). */
        fun of(state: ContextState, watch: String, zone: ZoneId = ZoneId.systemDefault()): HrMeasuring {
            fun entry(id: String) = state.entries[StateNames.key(ContextScope.WATCH, watch, ContextNames.setting(id))]
            val mode = entry(HrSensor.KEY) ?: return HrMeasuring(null)
            if (mode.field.value != HrSensor.ACTIVITIES) return HrMeasuring(mode.field.value?.toString(), mode.at)
            val hours = listOfNotNull(entry("night_start"), entry("night_end"))
            val (start, end) = hours.map { HhMm.minutes(it.field.value?.toString()) }.takeIf { it.size == 2 } ?: listOf(null, null)
            return HrMeasuring(HrSensor.ACTIVITIES, (hours + mode).maxOf { it.at }, if (start == null || end == null || start == end) null else NightGuard.Span(start, end), zone)
        }
    }
}
