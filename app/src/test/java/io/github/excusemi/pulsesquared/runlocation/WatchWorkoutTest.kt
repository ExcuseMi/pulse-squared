package io.github.excusemi.pulsesquared.runlocation

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The app's idea of a workout running on the watch: the GPS session or a recent "busy, reason 4". */
class WatchWorkoutTest {
    private var now = 0L

    @Before fun setUp() { PhoneDistance.resetForTest(); WatchWorkout.resetForTest(); WatchWorkout.clock = { now } }

    @After fun tearDown() { WatchWorkout.resetForTest(); WatchWorkout.clock = System::currentTimeMillis }

    @Test fun busyReasonFourCountsForTenMinutes() {
        assertFalse(WatchWorkout.active())
        now = 1_000
        WatchWorkout.onLibraryLine("LifeLog poll: not ready, answer 00 01 04 (reason 4: busy)")
        assertTrue(WatchWorkout.active())
        now += WatchWorkout.BUSY_FOR_MS
        assertFalse(WatchWorkout.active())
    }

    @Test fun otherLinesChangeNothing() {
        WatchWorkout.onLibraryLine("Workout read done: 1 new stored")
        assertFalse(WatchWorkout.active())
    }
}
