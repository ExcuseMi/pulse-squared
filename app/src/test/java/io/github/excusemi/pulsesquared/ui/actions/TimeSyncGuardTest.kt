package io.github.excusemi.pulsesquared.ui.actions

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The time action runs without a screen: a time sync that failed must not end the app (and with it the watch link). */
class TimeSyncGuardTest {
    @Test fun aSyncThatReachedTheWatchIsTrue() = runTest { assertTrue(timeSyncOrLog { }) }

    @Test fun aFailedSyncIsFalseAndThrowsNothing() = runTest {
        assertFalse(timeSyncOrLog { throw org.avmedia.gshockapi.io.TimeSyncFailed("read 1E01: The watch did not answer within 10 s.") })
        assertFalse(timeSyncOrLog { error("no link") })
    }

    @Test fun aCancellationStaysOne() = runTest {
        assertTrue(runCatching { timeSyncOrLog { throw CancellationException("gone") } }.exceptionOrNull() is CancellationException)
    }
}
