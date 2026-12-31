package io.github.excusemi.pulsesquared.wakeup

import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The path from the alarm's broadcast to the ringing and back, with fakes for Android. */
class WakeUpControllerTest {
    private val alarm = Instant.parse("2026-11-27T05:45:00Z")
    private var now = alarm

    private class FakePort : WakeUpController.Port {
        val calls = mutableListOf<String>()
        var snooze: Instant? = null
        var backup: Instant? = null
        val records = mutableListOf<WakeUpRecord>()
        override fun keepRunning() { calls += "run" }
        override fun snoozeAlarm(at: Instant?) { calls += "snooze:$at"; snooze = at }
        override fun backupAlarm(at: Instant?) { backup = at }
        override fun record(r: WakeUpRecord) { records += r; calls += "record" }
        override fun log(line: ((Instant) -> String) -> String?) { line { it.toString() }?.let { calls += "log:$it" } }
        override fun capped(alarm: Instant) { calls += "capped" }
        override fun missed(alarm: Instant) { calls += "missed" }
        override fun replan() { calls += "replan" }
        override fun likelyUp(alarm: Instant, up: Instant, why: String) { calls += "up:$up" }
    }

    private class FakeMemory(var kept: String? = null) : WakeUpController.Memory {
        override fun load() = WakeCodec.decode(kept)
        override fun save(w: Wake) { kept = WakeCodec.encode(w) }
    }

    private val port = FakePort()
    private val memory = FakeMemory()
    private fun controller() = WakeUpController(port, memory, { WakeUpMachine(1) { WakeUpProof.Sum(20, 22) } }, { now })

    /** What the receiver hands on for a broadcast. */
    private fun broadcast(c: WakeUpController, action: String, at: Instant?) =
        c.handle(WakeUpRuntime.eventOf(action, at?.toEpochMilli() ?: 0)!!)

    /** Alarm 05:45, window 05:15: heart rate is no sign; phone unlocked 05:30 then phone steps 05:32: likely up, told to the app; the window stays open. */
    @Test fun likelyUpInTheWindowKeepsTheAlarm() {
        val c = WakeUpController(port, memory, { WakeUpMachine(1) { WakeUpProof.Sum(20, 22) } }, { now })
        now = alarm - Duration.ofMinutes(30); c.handle(WakeEvent.Window(alarm))
        now = alarm - Duration.ofMinutes(15); c.handle(WakeEvent.Sign(true, what = "phone unlocked", kind = SignKind.PHONE_USE))
        assertTrue(c.state.value is WakeState.Early)
        // Kept across a restart of the process.
        val again = WakeUpController(port, memory, { WakeUpMachine(1) { WakeUpProof.Sum(20, 22) } }, { now })
        now = alarm - Duration.ofMinutes(13); again.handle(WakeEvent.Sign(true, what = "phone steps", kind = SignKind.PHONE_STEPS))
        assertTrue(again.state.value is WakeState.Early)
        assertEquals(listOf("up:${alarm - Duration.ofMinutes(13)}"), port.calls.filter { it.startsWith("up:") })
        now = alarm
        assertTrue(again.handle(WakeEvent.Fire(alarm)) is WakeState.Ringing)
    }

    @Test fun receiverToRingingOnce() {
        val c = controller()
        val s = broadcast(c, WakeUpRuntime.ACTION_FIRE, alarm)
        assertTrue(s is WakeState.Ringing)
        assertEquals(s, c.state.value)
        assertEquals(listOf("run", "replan"), port.calls)
        assertEquals(alarm + WakeUpMachine.CAP, port.backup)
        // The same broadcast again (Android may deliver twice, a restore sets it again): no second ringing or plan.
        port.calls.clear()
        broadcast(c, WakeUpRuntime.ACTION_FIRE, alarm)
        assertEquals(listOf("run"), port.calls)
        // A broadcast without its alarm time is no event.
        assertNull(WakeUpRuntime.eventOf(WakeUpRuntime.ACTION_FIRE, 0))
        assertNull(WakeUpRuntime.eventOf("android.intent.action.BOOT_COMPLETED", 0))
    }

