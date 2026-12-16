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

    /** One line at the start says the rounds, so the same entry sent at 0, 20, 37 and 38.5 s reads as one pattern. */
    @Test fun theBuzzPatternIsLoggedOnce() {
        assertEquals("Buzz pattern wake-up: rising, rounds 1 buzz then 20 s, 1 buzz then 17 s, 2 buzzes then 14 s, up to 4 buzzes then 5 s " +
            "(buzzes of a round 1.5 s apart), the same watch entry sent again for each buzz until stopped", WatchWakeUpBuzz.patternLine("wake-up"))
        assertEquals("Buzz pattern still in bed: strongest, 4 buzzes then 5 s (buzzes of a round 1.5 s apart), the same watch entry sent again for each buzz until stopped",
            WatchWakeUpBuzz.patternLine("still in bed", WatchWakeUpBuzz.STRONGEST))
    }
}
