package io.github.excusemi.pulsesquared.ui.routine

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.ui.activity.LocalRoutineLinks
import io.github.excusemi.pulsesquared.ui.activity.RoutineLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A log line of a routine keeps its ids; the App log shows the routine's name now over it, only on the phone. */
@RunWith(RobolectricTestRunner::class)
class RoutineLogNameTest {
    @get:Rule val compose = createComposeRule()

    private val named = Routine("rabcdefghij", name = "Notifications from Ann", trigger = Call("app:phone/notification"))
    private val unnamed = Routine("rbcdefghijk", trigger = Call("app:time/at"), summary = "When it is 07:30 every day")
    private val names = routineNames(listOf(named, unnamed))

    @Test fun namesComeFromTheRoutinesNow() {
        assertEquals("Notifications from Ann", names("rabcdefghij"))
        assertEquals("without a name: the sentence it had", "When it is 07:30 every day", names("rbcdefghijk"))
        assertNull("a routine that is gone", names("rcdefghijkm"))
    }

    @Test fun theLabelShowsTheNameAndTheLineKeepsItsIds() {
        val line = "Routine rabcdefghij n23456789: fired, step s1 done"
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalRoutineLinks provides RoutineLinks(name = names)) {
                androidx.compose.foundation.layout.Column {
                    RoutineLogName(line)
                    RoutineLogName("Routine rcdefghijkm: turned on")
                    RoutineLogName("Watch connected")
                }
            }
        }
        compose.onNodeWithText("Routine: Notifications from Ann").assertExists()
        assertEquals(1, compose.onAllNodesWithTag(logNameTag(line)).fetchSemanticsNodes().size)
        assertEquals("a gone routine shows no label", 0, compose.onAllNodesWithTag(logNameTag("Routine rcdefghijkm: turned on")).fetchSemanticsNodes().size)
    }
}
