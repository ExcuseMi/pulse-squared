package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.utils.NightGuard
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** RT10, RT11: a When switch the watch did not take is tried again; the night window's edges. */
class WhenRetryTest {
    private val asleep = Rule(listOf(Condition.Asleep(Mode.NOT_WHEN)))
    private fun at(h: Int, m: Int = 0, sleeping: Boolean) = ConditionsSnapshot(LocalDateTime.of(2026, 12, 9, h, m), asleep = sleeping)

    @Test fun aSwitchTheWatchDidNotTakeIsWrittenAgainAtTheNextCheck() {
        val t0 = 1_000_000L
        val on = RuleRunner.step(asleep, at(20, 0, false), RuleState(), t0)
        assertEquals(true, on.write)
        // Asleep: the rule switches the hourly signal off; the watch answers "did not keep".
        val off = RuleRunner.step(asleep, at(23, 0, true), on.state, t0 + 3 * 3_600_000L)
        assertEquals(false, off.write)
        val kept = RuleRunner.notWritten(off.state, on.state)
        assertEquals(true, kept.value)
        // The next check (15 min later): off is written again, not "the same".
        val again = RuleRunner.step(asleep, at(23, 15, true), kept, t0 + 3 * 3_600_000L + 15 * 60_000L)
        assertEquals(false, again.write)
        // Saved as switched (the old way): the next check writes nothing, the watch stays on.
        assertNull(RuleRunner.step(asleep, at(23, 15, true), off.state, t0 + 3 * 3_600_000L + 15 * 60_000L).write)
    }

    @Test fun theNightWindowsEdgesAreClockEdges() {
        val spans = listOf(NightGuard.Span(23 * 60, 7 * 60))
        val rule = Rule(listOf(Condition.NightWindow(beforeMin = 90)))
        // 20:00: the next edge is 21:30 (90 min before the window), not the 15-minute poll.
        assertEquals(LocalDateTime.of(2026, 12, 9, 21, 30), RuleRunner.nextEdge(rule, LocalDateTime.of(2026, 12, 9, 20, 0), spans))
        // 23:30: the window's end (its last minute 07:00 included), 07:01 the next morning (across midnight).
        assertEquals(LocalDateTime.of(2026, 12, 10, 7, 1), RuleRunner.nextEdge(rule, LocalDateTime.of(2026, 12, 9, 23, 30), spans))
        val after = Rule(listOf(Condition.NightWindow(afterMin = 120)))
        assertEquals(LocalDateTime.of(2026, 12, 10, 9, 1), RuleRunner.nextEdge(after, LocalDateTime.of(2026, 12, 10, 7, 30), spans))
        // Without the window known: no edge of it.
        assertNull(RuleRunner.nextEdge(rule, LocalDateTime.of(2026, 12, 9, 20, 0)))
    }
}
