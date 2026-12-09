package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.history.NightRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A night's HRV, usual HRV, recharge and nervous system charge reach plugins; none (or 0 HRV) stays null. */
class HistoryRecordsNightTest {
    @Test fun hrvAndUsualReachPlugins() {
        val r = HistoryRecords.night(NightRow("2026-11-20", rechargeLevel = 71, hrv = 48, hrvBaseline = 52, ansCharge = 3.5f))!!
        assertEquals(48, r.hrv)
        assertEquals(52, r.hrvUsual)
        assertEquals(71, r.rechargeLevel)
        assertEquals(3.5f, r.ansCharge!!, 0f)
    }

    @Test fun noHrvStaysNull() {
        val r = HistoryRecords.night(NightRow("2026-11-20", hrv = 0))!!
        assertNull(r.hrv)
        assertNull(r.hrvUsual)
        assertNull(r.rechargeLevel)
    }
}
