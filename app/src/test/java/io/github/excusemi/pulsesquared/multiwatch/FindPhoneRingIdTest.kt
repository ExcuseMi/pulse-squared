package io.github.excusemi.pulsesquared.multiwatch

import android.media.MediaPlayer
import android.net.Uri
import io.github.excusemi.pulsesquared.ActionContainer
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.scratchpad.ActionsStorage
import io.github.excusemi.pulsesquared.ui.actions.PhoneFinder
import io.mockk.coEvery
import io.mockk.mockk
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource

/**
 * Review 12-18 of f0e31587: the watch's find phone button hands the id of the ring its run really started, through
 * [ActionContainer.runActionFindPhone] (maybe after a read retry). A ring that ends in that gap (a routine's, by voice)
 * is not the session's; no ring started: not run.
 */
@RunWith(RobolectricTestRunner::class)
class FindPhoneRingIdTest {
    private lateinit var w: TwoWatches
    private val context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    private val sound = Uri.parse("content://media/internal/audio/media/7")

    @Before fun setUp() {
        w = TwoWatches(H1)
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(context, sound), ShadowMediaPlayer.MediaInfo(60_000, 0))
        PhoneFinder.alarmUri = { sound }
        PhoneFinder.newPlayer = { MediaPlayer() }
    }

    @After fun tearDown() {
        PhoneFinder.stop(context)
        w.close()
    }

    private fun container(storage: ActionsStorage) = ActionContainer(
        w.repository, context, storage, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
        mockk(relaxed = true), w.sessions, w.hub, mockk(relaxed = true),
    ).also { it.readRetryMs = 300 }

    private fun storage(loads: AtomicInteger, failing: Int) = mockk<ActionsStorage>(relaxed = true).also { s ->
        coEvery { s.load() } answers { if (loads.incrementAndGet() <= failing) throw IllegalStateException("Scratchpad not initialized") }
    }

    private suspend fun until(done: () -> Boolean) = withTimeout(10_000) {
        while (!done()) { org.robolectric.shadows.ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS); delay(20) }
    }

    private suspend fun readAtReady(loads: AtomicInteger) {
        w.connect(H1.address)
        withTimeout(10_000) { while (loads.get() == 0) delay(20) }
        delay(200)
    }

    /** A ring that plays when the button is pressed ends while the actions are read again: the run's own ring is a new one. */
    @Test fun aRingThatEndsInTheGapIsNotTheSessions() = runBlocking {
        val loads = AtomicInteger()
        val container = container(storage(loads, failing = 2))
        readAtReady(loads)
        var other = -1L
        PhoneFinder.ring(context) { other = it }
        val handed = AtomicLong(-1)
        val notRun = AtomicInteger()
        container.runActionFindPhone(context, H1.address, onRing = { handed.set(it) }, notRun = { notRun.incrementAndGet() })
        delay(50)
        assertEquals("not run yet: the read waits", -1L, handed.get())
        // The routine's ring ends in the gap.
        PhoneFinder.stop(context)
        assertEquals(other, PhoneFinder.endedRing.value)
        until { handed.get() >= 0 }
        assertNotEquals(other, handed.get())
        // The id is handed before the sound starts.
        until { PhoneFinder.ringing.value }
        assertTrue("its own ring still plays", PhoneFinder.endedRing.value < handed.get())
        PhoneFinder.stop(context)
        assertEquals(handed.get(), PhoneFinder.endedRing.value)
        assertEquals(0, notRun.get())
    }

    /** A ring that starts in the gap is joined: its id is the run's. */
    @Test fun aRingThatStartsInTheGapIsJoined() = runBlocking {
        val loads = AtomicInteger()
        val container = container(storage(loads, failing = 2))
        readAtReady(loads)
        val handed = AtomicLong(-1)
        container.runActionFindPhone(context, H1.address, onRing = { handed.set(it) })
        delay(50)
        var other = -1L
        PhoneFinder.ring(context) { other = it }
        until { handed.get() >= 0 }
        assertEquals(other, handed.get())
    }

    /** The actions cannot be read: no ring, not run (the screen leaves at once). */
    @Test fun noRingIsNotRun() = runBlocking {
        val loads = AtomicInteger()
        val container = container(storage(loads, failing = 99))
        readAtReady(loads)
        val handed = AtomicLong(-1)
        val notRun = AtomicInteger()
        container.runActionFindPhone(context, H1.address, onRing = { handed.set(it) }, notRun = { notRun.incrementAndGet() })
        until { notRun.get() > 0 }
        assertEquals(-1L, handed.get())
        assertTrue(!PhoneFinder.ringing.value)
    }
}
