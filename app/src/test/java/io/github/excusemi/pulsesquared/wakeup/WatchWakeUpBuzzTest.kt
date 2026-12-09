package io.github.excusemi.pulsesquared.wakeup

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class WatchWakeUpBuzzTest {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun waitsAfterEachDeliveryAndStopsOnCancellation() = runTest {
        val times = mutableListOf<Long>()
        val job = launch {
            WatchWakeUpBuzz(sendIfConnected = { times.add(testScheduler.currentTime); delay(500) }).ring()
        }
        runCurrent()
        advanceTimeBy(12_001)
        runCurrent()
        // Strongest from the start: four buzzes 1.5 s apart (after each delivery), then 5 s.
        assertEquals(listOf(0L, 2_000L, 4_000L, 6_000L, 11_500L), times)
        job.cancelAndJoin()
        advanceTimeBy(60_000)
        assertEquals(5, times.size)
    }

    /** One line per LifeLog read in the early window, saying why it waits. */
    @Test fun eachWindowReadIsLogged() {
        assertEquals("Wake-up window: no sleep data or heart rate from the watch yet, 0 new steps, waiting", WakeSigns.windowRead(null, null, 0))
        assertEquals("Wake-up window: heart rate 52 bpm, 2 new steps: no sign of waking, waiting (the watch's smart alarm picks light sleep itself)",
            WakeSigns.windowRead(52, 52, 2))
        assertEquals("Wake-up window: heart rate 66 bpm (first read 52), 0 new steps: heart rate up, no sign on its own, waiting (the watch's smart alarm picks light sleep itself)",
            WakeSigns.windowRead(52, 66, 0))
    }
}
