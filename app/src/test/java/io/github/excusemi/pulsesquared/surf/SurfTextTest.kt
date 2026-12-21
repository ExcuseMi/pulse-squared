package io.github.excusemi.pulsesquared.surf

import io.github.excusemi.pulsesquared.log.Words
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class SurfTextTest {
    private val w = Words.English
    private val clock: (Long) -> String = { s -> Instant.ofEpochSecond(s).atOffset(ZoneOffset.UTC).let { "%02d:%02d".format(it.hour, it.minute) } }
    private val t0 = SurfFixtures.T0

    @Test fun watchText() {
        val win = SurfWindow(t0 + 9 * 3600 + 600, t0 + 11 * 3600 + 2400, listOf(TidePhase.MID), true, 1.2)
        assertEquals("09:10 to 11:40, mid tide rising, 1.2 m waves", SurfText.window(win, w, clock))
        val a = SurfAlert(LocalDate.of(2026, 6, 1), true, listOf(win, win.copy(phases = listOf(TidePhase.LOW, TidePhase.MID), waveM = null), win))
        assertEquals("Surf tomorrow", SurfText.alertTitle(a, w))
        assertEquals("09:10 to 11:40, mid tide rising, 1.2 m waves; 09:10 to 11:40, low to mid tide rising", SurfText.alertText(a, w, clock))
        // No spot name in the log: the place where the person surfs is personal.
        assertEquals("Surf alert sent to the watch for 2026-06-01 at the chosen spot: " + SurfText.alertText(a, w, clock), SurfText.logLine(a, clock))
    }

    @Test fun turningWindowHasNoDirection() =
        assertEquals("high tide", SurfText.windowTide(SurfWindow(0, 3600, listOf(TidePhase.HIGH), null, null), w))

    @Test fun prefsLine() = assertEquals(
        "Low tide, mid tide, rising, from 1.0 m, 07:00 to 20:00",
        SurfText.prefsLine(SurfPrefs(setOf(TidePhase.MID, TidePhase.LOW), TideDirection.RISING, 1.0), w) { "%02d:%02d".format(it / 60, it % 60) },
    )
}
