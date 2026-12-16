package io.github.excusemi.pulsesquared.smartalarm

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A wake-up check whose watch's link goes down mid-read breaks off at once, so the next link's check reads again. */
class SmartAlarmLinkDropTest {
    private val watch = "AA:BB:CC:DD:EE:01"

    @Test
    fun aReadCutOffByALinkDropBreaksOff() = runTest {
        val live = MutableStateFlow(setOf(watch))
        var cancelled = false
        var lost: Boolean? = null
        launch {
            lost = SmartAlarmRunner.brokenByLinkDrop(live, watch.lowercase()) {
                try { awaitCancellation() } finally { cancelled = true }
            }
        }
        runCurrent()
        assertEquals(null, lost)
        live.value = emptySet()
        runCurrent()
        assertEquals(true, lost)
        assertTrue(cancelled)
    }

    @Test
    fun aCheckThatEndsWhileTheLinkIsUpIsNotBrokenOff() = runTest {
        val live = MutableStateFlow(setOf(watch))
        var ran = false
        assertFalse(SmartAlarmRunner.brokenByLinkDrop(live, watch) { ran = true })
        assertTrue(ran)
        assertFalse("no watch: as it is", SmartAlarmRunner.brokenByLinkDrop(live, null) {})
    }

    @Test
    fun theNextLinksCheckRunsOnceTheCutOffOneBrokeOff() = runTest {
        val live = MutableStateFlow(setOf(watch))
        val lock = Mutex()
        val first = CompletableDeferred<Boolean>()
        var secondRead = false
        launch { lock.withLock { first.complete(SmartAlarmRunner.brokenByLinkDrop(live, watch) { awaitCancellation() }) } }
        runCurrent()
        // The link goes down: the first check breaks off and lets go of the lock.
        live.value = emptySet()
        runCurrent()
        assertTrue(first.await())
        // The link is up again: its check reads the watch.
        live.value = setOf(watch)
        launch { lock.withLock { SmartAlarmRunner.brokenByLinkDrop(live, watch) { secondRead = true } } }
        runCurrent()
        assertTrue(secondRead)
    }
}
