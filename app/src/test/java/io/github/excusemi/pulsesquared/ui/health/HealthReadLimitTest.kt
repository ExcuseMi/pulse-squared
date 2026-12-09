package io.github.excusemi.pulsesquared.ui.health

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Before: the app gave a background read 3 minutes while the library let it run up to 20 (the workouts first, three
 * attempts). A long read went on, its result was thrown away and the read counted as failed.
 */
class HealthReadLimitTest {
    @Test fun aReadOfFourMinutesIsTaken() = runTest {
        assertEquals("data", awaitHealthRead { delay(4 * 60_000L); "data" })
    }

    @Test fun theLimitIsLongerThanTheLibrarysReadAndStillEnds() = runTest {
        assertTrue(HEALTH_READ_LIMIT_MS > 20 * 60_000L)
        assertNull(awaitHealthRead<String> { delay(HEALTH_READ_LIMIT_MS + 1); "late" })
    }
}
