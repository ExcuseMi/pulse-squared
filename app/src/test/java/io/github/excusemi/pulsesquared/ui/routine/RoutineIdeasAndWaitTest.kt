package io.github.excusemi.pulsesquared.ui.routine

import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.engine.RoutineEngine
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Routine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 09-L9: an idea already made opens the routine made from it. T13: "Do it later" says it ends with its start. */
class RoutineIdeasAndWaitTest {
    @Test fun anIdeaAlreadyMadeIsTheRoutineMadeFromIt() {
        val made = Routine("r7", trigger = Call(B.ARRIVED), origin = "app:suggest/phone")
        assertEquals("r7", RoutineData.made(listOf(Routine("r1", trigger = Call(B.LEFT)), made), "app:suggest/phone"))
        assertNull(RoutineData.made(listOf(made), "app:suggest/other"))
    }

    @Test fun aStartWithAnEndWaitsUntilItIsOverAtMostItsHours() {
        val t = BuiltinRoutines({ "" }).triggers().associateBy { it.key }
        val hours = (RoutineEngine.EVENT_WAIT_MS / 3_600_000L).toInt()
        assertEquals(WaitLimit.WhileStartHolds(hours), WaitLimit.of(t.getValue(B.ARRIVED)))
        assertEquals(WaitLimit.Hours(hours), WaitLimit.of(t.getValue(B.BUTTON)))
        assertEquals(WaitLimit.Moment, WaitLimit.of(t.getValue(B.CAL_EVENT)))
    }
}
