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
    private fun auto(now: LocalDateTime, held: String, wakeIdle: Boolean = true, nightRead: LocalDateTime? = null, healthRead: LocalDateTime? = null) =
        HrSensor.step(Mode.AUTO, held, now, night, wakeIdle, nightRead, healthRead)

    @Test fun theFirstRunTakesTheWatchsValue() {
        assertEquals(Mode.ALWAYS, HrSensor.firstMode("always"))
        assertEquals(Mode.WORKOUTS, HrSensor.firstMode("activities"))
        assertEquals(Mode.OFF, HrSensor.firstMode("off"))
        assertNull("not read: not decided", HrSensor.firstMode(null))
    }

    @Test fun aFixedChoiceIsWrittenOutsideTheNightAndKept() {
        assertEquals(Step.Write("always"), HrSensor.step(Mode.ALWAYS, "activities", at(12), night))
        assertEquals(Step.Write("activities"), HrSensor.step(Mode.WORKOUTS, "always", at(15), night))
        assertEquals(Step.Write("off"), HrSensor.step(Mode.OFF, "always", at(15), night))
        assertEquals(Step.Keep, HrSensor.step(Mode.WORKOUTS, "activities", at(15), night))
        // Inside the night window: at the first connection after it.
        assertEquals(Step.Pending, HrSensor.step(Mode.ALWAYS, "activities", at(23), night))
        assertEquals(Step.Pending, HrSensor.step(Mode.WORKOUTS, "always", at(9, 30), night))
        assertEquals(Step.Write("activities"), HrSensor.step(Mode.WORKOUTS, "always", at(9, 31), night))
        // A fixed choice ignores the wake-up and the night's record.
        assertEquals(Step.Keep, HrSensor.step(Mode.WORKOUTS, "activities", at(15), night, wakeIdle = false))
        assertEquals("not read: nothing to decide", Step.Keep, HrSensor.step(Mode.ALWAYS, null, at(12), night))
    }

    @Test fun automaticIsAlwaysFromNinetyMinutesBeforeTheNight() {
        assertEquals(Step.Keep, auto(at(15), "activities"))
        assertEquals(Step.Write("activities"), auto(at(20, 29), "always"))
        assertEquals(Step.Write("always"), auto(at(20, 30), "activities"))
        assertEquals(Step.Write("always"), auto(at(21, 59), "activities"))
        assertEquals(Step.Keep, auto(at(21, 0), "always"))
    }

    @Test fun automaticNeverWritesInsideTheNight() {
        assertEquals(Step.Keep, auto(at(23), "always"))
        assertEquals(Step.Keep, auto(at(9, 30), "always", wakeIdle = true, nightRead = at(7)))
        // The evening switch did not land: left for the night, Today says so.
        assertEquals(Step.Missed, auto(at(22, 0), "activities"))
    }

    @Test fun afterTheNightAlwaysStaysUntilTheWakeUpIsDoneAndTheNightIsRead() {
        val read = at(8)
        // Window over, wake-up done, night read: back to workouts only.
        assertEquals(Step.Write("activities"), auto(at(9, 45), "always", nightRead = read))
        // A wake-up still runs: stays.
        assertEquals(Step.Keep, auto(at(9, 45), "always", wakeIdle = false, nightRead = read))
        // The night not read yet: stays; a read after the window that brought no night also ends it.
        assertEquals(Step.Keep, auto(at(9, 45), "always", healthRead = at(9)))
        assertEquals(Step.Write("activities"), auto(at(9, 45), "always", healthRead = at(9, 40)))
        // A night read the day before is not tonight's.
        assertEquals(Step.Keep, auto(at(9, 45), "always", nightRead = at(8, day = 28)))
        // At the latest three hours after the window.
        assertEquals(Step.Write("activities"), auto(at(12, 31), "always", wakeIdle = false))
        // Not held as Always (the switch never landed): nothing to keep in the morning.
        assertEquals(Step.Keep, auto(at(9, 45), "activities", wakeIdle = false))
    }

    @Test fun theLastNightIsTheSpanThatEndedLast() {
        val (start, end) = HrSensor.lastNight(at(10), night)!!
        assertEquals(at(22, day = 28), start)
        assertEquals(at(9, 31), end)
        assertTrue(HrSensor.before(at(20, 30), night))
    }

    @Test fun pluginsNeverWriteIt() {
        assertTrue(HrSensor.refusesPlugin(listOf("hr_measurement")))
        assertTrue(HrSensor.refusesPlugin(listOf("auto_light", "hr_measurement")))
        assertEquals(false, HrSensor.refusesPlugin(listOf("auto_light")))
        assertEquals(Mode.WORKOUTS, Mode.fromWatch("activities"))
        assertNull(Mode.fromWatch("sometimes"))
    }
}