    @Test fun aNewProcessContinuesWhereTheOldOneWas() {
        broadcast(controller(), WakeUpRuntime.ACTION_FIRE, alarm)
        // The process was killed while ringing: a new controller reads the kept state and does not ring a second alarm.
        val again = controller()
        assertTrue(again.state.value is WakeState.Ringing)
        port.calls.clear()
        broadcast(again, WakeUpRuntime.ACTION_FIRE, alarm)
        assertEquals(listOf("run"), port.calls)
    }

    @Test fun snoozeAndDismissHappenOnce() {
        val c = controller()
        broadcast(c, WakeUpRuntime.ACTION_FIRE, alarm)
        now = alarm + Duration.ofMinutes(1)
        c.handle(WakeEvent.Snooze)
        c.handle(WakeEvent.Snooze)
        assertEquals(1, port.calls.count { it.startsWith("snooze:2") })
        assertEquals(now + WakeUpMachine.SNOOZE, port.snooze)
        assertNull(port.backup)
        // The snooze alarm ends it: ringing again, no snoozes left, the snooze alarm is gone.
        now += WakeUpMachine.SNOOZE
        val s = broadcast(c, WakeUpRuntime.ACTION_TICK, null) as WakeState.Ringing
        assertEquals(0, s.snoozesLeft)
        assertNull(port.snooze)
        c.handle(WakeEvent.Snooze)
        assertTrue(c.state.value is WakeState.Ringing)
        // Dismissed by the proof; a second answer changes nothing.
        c.handle(WakeEvent.Proof(WakeUpProof.Sum(20, 22).submit(42)))
        val checking = c.state.value as WakeState.Checking
        c.handle(WakeEvent.Proof(WakeUpProof.Sum(20, 22).submit(42)))
        assertEquals(checking, c.state.value)
        assertEquals(now + WakeUpMachine.QUIET, port.backup)
    }

    @Test fun reallyUpRecordsOnceAndRingsAgain() {
        val c = controller()
        broadcast(c, WakeUpRuntime.ACTION_FIRE, alarm)
        c.handle(WakeEvent.Proof(WakeUpProof.Sum(20, 22).submit(42)))
        now = alarm + WakeUpMachine.QUIET
        // The backup alarm of the deadline (the process may be gone): "Still in bed?".
        val again = broadcast(c, WakeUpRuntime.ACTION_TICK, null) as WakeState.Ringing
        assertTrue(again.stillInBed)
        c.handle(WakeEvent.Proof(WakeUpProof.Sum(20, 22).submit(42)))
        now += Duration.ofMinutes(1)
        c.handle(WakeEvent.Sign(strong = true))
        for (m in listOf(4L, 8L, 12L)) { now = alarm + WakeUpMachine.QUIET + Duration.ofMinutes(m); c.handle(WakeEvent.Sign(strong = false)) }
        now = alarm + WakeUpMachine.QUIET + WakeUpMachine.CHECK
        c.handle(WakeEvent.Tick)
        c.handle(WakeEvent.Tick)
        assertEquals(listOf(WakeUpRecord(alarm, alarm + WakeUpMachine.QUIET + Duration.ofMinutes(1))), port.records)
        assertEquals(WakeState.Idle, c.state.value)
        assertNull(port.backup)
    }

