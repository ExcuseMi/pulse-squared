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
    /** Blood oxygen on Today: the newest of the read and the stored readings, only from the last 24 hours. */
    @Test fun bloodOxygenOfTheLastDayOnly() {
        val now = LocalDateTime.of(2026, 11, 24, 12, 0)
        val read = listOf(org.avmedia.gshockapi.model.Spo2Reading(LocalDateTime.of(2026, 11, 24, 7, 15), 97))
        val stored = io.github.excusemi.pulsesquared.history.Spo2Row("2026-11-24T09:30:00", "2026-11-24", 95)
        assertEquals(Spo2Shown(95, LocalDateTime.of(2026, 11, 24, 9, 30)), TodayModel.spo2(read, listOf(stored), now))
        assertEquals(Spo2Shown(97, LocalDateTime.of(2026, 11, 24, 7, 15)), TodayModel.spo2(read, emptyList(), now))
        // Older than 24 hours, or no reading (0 %): nothing.
        assertNull(TodayModel.spo2(emptyList(), listOf(stored.copy(time = "2026-11-23T11:59:00")), now))
        assertNull(TodayModel.spo2(listOf(org.avmedia.gshockapi.model.Spo2Reading(LocalDateTime.of(2026, 11, 24, 8, 0), 0)), emptyList(), now))
        // A newer wrong reading (a future time, or out of range) does not hide the newest good one.
        val future = stored.copy(time = "2026-11-25T08:00:00", percent = 99)
        val wrong = org.avmedia.gshockapi.model.Spo2Reading(LocalDateTime.of(2026, 11, 24, 11, 0), 0)
        assertEquals(Spo2Shown(95, LocalDateTime.of(2026, 11, 24, 9, 30)), TodayModel.spo2(read + wrong, listOf(future, stored), now))
    }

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

    /** No watch connected: the steps shown come from the stored day, so its resting heart rate does too, as on the home screen widget. */
    @Test fun theStoredRestingHeartRateShowsWithoutAConnectedWatch() {
        val days = listOf(io.github.excusemi.pulsesquared.history.DayRow("2026-11-23", steps = 900, hrRest = 58),
            io.github.excusemi.pulsesquared.history.DayRow("2026-11-24", steps = 3110, hrRest = 57))
        val away = HealthState(stepCounterData = io.github.excusemi.pulsesquared.history.StoredHealth.stepData(days, null, now) { emptyList() }!!)
        val unknown = io.github.excusemi.pulsesquared.history.RestHr.Source.UNKNOWN
        fun rest(health: HealthState, of: List<io.github.excusemi.pulsesquared.history.DayRow>, source: io.github.excusemi.pulsesquared.history.RestHr.Source = unknown) =
            TodayModel.of(health, null, emptyList(), null, of, now, restSource = source).hrRest
        assertEquals(3110, TodayModel.of(away, null, emptyList(), null, days, now, restSource = unknown).steps)
        assertEquals(57, rest(away, days))
        assertEquals("as the widget", io.github.excusemi.pulsesquared.widget.WidgetModel.of(null, emptyList(), null, null, now,
            shown = listOf(io.github.excusemi.pulsesquared.widget.WidgetValue.RESTING), days = days).resting, rest(away, days))
        // Another day's is not today's, and a number typed on the watch still shows nowhere.
        assertNull(rest(away, days.take(1)))
        assertNull(rest(HealthState(stepCounterData = StepCounterData.unavailable().copy(currentDaySteps = 10,
            h5600 = H5600HealthData(heartRate = org.avmedia.gshockapi.model.HeartRateSummary(120, 44, 40)))), days.take(1), io.github.excusemi.pulsesquared.history.RestHr.Source(true, 40)))
    }

    @Test fun lowAndHighWaitForHalfAnHourOfToday() {
        val midnight = now.toLocalDate().atStartOfDay()
        fun ui(n: Int) = TodayModel.of(HealthState(stepCounterData = StepCounterData.unavailable().copy(currentDaySteps = 10, h5600 = H5600HealthData(
            heartRate = org.avmedia.gshockapi.model.HeartRateSummary(120, 44, 52), heartRateSlots = (0 until n).map { HeartRateSlot(midnight.plusMinutes(it * 2L), 60) }))),
            null, emptyList(), null, emptyList(), midnight.plusMinutes(n * 2L))
        // 00:10, five slots: the watch's low still spans the night before.
        assertNull(ui(5).hrMin); assertNull(ui(5).hrMax)
        // Today's slots with close neighbours give the low.
        assertEquals(60, ui(15).hrMin); assertEquals(120, ui(15).hrMax)
        // No slots at all (measurement off): as the watch has them.
        assertEquals(44, ui(0).hrMin)
    }

    @Test fun aLoneDipIsNotTodaysLow() {
        val t = now.toLocalDate().atTime(9, 0)
        // Made-up values: 46 between 80 and 81, its only close neighbour untrusted; the watch's own low is that 46.
        val slots = listOf(80, 46, 50, 81, 66, 64).mapIndexed { i, bpm -> HeartRateSlot(t.plusMinutes(i * 2L), bpm, if (i == 2) 25 else 75) } +
            (0 until 20).map { HeartRateSlot(now.toLocalDate().atStartOfDay().plusMinutes(it * 2L), 70) }
        val ui = TodayModel.of(HealthState(stepCounterData = StepCounterData.unavailable().copy(currentDaySteps = 10, h5600 = H5600HealthData(
            heartRate = org.avmedia.gshockapi.model.HeartRateSummary(120, 46, 60), heartRateSlots = slots))), null, emptyList(), null, emptyList(), now)
        assertEquals(64, ui.hrMin)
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
            "The watch did not send all its data this time. The rest comes with the next sync.",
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

    /**
     * Last read 21:50 with 11,240 steps, no read in the quiet night: at 07:30 Today shows today's stored row or "--",
     * never yesterday's steps, distance, energy, active minutes, low and high as today's.
     */
    @Test fun aReadOfYesterdayIsNotToday() {
        val morning = LocalDateTime.of(2026, 11, 25, 7, 30)
        val yesterday = HealthState(stepCounterData = StepCounterData.unavailable().copy(
            timestamp = LocalDateTime.of(2026, 11, 24, 21, 50), currentDaySteps = 11_240, distanceMeters = 8_100,
            h5600 = H5600HealthData(energyKcal = 640, heartRate = org.avmedia.gshockapi.model.HeartRateSummary(150, 48, 55),
                recentHeartRate = HeartRateSamples(3, 60, 70, 66),
                activity = org.avmedia.gshockapi.model.ActivitySeconds(0, 1800, 0, 0, 0, 0, 3600))),
            distanceKm = 8.1f)
        val ui = TodayModel.of(yesterday, null, emptyList(), null, emptyList(), morning)
        assertNull(ui.steps); assertNull(ui.distanceKm); assertNull(ui.kcal); assertNull(ui.activeMin)
        assertNull(ui.hrMin); assertNull(ui.hrMax); assertNull(ui.hrNow)
        assertEquals(true, ui.stale)
        // Today's stored row when there is one.
        val today = listOf(io.github.excusemi.pulsesquared.history.DayRow("2026-11-25", steps = 320, kcal = 40, activeMin = 2))
        val withRow = TodayModel.of(yesterday, null, emptyList(), null, today, morning)
        assertEquals(320, withRow.steps); assertEquals(40, withRow.kcal); assertEquals(2, withRow.activeMin)
        // The same read on its own day is shown as it is.
        assertEquals(11_240, TodayModel.of(yesterday, null, emptyList(), null, emptyList(), LocalDateTime.of(2026, 11, 24, 22, 0)).steps)
    }

    /** The watch's recent average (no recent slot) is as old as the read: its age is said, never "now". */
    @Test fun theRecentAverageCarriesTheAgeOfTheRead() {
        val z = java.time.ZoneOffset.UTC
        val at = now.minusHours(3)
        val old = HealthState(stepCounterData = StepCounterData.unavailable().copy(timestamp = at, currentDaySteps = 10,
            h5600 = H5600HealthData(heartRateSlots = listOf(HeartRateSlot(now.minusHours(4), 71)), recentHeartRate = HeartRateSamples(3, 60, 66, 63))))
        val ui = TodayModel.of(old, 50, emptyList(), null, emptyList(), now, zone = z)
        assertEquals(63, ui.hrNow)
        assertEquals(at.toInstant(z).toEpochMilli(), ui.hrNowAtMs)
    }
}
