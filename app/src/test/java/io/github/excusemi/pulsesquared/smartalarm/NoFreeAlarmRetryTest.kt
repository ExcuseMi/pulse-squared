package io.github.excusemi.pulsesquared.smartalarm

import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Review 12-18 slice 02 M2: no free alarm on the watch for the backup is no timed retry (it read the watch every 10 min,
 * the quiet night too, for ever); it is still a miss the person is told about.
 */
class NoFreeAlarmRetryTest {
    private val miss = WakeWriteRetry.Miss.NO_FREE_ALARM

    @Test fun noTimedRetry() {
        assertFalse(WakeWriteRetry.timed(miss))
        assertTrue(WakeWriteRetry.timed(WakeWriteRetry.Miss.NOT_WRITTEN))
        assertTrue(WakeWriteRetry.timed(WakeWriteRetry.Miss.NOT_READ))
    }

    @Test fun itsLineAndTheEveningCheck() {
        assertEquals(
            "no free alarm on the watch for the backup (attempt 1), kept as pending: " +
                "no timed retry, tried again at the next connection, the hourly check or a change of the plan",
            WakeWriteRetry.missLine(miss, 1, Duration.ofSeconds(30), timed = false, queued = false),
        )
        assertTrue(WakeWriteRetry.warns(miss, 1))
        assertFalse(WakeWriteRetry.warns(miss, 2))
        assertTrue(WakeWriteRetry.plansEveningCheck(miss, 1, retrySoon = false))
    }
}

/** Review fix: no free alarm for the backup does not take the smart alarm's own retries away. */
class NoFreeAlarmWithSmartMissTest {
    @Test fun theSmartAlarmsMissKeepsItsRetry() {
        val m = WakeWriteRetry.Miss.entries
        assertEquals(WakeWriteRetry.Miss.NOT_READ, WakeWriteRetry.withBackup(WakeWriteRetry.Miss.NOT_READ, WakeWriteRetry.Miss.NO_FREE_ALARM))
        assertEquals(WakeWriteRetry.Miss.NOT_WRITTEN, WakeWriteRetry.withBackup(WakeWriteRetry.Miss.NOT_WRITTEN, WakeWriteRetry.Miss.NO_FREE_ALARM))
        assertTrue(WakeWriteRetry.timed(WakeWriteRetry.withBackup(WakeWriteRetry.Miss.NOT_READ, WakeWriteRetry.Miss.NO_FREE_ALARM)))
        assertEquals("the only miss", WakeWriteRetry.Miss.NO_FREE_ALARM, WakeWriteRetry.withBackup(null, WakeWriteRetry.Miss.NO_FREE_ALARM))
        assertEquals("a backup write the watch did not take", WakeWriteRetry.Miss.NOT_WRITTEN, WakeWriteRetry.withBackup(WakeWriteRetry.Miss.NOT_READ, WakeWriteRetry.Miss.NOT_WRITTEN))
        assertEquals(3, m.size)
    }
}
