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

/**
 * Two LifeLog reads 66 s apart on one link: the read left for the next link waited behind the screen's read of that same
 * link and then read again. A read stored on this link less than [BackgroundHealthSync.RECENT_ON_LINK_MS] ago is that read.
 */
class ReadOnThisLinkTest {
    private val up = 1_000_000L

    @Test fun aReadOfThisLinkMinutesAgoIsTheLeftRead() {
        assertTrue(BackgroundHealthSync.readOnLink(storedAtMs = up + 30_000, linkUpMs = up, now = up + 96_000))
        // Before this link, or long ago, or no link: it reads.
        assertFalse(BackgroundHealthSync.readOnLink(storedAtMs = up - 1, linkUpMs = up, now = up + 96_000))
        assertFalse(BackgroundHealthSync.readOnLink(storedAtMs = up + 30_000, linkUpMs = up, now = up + 30_000 + BackgroundHealthSync.RECENT_ON_LINK_MS))
        assertFalse(BackgroundHealthSync.readOnLink(storedAtMs = up + 30_000, linkUpMs = null, now = up + 96_000))
        assertFalse(BackgroundHealthSync.readOnLink(storedAtMs = null, linkUpMs = up, now = up + 96_000))
    }

    @Test fun aLeftReadDoneByAnotherReadMeanwhileReadsNoMore() = runBlocking {
        var attempts = 0
        var done = false
        val ran = BackgroundHealthSync.leftRead({ attempts++; done = true; Outcome.BUSY }, {}, 10, readAlready = { done })
        assertTrue(ran)
        assertEquals(1, attempts)
    }
}
