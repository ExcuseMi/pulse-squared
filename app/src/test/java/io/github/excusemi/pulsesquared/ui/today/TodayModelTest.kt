package io.github.excusemi.pulsesquared.ui.today

import java.time.LocalDateTime
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.ui.health.HealthState
import org.avmedia.gshockapi.model.H5600HealthData
import org.avmedia.gshockapi.model.HeartRateSamples
import org.avmedia.gshockapi.model.HeartRateSlot
import org.avmedia.gshockapi.model.StepCounterData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TodayModelTest {
    private val now = LocalDateTime.of(2026, 11, 24, 12, 0)

    private fun health(slots: List<HeartRateSlot>, recent: HeartRateSamples? = null) = HealthState(
        stepCounterData = StepCounterData.unavailable().copy(currentDaySteps = 5000, h5600 = H5600HealthData(heartRateSlots = slots, recentHeartRate = recent)),
    )

    @Test fun heartRateNowIsTheLastSlotWhenRecentElseTheRecentSamples() {
        val fresh = health(listOf(HeartRateSlot(now.minusMinutes(10), 71), HeartRateSlot(now.minusMinutes(50), 60)))
        assertEquals(71, TodayModel.of(fresh, 50, emptyList(), null, emptyList(), now).hrNow)
        val old = health(listOf(HeartRateSlot(now.minusHours(2), 71)), HeartRateSamples(3, 60, 66, 63))
        assertEquals(63, TodayModel.of(old, 50, emptyList(), null, emptyList(), now).hrNow)
    }

    @Test fun heartRateNowHasTheTimeItStandsForTheEndOfItsSlot() {
        val z = java.time.ZoneOffset.UTC
        val fresh = health(listOf(HeartRateSlot(now.minusMinutes(10), 71)))
        assertEquals(now.minusMinutes(8).toInstant(z).toEpochMilli(), TodayModel.of(fresh, 50, emptyList(), null, emptyList(), now, zone = z).hrNowAtMs)
        // The watch's recent average has no slot time: no age.
        val old = health(listOf(HeartRateSlot(now.minusHours(2), 71)), HeartRateSamples(3, 60, 66, 63))
        assertNull(TodayModel.of(old, 50, emptyList(), null, emptyList(), now, zone = z).hrNowAtMs)
    }

    @Test fun noDataIsNullNeverZero() {
        val ui = TodayModel.of(HealthState(), null, emptyList(), null, emptyList(), now)
        assertNull(ui.steps); assertNull(ui.hrNow); assertNull(ui.battery); assertNull(ui.distanceKm)
        assertEquals("--", TodayModel.steps(ui.steps))
    }

    /** Not connected: the Steps card shows the stored day of the opened watch, not "--". */
    @Test fun withoutALiveReadTodayComesFromTheStoredDay() {
        val days = listOf(io.github.excusemi.pulsesquared.history.DayRow("2026-11-23", steps = 900),
            io.github.excusemi.pulsesquared.history.DayRow("2026-11-24", steps = 6420, distanceM = 4700, kcal = 312, activeMin = 48, hrRest = 52, hrMin = 47, hrMax = 131))
        val ui = TodayModel.of(HealthState(), null, emptyList(), null, days, now)
        assertEquals(6420, ui.steps); assertEquals(312, ui.kcal); assertEquals(48, ui.activeMin)
        assertEquals(52, ui.hrRest); assertEquals(47, ui.hrMin); assertEquals(131, ui.hrMax)
        assertEquals(4.7f, ui.distanceKm!!, 0.01f)
        // A live read wins over the stored day.
        assertEquals(5000, TodayModel.of(health(emptyList()), null, emptyList(), null, days, now).steps)
        // Only today's row counts.
        assertNull(TodayModel.of(HealthState(), null, emptyList(), null, days.take(1), now).steps)
    }

    @Test fun lowAndHighWaitForHalfAnHourOfToday() {
        val midnight = now.toLocalDate().atStartOfDay()
        fun ui(n: Int) = TodayModel.of(HealthState(stepCounterData = StepCounterData.unavailable().copy(currentDaySteps = 10, h5600 = H5600HealthData(
            heartRate = org.avmedia.gshockapi.model.HeartRateSummary(120, 44, 52), heartRateSlots = (0 until n).map { HeartRateSlot(midnight.plusMinutes(it * 2L), 60) }))),
            null, emptyList(), null, emptyList(), midnight.plusMinutes(n * 2L))
        // 00:10, five slots: the watch's low still spans the night before.
        assertNull(ui(5).hrMin); assertNull(ui(5).hrMax)
        assertEquals(44, ui(15).hrMin); assertEquals(120, ui(15).hrMax)
        // No slots at all (measurement off): as the watch has them.
        assertEquals(44, ui(0).hrMin)
    }

    @Test fun lastNightIsTheNewest() {
        val ui = TodayModel.of(HealthState(), 10, listOf(NightRow("2026-11-22"), NightRow("2026-11-24"), NightRow("2026-11-23")), null, emptyList(), now)
        assertEquals("2026-11-24", ui.lastNight?.date)
    }

    @Test fun onlyAFailedOrBusyReadIsAProblem() {
        assertEquals("Last background sync failed at 12:30. Trying again.", TodayModel.problem("12:30:05 FAILED"))
        assertEquals("Watch busy (workout running?). Trying again.", TodayModel.problem("12:30:05 BUSY"))
        assertNull(TodayModel.problem("12:30:05 OK"))
        assertNull(TodayModel.problem(null))
        assertEquals(
            "The watch did not send its data this time. It is read again at the next connection.",
            TodayModel.problem("12:30:05 OK", readFailed = true),
        )
    }

    @Test fun valuesAreStaleWhenNotAReadOfTheWatchWithinHalfAnHour() {
        val now = LocalDateTime.of(2026, 12, 2, 12, 0)
        assertEquals(false, TodayModel.stale(now.minusMinutes(10), live = true, now = now))
        assertEquals(true, TodayModel.stale(now.minusMinutes(31), live = true, now = now))
        assertEquals(true, TodayModel.stale(null, live = true, now = now))
        // Today's stored row (no live read): stale however recent.
        assertEquals(true, TodayModel.stale(now, live = false, now = now))
    }
}
