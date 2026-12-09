package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.ActionContainer
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.G1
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
 * Review item 6: only short-link watches came by and a visit's read of the actions failed: its lower-right press is not
 * kept waiting, so a later visit's successful read never runs it (late, on a visit that did not ask).
 */
@RunWith(RobolectricTestRunner::class)
class R06VisitActionsAfterAFailedReadTest {
    private lateinit var w: TwoWatches
    private val context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() { w = TwoWatches(H1, G1) }

    @After fun tearDown() = w.close()

    @Test fun aPressWhoseActionsCouldNotBeReadNeverRunsAtALaterVisit() = runBlocking {
        val storage = mockk<ActionsStorage>(relaxed = true)
        var fail = true
        coEvery { storage.load() } answers { if (fail) throw IllegalStateException("no answer") }
        val container = ActionContainer(
            w.repository, context, storage, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), w.sessions, w.hub, mockk(relaxed = true), mockk(relaxed = true),
        )
        // Its first visit: the read of the actions fails.
        w.connect(G1.address)
        val first = AtomicInteger()
        container.runForVisit(context, G1.address, false, afterRun = { first.incrementAndGet() })
        delay(300)
        // Its next visit: the read works, its own press runs.
        w.clock.jump(60_000)
        fail = false
        val second = AtomicInteger()
        container.runForVisit(context, G1.address, false, afterRun = { second.incrementAndGet() })
        withTimeout(10_000) { while (second.get() == 0) delay(20) }
        delay(300)
        assertEquals("the second visit's press ran", 1, second.get())
        assertEquals("the first visit's press never runs later", 0, first.get())
    }
}
