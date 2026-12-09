package io.github.excusemi.pulsesquared.zones

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutReadsTest {
    private val min = 60_000L

    @Test fun duringAnAppWorkoutTheWatchIsReadEveryMinute() {
        for (setting in listOf(5 * min, 15 * min, 30 * min, 60 * min, 0L)) {
            assertEquals(WorkoutReads.MS, WorkoutReads.interval(setting, inWorkout = true))
        }
        // The wake-up window's 4 minutes are not faster than the workout's minute.
        assertEquals(min, WorkoutReads.interval(4 * min, inWorkout = true))
    }

    @Test fun outsideAWorkoutTheSettingHolds() {
        for (setting in listOf(5 * min, 15 * min, 30 * min, 60 * min, 0L)) {
            assertEquals(setting, WorkoutReads.interval(setting, inWorkout = false))
        }
    }

    @Test fun neverFasterThanAMinute() {
        assertEquals(min, WorkoutReads.MS)
        assertTrue(WorkoutReads.interval(1_000L, inWorkout = true) >= min)
    }

    @Test fun onlyWithoutALiveHeartRate() {
        assertFalse(WorkoutReads.needed(true))
        assertTrue(WorkoutReads.needed(false))
        assertTrue(WorkoutReads.needed(null))
    }

    // Zones 100, 120, 140, 160, 180.
    private val zones = HeartZones.zones(200, MaxSource.OWN, ZoneMethod.PERCENT_MAX, null)

    @Test fun historySlotsCountFromTheStartAndOnce() {
        val c = ZoneClock(zones)
        val start = 10 * min
        // Before the start: nothing; across it: only the part after it.
        assertFalse(c.slot(125, 6 * min, 2 * min, start))
        assertTrue(c.slot(125, 9 * min, 2 * min, start))
        assertTrue(c.slot(145, 11 * min, 2 * min, start))
        // The same slot read again, or an older one: nothing.
        assertFalse(c.slot(145, 11 * min, 2 * min, start))
        assertFalse(c.slot(125, 9 * min, 2 * min, start))
        assertFalse(c.slot(0, 13 * min, 2 * min, start))
        assertEquals(listOf(0, 0, 60, 120, 0, 0), c.time().seconds)
    }
}
