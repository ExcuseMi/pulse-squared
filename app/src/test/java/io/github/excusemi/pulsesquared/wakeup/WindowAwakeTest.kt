package io.github.excusemi.pulsesquared.wakeup

import io.github.excusemi.pulsesquared.phoneevents.AwakeSigns
import io.github.excusemi.pulsesquared.phoneevents.SleepDetector
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Known awake in the watch's early window: up on its own, without a second kind of sign. */
class WindowAwakeTest {
    private val alarm = Instant.parse("2026-03-14T06:30:00Z")
    private fun min(n: Long) = alarm + Duration.ofMinutes(n)
    private val proof = WakeUpProof.Sum(3, 4)

    @Test fun knownAwakeAloneStandsTheAlarmDown() {
        val wm = WakeUpMachine(snoozes = 1, watchFirst = true) { proof }
        val early = wm.window(Wake(), alarm, min(-30)).wake
        val up = wm.sign(early, min(-20), strong = true, kind = SignKind.AWAKE).wake
        val s = up.state as WakeState.Checking
        assertTrue(s.byWatch)
        assertEquals(min(-20), s.firstSign)
        // Counted as rung: the alarm at its time does not ring.
        assertEquals(alarm, up.lastFired)
        assertTrue(wm.fire(up, alarm, alarm).wake.state is WakeState.Checking)
    }

    @Test fun knownAwakeWithTheAwakeCheckStartsIt() {
        val wm = WakeUpMachine(snoozes = 1, watchFirst = true, watchConnected = true, awakeCheck = true) { proof }
        val early = wm.window(Wake(), alarm, min(-30)).wake
        assertTrue(wm.sign(early, min(-5), strong = true, kind = SignKind.AWAKE).wake.state is WakeState.AwakeCheck)
    }

    @Test fun phoneUseAloneStillWaitsForASecondKind() {
        val wm = WakeUpMachine(snoozes = 1, watchFirst = true) { proof }
        val early = wm.window(Wake(), alarm, min(-30)).wake
        assertTrue(wm.sign(early, min(-20), strong = true, kind = SignKind.PHONE_USE).wake.state is WakeState.Early)
    }

    /** 02-M4: the phone used once in the window is one kind of sign: the alarm still rings; other awake signs stand it down. */
    @Test fun thePhoneUsedOnceIsOneKindOnly() {
        assertEquals(SignKind.PHONE_USE, WakeSigns.awakeKind(AwakeSigns.BASIS_PHONE_USED))
        assertEquals(SignKind.AWAKE, WakeSigns.awakeKind(AwakeSigns.BASIS_NIGHT_READ))
        assertEquals(SignKind.AWAKE, WakeSigns.awakeKind(SleepDetector.BASIS_SEGMENT))
        assertEquals("not known: as the phone used", SignKind.PHONE_USE, WakeSigns.awakeKind(null))
        val wm = WakeUpMachine(snoozes = 1, watchFirst = true) { proof }
        val early = wm.window(Wake(), alarm, min(-30)).wake
        val used = wm.sign(early, min(-25), strong = true, kind = WakeSigns.awakeKind(AwakeSigns.BASIS_PHONE_USED)).wake
        assertTrue(used.state is WakeState.Early)
        assertTrue("the alarm rings at its time", wm.fire(used, alarm, alarm).wake.state !is WakeState.Checking)
    }

    @Test fun theLineNamesTheSign() {
        val calls = mutableListOf<String>()
        val port = object : WakeUpController.Port {
            override fun keepRunning() {}
            override fun snoozeAlarm(at: Instant?) {}
            override fun backupAlarm(at: Instant?) {}
            override fun record(r: WakeUpRecord) {}
            override fun capped(alarm: Instant) {}
            override fun missed(alarm: Instant) {}
            override fun replan() {}
            override fun upInWindow(alarm: Instant, up: Instant, why: String) { calls += "up:$why" }
            override fun proven(alarm: Instant, why: String) { calls += "proven:$why" }
        }
        var kept = Wake(WakeState.Early(alarm))
        val memory = object : WakeUpController.Memory {
            override fun load() = kept
            override fun save(w: Wake) { kept = w }
        }
        val c = WakeUpController(port, memory, { WakeUpMachine(1, watchFirst = true) { proof } }, { min(-20) })
        c.handle(WakeEvent.Sign(true, what = WakeSigns.awakeWhat(AwakeSigns.BASIS_NIGHT_READ), kind = SignKind.AWAKE))
        assertEquals(listOf("up:awake: the watch's night read", "proven:up in the window (awake: the watch's night read)"), calls)
        assertTrue(kept.state is WakeState.Checking)
    }

    @Test fun aPairStillSaysTwoKinds() {
        assertEquals(WakeSleep.PAIR, WakeSleep.windowWhy(WakeEvent.Sign(true, what = "phone steps", kind = SignKind.PHONE_STEPS)))
    }

    @Test fun theSourceOfTheAwake() {
        assertEquals("awake: phone in use", WakeSigns.awakeWhat(AwakeSigns.BASIS_PHONE_USED))
        assertEquals("awake: the Sleep API's night segment", WakeSigns.awakeWhat(SleepDetector.BASIS_SEGMENT))
        assertEquals("awake: the phone's sleep detection", WakeSigns.awakeWhat(SleepDetector.BASIS_PHONE))
        assertEquals("awake: the phone's sleep state", WakeSigns.awakeWhat(null))
    }
}
