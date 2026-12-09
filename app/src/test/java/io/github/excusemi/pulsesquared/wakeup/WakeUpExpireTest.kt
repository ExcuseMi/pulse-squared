package io.github.excusemi.pulsesquared.wakeup

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A state kept by a process that died (28 Nov: the 08:00 check still held at night) goes idle and never rings. */
class WakeUpExpireTest {
    private val alarm = Instant.parse("2026-11-28T07:00:00Z")
    private val m = WakeUpMachine(snoozes = 2) { WakeUpProof.Sum(20, 22) }
    private val checking = Wake(WakeState.Checking(alarm, alarm + Duration.ofMinutes(2), alarm + Duration.ofMinutes(3), firstSign = alarm + Duration.ofMinutes(1)), alarm)
    private val ringing = Wake(WakeState.Ringing(alarm, alarm, WakeUpProof.Sum(20, 22), 2), alarm)

    @Test fun aLeftOverCheckGoesIdleWithItsRecord() {
        val at = alarm + Duration.ofHours(14)
        val step = WakeUpMachine.expire(checking, at)!!
        assertEquals(WakeState.Idle, step.wake.state)
        assertEquals(alarm, step.wake.lastFired)
        assertEquals(WakeUpRecord(alarm, alarm + Duration.ofMinutes(1)), step.record)
        // A plain Tick on the same state would ring "Still in bed?" at night: the reason ticks never reach it.
        assertTrue(m.tick(checking, at).wake.state is WakeState.Ringing)
    }

    @Test fun aLeftOverRingingGoesIdleWithoutUp() {
        val step = WakeUpMachine.expire(ringing, alarm + Duration.ofHours(4))!!
        assertEquals(WakeState.Idle, step.wake.state)
        assertEquals(WakeUpRecord(alarm, null), step.record)
    }

    @Test fun aRecentOrIdleStateStays() {
        assertNull(WakeUpMachine.expire(checking, alarm + Duration.ofMinutes(20)))
        assertNull(WakeUpMachine.expire(ringing, alarm + WakeUpMachine.EXPIRE))
        assertNull(WakeUpMachine.expire(Wake(), alarm + Duration.ofDays(1)))
        // An early window of a coming alarm is not left over.
        assertNull(WakeUpMachine.expire(Wake(WakeState.Early(alarm)), alarm - Duration.ofMinutes(10)))
    }

    @Test fun theControllerExpiresWithoutRinging() {
        var kept: String? = WakeCodec.encode(checking)
        val records = mutableListOf<WakeUpRecord>()
        val calls = mutableListOf<String>()
        val port = object : WakeUpController.Port {
            override fun keepRunning() { calls += "run" }
            override fun snoozeAlarm(at: Instant?) {}
            override fun backupAlarm(at: Instant?) { calls += "backup:$at" }
            override fun record(r: WakeUpRecord) { records += r }
            override fun capped(alarm: Instant) { calls += "capped" }
            override fun missed(alarm: Instant) { calls += "missed" }
            override fun replan() { calls += "replan" }
        }
        val memory = object : WakeUpController.Memory {
            override fun load() = WakeCodec.decode(kept)
            override fun save(w: Wake) { kept = WakeCodec.encode(w) }
        }
        val c = WakeUpController(port, memory, { m }, { alarm + Duration.ofHours(14) })
        assertEquals(WakeState.Idle, c.handle(WakeEvent.Expire))
        assertEquals(listOf("backup:null"), calls)
        assertEquals(1, records.size)
        assertEquals(WakeState.Idle, WakeCodec.decode(kept).state)
        // A second time changes nothing.
        assertEquals(WakeState.Idle, c.handle(WakeEvent.Expire))
        assertEquals(1, records.size)
    }
}
