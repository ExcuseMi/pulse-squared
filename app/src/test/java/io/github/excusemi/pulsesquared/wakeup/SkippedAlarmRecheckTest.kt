package io.github.excusemi.pulsesquared.wakeup

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Review 12-18 slice 02 M3: a skipped alarm and the phone asleep again: an alarm looks again once asleep for 20 min
 * (the app's 2 min loop does not run in Doze), so the alarm comes back on and rings.
 */
class SkippedAlarmRecheckTest {
    private val alarm = Instant.parse("2026-12-18T06:00:00Z")
    private val upAt = alarm - Duration.ofMinutes(80)
    private val mark = SkipMark(alarm, upAt)
    private fun min(n: Long) = alarm + Duration.ofMinutes(n)

    @Test fun asleepAgainLooksAgainAfterTwentyMinutes() {
        val asleep = min(-70)
        assertEquals(asleep + AlarmSkip.ASLEEP_AGAIN + AlarmSkip.RECHECK_SLACK, AlarmSkip.recheckAt(min(-69), listOf(mark), asleep))
    }

    @Test fun noLookWithoutReasonOrTooLate() {
        assertNull("not asleep", AlarmSkip.recheckAt(min(-69), listOf(mark), null))
        assertNull("asleep before the wake-up that skipped it", AlarmSkip.recheckAt(min(-69), listOf(mark), upAt - Duration.ofMinutes(1)))
        assertNull("back on already", AlarmSkip.recheckAt(min(-69), listOf(mark.copy(backOnAt = min(-50))), min(-70)))
        assertNull("the look would come after the alarm", AlarmSkip.recheckAt(min(-12), listOf(mark), min(-15)))
        assertNull("asleep 20 min already: this is the look", AlarmSkip.recheckAt(min(-49), listOf(mark), min(-70)))
    }
}
