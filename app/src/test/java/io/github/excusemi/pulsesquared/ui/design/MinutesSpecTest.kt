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

    @Test fun hoursAndMinutesAreTypedTogether() {
        val sleep = MinutesSpec(60..720, max = 1)
        assertEquals(540, sleep.parse("9", ""))
        assertEquals(90, sleep.parse("1", "30"))
        assertNull(sleep.parse("", ""))
        assertNull(sleep.parse("13", ""))
        assertNull(sleep.parse("0", "30"))
        assertNull(sleep.parse("2", "60"))
    }

    @Test fun daysHoursAndMinutes() {
        assertEquals(2880, list.parse("2", "", ""))
        assertEquals(1440 + 3 * 60 + 15, list.parse("1", "3", "15"))
        assertEquals(36 * 60, list.parse(null, "36", ""))
        assertNull(list.parse("1", "24", ""))
        assertNull(list.parse("", "24", ""))
        assertEquals(MinutesSpec.Problem.HOURS, list.problem("", "24", ""))
        assertEquals(MinutesSpec.Problem.MINUTES, list.problem("", "1", "60"))
        assertEquals(MinutesSpec.Problem.RANGE, list.problem("9", "", ""))
        // Long digits are out of range, never wrapped round into it.
        assertNull(list.parse("99999999999", "", ""))
        assertNull(list.parse(null, "99999999999", ""))
        assertNull(list.parse("99999999999"))
        assertEquals(1, list.dayDigits())
        assertEquals(2, list.hourDigits(true))
        assertNull(list.parse("8", "", ""))
        assertEquals(true, list.days())
        assertEquals(false, MinutesSpec(60..720).days())
    }

    @Test fun hoursFromTwoHoursOfRangeOrAValueOfAnHour() {
        assertEquals(true, MinutesSpec(60..720).hours(emptyList()))
        assertEquals(true, MinutesSpec(5..120).hours(emptyList()))
        assertEquals(false, MinutesSpec(0..60).hours(listOf(10)))
        assertEquals(true, MinutesSpec(0..90).hours(listOf(60)))
    }

    @Test fun labelsJoinInOneLine() = assertEquals("10 min before, at the start", joinLabels(listOf("10 min before", "At the start")))
}
