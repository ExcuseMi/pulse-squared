package io.github.excusemi.pulsesquared.multiwatch

import io.github.excusemi.pulsesquared.ui.health.BackgroundHealthSync
import io.github.excusemi.pulsesquared.ui.health.H5600Session
import io.github.excusemi.pulsesquared.ui.health.HealthReadWorker
import io.github.excusemi.pulsesquared.watch.PerWatch
import java.io.File
import java.time.LocalDateTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.avmedia.gshockapi.model.StepCounterData
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * A health read started for A was stored under whichever watch was focused when it ended: A's data, back-off
 * and last read landed under B's key and in B's history. The watch is now taken when the read starts and carried to
 * every store; the job reads each connected watch, not only the focused one.
 */
class HealthReadKeptForItsWatchTest {
    private val keyA = "gshock-aa0000000001"
    private val keyB = "gshock-bb0000000002"
    private val stored = mutableListOf<String>()
    private val downloaded = mutableListOf<String>()

    @Before fun setUp() {
        PerWatch.resetForTest()
        H5600Session.onStored = { _, w -> stored += w }
        H5600Session.onDownloaded = { w -> downloaded += w }
        H5600Session.dayMerger = { it }
        H5600Session.dayMergerOf = null
    }

    @After fun tearDown() {
        H5600Session.onStored = null
        H5600Session.onDownloaded = null
        H5600Session.watch = { io.github.excusemi.pulsesquared.watch.CurrentWatch.key() }
    }

    private fun data(steps: Int) = StepCounterData(timestamp = LocalDateTime.now(), hourlySteps = emptyList(), dailyHistory = emptyList(), currentDaySteps = steps)

    @Test fun aReadOfAEndingAfterTheFocusMovedToBIsKeptForA() = runBlocking {
        val read = CompletableDeferred<StepCounterData>()
        H5600Session.watch = { keyA }
        // The read of A starts (its watch is taken now), the person opens B before it ends.
        val job = async { val w = keyA; H5600Session.store(read.await(), w) }
        H5600Session.watch = { keyB }
        val a = data(812)
        read.complete(a)
        job.await()
        assertSame(a, H5600Session.dataOf(keyA))
        assertNull("B's screens show nothing of A", H5600Session.data)
        assertNull(H5600Session.dataOf(keyB))
        assertEquals(listOf(keyA), stored)
        assertEquals(listOf(keyA), downloaded)
    }

    @Test fun theJobReadsEachConnectedWatch() {
        val a = "AA:00:00:00:00:01"
        val b = "BB:00:00:00:00:02"
        assertEquals(listOf(a, b), HealthReadWorker.watchesToRead(live = linkedSetOf(a, b)))
        assertEquals(listOf(a), HealthReadWorker.watchesToRead(live = setOf(a)))
        assertEquals(emptyList<String>(), HealthReadWorker.watchesToRead(live = emptySet()))
    }

    @Test fun theBackgroundReadTakesItsWatchAtTheStartAndStoresUnderIt() = runBlocking {
        val sync = File("src/main/java/io/github/excusemi/pulsesquared/ui/health/BackgroundHealthSync.kt").readText()
        assertFalse("no store follows the focus", "CurrentWatch.key(), KEY_" in sync)
        assertTrue("H5600Session.store(data, key)" in sync)
        assertTrue("api.onWatch(watch) { runIfDueOn(watch, keyOf(watch), nameOf(watch), now) }" in sync)
        // Inside B's work a store named for A still goes to A.
        withContext(PerWatch.element("BB:00:00:00:00:02")) { H5600Session.store(data(5), keyA) }
        assertEquals(listOf(keyA), stored)
    }
}
