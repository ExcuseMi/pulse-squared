package io.github.excusemi.pulsesquared.events

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RT9: the routines follow the live events (buffer 64, the oldest dropped for a slow collector). A step that waits 30 s
 * while 100 events come must not lose a trigger.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InOrderTest {
    private fun live() = MutableSharedFlow<Int>(extraBufferCapacity = Events.LIVE_BUFFER, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    @Test fun everyTriggerRunsWhileAStepWaits() = runTest {
        val flow = live()
        val ran = mutableListOf<Int>()
        backgroundScope.inOrder(flow, keep = { it % 2 == 0 }) { n -> ran += n; delay(30_000) }
        runCurrent()
        // 200 events, 100 of them triggers, while the first step waits.
        for (i in 0 until 200) { flow.tryEmit(i); runCurrent() }
        // The background steps' waits (advanceUntilIdle leaves background work alone).
        advanceTimeBy(10_000_000); runCurrent()
        assertEquals((0 until 200 step 2).toList(), ran)
    }

    @Test fun theOldWayLostThem() = runTest {
        // One collector that runs each step to its end, as before: the triggers behind a waiting step are dropped.
        val flow = live()
        val ran = mutableListOf<Int>()
        backgroundScope.launch { flow.collect { n -> if (n % 2 == 0) { ran += n; delay(30_000) } } }
        runCurrent()
        for (i in 0 until 200) { flow.tryEmit(i); runCurrent() }
        // The background steps' waits (advanceUntilIdle leaves background work alone).
        advanceTimeBy(10_000_000); runCurrent()
        assertTrue("${ran.size} of 100", ran.size < 100)
    }
}
