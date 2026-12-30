package io.github.excusemi.pulsesquared.ui.health

import io.github.excusemi.pulsesquared.ui.health.HealthReadScheduler.Outcome
import io.github.excusemi.pulsesquared.wakeup.SignKind
import io.github.excusemi.pulsesquared.wakeup.Wake
import io.github.excusemi.pulsesquared.wakeup.WakeState
import io.github.excusemi.pulsesquared.wakeup.WakeUpMachine
import io.github.excusemi.pulsesquared.wakeup.WakeUpProof
import io.github.excusemi.pulsesquared.wakeup.WatchWakeUpBuzz
import io.github.excusemi.pulsesquared.wakeup.readsWait
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The read before "Are you awake?" ([QuestionRead]) with the real rules, scheduler and pause, on a made-up watch. */
@OptIn(ExperimentalCoroutinesApi::class)
class QuestionReadTest {
    private val watch = "AA:BB:CC:DD:EE:01"
    private val base = 1_800_000_000_000L
    private val savedClock = WakeWindowReads.clock
    private val savedLog = WakeWindowReads.log
    private val lines = mutableListOf<String>()

    @After fun off() {
        WakeWindowReads.reset()
        WakeWindowReads.clock = savedClock
        WakeWindowReads.log = savedLog
    }

    /** One awake check from the stop (time 0): the minute tick, the reads (26 s each), the check's own timer, the texts
     * (held while a read runs, as the library does). */
    private inner class Morning(
        private val scope: TestScope,
        /** When the minute tick runs first. */
        private val tick: Long,
        /** When the person gets up (30 steps every 10 s from then); the phone stays in bed. */
        private val upAt: Long = Long.MAX_VALUE,
        private val linkUp: (Long) -> Boolean = { true },
        private val readWorks: (Long) -> Boolean = { true },
        firstReadAt: Long? = null,
        private val readMs: Long = 26_000L,
    ) {
        val starts = mutableListOf<Long>()
        val ends = mutableListOf<Long>()
        var askedAt: Long? = null
        var buzzedAt: Long? = null
        var phoneAt: Long? = null

        /** When the question's and the buzz's texts reached the watch. */
        val questionTexts = mutableListOf<Long>()
        val buzzTexts = mutableListOf<Long>()
        private var reading = false
        private val machine = WakeUpMachine(snoozes = 0, watchConnected = true, awakeCheck = true) { WakeUpProof.Sum(20, 22) }
        private val now get() = scope.currentTime
        private fun instant(ms: Long) = Instant.ofEpochMilli(base + ms)
        val state = MutableStateFlow(Wake(WakeState.AwakeCheck(instant(0), instant(0), instant(3_600_000), instant(0))))
        private val store = object : HealthReadStore {
            override var lastSuccessMs = firstReadAt?.let { base + it } ?: 0L
            override var lastFailureMs = 0L
        }
        private val scheduler = HealthReadScheduler(
            store, { base + now }, AtomicBoolean(false), { WakeWindowReads.MS }, busy = { WakeWindowReads.paused() })
        private var seen = 0L
        private fun steps(at: Long) = if (at < upAt) 0L else (at - upAt) / 10_000 * 30

        private suspend fun read(asked: Boolean): Outcome? {
            if (!linkUp(now)) return null
            return scheduler.onConnection(true, asked) {
                val start = now
                starts += start
                reading = true
                delay(readMs)
                reading = false
                if (!readWorks(start)) return@onConnection false
                ends += now
                val added = steps(start) - seen
                seen += added
                if (added >= 10) state.value = machine.sign(state.value, instant(now), strong = true, SignKind.WATCH_STEPS).wake
                true
            }
        }

        fun start() {
            WakeWindowReads.reset()
            WakeWindowReads.clock = { base + now }
            WakeWindowReads.log = { lines += it }
            val question = QuestionRead({ setOf(watch) }, { linkUp(now) }, { _, since -> store.lastSuccessMs >= since },
                { scope.backgroundScope.async { read(true) }.await() })
            scope.backgroundScope.launch { WakeWindowReads.asks.collectLatest { if (it != 0L) question.before(it) } }
            scope.backgroundScope.launch { WakeWindowReads.asked.collectLatest { if (it != 0L) question.during(it) } }
            // The texts of the question and the buzz: a new pattern for each.
            scope.backgroundScope.launch {
                state.map { w -> w.state.let { s -> if (s is WakeState.AwakeCheck) WakeUpMachine.askedAt(s)?.toEpochMilli() else if (s is WakeState.Buzzing) 0L else null } }
                    .distinctUntilChanged().collectLatest { asked ->
                        if (asked == null) return@collectLatest
                        WatchWakeUpBuzz(sendIfConnected = {
                            if (linkUp(now)) {
                                while (reading) delay(500)
                                delay(100)
                                if (asked == 0L) buzzTexts += now else { questionTexts += now; WakeWindowReads.questionShown(asked) }
                            }
                        }).rising()
                    }
            }
            // The service: what waits, and the check's timer.
            scope.backgroundScope.launch {
                state.collectLatest { w ->
                    val s = w.state
                    if (s is WakeState.AwakeCheck && s.asked != null && askedAt == null) askedAt = now
                    if (s is WakeState.Buzzing && buzzedAt == null) buzzedAt = now
                    if (s is WakeState.Ringing && phoneAt == null) phoneAt = now
                    WakeWindowReads.ringing = s.readsWait
                    WakeWindowReads.askedAt = WakeUpMachine.askedAt(s)?.toEpochMilli() ?: 0L
                    WakeWindowReads.asksAt = WakeUpMachine.asksAt(s)?.toEpochMilli() ?: 0L
                    val at = WakeUpMachine.deadline(s) ?: return@collectLatest
                    delay((at.toEpochMilli() - base - now).coerceAtLeast(0) + 200)
                    state.value = machine.tick(state.value, instant(now)).wake
                }
            }
            scope.backgroundScope.launch { delay(tick); while (true) { launch { read(false) }; delay(60_000) } }
        }
    }

