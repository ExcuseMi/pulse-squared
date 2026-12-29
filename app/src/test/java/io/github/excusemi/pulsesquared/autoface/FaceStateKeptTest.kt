package io.github.excusemi.pulsesquared.autoface

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The face's state is not written at every minute of its clock, and the steps after read the same as when it was. */
class FaceStateKeptTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private val start = ZonedDateTime.of(2026, 3, 3, 21, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val min = 60_000L

    /** What happens at a minute after 21:00; the clock steps at every other. [shift]: the morning's inputs move around 05:00. */
    private fun input(m: Int, shift: Int): AutoFaceInput {
        val at = start + m * min
        return when (m - shift) {
            120 -> AutoFaceInput.Sleep(at, true, at - 5 * min)
            478 -> AutoFaceInput.Values(at, 30, 55, sleepDate = "2026-03-04", sleepScore = 80)
            481 -> AutoFaceInput.Sleep(at, false)
            484 -> AutoFaceInput.Values(at, 200, 62, sleepDate = "2026-03-04", sleepScore = 81)
            else -> AutoFaceInput.Tick(at)
        }
    }

    @Test fun theNightAndTheMorningGoAsWithEachMinuteKept() {
        for (shift in -8..8) {
            val first = AutoFaceState(tick = start - min, wokeUpAt = start - 800 * min, steps = 5_000, hr = 65, wornAt = start - min, sleepDate = "2026-03-03", sleepBefore = "2026-03-02")
            var each = first
            var kept = first
            var writes = 0
            for (m in 0 until 14 * 60) {
                val i = input(m, shift)
                each = FaceFacts.step(each, i, zone, 120 to 100, slept = true)
                // Read from the store at every step, as the runner does: the same as a restart at that minute.
                val next = FaceFacts.step(kept, i, zone, 120 to 100, slept = true)
                assertEquals("minute $m, shift $shift", each, next)
                if (FaceFacts.toKeep(kept, next)) { kept = next; writes++ }
            }
            assertTrue("$writes writes in 14 hours", writes < 14 * 4 + 10)
        }
    }
}
