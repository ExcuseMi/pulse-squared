package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.ActionContainer
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.scratchpad.ActionsStorage
import io.mockk.coEvery
import io.mockk.mockk
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Review 12-18 slice 01 I1: the read of the actions at a session's Ready fails. It ends neither the app nor later
 * reads; a run reads them again, once more a little later on the same link, then runs once; still failing it is not
 * run (never "ran") and nothing fires later in a burst.
 */
@RunWith(RobolectricTestRunner::class)
class ActionsReadFailedAtReadyTest {
    private lateinit var w: TwoWatches
    private val context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() { w = TwoWatches(H1) }

    @After fun tearDown() = w.close()

    private fun container(storage: ActionsStorage) = ActionContainer(
        w.repository, context, storage, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
        mockk(relaxed = true), w.sessions, w.hub, mockk(relaxed = true),
    ).also { it.readRetryMs = 300 }

    /** Fails the first [failing] reads. */
    private fun storage(loads: AtomicInteger, failing: () -> Int) = mockk<ActionsStorage>(relaxed = true).also { s ->
        coEvery { s.load() } answers { if (loads.incrementAndGet() <= failing()) throw IllegalStateException("Scratchpad not initialized") }
    }

    /** Waits for [done], letting the main looper's clock run (the deferred read's wait is on Main). */
    private suspend fun until(done: () -> Boolean) = withTimeout(10_000) {
        while (!done()) { org.robolectric.shadows.ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS); delay(20) }
    }

    private suspend fun settle() = repeat(25) { org.robolectric.shadows.ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS); delay(20) }

    private suspend fun readAtReady(loads: AtomicInteger) {
        w.connect(H1.address)
        withTimeout(10_000) { while (loads.get() == 0) delay(20) }
        delay(200)
    }

    @Test fun aPressAfterAFailedReadAtReadyReadsAgainAndRuns() = runBlocking {
        val loads = AtomicInteger()
        val container = container(storage(loads) { 1 })
        readAtReady(loads)
        val ran = AtomicInteger()
        container.runActionsForActionButton(context, H1.address, afterRun = { ran.incrementAndGet() })
        until { ran.get() > 0 }
        assertEquals("read again for the press", 2, loads.get())
    }

    @Test fun aSecondFailedReadIsTriedOnceMoreLaterThenRunsOnce() = runBlocking {
        val loads = AtomicInteger()
        val container = container(storage(loads) { 3 })
        readAtReady(loads)
        val ran = AtomicInteger()
        val notRun = AtomicInteger()
        container.runActionsForActionButton(context, H1.address, afterRun = { ran.incrementAndGet() }, notRun = { notRun.incrementAndGet() })
        // A second press while the first waits, its read failing too: dropped, not a burst later.
        delay(50)
        container.runActionsForActionButton(context, H1.address, afterRun = { ran.incrementAndGet() }, notRun = { notRun.incrementAndGet() })
        until { ran.get() > 0 }
        settle()
        assertEquals(1, ran.get())
        assertEquals(1, notRun.get())
        assertEquals(4, loads.get())
    }

    @Test fun stillFailingIsNotRunAndNeverSaysRan() = runBlocking {
        val loads = AtomicInteger()
        val container = container(storage(loads) { 99 })
        readAtReady(loads)
        val ran = AtomicInteger()
        val notRun = AtomicInteger()
        container.runActionsForActionButton(context, H1.address, afterRun = { ran.incrementAndGet() }, notRun = { notRun.incrementAndGet() })
        until { notRun.get() > 0 }
        settle()
        assertEquals(0, ran.get())
        assertEquals(3, loads.get())
    }
}
