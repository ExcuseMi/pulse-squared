package io.github.excusemi.pulsesquared.time

import io.github.excusemi.pulsesquared.ui.actions.fineAdjustmentRetired
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeAccuracyTest {

    @Test fun theBoundAddsHalfTheRoundTripThePhoneSinceTheAnswerAndTheWayToTheWatch() {
        // A real-world sync: 91 ms round trip, stamped 87 ms ahead, acknowledged in 350 ms, answer a minute old.
        val r = TimeSyncRecord(0, TimeSource.NTP, -14, roundTripMs = 91, leadMs = 87, ackMs = 350, onSecond = true, ageMs = 60_000)
        assertEquals(46L + 3L + 263L, TimeAccuracy.boundMs(r))
        assertEquals("0.4", TimeAccuracy.seconds(TimeAccuracy.boundMs(r)!!, Locale.ROOT))
    }

    @Test fun aQuickAckGivesATenth() {
        val r = TimeSyncRecord(0, TimeSource.NTP, 0, roundTripMs = 23, leadMs = 12, ackMs = 48, onSecond = true, ageMs = 4_000)
        assertEquals(12L + 1L + 36L, TimeAccuracy.boundMs(r))
        assertEquals("0.1", TimeAccuracy.seconds(49, Locale.ROOT))
    }

    @Test fun withoutAnAckOrOffTheSecondTheBoundSaysSo() {
        val base = TimeSyncRecord(0, TimeSource.NTP, 0, roundTripMs = 20, leadMs = 0)
        assertEquals(10L + TimeAccuracy.UNMEASURED_WAY_MS, TimeAccuracy.boundMs(base))
        assertEquals(10L + 30L + 1000L, TimeAccuracy.boundMs(base.copy(ackMs = 30, onSecond = false)))
    }

    @Test fun thePhonesClockHasNoBound() {
        assertNull(TimeAccuracy.boundMs(TimeSyncRecord(0, TimeSource.PHONE, leadMs = 10, ackMs = 40)))
        assertNull("an older record without its round trip", TimeAccuracy.boundMs(TimeSyncRecord(0, TimeSource.NTP, 5)))
    }

    @Test fun secondsRoundUpToTenthsAndUseTheLocale() {
        assertEquals("0.1", TimeAccuracy.seconds(0, Locale.ROOT))
        assertEquals("0.1", TimeAccuracy.seconds(100, Locale.ROOT))
        assertEquals("0.2", TimeAccuracy.seconds(101, Locale.ROOT))
        assertEquals("1.1", TimeAccuracy.seconds(1_049, Locale.ROOT))
        assertEquals("0,3", TimeAccuracy.seconds(250, Locale.forLanguageTag("nl")))
    }

    @Test fun theRecordKeepsItsFields() {
        val r = TimeSyncRecord(9, TimeSource.NTP, -14, 91, 87, 350, true, 60_000)
        assertEquals(r, TimeSyncRecord.decode(r.encode()))
        assertEquals(r.copy(onSecond = false), TimeSyncRecord.decode(r.copy(onSecond = false).encode()))
    }

    // ---- The fine adjustment, no longer used ----

    @Test fun aStoredFineAdjustmentIsLoggedOnceAndNeverUsed() {
        var told = false
        val lines = mutableListOf<String>()
        fun run(stored: Int) = fineAdjustmentRetired(stored, { told }, { told = true }, { lines += it })
        assertFalse("0 says nothing", run(0))
        assertTrue(run(-120))
        assertFalse("once", run(-120))
        assertEquals(listOf("Time: the fine adjustment (-120 ms) is no longer used; each sync measures the Bluetooth delay itself"), lines)
    }
}
