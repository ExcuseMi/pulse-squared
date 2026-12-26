package io.github.excusemi.pulsesquared.routine.live

import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.ConditionCall
import io.github.excusemi.pulsesquared.routine.model.Otherwise
import io.github.excusemi.pulsesquared.routine.model.Routine
import org.junit.Assert.assertEquals
import org.junit.Test

/** The 15-minute job is there for a routine whose alarm can be missed, not for one that runs on an event at once. */
class RoutineWorkerTest {
    private val triggers = BuiltinRoutines({ "" }).triggers().associateBy { it.key }
    private val asleep = listOf(ConditionCall(Call("app:sleep/asleep")))

    private fun needs(trigger: String, conditions: List<ConditionCall> = emptyList(), otherwise: Otherwise? = null, on: Boolean = true) =
        RoutineWorker.needsJob(Routine("r1", on = on, trigger = Call(trigger), conditions = conditions, otherwise = otherwise), triggers::get)

    @Test fun onlyWhatPlansOrWaitsNeedsIt() {
        assertEquals(false, needs(B.NOTIFICATION))
        assertEquals(false, needs(B.CALL))
        assertEquals("skipped when it does not hold", false, needs(B.NOTIFICATION, asleep))
        assertEquals(true, needs(B.NOTIFICATION, asleep, Otherwise.Wait()))
        assertEquals(true, needs(B.TIME_AT))
        assertEquals(true, needs(B.CAL_EVENT))
        assertEquals(true, needs(B.SLEEP_LEFT))
        assertEquals("not known yet", true, needs("js:weather/precipitation"))
        assertEquals(false, needs(B.TIME_AT, on = false))
    }
}
