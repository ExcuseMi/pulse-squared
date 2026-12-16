package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.wakeup.WakeState
import io.github.excusemi.pulsesquared.wakeup.WakeUpAlarmContent
import io.github.excusemi.pulsesquared.wakeup.WakeUpProof
import java.time.Instant
import org.junit.Test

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
    @Test fun stillInBedDark() = picture("wakeup_still_in_bed", true, WakeUpProof.Steps(20, 3), stillInBed = true)
}
