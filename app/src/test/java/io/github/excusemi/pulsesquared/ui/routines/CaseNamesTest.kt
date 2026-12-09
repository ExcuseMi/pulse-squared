package io.github.excusemi.pulsesquared.ui.routines

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A While routine case's name from its conditions: all of them while short, else the first and how many more. */
class CaseNamesTest {
    private fun name(vararg groups: List<String>) = CaseNames.name(groups.toList(), "; or ") { f, n -> "$f and $n more" }

    @Test fun noConditionHasNoName() {
        assertNull(name())
        assertNull(name(emptyList()))
    }

    @Test fun oneConditionIsTheName() {
        assertEquals("Asleep", name(listOf("Asleep")))
        assertEquals("In Zwembad", name(listOf("In Zwembad")))
        assertEquals("Heart rate over 120", name(listOf("Heart rate over 120")))
    }

    @Test fun aLongOneStaysWhole() {
        val long = "In the night window from 30 min before"
        assertEquals(long, name(listOf(long)))
    }

    @Test fun shortOnesAreAllSaid() {
        assertEquals("Asleep, dark", name(listOf("Asleep", "Dark")))
        assertEquals("Driving; or at home", name(listOf("Driving"), listOf("At home")))
        // A name of capitals stays as it is.
        assertEquals("Dark, GPS on", name(listOf("Dark", "GPS on")))
    }

    @Test fun longOnesSayTheFirstAndHowManyMore() {
        assertEquals("In Zwembad and 2 more", name(listOf("In Zwembad", "Between 07:00 and 09:00", "Mon Tue Wed Thu Fri")))
        assertEquals("Heart rate over 120 and 1 more", name(listOf("Heart rate over 120"), listOf("Within 30 min after waking up")))
    }

    /** Two conditions that fit on the title's two lines are both named, not "and 1 more". */
    @Test fun allAreNamedWhileTheyFitOnTwoLines() {
        assertEquals("Binnen 1 u na het wakker worden, je slaapt", name(listOf("Binnen 1 u na het wakker worden", "je slaapt")))
        assertEquals("Long and 1 more", CaseNames.name(listOf(listOf("Long", "longer")), "; or ", fits = { false }) { f, n -> "$f and $n more" })
        assertEquals("Long, longer", CaseNames.name(listOf(listOf("Long", "longer")), "; or ", fits = { true }) { f, n -> "$f and $n more" })
    }

    @Test fun theFirstStartsWithACapital() = assertEquals("Asleep", name(listOf("asleep")))

    @Test fun emptyAlternativesAreLeftOut() = assertEquals("Driving", name(listOf("Driving"), emptyList()))
}
