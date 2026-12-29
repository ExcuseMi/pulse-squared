package io.github.excusemi.pulsesquared.ui.design

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A goal's bar goes on over the goal: the mark moves left as more comes on top. */
class GoalPartsTest {
    @Test fun upToTheGoalNothingIsOver() {
        listOf(-1f to 0f, 0f to 0f, 0.5f to 0.5f, 1f to 1f, Float.NaN to 0f).forEach { (f, want) -> assertEquals("$f", want to 0f, goalParts(f)) }
    }

    @Test fun overTheGoalBothPartsFillTheBar() {
        val (goal, over) = goalParts(1.4f)
        assertEquals(1 / 1.4f, goal, 0.001f)
        assertEquals(1f, goal + over, 0.001f)
    }

    @Test fun eachPartCanBeSeen() {
        listOf(1.0001f, 1.01f, 3f, 50f).forEach { f ->
            val (goal, over) = goalParts(f)
            assertTrue("$f: $goal $over", goal >= 0.1f && over >= 0.039f)
        }
    }
}