    /** The person got up 2 min after the stop, the phone left behind: the watch's steps end the check, nothing is asked. */
    @Test fun aClearWalkTwoMinutesAfterTheStopEndsTheCheckUnasked() {
        for (tick in 1_000L..59_000L step 2_000L) runTest {
            val m = Morning(this, tick, upAt = 120_000)
            m.start()
            advanceTimeBy(20 * 60_000L)
            assertEquals("tick at $tick: reads ${m.starts}", null, m.askedAt)
            assertTrue("tick at $tick", m.state.value.state is WakeState.Idle)
            assertFalse(WakeWindowReads.paused())
        }
    }

    /** Still asleep: read once more before the pause, then asked on time, with no read in the way of the text. */
    @Test fun asleepIsAskedOnTimeWithNoReadInTheWay() {
        for (tick in 1_000L..59_000L step 2_000L) runTest {
            val m = Morning(this, tick)
            m.start()
            advanceTimeBy(420_000)
            assertEquals(300_200L, m.askedAt)
            assertTrue("tick at $tick: a fresh read before the question, ${m.ends}", m.ends.any { it in 180_000L..255_000L })
            // From 45 s before the question until the buzz: the one read of the question.
            assertEquals("tick at $tick", listOf(360_200L), m.starts.filter { it in 255_000L..420_000L })
        }
    }

    /** Up at 3:30 or 5:15 (and between), after the read before the question: the read during it ends the check, no buzz, no phone. */
    @Test fun aClearWalkAroundTheQuestionEndsTheCheckUnbuzzed() {
        for (up in listOf(210_000L, 315_000L) + (180_000L..345_000L step 15_000L)) for (tick in 1_000L..59_000L step 6_000L) runTest {
            val m = Morning(this, tick, upAt = up)
            m.start()
            advanceTimeBy(20 * 60_000L)
            assertEquals("up at $up, tick at $tick: reads ${m.starts}", null, m.buzzedAt)
            assertEquals("up at $up, tick at $tick", null, m.phoneAt)
            assertEquals(emptyList<Long>(), m.buzzTexts)
            assertTrue("up at $up, tick at $tick", m.state.value.state is WakeState.Idle)
        }
    }

