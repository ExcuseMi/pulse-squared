package io.github.excusemi.pulsesquared.battery

import org.junit.Assert.assertEquals
import org.junit.Test

class BatteryGaugeTest {
    private fun pct(step: Int) = Math.round(step * 100f / BatteryScale.HIGH)

    @Test fun barsPerStep() {
        assertEquals(BatteryScale.Gauge(4, full = true), BatteryScale.gauge(pct(6)))
        assertEquals(BatteryScale.Gauge(4), BatteryScale.gauge(pct(5)))
        assertEquals(BatteryScale.Gauge(3), BatteryScale.gauge(pct(4)))
        assertEquals(BatteryScale.Gauge(2), BatteryScale.gauge(pct(3)))
        assertEquals(BatteryScale.Gauge(1), BatteryScale.gauge(pct(2)))
        assertEquals(BatteryScale.Gauge(0, sliver = true), BatteryScale.gauge(pct(1)))
        assertEquals(BatteryScale.Gauge(0), BatteryScale.gauge(0))
    }

    @Test fun tonePerStep() {
        val tones = (1..6).map { BatteryTone.of(pct(it), steps = true) }
        assertEquals(listOf(BatteryTone.CRITICAL, BatteryTone.CRITICAL, BatteryTone.WARNING, BatteryTone.GOOD, BatteryTone.GOOD, BatteryTone.GOOD), tones)
    }

    @Test fun cellToneByLevel() {
        assertEquals(BatteryTone.GOOD, BatteryTone.of(80, steps = false))
        assertEquals(BatteryTone.WARNING, BatteryTone.of(25, steps = false))
        assertEquals(BatteryTone.CRITICAL, BatteryTone.of(10, steps = false))
    }
}
