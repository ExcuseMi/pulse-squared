package io.github.excusemi.pulsesquared.ui.health

import org.avmedia.gshockapi.io.WatchDataTap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The LifeLog reads besides the timers: the watch's own 0x28 with LifeLog waiting, and the second read after a long gap. */
class LifeLogTriggersTest {
    private var now = 1_000_000L
    private val lines = mutableListOf<String>()
    private val started = mutableListOf<String>()
    private val key = { a: String -> "key-$a" }

    @Before fun on() {
        LifeLogTriggers.reset()
        LifeLogTriggers.clock = { now }
        LifeLogTriggers.log = { lines += it }
    }

    @After fun off() {
        LifeLogTriggers.reset()
        LifeLogTriggers.clock = System::currentTimeMillis
    }

    private fun read(kind: String, b7: Int, b8: Int, b9: Int, watch: String = "AA") =
        WatchDataTap.Read(kind, byteArrayOf(0x28, 5, 0x20, 0, 0, 0xFA.toByte(), 0, b7.toByte(), b8.toByte(), b9.toByte()), null, code = 0x28, watch = watch)

    private fun on(r: WatchDataTap.Read) = LifeLogTriggers.onRead(r, key) { started += it }

    /**
     * The flow of BackgroundHealthSync after a read that stopped early: [skipAfterEarlyStop], then [followUp] with the
     * 0x28 read after it. True: the rest is read at once.
     */
    private fun afterStall(previousOk: Long, b9: Int?): Boolean =
        !LifeLogTriggers.skipAfterEarlyStop("k", stoppedEarly = true, nowMs = now) &&
            LifeLogTriggers.followUp("k", previousOk, b9?.let { cond(it) }, nowMs = now)

    /** A read that stalled with LifeLog still waiting is read again, after the wait or at the next link (not at once). */
    @Test fun aReadThatStalledIsReadAgainAfterAWaitWhileLifeLogWaits() {
        assertTrue(afterStall(previousOk = now - 900_000L, b9 = 1))
        assertEquals(60_000L, LifeLogTriggers.AFTER_STALL_WAIT_MS)
        assertEquals(
            "LifeLog read again in 60 s or at the next link: the read stopped early (stalled), and the 0x28 after the read still has b9 bit 01 (LifeLog waiting), the read before was 900 s ago [k]",
            lines.single(),
        )
        assertEquals("followUp", what("k"))
        assertFalse("a whole read: the follow-up rules decide", LifeLogTriggers.skipAfterEarlyStop("k", stoppedEarly = false, nowMs = now))
    }

    @Test fun aReadThatStalledWithNothingWaitingIsNotReadAgain() {
        assertFalse(afterStall(previousOk = now - 900_000L, b9 = 0))
        assertEquals("LifeLog: no second read, the read stopped early but the 0x28 after the read has b9 bit 01 clear (b7=00 b8=00 b9=00) [k]", lines.last())
        now += 900_000L
        assertFalse(afterStall(previousOk = now - 900_000L, b9 = null))
        assertEquals("LifeLog: no second read, the read stopped early but no 0x28 answer after the read [k]", lines.last())
    }

    /** At most one read at once after a stall per link: a stall soon after the last one waits for the next read. */
    @Test fun oneReadAgainAfterAStallPerLink() {
        assertTrue(afterStall(previousOk = now - 900_000L, b9 = 1))
        // The follow-up itself stalls too: its success before is seconds ago, so no 0x28 read and no third read.
        now += 30_000L
        assertFalse(LifeLogTriggers.gapOver(previousOkMs = now - 30_000L, nowMs = now))
        // A later stall within the guard (the follow-up failed, a notice read stalled): left out, one line.
        now += 200_000L
        assertFalse(afterStall(previousOk = now - 400_000L, b9 = 1))
        assertEquals(
            "LifeLog: no second read, the read stopped early again 230 s after the read again after a stall; the rest is read at the next scheduled read [k]",
            lines.last(),
        )
        assertEquals("noFollowUp", what("k"))
        // The next link's stall (over 5 min on) gets its read again.
        now += 600_000L
        assertTrue(afterStall(previousOk = now - 900_000L, b9 = 1))
        // And a plain read after it says nothing of a stall.
        now += 900_000L
        assertTrue(LifeLogTriggers.followUp("k", now - 900_000L, cond(1), nowMs = now))
        assertEquals("LifeLog read again at once: the 0x28 after the read still has b9 bit 01 (LifeLog waiting), the read before was 900 s ago [k]", lines.last())
    }

