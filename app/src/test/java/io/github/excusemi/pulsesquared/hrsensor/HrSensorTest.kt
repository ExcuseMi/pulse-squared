package io.github.excusemi.pulsesquared.hrsensor

import io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode
import io.github.excusemi.pulsesquared.hrsensor.HrSensor.Step
import io.github.excusemi.pulsesquared.utils.NightGuard
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HrSensorTest {
    /** 22:00 to 09:30, as when nothing is known. */
    private val night = listOf(NightGuard.DEFAULT)
    private fun at(h: Int, m: Int = 0, day: Int = 29) = LocalDateTime.of(2026, 11, day, h, m)

    @Test fun theFirstRunTakesTheWatchsValue() {
        assertEquals(Mode.ALWAYS, HrSensor.firstMode("always"))
        assertEquals(Mode.WORKOUTS, HrSensor.firstMode("activities"))
        assertEquals(Mode.OFF, HrSensor.firstMode("off"))
        assertNull("not read: not decided", HrSensor.firstMode(null))
    }

    @Test fun aChoiceIsWrittenOutsideTheNightAndKept() {
        assertEquals(Step.Write("always"), HrSensor.step(Mode.ALWAYS, "activities", at(12), night))
        assertEquals(Step.Write("activities"), HrSensor.step(Mode.WORKOUTS, "always", at(15), night))
        assertEquals(Step.Write("off"), HrSensor.step(Mode.OFF, "always", at(15), night))
        assertEquals(Step.Keep, HrSensor.step(Mode.WORKOUTS, "activities", at(15), night))
        // Inside the night window: at the first connection after it.
        assertEquals(Step.Pending, HrSensor.step(Mode.ALWAYS, "activities", at(23), night))
        assertEquals(Step.Pending, HrSensor.step(Mode.WORKOUTS, "always", at(9, 30), night))
        assertEquals(Step.Write("activities"), HrSensor.step(Mode.WORKOUTS, "always", at(9, 31), night))
        assertEquals("not read: nothing to decide", Step.Keep, HrSensor.step(Mode.ALWAYS, null, at(12), night))
    }

    @Test fun theLastNightIsTheSpanThatEndedLast() {
        val (start, end) = HrSensor.lastNight(at(10), night)!!
        assertEquals(at(22, day = 28), start)
        assertEquals(at(9, 31), end)
    }

    @Test fun pluginsNeverWriteIt() {
        assertTrue(HrSensor.refusesPlugin(listOf("hr_measurement")))
        assertTrue(HrSensor.refusesPlugin(listOf("auto_light", "hr_measurement")))
        assertEquals(false, HrSensor.refusesPlugin(listOf("auto_light")))
        assertEquals(Mode.WORKOUTS, Mode.fromWatch("activities"))
        assertEquals("the three choices of the watch", listOf("always", "activities", "off"), Mode.entries.map { it.watch })
        assertNull(Mode.fromWatch("sometimes"))
    }
}
