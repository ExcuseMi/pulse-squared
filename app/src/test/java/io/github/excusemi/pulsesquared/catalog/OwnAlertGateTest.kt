package io.github.excusemi.pulsesquared.catalog

import io.github.excusemi.pulsesquared.plugins.PluginHub
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Morning 12-19: the watch set 0x28 b8 bit 04 while it showed our wake-up buzz (11:30, 11:47, 11:54 40 s after a
 * delete, 12:03) and cleared it when the buzz was gone (11:42). The gate took it for a measurement: the LifeLog read,
 * the alarm check, the link-up work and, after the link dropped at 12:05, the reconnects (5 then 30 min) waited. Our
 * own alert's bit holds nothing; a real measurement still does.
 */
class OwnAlertGateTest {
    private fun frame(b8: Int) = byteArrayOf(0x28, 0x03, 0x22, 0, 0, 0xFA.toByte(), 0, 0, b8.toByte(), 0)

    private var now = 0L
    private val lines = mutableListOf<String>()
    private val alerts = OwnAlerts { now }
    private val gate = WatchBusyGate(clock = { now }, log = { lines += it }).also { it.ownAlert = alerts::showing }
    private val w = "gshock-c59306726024"
    private val address = "AA:BB:CC:DD:23:A5"

    @Test fun theBuzzScreenIsNoMeasurement() {
        // 11:00 the buzz starts; 11:30 the 0x28 has the bit.
        alerts.sent(address, 30373309, PluginHub.WAKE_UP_BUZZ)
        now += 30 * 60_000L
        gate.onCondition(w, address, frame(0x04))
        assertFalse(gate.holds(w))
        assertFalse(gate.measuringAt(address))
        assertEquals(0L, gate.reconnectGapMs(w))
        assertEquals(listOf("Watch busy: not held, 0x28 b8 bit 04 set while the watch shows our wake-up alert (its alert screen, no measurement) [$w]"), lines)
        // Read again: said once.
        gate.onCondition(w, address, frame(0x04))
        assertEquals(1, lines.size)
    }

    @Test fun aLittleAfterTheDeleteStillOursThenAMeasurement() {
        alerts.sent(address, 30373316, PluginHub.WAKE_UP_BUZZ)
        alerts.ended(address, 30373316)
        // 11:54:15, 40 s after the delete at 11:53:34: still our alert's screen.
        now += 41_000L
        gate.onCondition(w, address, frame(0x04))
        assertFalse(gate.holds(w))
        // Over a minute later the bit is no alert of ours: a measurement, held.
        now += OwnAlerts.AFTER_MS
        gate.onCondition(w, address, frame(0x04))
        assertTrue(gate.holds(w))
        assertTrue(lines.last().startsWith("Watch busy (0x28 b8 bit 04, a measurement, exercise or alert screen)"))
    }

    @Test fun whenTheAlertIsGoneTheBitIsReadAgain() {
        val asked = mutableListOf<String>()
        gate.onOwnAlert = { watch, _ -> asked += watch }
        alerts.sent(address, 7, PluginHub.WAKE_UP_BUZZ)
        gate.onCondition(w, address, frame(0x04))
        assertEquals(listOf(w), asked)
        assertTrue(gate.ownPending(w))
        // Away when the alert ended: the next link asks for the read again.
        gate.onLink(w)
        assertEquals(listOf(w, w), asked)
        // A measurement started during the alert: once ours is gone the read 0x28 still has the bit, now held.
        alerts.ended(address, 7)
        now += OwnAlerts.AFTER_MS + 1
        assertTrue(kotlinx.coroutines.runBlocking {
            WatchBusyGateRuntime.afterOwnAlert({ alerts.showing(address) != null }, { gate.ownPending(w) }, stepMs = 1)
        })
        gate.onCondition(w, address, frame(0x04))
        assertTrue(gate.holds(w))
        assertFalse(gate.ownPending(w))
        // A clear 0x28 during the alert: nothing to read again.
        val other = "gshock-other"
        alerts.sent("AA:BB:CC:DD:00:01", 8, PluginHub.WAKE_UP_BUZZ)
        gate.onCondition(other, "AA:BB:CC:DD:00:01", frame(0x04))
        gate.onCondition(other, "AA:BB:CC:DD:00:01", frame(0x00))
        assertFalse(kotlinx.coroutines.runBlocking {
            WatchBusyGateRuntime.afterOwnAlert({ true }, { gate.ownPending(other) }, stepMs = 1)
        })
    }

    @Test fun aMeasurementBeforeTheBuzzStaysHeld() {
        gate.onCondition(w, address, frame(0x04))
        assertTrue(gate.holds(w))
        alerts.sent(address, 1, PluginHub.WAKE_UP_BUZZ)
        gate.onCondition(w, address, frame(0x04))
        assertTrue(gate.holds(w))
        // The clear 0x28 ends it as always.
        gate.onCondition(w, address, frame(0x00))
        assertFalse(gate.holds(w))
    }

    @Test fun theRuleOfOurAlerts() {
        assertNull(alerts.showing(address))
        alerts.sent(address, 7, PluginHub.WAKE_UP_BUZZ)
        // Each buzz sends the same entry again: still one, by its first send.
        now += 1_000L
        alerts.sent(address.lowercase(), 7, PluginHub.WAKE_UP_BUZZ)
        assertEquals(PluginHub.WAKE_UP_BUZZ, alerts.showing(address))
        // Another watch shows nothing of ours.
        assertNull(alerts.showing("11:22:33:44:55:66"))
        // A delete that never came: the entry counts at most LIVE_MAX_MS.
        now += OwnAlerts.LIVE_MAX_MS
        assertNull(alerts.showing(address))
        assertEquals("our alert (a routine's buzz)", OwnAlerts.words("a routine's buzz"))
    }
}
