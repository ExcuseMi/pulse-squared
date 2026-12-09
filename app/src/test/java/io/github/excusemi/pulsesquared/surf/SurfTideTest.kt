package io.github.excusemi.pulsesquared.surf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurfTideTest {
    private val clean = SurfFixtures.clean()
    private fun at(h: Double) = SurfFixtures.T0 + (h * 3600).toLong()

    @Test fun parsesTheRecordedHours() {
        val h = SurfFixtures.biarritz
        assertEquals(72, h.hours.size)
        assertEquals(3600, h.utcOffsetSeconds)
        assertEquals(-1.26, h.hours[0].seaM!!, 1e-9)
        assertEquals(1.3, h.hours[0].waves!!.heightM, 1e-9)
        assertEquals(1.2, h.hours[0].swell!!.heightM, 1e-9)
        assertNotNull(h.hours[0].waves!!.periodS)
    }

    @Test fun phaseByThirdsOfTheRange() {
        val l = clean.levels
        TidePhases.at(l, at(1.0))!!.let { assertEquals(TidePhase.HIGH, it.phase); assertFalse(it.rising) }
        TidePhases.at(l, at(3.0))!!.let { assertEquals(TidePhase.MID, it.phase); assertFalse(it.rising) }
        TidePhases.at(l, at(5.0))!!.let { assertEquals(TidePhase.LOW, it.phase); assertFalse(it.rising) }
        TidePhases.at(l, at(7.0))!!.let { assertEquals(TidePhase.LOW, it.phase); assertTrue(it.rising) }
        TidePhases.at(l, at(9.0))!!.let { assertEquals(TidePhase.MID, it.phase); assertTrue(it.rising); assertEquals(0.0, it.m, 1e-9) }
        TidePhases.at(l, at(11.0))!!.let { assertEquals(TidePhase.HIGH, it.phase); assertTrue(it.rising) }
    }

    @Test fun noPhaseOutsideTheCurve() {
        assertNull(TidePhases.at(clean.levels, at(-1.0)))
        assertNull(TidePhases.at(clean.levels, at(49.0)))
    }

    @Test fun atTheEndOfTheCurveTheLastTwoTurnsMeasure() {
        // After the last turn (high water at 48 h is the last hour, so the last turn inside is the low at 42 h).
        TidePhases.at(clean.levels, at(43.0))!!.let { assertEquals(TidePhase.LOW, it.phase); assertTrue(it.rising) }
    }
}
