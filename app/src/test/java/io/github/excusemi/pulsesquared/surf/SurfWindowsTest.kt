package io.github.excusemi.pulsesquared.surf

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurfWindowsTest {
    private val clean = SurfFixtures.clean()
    private fun at(h: Double) = SurfFixtures.T0 + (h * 3600).toLong()
    private val allDay = SurfPrefs(fromMin = 0, toMin = 24 * 60)

    @Test fun midTideRisingOncePerTideOnTenMinuteMarks() {
        val found = SurfWindows.find(clean, allDay.copy(direction = TideDirection.RISING), at(0.0), at(24.0))
        assertEquals(2, found.size)
        val w = found[0]
        assertTrue(w.startSec > at(8.0) && w.startSec < at(9.0))
        assertTrue(w.endSec > at(9.0) && w.endSec < at(10.0))
        assertEquals(0L, w.startSec % SurfWindows.STEP_SEC)
        assertEquals(listOf(TidePhase.MID), w.phases)
        assertEquals(true, w.rising)
        assertEquals(1.2, w.waveM!!, 1e-9)
        assertTrue(found[1].startSec > at(20.0) && found[1].endSec < at(22.0))
    }

    @Test fun eitherWayFindsTheFallingOnesToo() {
        assertEquals(4, SurfWindows.find(clean, allDay, at(0.0), at(24.0)).size)
    }

    @Test fun highTideBothWaysIsOneWindowThatTurns() {
        val w = SurfWindows.find(clean, allDay.copy(phases = setOf(TidePhase.HIGH)), at(10.0), at(14.0)).single()
        assertNull(w.rising)
        assertEquals(listOf(TidePhase.HIGH), w.phases)
    }

    @Test fun lowToMidIsNamedInOrder() {
        val w = SurfWindows.find(clean, allDay.copy(phases = setOf(TidePhase.LOW, TidePhase.MID), direction = TideDirection.RISING), at(6.5), at(11.0)).single()
        assertEquals(listOf(TidePhase.LOW, TidePhase.MID), w.phases)
        assertEquals(true, w.rising)
    }

    @Test fun surfHoursCutTheWindows() {
        // 07:00 to 20:00 UTC: the rising mid tide near 21:00 is out, the one near 09:00 in.
        val found = SurfWindows.find(clean, SurfPrefs(direction = TideDirection.RISING), at(0.0), at(24.0))
        assertEquals(1, found.size)
        // Until 09:00 only: the window ends on the end of the hours.
        val cut = SurfWindows.find(clean, SurfPrefs(direction = TideDirection.RISING, toMin = 9 * 60), at(0.0), at(24.0)).single()
        assertEquals(at(9.0), cut.endSec)
    }

    @Test fun tooSmallWavesOrNoneGiveNoWindow() {
        assertTrue(SurfWindows.find(SurfFixtures.clean(waveM = 0.6), allDay.copy(minWaveM = 1.0), at(0.0), at(24.0)).isEmpty())
        assertEquals(4, SurfWindows.find(SurfFixtures.clean(waveM = 1.0), allDay.copy(minWaveM = 1.0), at(0.0), at(24.0)).size)
    }

    @Test fun recordedBiarritzMorning() {
        // 2 June, mid tide rising, 07:00 to 20:00 at UTC+1: the flood after the low near 11:00.
        val h = SurfFixtures.biarritz
        val found = SurfWindows.find(h, SurfPrefs(direction = TideDirection.RISING), SurfFixtures.at(2, 0), SurfFixtures.at(2, 23, 59))
        assertEquals(1, found.size)
        assertTrue(found[0].startSec >= SurfFixtures.at(2, 12) && found[0].endSec <= SurfFixtures.at(2, 15))
    }

    @Test fun eveningAlertIsForTomorrowOnce() {
        val p = SurfPrefs(direction = TideDirection.RISING)
        assertNull(SurfAlertPlan.next(at(19.5), clean, p, null))
        val a = SurfAlertPlan.next(at(20.5), clean, p, null)!!
        assertEquals(LocalDate.of(2026, 6, 2), a.day)
        assertTrue(a.tomorrow)
        assertTrue(a.windows.all { it.startSec >= at(24.0) })
        // Sent already for that day.
        assertNull(SurfAlertPlan.next(at(21.0), clean, p, a.day))
    }

    @Test fun morningAlertIsForTodayWithTheWindowsAhead() {
        val p = SurfPrefs(direction = TideDirection.RISING, notify = NotifyAt.MORNING)
        assertNull(SurfAlertPlan.next(at(6.0), clean, p, null))
        val a = SurfAlertPlan.next(at(6.5), clean, p, null)!!
        assertEquals(LocalDate.of(2026, 6, 1), a.day)
        assertEquals(false, a.tomorrow)
        // After the end of the surf hours: nothing.
        assertNull(SurfAlertPlan.next(at(20.0), clean, p, null))
    }

    @Test fun noAlertWithoutAWindow() {
        assertNull(SurfAlertPlan.next(at(20.5), SurfFixtures.clean(waveM = 0.3), SurfPrefs(minWaveM = 1.0), null))
    }

    @Test fun localTimeFollowsTheOffset() {
        // At UTC+2, 18:30 UTC is 20:30: time for the evening alert.
        val h = SurfFixtures.clean(offsetSeconds = 7200)
        assertEquals(LocalDate.of(2026, 6, 2), SurfAlertPlan.next(at(18.5), h, SurfPrefs(), null)?.day)
    }

    @Test fun theTimeToSendIsThePhonesWithASpotInAnotherZone() {
        // The spot at UTC, the phone at UTC+1: 19:30 at the spot is 20:30 on the phone, time for the evening alert.
        val p = SurfPrefs(direction = TideDirection.RISING)
        assertNull(SurfAlertPlan.next(at(19.5), clean, p, null))
        assertEquals(LocalDate.of(2026, 6, 2), SurfAlertPlan.next(at(19.5), clean, p, null, phoneOffsetSeconds = 3600)?.day)
    }
}
