package io.github.excusemi.pulsesquared.ui.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A number setting takes a whole number in its range (79 bpm for 30 to 120) and refuses others with the range. */
class NumberProblemTest {
    @Test fun inRangeIsTaken() {
        assertNull(numberProblem("79", 30..120, "30 to 120 bpm"))
        assertNull(numberProblem("30", 30..120, "30 to 120 bpm"))
        assertNull(numberProblem("120", 30..120, "30 to 120 bpm"))
    }

    @Test fun outOfRangeOrEmptySaysTheRange() {
        listOf("29", "121", "", "7x").forEach { assertEquals(it, "30 to 120 bpm", numberProblem(it, 30..120, "30 to 120 bpm")) }
    }
}
