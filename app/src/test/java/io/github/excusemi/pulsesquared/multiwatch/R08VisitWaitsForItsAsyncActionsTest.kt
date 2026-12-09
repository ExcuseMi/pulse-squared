package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.ActionContainer
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.G1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.scratchpad.AlarmNameStorage
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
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
 * Review item 8: a visit's lower-right press says its actions ran (and the visit goes on to let the watch go) only once
 * its ASYNC actions ended too, not while one still works on the watch.
 */
@RunWith(RobolectricTestRunner::class)
class R08VisitWaitsForItsAsyncActionsTest {
    private lateinit var w: TwoWatches
    private val context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() { w = TwoWatches(H1, G1) }

    @After fun tearDown() = w.close()

    @Test fun afterRunWaitsForTheAsyncActions() = runBlocking {
        // The time action (ASYNC, on for the lower-right press) is held in its time sync.
        val storage = mockk<io.github.excusemi.pulsesquared.scratchpad.ActionsStorage>(relaxed = true)
        every { storage.getAction(io.github.excusemi.pulsesquared.scratchpad.ActionsStorage.Action.SET_TIME) } returns true
        val time = mockk<io.github.excusemi.pulsesquared.ui.actions.WatchTimeUpdater>(relaxed = true)
        val gate = CompletableDeferred<Unit>()
        coEvery { time.updateTimeOrLog(any()) } coAnswers { gate.await(); true }
        val container = ActionContainer(
            w.repository, context, storage, mockk(relaxed = true), time, mockk(relaxed = true),
            mockk<AlarmNameStorage>(relaxed = true), w.sessions, w.hub, mockk(relaxed = true), mockk(relaxed = true),
        )
        w.connect(G1.address)
        val ran = AtomicInteger()
        container.runForVisit(context, G1.address, false, afterRun = { ran.incrementAndGet() })
        delay(500)
        assertEquals("its ASYNC action still runs", 0, ran.get())
        gate.complete(Unit)
        withTimeout(10_000) { while (ran.get() == 0) delay(20) }
        assertEquals(1, ran.get())
    }
}
