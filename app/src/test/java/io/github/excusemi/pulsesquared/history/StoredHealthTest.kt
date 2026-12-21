package io.github.excusemi.pulsesquared.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class StoredHealthTest {
    @Test
    fun storedHistoryGivesTodaysValuesWithoutAnyRead() {
        val days = listOf(DayRow("2026-11-21", steps = 100), DayRow("2026-11-22", steps = 4321, distanceM = 3100, kcal = 210, hrRest = 58))
        val hours = mapOf("2026-11-22" to listOf(HourRow("2026-11-22", 8, steps = 900), HourRow("2026-11-22", 9, steps = 1200)))
        val data = StoredHealth.stepData(days) { hours[it].orEmpty() }!!
        assertEquals(4321, data.currentDaySteps)
        assertEquals(3100, data.distanceMeters)
        assertEquals(210, data.h5600!!.energyKcal)
        assertEquals(58, data.h5600!!.heartRate!!.restingBpm)
        assertEquals(900, data.hourlySteps[8])
        assertEquals(1200, data.hourlySteps[9])
        assertEquals(22, data.dayOfMonth)
        assertNotNull(data.h5600)
    }

    @Test
    fun afterARestartTodayShowsTheStoredSlotsWithoutALiveRead() {
        // The app restarted at 10:05: no read in this session, only today's stored slots (08:00 to 10:00) and the last read time.
        val now = java.time.LocalDateTime.of(2026, 11, 29, 10, 5)
        val slots = (0..60).map { HrSlotRow("2026-11-29", 8 * 60 + it * 2, 60 + it % 10) }
        val days = listOf(DayRow("2026-11-29", steps = 3000, hrMin = 55, hrMax = 90))
        val data = StoredHealth.stepData(days, StoredHealth.LastRead(now.minusMinutes(4), 8000), now, hrOfDay = { d -> slots.filter { it.date == d } }) { emptyList() }!!
        val ui = io.github.excusemi.pulsesquared.ui.today.TodayModel.of(
            io.github.excusemi.pulsesquared.ui.health.HealthState(stepCounterData = data), null, emptyList(), null, days, now = now, zone = java.time.ZoneOffset.UTC)
        assertEquals(61, ui.slots.size)
        // The newest stored slot (10:00 to 10:02, capped at the read at 10:01) with its time, not "--".
        assertEquals(60, ui.hrNow)
        assertEquals(now.minusMinutes(4).toInstant(java.time.ZoneOffset.UTC).toEpochMilli(), ui.hrNowAtMs)
        // The day's low is the steady low of today's stored slots (60 to 69), not the watch's raw 55.
        assertEquals(60, ui.hrMin)
    }

    @Test
    fun theLastWatchDecidesWhileTheModelIsNotKnown() {
        val generic = org.avmedia.gshockapi.WatchInfo.WatchModel.GENERIC
        assertEquals(true, StoredHealth.isH5600(org.avmedia.gshockapi.WatchInfo.WatchModel.DW_H5600, "CASIO DW-H5600", null))
        assertEquals(true, StoredHealth.isH5600(generic, "", "CASIO DW-H5600"))
        assertEquals(false, StoredHealth.isH5600(generic, "", "CASIO ABL-100WE"))
        assertEquals(false, StoredHealth.isH5600(generic, "CASIO ABL-100WE", "CASIO DW-H5600"))
        assertEquals(false, StoredHealth.isH5600(generic, "", null))
    }

    @Test
    fun nothingStoredGivesNothing() {
        assertNull(StoredHealth.stepData(emptyList()) { emptyList() })
    }
}
