package io.github.excusemi.pulsesquared.ui.health

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.every
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.avmedia.gshockapi.model.H5600HealthData
import org.avmedia.gshockapi.model.StepCounterData
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** [BackgroundHealthSync] itself: the read before "Are you awake?" starts, and its scheduler refuses reads in the pause. */
@RunWith(RobolectricTestRunner::class)
class QuestionReadWiringTest {
    /** A new watch per test: the last read is kept per watch, so none is due by another test's. */
    private val watch = "AA:BB:CC:DD:EE:%02X".format(made.incrementAndGet())
    private val repo = mockk<GShockRepository>(relaxed = true)
    private lateinit var sync: BackgroundHealthSync

    @Before fun on() {
        WakeWindowReads.reset()
        reads.set(0)
        PerWatch.resetForTest()
        mockkObject(io.github.excusemi.pulsesquared.watchvalues.WatchCaps)
        every { io.github.excusemi.pulsesquared.watchvalues.WatchCaps.has(any(), any(), any()) } returns true
        coEvery { repo.onWatch<Any?>(any(), any()) } coAnswers { secondArg<suspend () -> Any?>().invoke() }
        coEvery { repo.getStepCount() } coAnswers {
            reads.incrementAndGet()
            StepCounterData(timestamp = LocalDateTime.of(2026, 1, 5, 8, 0), hourlySteps = emptyList(), dailyHistory = emptyList(),
                currentDaySteps = 100, h5600 = H5600HealthData())
        }
        sync = BackgroundHealthSync(ApplicationProvider.getApplicationContext<Context>(), repo, mockk(relaxed = true))
        PerWatch.linkUp(watch)
    }

    @After fun off() {
        WakeWindowReads.reset()
        PerWatch.resetForTest()
        H5600Session.clear()
        unmockkObject(io.github.excusemi.pulsesquared.watchvalues.WatchCaps)
    }

    private suspend fun reached(n: Int) = withTimeoutOrNull(10_000) { while (reads.get() < n) delay(20); true } == true

    @Test fun theQuestionAheadStartsAReadThoughNoneIsDue() = runBlocking {
        sync.startIfDue(watch).join()
        assertEquals(1, reads.get())
        sync.startIfDue(watch).join()
        assertEquals("not due", 1, reads.get())
        delay(5)
        // Its lead begins now.
        WakeWindowReads.asksAt = System.currentTimeMillis() + QuestionRead.LEAD_MS
        assertTrue("read before the question", reached(2))
        delay(300)
        assertEquals("once", 2, reads.get())
    }

    @Test fun theOpenQuestionStartsOneReadWithItsTextOnTheWatch() = runBlocking {
        val asked = System.currentTimeMillis() - WakeWindowReads.QUESTION_READ_MS
        WakeWindowReads.askedAt = asked
        delay(300)
        assertEquals("its text is not on the watch", 0, reads.get())
        WakeWindowReads.questionShown(asked)
        assertTrue("read during the question", reached(1))
        delay(300)
        assertEquals("once", 1, reads.get())
    }

    /**
     * The worn watch is known by the heart rate of its own last read: the order [BackgroundHealthSync] hands to its
     * [QuestionRead]. No read runs here: the instances of earlier tests follow the same question and may take the first watch.
     */
    @Test fun theWatchWithAFreshHeartRateComesFirst() = runBlocking {
        PerWatch.linkUp("AA:BB:CC:DD:EF:%02X".format(made.incrementAndGet()))
        assertEquals("no heart rate: the order stays", PerWatch.linked().toList(), questionOrder())
        // The one that comes last by itself wears the heart rate.
        val last = PerWatch.linked().last()
        H5600Session.store(StepCounterData(timestamp = LocalDateTime.now(), hourlySteps = emptyList(), dailyHistory = emptyList(), currentDaySteps = 5,
            h5600 = H5600HealthData(heartRateSlots = listOf(org.avmedia.gshockapi.model.HeartRateSlot(LocalDateTime.now().minusMinutes(3), 60, 100)))),
            io.github.excusemi.pulsesquared.watch.WatchIds.of(last))
        assertEquals(listOf(last) + (PerWatch.linked() - last), questionOrder())
    }

    @Suppress("UNCHECKED_CAST")
    private fun questionOrder(): List<String> {
        val read = BackgroundHealthSync::class.java.getDeclaredField("questionRead").apply { isAccessible = true }.get(sync)
        val watches = QuestionRead::class.java.getDeclaredField("watches").apply { isAccessible = true }.get(read) as () -> Set<String>
        return watches().toList()
    }

    @Test fun readsAreRefusedInThePauseAndGoOnAfterIt() = runBlocking {
        WakeWindowReads.asksAt = System.currentTimeMillis() + 30_000L
        sync.startIfDue(watch).join()
        assertEquals("just before the question", 0, reads.get())
        WakeWindowReads.askedAt = System.currentTimeMillis()
        WakeWindowReads.asksAt = 0L
        sync.startIfDue(watch).join()
        assertEquals("the question is open", 0, reads.get())
        WakeWindowReads.askedAt = 0L
        sync.startIfDue(watch).join()
        assertEquals("answered", 1, reads.get())
    }

    private companion object {
        val made = AtomicInteger(0x20)

        /** Shared: the [BackgroundHealthSync] of an earlier test still follows the question and may be the one that reads. */
        val reads = AtomicInteger()
    }
}