    private fun cond(b9: Int) = byteArrayOf(0x28, 5, 0x20, 0, 0, 0xFA.toByte(), 0, 0, 0, b9.toByte())

    private fun what(k: String) = LifeLogTriggers.stateJson().getAsJsonObject("last").getAsJsonObject(k).get("what").asString

    @Test fun theZeroX28IsReadOnlyAfterAGapOfOverFiveMinutes() {
        assertFalse(LifeLogTriggers.gapOver(previousOkMs = now - 300_000L, nowMs = now))
        assertTrue(LifeLogTriggers.gapOver(previousOkMs = now - 301_000L, nowMs = now))
        assertTrue("the first read ever", LifeLogTriggers.gapOver(previousOkMs = 0L, nowMs = now))
    }

    @Test fun aSecondReadOnlyWhenTheZeroX28AfterTheReadStillHasLifeLogWaiting() {
        assertTrue(LifeLogTriggers.followUp("k", now - 301_000L, cond(1), nowMs = now))
        assertEquals("LifeLog read again at once: the 0x28 after the read still has b9 bit 01 (LifeLog waiting), the read before was 301 s ago [k]", lines.last())
        assertEquals("followUp", what("k"))
        assertTrue(LifeLogTriggers.followUp("k", 0L, cond(3), nowMs = now))
        assertEquals("LifeLog read again at once: the 0x28 after the read still has b9 bit 01 (LifeLog waiting), no read before it [k]", lines.last())
    }

    @Test fun noSecondReadForAPeriodicReadWithNothingWaitingOrNoAnswer() {
        assertFalse(LifeLogTriggers.followUp("k", now - 900_000L, cond(0), nowMs = now))
        assertEquals("LifeLog: no second read, the 0x28 after the read has b9 bit 01 clear (b7=00 b8=00 b9=00) [k]", lines.last())
        assertFalse("bit 0 only", LifeLogTriggers.followUp("k", now - 900_000L, cond(2), nowMs = now))
        assertFalse(LifeLogTriggers.followUp("k", now - 900_000L, null, nowMs = now))
        assertEquals("LifeLog: no second read, no 0x28 answer after the read [k]", lines.last())
        assertEquals("noFollowUp", what("k"))
    }

    @Test fun noThirdRead() {
        // The second read's own success is seconds after the first: no gap, no 0x28 read, no third read, no line.
        lines.clear()
        assertFalse(LifeLogTriggers.followUp("k", previousOkMs = now, condition = cond(1), nowMs = now + 20_000L))
        assertEquals(emptyList<String>(), lines)
    }

    /** A follow-up after a stall that got nothing is one info line, not "the watch sent no health data". */
    @Test fun aFailedFollowUpAfterAStallSaysTheWatchStillPrepares() {
        LifeLogTriggers.afterStallFailed("k", io.github.excusemi.pulsesquared.watchvalues.HealthReadReasons.NO_DATA)
        assertEquals("LifeLog follow-up after a stall: watch still preparing, next scheduled read will get it [k]", lines.last())
        assertEquals("followUpFailed", what("k"))
        LifeLogTriggers.afterStallFailed("k", "the watch did not answer")
        assertEquals("LifeLog follow-up after a stall: the watch did not answer, next scheduled read will get it [k]", lines.last())
        assertFalse(lines.any { it.contains("sent no health data") })
    }
}
