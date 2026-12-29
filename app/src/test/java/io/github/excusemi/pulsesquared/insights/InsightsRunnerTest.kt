package io.github.excusemi.pulsesquared.insights

import android.content.Context
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.insights.InsightTestData.night
import io.github.excusemi.pulsesquared.log.AppLog
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Readiness only from the watch's night, and a text or a run that hangs never holds up the next. Made-up nights. */
@RunWith(RobolectricTestRunner::class)
class InsightsRunnerTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val settings = InsightsSettings(context)
    private val day: LocalDate = InsightGate.weekStartOf(InsightTestData.MONDAY, io.github.excusemi.pulsesquared.i18n.WeekDays.firstDay)
    private val sent = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val dao get() = InsightsDb.get(context).dao()
    private val history get() = HistoryDb.get(context).dao()

    private fun closeDbs() {
        InsightsDb::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        (HistoryDb::class.java.getDeclaredField("instances").apply { isAccessible = true }.get(null) as MutableMap<*, *>).clear()
    }

    private fun <T> io(block: suspend () -> T): T = runBlocking(Dispatchers.IO) { withTimeout(20_000) { block() } }
    private fun run(at: LocalDateTime) = io { InsightsRunner.run(context, at) }
    private fun lines(text: String) = AppLog.recentLines().filter { text in it }.map { it.substringAfter("App: ") }
    private fun until(what: String, done: () -> Boolean) {
        repeat(200) { if (io { done() }) return; Thread.sleep(25) }
        throw AssertionError("never: $what")
    }

    @Before fun setUp() {
        closeDbs()
        AppLog.clear()
        settings.readiness = true
        InsightsRunner.sendForTest = { sent += it.title; null }
        // Two weeks of nights before this morning, this morning's not there.
        io { (1L..14L).forEach { history.putNight(night(day.minusDays(it), total = if (it <= 7) 450 else 400)) } }
    }

    @After fun tearDown() {
        settings.readiness = false
        settings.weekly = false
        InsightsRunner.sendForTest = null
        InsightsRunner.stuckMs = 2 * 60_000L
        InsightsRunner.answerMs = 30_000L
        InsightsRunner.giveUpMs = 15 * 60_000L
        closeDbs()
    }

    private fun nightComes() = io { history.putNight(night(day).copy(date = day.toString())) }

    @Test fun withoutTheWatchsNightThereIsNoReadinessAndTheLogSaysWhyOnce() {
        for (h in listOf(9, 12, 13, 14, 15, 16)) run(day.atTime(h, 5))
        assertEquals(emptyList<String>(), sent)
        assertNull(io { dao.readiness(day.toString()) })
        assertEquals(1, lines("not sent today (cut-off 14:00): no night of this morning from the watch").size)
    }

    @Test fun aNightThatComesLateStillGivesOneReadiness() {
        run(day.atTime(9, 5))
        nightComes()
        for (m in listOf(10, 15, 20)) run(day.atTime(13, m))
        assertEquals(1, sent.size)
        assertNotNull(io { dao.readiness(day.toString())!!.sentAtMs })
    }

    /** The day of the update: the readiness from the phone's sleep went out already; it goes, and the watch's night still gives one. */
    @Test fun aReadinessFromThePhonesSleepIsForgotten() {
        io { dao.putReadiness(ReadinessRow(day.toString(), 100, 520, 450, 0, "DAY", sentAtMs = 1L)) }
        context.getSharedPreferences(InsightsSettings.FILE, Context.MODE_PRIVATE).edit().putString("phone_sleep_date", day.toString()).commit()
        run(day.atTime(9, 5))
        assertNull(io { dao.readiness(day.toString()) })
        assertEquals(emptyList<String>(), sent)
        nightComes()
        run(day.atTime(10, 5))
        run(day.atTime(10, 10))
        assertEquals(1, sent.size)
    }

    @Test fun aSendWithoutAnswerHoldsUpNothingAndIsNotSentTwice() {
        settings.weekly = true
        nightComes()
        InsightsRunner.answerMs = 200
        val answer = CompletableDeferred<Unit>()
        InsightsRunner.sendForTest = { t -> sent += t.title; if (t.title.startsWith("Readiness")) answer.await(); null }
        run(day.atTime(12, 5))
        // The week's insights went although readiness still waits for the watch; later runs send neither again.
        run(day.atTime(12, 10))
        assertEquals(1, sent.count { it.startsWith("Readiness") })
        assertEquals(1, sent.count { it.startsWith("Week") })
        assertEquals(1, lines(InsightGate.NO_ANSWER).size)
        answer.complete(Unit)
        until("the late answer kept") { dao.readiness(day.toString())!!.sentAtMs != null }
        run(day.atTime(12, 15))
        assertEquals(2, sent.size)
        assertEquals(1, lines("Readiness of $day: sent (").size)
    }

    @Test fun aSendThatNeverAnswersIsGivenUpAndGoesAgain() {
        nightComes()
        InsightsRunner.answerMs = 200
        InsightsRunner.sendForTest = { t -> sent += t.title; if (sent.size == 1) kotlinx.coroutines.awaitCancellation(); null }
        run(day.atTime(9, 5))
        InsightsRunner.giveUpMs = 0
        run(day.atTime(9, 25))
        InsightsRunner.giveUpMs = 15 * 60_000L
        run(day.atTime(9, 30))
        assertEquals(2, sent.size)
        assertEquals(1, lines("given up, it may go again").size)
        assertNotNull(io { dao.readiness(day.toString())!!.sentAtMs })
    }

    /** Whatever hangs in a run: the next run goes on without it. */
    @Test fun aRunThatHangsIsGivenUpAndDoesNothingMore() {
        val given = java.util.concurrent.atomic.AtomicInteger()
        val turns = OneAtATime({ 200 }) { given.incrementAndGet() }
        val hangs = CountDownLatch(1)
        val inside = CountDownLatch(1)
        var stillMine: Boolean? = null
        val first = Thread { runBlocking { turns.run { mine -> inside.countDown(); hangs.await(); stillMine = mine() } } }.apply { start() }
        assertTrue(inside.await(10, TimeUnit.SECONDS))
        assertEquals("ran", io { turns.run { "ran" } })
        assertEquals("ran", io { turns.run { "ran" } })
        assertEquals(1, given.get())
        hangs.countDown()
        first.join(10_000)
        assertEquals(false, stillMine)
    }
}
