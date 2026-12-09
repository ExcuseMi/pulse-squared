package io.github.excusemi.pulsesquared.ui.health

import io.github.excusemi.pulsesquared.ui.health.HealthReadScheduler.Outcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A read left for the next link ([BackgroundHealthSync.leftRead]): the mark goes only once a read ran. */
class LeftReadTest {
    private fun left(vararg outcomes: Outcome?, tries: Int = 10): Pair<Boolean, Int> = runBlocking {
        var n = 0
        var waits = 0
        val ran = BackgroundHealthSync.leftRead({ outcomes.getOrElse(n++) { Outcome.BUSY } }, { waits++ }, tries)
        ran to waits
    }

    @Test fun aBusyWatchAtLinkUpIsTriedAgainUntilTheReadRuns() {
        assertEquals(true to 2, left(Outcome.BUSY, Outcome.BUSY, Outcome.OK))
    }

    @Test fun aFailedReadRanAndUsesTheMark() {
        assertTrue(left(Outcome.FAILED).first)
    }

    @Test fun noLinkKeepsTheMark() {
        assertFalse(left(Outcome.BUSY, null).first)
    }

    @Test fun busyEveryTryKeepsTheMark() {
        assertEquals(false to 2, left(tries = 3))
    }
}
