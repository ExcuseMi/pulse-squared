package io.github.excusemi.pulsesquared.ui.sleep

import org.junit.Assert.assertEquals
import org.junit.Test

/** Set automatically, the card shows the watch's time and says how the plan compares (review 12-18 slice 13 M1). */
class SleepWindowAutoShownTest {
    @Test fun theWatchTimeIsShownWhenThePlanIsWithinTheStep() {
        val s = SleepWindow.autoShown("22:30", 22 * 60 + 40)
        assertEquals(22 * 60 + 30, s.minutes)
        assertEquals(SleepWindow.AutoState.KEPT, s.state)
    }

    @Test fun aPlanNotWrittenIsNamedAndTheWatchTimeShown() {
        val s = SleepWindow.autoShown("21:00", 23 * 60)
        assertEquals(21 * 60, s.minutes)
        assertEquals(23 * 60, s.plan)
        assertEquals(SleepWindow.AutoState.NOT_ON_WATCH, s.state)
    }

    @Test fun theSameTimeAndAcrossMidnight() {
        assertEquals(SleepWindow.AutoState.SAME, SleepWindow.autoShown("07:00", 7 * 60).state)
        assertEquals(SleepWindow.AutoState.KEPT, SleepWindow.autoShown("23:55", 5).state)
    }

    @Test fun notReadShowsThePlanAndSaysSo() {
        val s = SleepWindow.autoShown(null, 7 * 60)
        assertEquals(7 * 60, s.minutes)
        assertEquals(SleepWindow.AutoState.NOT_READ, s.state)
    }
}
