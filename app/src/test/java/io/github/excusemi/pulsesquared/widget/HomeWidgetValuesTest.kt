package io.github.excusemi.pulsesquared.widget

import io.github.excusemi.pulsesquared.widget.WidgetValue.HEART
import io.github.excusemi.pulsesquared.widget.WidgetValue.READINESS
import io.github.excusemi.pulsesquared.widget.WidgetValue.RECOVERY
import io.github.excusemi.pulsesquared.widget.WidgetValue.SCORE
import io.github.excusemi.pulsesquared.widget.WidgetValue.SLEEP
import io.github.excusemi.pulsesquared.widget.WidgetValue.STEPS
import io.github.excusemi.pulsesquared.widget.WidgetValue.STRAIN
import org.junit.Assert.assertEquals
import org.junit.Test

/** The choice of what the home screen widget shows: its stored text, its swaps, and what gives way on a very low one. */
class HomeWidgetValuesTest {
    private val default = listOf(RECOVERY, SLEEP, HEART, STEPS)

    @Test fun theStandardIsTheWidgetAsItWas() {
        assertEquals(default, HomeWidgetValues.DEFAULT)
        assertEquals(default, HomeWidgetValues.of(null))
    }

    @Test fun whatIsStoredComesBack() {
        for (spots in listOf(default, listOf(RECOVERY, STRAIN, SCORE, null), listOf(null, null, READINESS, null), listOf(STEPS, HEART, SLEEP, RECOVERY)))
            assertEquals(spots, HomeWidgetValues.of(HomeWidgetValues.text(spots)))
        // The texts of a phone that stored them: they never change.
        assertEquals("recovery,strain,sleep_score,nothing", HomeWidgetValues.text(listOf(RECOVERY, STRAIN, SCORE, null)))
        assertEquals("sleep,heart_rate,steps,readiness", HomeWidgetValues.text(listOf(SLEEP, HEART, STEPS, READINESS)))
    }

    @Test fun aDamagedOneIsTheStandard() {
        for (text in listOf("", " ", ",", ",,,", "recovery", "recovery,strain,sleep_score", "recovery,strain,sleep_score,nothing,steps", "recovery,moon,steps,nothing",
            "recovery,recovery,steps,nothing", "nothing,nothing,nothing,nothing", "RECOVERY,sleep,steps,strain", "recovery, sleep, steps, strain"))
            assertEquals(text, default, HomeWidgetValues.of(text))
    }

    /** A test build kept what a tap opens behind the values: they are read as if it were not there. */
    @Test fun whatATestBuildAddedDoesNoHarm() {
        assertEquals(listOf(RECOVERY, STRAIN, SCORE, null), HomeWidgetValues.of("recovery,strain,sleep_score,nothing;window"))
        assertEquals(default, HomeWidgetValues.of("recovery,sleep,heart_rate,steps;window"))
        assertEquals("damaged values are the standard ones", default, HomeWidgetValues.of("moon;window"))
    }

    @Test fun aValueFromAnotherSpotSwaps() {
        assertEquals("a new one", listOf(RECOVERY, STRAIN, HEART, STEPS), HomeWidgetValues.with(default, 1, STRAIN))
        assertEquals("a swap", listOf(STEPS, SLEEP, HEART, RECOVERY), HomeWidgetValues.with(default, 0, STEPS))
        assertEquals("the same", default, HomeWidgetValues.with(default, 2, HEART))
        assertEquals("with an empty spot", listOf(RECOVERY, null, SLEEP, STEPS), HomeWidgetValues.with(listOf(RECOVERY, SLEEP, null, STEPS), 2, SLEEP))
    }

    @Test fun theLastValueStays() {
        val two = listOf(null, SLEEP, null, STEPS)
        val one = HomeWidgetValues.with(two, 1, null)
        assertEquals(listOf(null, null, null, STEPS), one)
        assertEquals(one, HomeWidgetValues.with(one, 3, null))
        assertEquals(listOf(STEPS, null, null, null), HomeWidgetValues.with(one, 0, STEPS))
    }

    /** The heart rate of the standard choice, as before; of any other the last one. */
    @Test fun whatAVeryLowWidgetLeavesOut() {
        assertEquals(listOf(RECOVERY, SLEEP, STEPS), HomeWidgetValues.fitting(default, 3))
        assertEquals(listOf(RECOVERY, SLEEP, STEPS), HomeWidgetValues.fitting(listOf(RECOVERY, SLEEP, STEPS, HEART), 3))
        assertEquals(listOf(HEART, STRAIN, SCORE), HomeWidgetValues.fitting(listOf(HEART, STRAIN, SCORE, READINESS), 3))
        assertEquals(listOf(HEART, STRAIN), HomeWidgetValues.fitting(listOf(HEART, STRAIN), 3))
        assertEquals(default, HomeWidgetValues.fitting(default, 4))
    }

    @Test fun threeStandAsOneAboveTwo() {
        fun lines(size: WidgetSize) = (1..4).map { WidgetGrid(size, it).lines }
        assertEquals(listOf(listOf(1), listOf(1, 1), listOf(1, 2), listOf(2, 2)), lines(WidgetSize.SQUARE_HIGH))
        assertEquals(listOf(listOf(1), listOf(2), listOf(3), listOf(4)), lines(WidgetSize.LINE))
        assertEquals(listOf(listOf(1), listOf(2), listOf(3), listOf(4)), lines(WidgetSize.NARROW_TALL))
    }
}
