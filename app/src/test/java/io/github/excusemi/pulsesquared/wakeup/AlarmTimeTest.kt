package io.github.excusemi.pulsesquared.wakeup

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The decision at the alarm's time: 60 steps in 20 min and still walking is up, seen up is asked, else it rings. */
class AlarmTimeTest {
    private val alarm = Instant.parse("2026-03-14T08:00:00Z")
    private fun min(n: Long) = alarm + Duration.ofMinutes(n)
    private fun reads(vararg r: Pair<Long, Int>, watch: String = "w") = r.map { (m, n) -> WatchSteps(min(m), n, watch) }
    private val likely = SkipMark(alarm, min(-60))

    private fun decide(reads: List<WatchSteps>, mark: SkipMark? = likely, live: Set<String> = setOf("w"), alsoWhenUp: Boolean = false, up: Instant? = null, asleep: Instant? = null) =
        AlarmTime.decide(alarm, alarm, alsoWhenUp, reads, live, mark, up, asleep) { it.toString() }

    private fun up(d: AtTime) = assertTrue(d.why, d is AtTime.Up)
    private fun ask(d: AtTime) = assertTrue(d.why, d is AtTime.Ask)
    private fun ask(why: String, d: AtTime) = assertTrue("$why: ${d.why}", d is AtTime.Ask)
    private fun ring(d: AtTime) = assertTrue(d.why, d is AtTime.Ring)

    @Test fun walkingUntilTheAlarmIsUp() {
        val walk = reads(-14L to 0, -10L to 10, -6L to 30, -2L to 20)
        up(decide(walk))
        up(decide(walk, mark = null))
        assertEquals(min(-10), (decide(walk) as AtTime.Up).since)
        ask(decide(reads(-14L to 0, -10L to 10, -6L to 29, -2L to 20)))
        ring(decide(reads(-14L to 0, -10L to 10, -6L to 29, -2L to 20), mark = null))
    }

    @Test fun oneReadIsNotSpread() = ask(decide(reads(-10L to 0, -6L to 0, -2L to 200)))

    /** The newest read of all: at most 5 min old, and with 20 steps itself. */
    @Test fun aWalkThatEndedIsNotUp() {
        up(decide(reads(-18L to 0, -12L to 40, -5L to 20)))
        ask(decide(reads(-18L to 0, -12L to 40, -6L to 40)))
        ask(decide(reads(-18L to 0, -12L to 60, -5L to 19)))
        // To the toilet and back to bed.
        val toilet = reads(-20L to 0, -16L to 40, -12L to 30, -8L to 0, -4L to 0)
        ask(decide(toilet))
        ring(decide(toilet, mark = null))
        ask(decide(reads(-18L to 0, -12L to 40, -7L to 40, -3L to 0)))
    }

    /** A few steps from turning over in bed do not make the walk before them go on. */
    @Test fun turningOverInBedIsNoWalk() {
        val tapped = reads(-24L to 0, -16L to 56, -12L to 0, -8L to 4, -4L to 0)
        ask(decide(tapped, mark = SkipMark(alarm, min(-25), tapped = true)))
        ask(decide(reads(-24L to 0, -16L to 56, -8L to 4), mark = SkipMark(alarm, min(-25), tapped = true)))
        for (r in listOf(reads(-20L to 0, -16L to 58, -6L to 2), reads(-20L to 0, -16L to 58, -6L to 2, -2L to 0), reads(-20L to 0, -16L to 58, -3L to 2))) {
            ask(decide(r))
            ring(decide(r, mark = null))
        }
    }

    /** Steps of a read may be older than the span when the read before it is: they do not count. */
    @Test fun onlyStepsSurelyInTheLastTwentyMinutesCount() {
        ask(decide(reads(-60L to 0, -18L to 300, -4L to 20)))
        ask(decide(reads(-26L to 300, -22L to 300, -18L to 40, -4L to 40)))
        ask(decide(reads(-14L to 0, -10L to 40, 2L to 40)))
    }

    @Test fun aWatchThatIsAwayOrTwoTogetherProveNothing() {
        val walk = reads(-14L to 0, -10L to 40, -4L to 40)
        ask(decide(walk, live = emptySet()))
        ask(decide(walk, live = setOf("other")))
        ask(decide(reads(-14L to 0, -4L to 40) + reads(-13L to 0, -3L to 40, watch = "v"), live = setOf("w", "v")))
        up(decide(walk + reads(-3L to 0, watch = "v"), live = setOf("w", "v")))
    }

    @Test fun likelyUpAsksUnlessAsleepSince() {
        ask(decide(emptyList()))
        ask(decide(emptyList(), mark = null, up = min(-40)))
        ring(decide(emptyList(), mark = null))
        ring(decide(emptyList(), asleep = min(-20)))
        ring(decide(emptyList(), mark = likely.copy(backOnAt = min(-30)), up = min(-60)))
        ask(decide(emptyList(), mark = likely.copy(backOnAt = min(-30)), up = min(-10)))
    }

