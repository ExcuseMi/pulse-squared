package io.github.excusemi.pulsesquared.session

import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The update's install ends the process: every watch link is ended first, after a running transfer, never mid-link. */
class LinksBeforeInstallTest {
    @org.junit.After fun tearDown() = LinksBeforeInstall.release()

    @Test
    fun everyLinkEndsBeforeTheInstall() = runTest {
        val ended = mutableListOf<String>()
        LinksBeforeInstall.end(setOf("AA:BB", "CC:DD"), transferRuns = { false }, disconnect = { ended += it }, log = {})
        assertEquals(listOf("AA:BB", "CC:DD"), ended)
    }

    @Test
    fun aRunningTransferIsLetFinishFirst() = runTest {
        val transferUntil = 10_000L
        var endedAt = -1L
        LinksBeforeInstall.end(setOf("AA:BB"), transferRuns = { currentTime < transferUntil }, disconnect = { endedAt = currentTime }, log = {})
        assertTrue("ended at $endedAt", endedAt >= transferUntil)
        assertTrue(endedAt < transferUntil + LinksBeforeInstall.POLL_MS + 1)
    }

    @Test
    fun aTransferThatDoesNotEndIsEndedAfterTheLimit() = runTest {
        var endedAt = -1L
        val lines = mutableListOf<String>()
        LinksBeforeInstall.end(setOf("AA:BB"), transferRuns = { true }, disconnect = { endedAt = currentTime }, log = { lines += it })
        assertEquals(LinksBeforeInstall.TRANSFER_WAIT_MS, endedAt)
        assertTrue(lines.single(), lines.single().contains("a transfer still ran"))
    }

    @Test
    fun noLinkNothingToEnd() = runTest {
        val lines = mutableListOf<String>()
        LinksBeforeInstall.end(emptySet(), transferRuns = { true }, disconnect = { error("no link") }, log = { lines += it })
        assertTrue(lines.isEmpty())
        assertEquals(0L, currentTime)
    }

    /** The system's install step took minutes and the watch was connected again meanwhile: connects are held for it. */
    @Test
    fun connectsAreHeldFromTheEndOfTheLinksForAtMostThreeMinutes() = runTest {
        var now = 1_000_000L
        LinksBeforeInstall.clock = { now }
        try {
            LinksBeforeInstall.release()
            assertFalse(LinksBeforeInstall.holds())
            LinksBeforeInstall.end(setOf("AA:BB"), transferRuns = { false }, disconnect = {}, log = {})
            assertTrue("held while the install runs", LinksBeforeInstall.holds())
            now += 150_000L
            assertTrue("still held 2.5 min later", LinksBeforeInstall.holds())
            now += LinksBeforeInstall.HOLD_MS
            assertFalse("an install that did not happen lets the app connect again", LinksBeforeInstall.holds())
        } finally {
            LinksBeforeInstall.release()
            LinksBeforeInstall.clock = System::currentTimeMillis
        }
    }

    /** Android refuses the install (Install unknown apps off): the links stay, nothing is held, the installer opens. */
    @Test
    fun aRefusedInstallLeavesTheLinksAlone() = runTest {
        val steps = mutableListOf<String>()
        LinksBeforeInstall.install(allowed = false, end = { steps += "end" }, session = { steps += "session"; true }, fallback = { steps += "fallback" })
        assertEquals(listOf("fallback"), steps)
        assertFalse(LinksBeforeInstall.holds())
    }

    @Test
    fun anAllowedInstallEndsTheLinksFirst() = runTest {
        val steps = mutableListOf<String>()
        LinksBeforeInstall.install(allowed = true, end = { steps += "end" }, session = { steps += "session"; false }, fallback = { steps += "fallback" })
        assertEquals(listOf("end", "session", "fallback"), steps)
    }

    /** Every connect trigger during the hold logged the held line again: now once per hold and watch. */
    @Test
    fun theHeldLineIsDueOncePerHoldAndWatch() {
        var now = 1_000_000L
        LinksBeforeInstall.clock = { now }
        try {
            LinksBeforeInstall.hold()
            assertTrue(LinksBeforeInstall.firstNotice("AA:BB"))
            assertFalse(LinksBeforeInstall.firstNotice("AA:BB"))
            assertTrue("another watch has its own line", LinksBeforeInstall.firstNotice("CC:DD"))
            now += 90_000L
            assertFalse(LinksBeforeInstall.firstNotice("AA:BB"))
            LinksBeforeInstall.hold()
            assertTrue("a new hold logs again", LinksBeforeInstall.firstNotice("AA:BB"))
        } finally {
            LinksBeforeInstall.clock = System::currentTimeMillis
        }
    }

    @Test
    fun theHeldLineSaysItWaitsThenConnects() {
        val line = LinksBeforeInstall.heldLine("GBX-H5600")
        assertEquals("Link: GBX-H5600 waits for the app's update to install (held at most 3 min), then connects", line)
        assertFalse(line.contains("try"))
    }
}
