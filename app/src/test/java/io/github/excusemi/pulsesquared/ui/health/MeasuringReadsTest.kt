package io.github.excusemi.pulsesquared.ui.health

import io.github.excusemi.pulsesquared.catalog.WatchBusyGate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A watch in a measurement or exercise screen (0x28 b8 bit 04): no LifeLog read reaches it, not the interval's, not
 * the follow-up after a stall and not its retries; the read runs once when the watch is free again.
 */
class MeasuringReadsTest {
    private fun frame(b8: Int) = byteArrayOf(0x28, 0x05, 0x20, 0, 0, 0xFA.toByte(), 0, 0, b8.toByte(), 0)

    private val lines = mutableListOf<String>()
    private val gate = WatchBusyGate(clock = { 0L }, log = { lines += it })
    private val key = "gshock-aaaaaaaaaa01"

    @Test fun aFreeWatchIsRead() {
        assertFalse(BackgroundHealthSync.skipsWhileMeasuring(gate, key))
    }

    @Test fun theStallFollowUpAndItsRetriesReachNothingWhileMeasuring() = runBlocking {
        gate.onCondition(key, "AA:01", frame(0x04))
        var reads = 0
        var waits = 0
        val attempt: suspend () -> HealthReadScheduler.Outcome? = {
            if (BackgroundHealthSync.skipsWhileMeasuring(gate, key)) HealthReadScheduler.Outcome.NOT_DUE
            else { reads++; HealthReadScheduler.Outcome.OK }
        }
        repeat(5) { BackgroundHealthSync.leftRead(attempt, { waits++ }) }
        assertEquals("no read reached the watch", 0, reads)
        assertEquals("no retry loop: a left-out read is no busy answer", 0, waits)
        assertEquals("one line for all of them", 1, lines.count { it.endsWith("${WatchBusyGate.LIFELOG} waits [$key]") })
    }

    @Test fun theReadRunsWhenTheWatchIsFree() {
        val ran = mutableListOf<String>()
        gate.onFree += { _, address, waited -> if (WatchBusyGate.LIFELOG in waited) ran += address }
        gate.onCondition(key, "AA:01", frame(0x04))
        assertTrue(BackgroundHealthSync.skipsWhileMeasuring(gate, key))
        gate.onCondition(key, "AA:01", frame(0x04))
        assertEquals(emptyList<String>(), ran)
        gate.onCondition(key, "AA:01", frame(0x00))
        assertEquals(listOf("AA:01"), ran)
        assertFalse(BackgroundHealthSync.skipsWhileMeasuring(gate, key))
    }
}
