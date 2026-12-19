package io.github.excusemi.pulsesquared.ui.design

import io.github.excusemi.pulsesquared.session.LinkState
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.session.SessionState
import io.github.excusemi.pulsesquared.ui.watchhealth.TideViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * emu477: the Watch sound page opened during a reconnect sent its first reads (42, 15, 16) before the watch's setup of
 * the link. A page's own read waits for the setup ([PageReads]) and gives up when no page of it is on screen.
 */
class PageReadsTest {
    private val ready = SessionState(phase = SessionPhase.Ready(), link = LinkState.UP, watchSetUp = true)
    private val settingUp = ready.copy(watchSetUp = false)
    private val reconnecting = ready.copy(link = LinkState.RECONNECTING, watchSetUp = false)
    private val lost = ready.copy(link = LinkState.LOST, watchSetUp = false)

    @Test fun setUpGoneOrNoSessionReadsAtOnce() = runTest {
        for (s in listOf(ready, lost, SessionState())) {
            val t = testScheduler.currentTime
            assertTrue(PageReads(backgroundScope) { MutableStateFlow(s) }.ready())
            assertEquals(0L, testScheduler.currentTime - t)
        }
        assertTrue("no app graph (a test): at once", PageReads(backgroundScope) { null }.ready())
    }

    @Test fun aReadDuringTheSetupWaitsForItsEnd() = runTest {
        val state = MutableStateFlow(settingUp)
        val reads = PageReads(backgroundScope) { state }
        val r = async { reads.ready() }
        testScheduler.advanceTimeBy(3_000); testScheduler.runCurrent()
        assertFalse("still setting up: no read yet", r.isCompleted)
        state.value = ready
        testScheduler.runCurrent()
        assertTrue(r.await())
    }

    @Test fun aReadOnTheWayBackWaitsForTheLinkThenTheSetup() = runTest {
        val state = MutableStateFlow(reconnecting)
        val reads = PageReads(backgroundScope) { state }
        val r = async { reads.ready() }
        testScheduler.advanceTimeBy(5_000); state.value = settingUp
        testScheduler.advanceTimeBy(5_000); testScheduler.runCurrent()
        assertFalse(r.isCompleted)
        state.value = ready
        testScheduler.runCurrent()
        assertTrue(r.await())
    }

    @Test fun aSetupThatNeverEndsGivesUpAfterItsBudget() = runTest {
        val reads = PageReads(backgroundScope) { MutableStateFlow(settingUp) }
        val t = testScheduler.currentTime
        assertFalse(reads.ready())
        assertEquals(TideViewModel.SETUP_WAIT_MS, testScheduler.currentTime - t)
    }

    @Test fun noPageOnScreenGivesUpAndReadsOnceOneShows() = runTest {
        val state = MutableStateFlow(settingUp)
        val reads = PageReads(backgroundScope) { state }
        var retried = 0
        reads.shown(true)
        val r = async { reads.ready { retried++ } }
        testScheduler.runCurrent()
        reads.shown(false)
        testScheduler.runCurrent()
        assertFalse("the page left: no read behind it", r.await())
        state.value = ready
        testScheduler.runCurrent()
        assertEquals("ready, but no page shows: no read yet", 0, retried)
        reads.shown(true)
        testScheduler.runCurrent()
        assertEquals("shown again: the read it gave up runs once", 1, retried)
        reads.shown(false); reads.shown(true)
        state.value = settingUp; state.value = ready
        testScheduler.runCurrent()
        assertEquals(1, retried)
    }

    /** Review of 22b194dd: a wait that ran out (or a watch judged gone) while the page shows reads once it is ready again. */
    @Test fun aWaitThatRanOutWhileShownReadsWhenTheWatchIsReady() = runTest {
        val state = MutableStateFlow(settingUp)
        val reads = PageReads(backgroundScope) { state }
        var retried = 0
        reads.shown(true)
        assertFalse(reads.ready { retried++ })
        state.value = lost
        testScheduler.advanceTimeBy(60_000); testScheduler.runCurrent()
        assertEquals("still gone: no read", 0, retried)
        state.value = settingUp
        testScheduler.runCurrent()
        assertEquals("back, still setting up: no read", 0, retried)
        state.value = ready
        testScheduler.runCurrent()
        assertEquals(1, retried)

        // Judged gone during the wait: the same.
        state.value = reconnecting
        val r = async { reads.ready { retried++ } }
        testScheduler.runCurrent()
        state.value = lost
        testScheduler.runCurrent()
        assertFalse(r.await())
        state.value = ready
        testScheduler.runCurrent()
        assertEquals(2, retried)
    }

    @Test fun beforeAnyPageSaidItCountsAsShown() = runTest {
        // The view model reads in its init, before its page's first frame tells it.
        val state = MutableStateFlow(settingUp)
        val reads = PageReads(backgroundScope) { state }
        val r = async { reads.ready() }
        testScheduler.advanceTimeBy(1_000); testScheduler.runCurrent()
        assertFalse(r.isCompleted)
        state.value = ready
        testScheduler.runCurrent()
        assertTrue(r.await())
    }

    /**
     * emu479b: the Watch sound page stood on "Reading from the watch" for minutes. A link that keeps going between on
     * its way back and setting up (each change a new budget) still ends the wait, at the total budget, and the read
     * it gave up runs once the watch is ready.
     */
    @Test fun aLinkThatKeepsChangingStillGivesUpAtTheTotalBudget() = runTest {
        val state = MutableStateFlow(reconnecting)
        val reads = PageReads(backgroundScope) { state }
        var retried = 0
        val t = testScheduler.currentTime
        val r = async { reads.ready { retried++ } }
        var i = 0
        while (!r.isCompleted && testScheduler.currentTime - t < 10 * 60_000L) {
            testScheduler.advanceTimeBy(10_000); testScheduler.runCurrent()
            state.value = if (i++ % 2 == 0) settingUp else reconnecting
            testScheduler.runCurrent()
        }
        assertFalse("given up, never waits for ever", r.await())
        val waited = testScheduler.currentTime - t
        assertTrue("at most the total budget, waited $waited", waited <= TideViewModel.LINK_WAIT_MS + TideViewModel.SETUP_WAIT_MS + 10_000)
        assertEquals(0, retried)
        state.value = ready
        testScheduler.runCurrent()
        assertEquals("the watch ready: the read runs once", 1, retried)
    }

    @Test fun theGiveUpLineSaysWhatTheWaitSaw() {
        assertEquals("Page read: gave up waiting for the watch (coming at the start, setting_up at the end); the page shows it as not read, it reads once the watch is ready",
            PageReads.gaveUpLine(io.github.excusemi.pulsesquared.ui.watchhealth.LinkWait.COMING, io.github.excusemi.pulsesquared.ui.watchhealth.LinkWait.SETTING_UP, shown = true, retries = true))
    }
}
