package io.github.excusemi.pulsesquared.wakeup

import io.github.excusemi.pulsesquared.ui.health.WakeWindowReads
import java.time.Duration
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The 4 min reads follow every state the controller commits, also one the service never renders (during a snooze). */
class WakeReadsTest {
    private val alarm = Instant.parse("2026-12-18T07:00:00Z")
    private var now = alarm
    private val lines = mutableListOf<String>()
    private val savedClock = WakeWindowReads.clock
    private val savedLog = WakeWindowReads.log
    private val savedRead = WakeWindowReads.nightRead

    private val port = object : WakeUpController.Port {
        override fun keepRunning() {}
        override fun snoozeAlarm(at: Instant?) {}
        override fun backupAlarm(at: Instant?) {}
        override fun record(r: WakeUpRecord) {}
        override fun capped(alarm: Instant) {}
        override fun missed(alarm: Instant) {}
        override fun replan() {}
        override fun readsOften(on: Boolean) { WakeWindowReads.active = on }
    }

    private val memory = object : WakeUpController.Memory {
        var kept = Wake()
        override fun load() = kept
        override fun save(w: Wake) { kept = w }
    }

    private val controller = WakeUpController(port, memory, { WakeUpMachine(1) { WakeUpProof.Sum(20, 22) } }, { now })

    @Before fun on() {
        WakeWindowReads.reset()
        WakeWindowReads.clock = { now.toEpochMilli() }
        WakeWindowReads.log = { lines += it }
        WakeWindowReads.nightRead = { true }
    }

    @After fun off() {
        WakeWindowReads.reset()
        WakeWindowReads.clock = savedClock
        WakeWindowReads.log = savedLog
        WakeWindowReads.nightRead = savedRead
    }

    /** The alarm rings and is snoozed: the reads go on, said once (the service setting the same value says nothing). */
    private fun ringAndSnooze() {
        controller.handle(WakeEvent.Fire(alarm))
        now += Duration.ofMinutes(1)
        val s = controller.handle(WakeEvent.Snooze)
        assertTrue(s is WakeState.Snoozed)
        WakeWindowReads.active = s.readsOften
        assertTrue(WakeWindowReads.active)
        assertEquals(listOf("Wake-up: the watch is read every 4 min until you are up"), lines)
    }

    @Test fun aRemoteTurnOffDuringASnoozeEndsTheReads() {
        ringAndSnooze()
        now += Duration.ofMinutes(3)
        assertTrue(controller.handle(WakeEvent.TurnOff(remote = true)) is WakeState.Idle)
        assertFalse(WakeWindowReads.active)
        assertEquals(1, lines.count { it == "Wake-up: the watch is read as usual again" })
        assertEquals(2, lines.size)
    }

    @Test fun anExpiryWhileSnoozedEndsTheReads() {
        ringAndSnooze()
        now = alarm + WakeUpMachine.EXPIRE + Duration.ofMinutes(1)
        assertTrue(controller.handle(WakeEvent.Expire) is WakeState.Idle)
        assertFalse(WakeWindowReads.active)
        assertEquals(1, lines.count { it == "Wake-up: the watch is read as usual again" })
        assertEquals(2, lines.size)
    }
}