    /** What ended the check is logged before the morning's result, so the log reads cause, then effect. */
    @Test fun theCheckLineComesBeforeTheResult() {
        val c = WakeUpController(port, memory, { WakeUpMachine(1, awakeCheck = true) { WakeUpProof.Sum(20, 22) } }, { now })
        broadcast(c, WakeUpRuntime.ACTION_FIRE, alarm)
        c.handle(WakeEvent.Proof(WakeUpProof.Sum(20, 22).submit(42)))
        now = alarm + WakeUpMachine.QUIET
        c.handle(WakeEvent.Tick)
        port.calls.clear()
        now += Duration.ofSeconds(35)
        c.handle(WakeEvent.NoMoreAsks)
        val order = port.calls.filter { it == "record" || it.startsWith("log:") }
        assertEquals(2, order.size)
        assertTrue(order[0], order[0].startsWith("log:Wake-up: awake check ended: don't ask again"))
        assertEquals("record", order[1])
    }

    @Test fun ringingNeverGoesOnForever() {
        val c = controller()
        broadcast(c, WakeUpRuntime.ACTION_FIRE, alarm)
        now = alarm + WakeUpMachine.CAP
        c.handle(WakeEvent.Tick)
        assertEquals(WakeState.Idle, c.state.value)
        assertTrue("capped" in port.calls)
        assertEquals(listOf(WakeUpRecord(alarm, null)), port.records)
    }

    @Test fun lateBroadcastIsMissedNotRung() {
        val c = controller()
        now = alarm + Duration.ofHours(2)
        broadcast(c, WakeUpRuntime.ACTION_FIRE, alarm)
        assertEquals(WakeState.Idle, c.state.value)
        assertEquals(listOf("missed", "replan"), port.calls)
    }

    /** Boot (or a new time zone, an update): the next alarm is set again, the one that rang is skipped. */
    @Test fun bootPlansAgain() {
        class Clock : WakeUpScheduler.Port {
            var allowed = true
            var set: Pair<Instant, Instant?>? = null
            var exact = true
            /** Android refuses at the call what it allowed a moment before. */
            var refused = false
            var cancelled = 0
            override fun canSchedule() = allowed
            override fun set(alarm: Instant, window: Instant?, phone: Boolean, exact: Boolean): Boolean { set = alarm to window; this.exact = exact; return exact && !refused }
            override fun cancel() { cancelled++; set = null }
        }
        val clock = Clock()
        val alarms = listOf(WakeAlarm("a", time = LocalTime.of(6, 45), free = io.github.excusemi.pulsesquared.smartalarm.FreeRule(io.github.excusemi.pulsesquared.smartalarm.Mode.OTHER, 8 * 60 + 30),
            level = WakeLevel.WATCH_THEN_PHONE, window = 15))
        fun replan(at: ZonedDateTime, list: List<WakeAlarm> = alarms, last: Instant? = null) = WakeUpScheduler(clock).replan(at, list, emptyList(), FreeDays(), emptyList(), last)
        val boot = ZonedDateTime.parse("2026-11-26T23:00:00+01:00[Europe/Brussels]")
        assertTrue(replan(boot) is WakeUpScheduler.Result.Planned)
        assertEquals(alarm to alarm - Duration.ofMinutes(15), clock.set)
        // Booted inside the window: the alarm is set, the window opens now (no alarm in the past).
        replan(ZonedDateTime.parse("2026-11-27T06:35:00+01:00[Europe/Brussels]"))
        assertEquals(alarm to null, clock.set)
        // It rang early already: the next is Saturday's.
        replan(ZonedDateTime.parse("2026-11-27T06:35:00+01:00[Europe/Brussels]"), last = alarm)
        assertEquals(Instant.parse("2026-11-28T07:30:00Z"), clock.set?.first)
        // Without the permission it is set anyway, inexact (it may be late), and the page is told.
        clock.allowed = false
        assertTrue(replan(boot) is WakeUpScheduler.Result.NotAllowed)
        assertEquals(alarm, clock.set?.first)
        assertFalse(clock.exact)
        // Allowed, but refused when it was set: told the same way.
        clock.allowed = true
        clock.refused = true
        assertTrue(replan(boot) is WakeUpScheduler.Result.NotAllowed)
        assertTrue(replan(boot, emptyList()) is WakeUpScheduler.Result.Off)
    }
}