    /** Still in bed: question, buzz and phone at the times the rules give without any read, and no text is held up. */
    @Test fun stillInBedQuestionBuzzAndPhoneKeepTheirTimes() {
        for (tick in 1_000L..59_000L step 2_000L) runTest {
            val m = Morning(this, tick)
            m.start()
            advanceTimeBy(13 * 60_000L)
            assertEquals(listOf<Long?>(300_200L, 420_400L, 720_600L), listOf(m.askedAt, m.buzzedAt, m.phoneAt))
            assertEquals("the question's text at once", 300_300L, m.questionTexts.first())
            assertEquals("the buzz's text at once", 420_500L, m.buzzTexts.first())
            // The read during the question: after its text, never in the lead of the buzz; the repeats go on after it.
            val read = m.starts.single { it in 300_200L..420_400L }
            assertTrue("text before the read", m.questionTexts.first() < read)
            assertTrue("$read", read < 420_200L - WakeWindowReads.ASK_LEAD_MS)
            assertEquals("no text during the read", 0, m.questionTexts.count { it in read + 200..read + 26_000 })
            assertTrue("the repeats go on", m.questionTexts.count { it > read + 26_000 } >= 5)
        }
    }

    /** The watch away during the question: everything on time, nothing hangs, no read in a lead. */
    @Test fun awayDuringTheQuestionBuzzAndPhoneComeOnTime() = runTest {
        val m = Morning(this, tick = 30_000, linkUp = { it !in 290_000L..500_000L })
        m.start()
        advanceTimeBy(13 * 60_000L)
        assertEquals(listOf<Long?>(300_200L, 420_400L, 720_600L), listOf(m.askedAt, m.buzzedAt, m.phoneAt))
        assertEquals(0, m.starts.count { it >= 255_000L })
        assertTrue("buzzed once it is back", m.buzzTexts.first() < 515_000L)
        assertEquals(1, lines.count { "could not be read during the question" in it })
        assertEquals(0L, WakeWindowReads.askedAt)
    }

    /** Back in the middle of the question: its text goes first, then the read, before the lead of the buzz. */
    @Test fun aWatchBackDuringTheQuestionGetsItsTextFirst() = runTest {
        val m = Morning(this, tick = 30_000, upAt = 270_000, linkUp = { it !in 290_000L..361_000L })
        m.start()
        advanceTimeBy(13 * 60_000L)
        val read = m.starts.first { it > 255_000L }
        assertTrue("text ${m.questionTexts} before the read at $read", m.questionTexts.first() < read)
        assertTrue(read < 420_200L - WakeWindowReads.ASK_LEAD_MS)
        assertEquals(null, m.buzzedAt)
    }

    /** A failed read during the question is tried again, not in the lead of the buzz. */
    @Test fun aFailedReadDuringTheQuestionIsTriedAgain() = runTest {
        val m = Morning(this, tick = 30_000, upAt = 210_000, readMs = 4_000, readWorks = { it !in 300_000L..365_000L })
        m.start()
        advanceTimeBy(13 * 60_000L)
        assertEquals(listOf(360_200L, 369_200L), m.starts.filter { it > 255_000L }.take(2))
        assertEquals(null, m.buzzedAt)
    }

    @Test fun aReadThatEndedLateIsFreshEnough() = runTest {
        val m = Morning(this, tick = 50_000, firstReadAt = 190_000)
        m.start()
        advanceTimeBy(420_000)
        assertEquals("none before the question", emptyList<Long>(), m.starts.filter { it < 300_000L })
        assertEquals(300_200L, m.askedAt)
    }

