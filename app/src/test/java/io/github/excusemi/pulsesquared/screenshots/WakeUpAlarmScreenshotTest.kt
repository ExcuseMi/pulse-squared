package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.wakeup.WakeState
import io.github.excusemi.pulsesquared.wakeup.WakeUpAlarmContent
import io.github.excusemi.pulsesquared.wakeup.WakeUpProof
import java.time.Instant
import org.junit.Test
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithText

/** The ringing screen with each proof, and the gentle "Still in bed?" of the check after it. */
class WakeUpAlarmScreenshotTest : ScreenshotTest() {
    private val alarm = Instant.parse("2026-11-27T05:45:00Z")
    private val now = java.time.ZonedDateTime.parse("2026-11-27T06:47:00+01:00[Europe/Amsterdam]")

    private fun picture(name: String, dark: Boolean, proof: WakeUpProof, snoozes: Int = 2, stillInBed: Boolean = false, watch: Boolean = true) {
        val state = WakeState.Ringing(alarm, alarm, proof, snoozes, stillInBed, if (stillInBed) 1 else 0)
        snap(name, dark) { WakeUpAlarmContent(state, "06:45", watchConnected = watch, now = now) }
    }

    @Test fun stepsLight() = picture("wakeup_ring_steps", false, WakeUpProof.Steps(20, 7))
    @Test fun stepsDark() = picture("wakeup_ring_steps", true, WakeUpProof.Steps(20, 7))
    @Test fun uprightLight() = picture("wakeup_ring_upright", false, WakeUpProof.Upright(alarm, 6_000), snoozes = 1)
    @Test fun uprightDark() = picture("wakeup_ring_upright", true, WakeUpProof.Upright(alarm, 6_000), snoozes = 1)
    @Test fun sumLight() = picture("wakeup_ring_sum", false, WakeUpProof.Sum(37, 48, wrong = true), snoozes = 0)
    @Test fun sumDark() = picture("wakeup_ring_sum", true, WakeUpProof.Sum(37, 48, wrong = true), snoozes = 0)
    @Test fun watchLight() = picture("wakeup_ring_watch", false, WakeUpProof.WatchButton(3, 1))
    @Test fun watchDark() = picture("wakeup_ring_watch", true, WakeUpProof.WatchButton(3, 1))
    @Test fun watchLostLight() = picture("wakeup_ring_watch_lost", false, WakeUpProof.WatchButton(3, 0), watch = false)
    @Test fun stillInBedLight() = picture("wakeup_still_in_bed", false, WakeUpProof.Steps(20, 3), stillInBed = true)
    /**
     * The snooze button and the log give the same count: snoozes left after this one. With 2 snoozes the button says
     * 1 more, the log after the tap says 1 more; the last one says so.
     */
    @Test fun snoozeButtonAndLogAgree() {
        val m = io.github.excusemi.pulsesquared.wakeup.WakeUpMachine(snoozes = 2) { WakeUpProof.Steps(20, 0) }
        val mins = io.github.excusemi.pulsesquared.wakeup.WakeUpMachine.SNOOZE.toMinutes()
        var w = m.fire(io.github.excusemi.pulsesquared.wakeup.Wake(), alarm, alarm).wake
        val ringing = w.state as WakeState.Ringing
        var shown by androidx.compose.runtime.mutableStateOf(ringing)
        composeRule.setContent { WakeUpAlarmContent(shown, "06:45", watchConnected = true, now = now) }
        composeRule.onNodeWithText("Snooze $mins min (1 more after this)").assertExists()
        val snoozed = m.snooze(w, alarm.plusSeconds(60)).wake
        val line = io.github.excusemi.pulsesquared.wakeup.CheckLog.line(w.state, snoozed.state, io.github.excusemi.pulsesquared.wakeup.WakeEvent.Snooze, alarm.plusSeconds(60)) { "07:00" }!!
        org.junit.Assert.assertTrue(line, line.endsWith("1 more snooze after this one"))
        w = m.tick(snoozed, (snoozed.state as WakeState.Snoozed).until).wake
        shown = w.state as WakeState.Ringing
        composeRule.onNodeWithText("Snooze $mins min (last time)").assertExists()
        val last = m.snooze(w, alarm.plusSeconds(1200)).wake
        val lastLine = io.github.excusemi.pulsesquared.wakeup.CheckLog.line(w.state, last.state, io.github.excusemi.pulsesquared.wakeup.WakeEvent.Snooze, alarm.plusSeconds(1200)) { "07:15" }!!
        org.junit.Assert.assertTrue(lastLine, lastLine.endsWith("0 more snoozes after this one"))
    }

    @Test fun stillInBedDark() = picture("wakeup_still_in_bed", true, WakeUpProof.Steps(20, 3), stillInBed = true)
}
