package io.github.excusemi.pulsesquared.homeassistant


import io.github.excusemi.pulsesquared.watchvalues.VariableContext
import io.github.excusemi.pulsesquared.watchvalues.WatchVariables
import io.github.excusemi.pulsesquared.watchvalues.WorkoutVariables
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutVariablesTest {
    @Test fun mapsTheLastWorkoutToWorkoutVariables() {
        val v = WorkoutVariables.values(io.github.excusemi.pulsesquared.history.WorkoutMapper.map(WorkoutTestData.session()).workout)
        assertEquals("Running", v["workout.sport"])
        assertEquals("2025-11-22T08:26:40Z", v["workout.start"])
        assertEquals(1800, v["workout.duration_seconds"])
        assertEquals(5.25, v["workout.distance"])
        assertEquals(410L, v["workout.kcal"])
        assertEquals(142, v["workout.hr_avg"])
        assertEquals(171, v["workout.hr_max"])
        // Checked on the watch: distance km, pace and speed from it, cadence steps/min. Stride is still a likely unit.
        val unconfirmed = v["workout.unconfirmed"] as String
        listOf("distance", "pace", "speed", "cadence").forEach { assertFalse(it, unconfirmed.contains("$it:")) }
        assertTrue(unconfirmed.contains("stride: likely cm, unconfirmed"))
    }

    @Test fun noWorkoutMeansEveryValueIsNullNotZero() {
        val v = WorkoutVariables.values(null)
        assertEquals(WorkoutVariables.NAMES, v.keys.toList())
        assertTrue(v.values.all { it == null })
    }

    @Test fun aMissingValueIsNullAndEveryNameHasADescription() {
        assertNull(WorkoutVariables.values(io.github.excusemi.pulsesquared.history.WorkoutMapper.map(WorkoutTestData.session(kcal = null)).workout)["workout.kcal"])
        assertEquals(WorkoutVariables.NAMES.toSet(), WorkoutVariables.DESCRIPTIONS.keys)
        // Confirmed on the watch: distance is km (whatever the watch shows), energy kcal.
        assertTrue(WorkoutVariables.DESCRIPTIONS.getValue("workout.distance").contains("km") && !WorkoutVariables.DESCRIPTIONS.getValue("workout.distance").contains("UNCONFIRMED"))
    }

    @Test fun registryResolvesTheVariablesFromTheLastWorkout() {
        val env = WatchVariables.Env(
            api = io.mockk.mockk(relaxed = true), features = io.mockk.mockk(relaxed = true), raw = io.mockk.mockk(relaxed = true),
            isH5600 = { true }, phoneBattery = { 50 }, lastSync = { null }, lastWorkout = { io.github.excusemi.pulsesquared.history.WorkoutMapper.map(WorkoutTestData.session()).workout },
        )
        val registry = WatchVariables.registry(env)
        assertTrue(WorkoutVariables.NAMES.all { it in registry.names })
        val ctx = VariableContext("workout_downloaded", java.time.OffsetDateTime.now(), false)
        val values = kotlinx.coroutines.runBlocking { registry.resolve(ctx, WorkoutVariables.NAMES.toSet()) }
        assertEquals("Running", values["workout.sport"])
        assertEquals(171, values["workout.hr_max"])
    }

}