    /** The read of the tick failed, its back-off of 5 min runs: read all the same, and again after a failure. */
    @Test fun aFailedReadIsTriedAgainBeforeThePause() = runTest {
        val m = Morning(this, tick = 30_000, upAt = 60_000, readWorks = { it > 200_000 }, readMs = 20_000)
        m.start()
        advanceTimeBy(20 * 60_000L)
        assertEquals("reads ${m.starts}", null, m.askedAt)
        assertEquals(listOf(30_000L, 180_000L, 205_000L), m.starts.take(3))
    }

    @Test fun aLinkThatComesBackIsReadBeforeThePause() = runTest {
        val m = Morning(this, tick = 30_000, upAt = 120_000, linkUp = { it !in 100_000L..230_000L })
        m.start()
        advanceTimeBy(20 * 60_000L)
        assertEquals("reads ${m.starts}", null, m.askedAt)
    }

    /** Away the whole time: asked on time, tried no more after the pause began, and the log says it. */
    @Test fun aWatchThatStaysAwayIsAskedOnTime() = runTest {
        val m = Morning(this, tick = 30_000, linkUp = { false })
        m.start()
        advanceTimeBy(300_500)
        assertEquals(300_200L, m.askedAt)
        assertEquals(1, lines.count { it.startsWith("Wake-up: LifeLog reads wait until \"Are you awake?\"") && "could not be read" in it })
    }

    /** Why a read is refused before the question: one line as the pause begins. */
    @Test fun theLogSaysWhyReadsWait() = runTest {
        val m = Morning(this, tick = 30_000)
        m.start()
        advanceTimeBy(254_000)
        assertEquals(0, lines.count { "LifeLog reads wait until \"Are" in it })
        advanceTimeBy(2_000)
        assertEquals(1, lines.count { "LifeLog reads wait until \"Are" in it && "the watch was read just before" in it })
    }

    /** A phone clock set back during the tries: they end all the same. */
    @Test fun theTriesEndWithTheClockSetBack() = runTest {
        var reads = 0
        WakeWindowReads.log = { }
        WakeWindowReads.clock = { base - if (reads > 0) 3_600_000L else 0L }
        val q = QuestionRead({ setOf(watch) }, { true }, { _, _ -> false }, { reads++; Outcome.FAILED })
        val job = backgroundScope.launch { q.before(base + 60_000L) }
        advanceTimeBy(30 * 60_000L)
        assertEquals(20, reads)
        job.cancel()
    }

    /** Two watches and time for one read in the open question: the one with the fresh heart rate, whatever their order. */
    @Test fun withTwoWatchesTheWornOneIsReadInTheQuestion() = runTest {
        val table = "AA:BB:CC:DD:EE:0A"
        val worn = "AA:BB:CC:DD:EE:0B"
        for (order in listOf(linkedSetOf(table, worn), linkedSetOf(worn, table))) {
            val from = currentTime
            WakeWindowReads.log = { }
            WakeWindowReads.clock = { base + currentTime - from }
            val read = mutableListOf<String>()
            val hr = mapOf(table to base - 3 * 3_600_000L, worn to base - 120_000L)
            val q = QuestionRead({ QuestionRead.wornFirst(order, WakeWindowReads.clock()) { hr[it] } }, { true }, { _, _ -> false },
                { read += it; delay(26_000); Outcome.OK })
            q.during(base)
            assertEquals(listOf(worn), read)
        }
    }

    /** No fresh heart rate on any watch: which is worn is not known, the order stays. */
    @Test fun withoutAFreshHeartRateTheOrderStays() {
        val both = linkedSetOf("AA:BB:CC:DD:EE:0C", "AA:BB:CC:DD:EE:0A")
        assertEquals(both.toList(), QuestionRead.wornFirst(both, base) { null }.toList())
        assertEquals(both.toList(), QuestionRead.wornFirst(both, base) { if (it.endsWith("0A")) base - QuestionRead.WORN_MS - 1 else null }.toList())
    }
}