    @Test fun asleepSinceTheWalkAsks() {
        val walk = reads(-18L to 0, -14L to 40, -5L to 40)
        ask(decide(walk, mark = null, asleep = min(-3)))
        ask(decide(walk, mark = likely.copy(backOnAt = min(-8))))
        up(decide(walk, mark = likely.copy(backOnAt = min(-40))))
    }

    /** The tap turns ring into ask; quiet only when you still walk, by the same rule, with the steps since the tap. */
    @Test fun aTapAsksUnlessYouWalkedSince() {
        val tap = SkipMark(alarm, min(-40), tapped = true)
        ask(decide(emptyList(), mark = tap))
        ask(decide(emptyList(), mark = tap, live = emptySet()))
        ask(decide(emptyList(), mark = tap.copy(backOnAt = min(-30))))
        val walk = reads(-18L to 0, -12L to 40, -4L to 30)
        up(decide(walk, mark = tap))
        ask(decide(walk, mark = tap.copy(backOnAt = min(-10))))
        ask("only since the tap", decide(walk, mark = tap.copy(upAt = min(-15))))
        up(decide(reads(-13L to 0, -9L to 40, -4L to 30), mark = tap.copy(upAt = min(-15))))
        ask("older than 20 min", decide(reads(-38L to 0, -30L to 60, -12L to 20, -4L to 20), mark = tap))
        ring(decide(walk, mark = tap, alsoWhenUp = true))
    }

    @Test fun tappedButAsleepAtItsTimeRings() {
        val tap = SkipMark(alarm, min(-40), tapped = true)
        ring(decide(emptyList(), mark = tap, asleep = min(-10)))
        ring(decide(emptyList(), mark = tap.copy(backOnAt = min(-10)), asleep = min(-10)))
        ring(decide(reads(-18L to 0, -12L to 40, -4L to 30), mark = tap, asleep = min(-2)))
    }

    @Test fun alsoWhenUpAlwaysRings() = ring(decide(reads(-14L to 0, -10L to 40, -6L to 40), alsoWhenUp = true))

    @Test fun theReadsAreKeptForAnHour() {
        val r = reads(-70L to 5, -14L to 0, -10L to 40)
        assertEquals(r, AlarmTime.decode(AlarmTime.encode(r)))
        assertEquals(r.drop(1), AlarmTime.keep(r, alarm))
        assertEquals(emptyList<WatchSteps>(), AlarmTime.decode("x,1,w;1,2"))
    }

    @Test fun anExceptionInTheDecisionRings() {
        val m = WakeUpMachine(1, atTime = { _, _ -> error("broken") }) { WakeUpProof.Sum(3, 4) }
        assertTrue(m.fire(Wake(), alarm, alarm).wake.state is WakeState.Ringing)
    }

    /** A second alarm of the morning: an earlier one that still rings or checks is never ended or silenced by it. */
    @Test fun anEarlierAlarmStillRunningGoesOn() {
        val first = min(-20)
        val running = listOf(WakeState.Snoozed(first, min(3), 1), WakeState.AwakeCheck(first, min(-15), min(45), min(-15)), WakeState.Buzzing(first, min(-1), true))
        for (s in running) {
            fun m(d: AtTime) = WakeUpMachine(1, watchConnected = true, awakeCheck = true, atTime = { _, _ -> d }) { WakeUpProof.Sum(3, 4) }.fire(Wake(s, first), alarm, alarm)
            assertEquals(Wake(s, alarm), m(AtTime.Up(min(-10), "")).wake)
            assertTrue(m(AtTime.Ask("")).wake.state is WakeState.Buzzing)
        }
    }

    /** The question's end: the alarm's own way, by each kind of alarm. */
    @Test fun withoutAnAnswerItStartsItsOwnWay() {
        fun m(watch: Boolean) = WakeUpMachine(2, heavySleeper = true, watchConnected = watch, awakeCheck = true, atTime = { _, _ -> AtTime.Ask("") }) { WakeUpProof.Sum(3, 4) }
        for (phone in listOf(true, false)) {
            val asked = m(true).fire(Wake(), alarm, alarm, phone).wake
            assertEquals(WakeState.Asking(alarm, alarm, phone), asked.state)
            assertEquals(min(2), WakeUpMachine.deadline(asked.state))
            // Signs and asleep change nothing; only the answer does.
            assertEquals(asked, m(true).sign(asked, min(1), strong = true, kind = SignKind.WATCH_STEPS).wake)
            assertEquals(asked, m(true).asleep(asked, min(1)).wake)
            assertEquals(WakeState.Buzzing(alarm, min(2), phone), m(true).tick(asked, min(2)).wake.state)
            val rings = m(false).tick(asked, min(2)).wake.state as WakeState.Ringing
            assertEquals(2, rings.snoozesLeft)
            val yes = m(true).answer(asked, min(1))
            assertEquals(WakeState.Idle, yes.wake.state)
            assertEquals(alarm, yes.awake)
            assertEquals(alarm, m(true).tick(asked, min(40)).missed)
        }
    }
}
