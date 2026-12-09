package io.github.excusemi.pulsesquared.ui.design

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The minutes editor's rules: typed values in range, rounded to the step; each once, the largest first, at most max. */
class MinutesSpecTest {
    private val list = MinutesSpec(0..10080, max = 3, quick = listOf(0, 5, 10))

    @Test fun aTypedValueMustBeInRange() {
        assertEquals(45, list.parse("45"))
        assertEquals(0, list.parse(" 0 "))
        assertNull(list.parse(""))
        assertNull(list.parse("x"))
        assertNull(list.parse("10081"))
    }

    @Test fun addingKeepsEachOnceSortedAndAtMostMax() {
        assertEquals(listOf(10, 0), list.add(listOf(0), 10))
        assertEquals(listOf(10, 0), list.add(listOf(10, 0), 10))
        assertEquals(listOf(30, 10, 0), list.add(listOf(10, 0), 30))
        assertEquals(listOf(30, 10, 0), list.add(listOf(30, 10, 0), 45))
        assertEquals(listOf(60, 10), list.normal(listOf(10, 60, 10, -3)))
    }

    @Test fun oneValueIsReplaced() {
        val one = MinutesSpec(1..480, max = 1)
        assertEquals(listOf(25), one.add(listOf(60), 25))
    }

    @Test fun aStepRoundsToTheNearest() {
        val quarters = MinutesSpec(15..360, step = 15)
        assertEquals(30, quarters.parse("37"))
        assertEquals(45, quarters.parse("38"))
        assertEquals(360, quarters.parse("360"))
        assertNull(quarters.parse("10"))
    }

    @Test fun labelsJoinInOneLine() = assertEquals("10 min before, at the start", joinLabels(listOf("10 min before", "At the start")))
}
