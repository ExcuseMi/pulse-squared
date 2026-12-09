package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.history.WorkoutMapper
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plugins get a workout's distance in meters and its energy as proven units: both were checked on the watch. */
class HistoryRecordsWorkoutTest {
    @Test fun distanceAndEnergyAreServedAsProven() {
        val w = HistoryRecords.workout(WorkoutMapper.map(WorkoutTestData.session()).workout)
        assertTrue("nothing left unconfirmed: ${w.unconfirmed}", w.unconfirmed.isEmpty())
        assertEquals(5250.0, w.distanceM!!, 0.001)
        assertEquals(410L, w.kcal)
    }

    @Test fun aWorkoutWithoutDistanceHasNoMeters() {
        assertNull(HistoryRecords.workout(WorkoutMapper.map(WorkoutTestData.session(distance = null)).workout).distanceM)
    }
}
