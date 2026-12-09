package io.github.excusemi.pulsesquared.session

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The mark of a background connection window ends with its attempts, however they end. */
class BackgroundConnectionTest {
    @After fun reset() { BackgroundConnection.active = false }

    @Test fun aBackgroundWindowIsMarkedOnlyWhileItsAttemptsRun() = runTest {
        assertEquals(true, BackgroundConnection.during(background = true) { BackgroundConnection.active })
        assertFalse(BackgroundConnection.active)
        assertEquals(false, BackgroundConnection.during(background = false) { BackgroundConnection.active })
    }

    /** Before: an error or a cancellation in the window left the mark on for every later connection. */
    @Test fun anErrorOrACancellationInTheWindowEndsTheMark() = runTest {
        assertTrue(runCatching { BackgroundConnection.during(true) { error("the release failed") } }.isFailure)
        assertFalse(BackgroundConnection.active)
        assertTrue(runCatching { BackgroundConnection.during(true) { throw CancellationException("cancelled") } }.isFailure)
        assertFalse(BackgroundConnection.active)
    }
}
