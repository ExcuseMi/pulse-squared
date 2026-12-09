package io.github.excusemi.pulsesquared.ui.today

import java.time.LocalDate
import io.github.excusemi.pulsesquared.history.DayRow
import org.avmedia.gshockapi.model.ActivitySeconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The day's active time split into the watch's categories: walking, running, cycling and other add up to it. */
class DayActivityTest {
    // A made-up day in the form the watch reads it.
    private val watch = ActivitySeconds(runSeconds = 0, walkSeconds = 3900, cycleSeconds = 420, sittingSeconds = 0, otherSeconds = 600, stillSeconds = 25000, activeSeconds = 4920)

    @Test fun theSlicesAreTheCategoriesAndAddUpToTheActiveTime() {
        val a = DayActivity.of(watch)!!
        assertEquals(4920, a.activeSeconds)
        assertEquals(a.activeSeconds, a.slices.sumOf { it.second })
        // Largest first, running (0) left out; the unnamed value is no slice.
        assertEquals(listOf(DayPart.WALK, DayPart.OTHER, DayPart.CYCLE), a.slices.map { it.first })
        // Cycling is its own category again.
        assertEquals(420, a.seconds[DayPart.CYCLE])
        assertEquals(600, a.seconds[DayPart.OTHER])
    }

    @Test fun runningIsACategoryAndSittingIsNotOther() {
        // Running 40, walking 3200, cycling 1500, other 900 make the watch's 5640 s.
        val a = DayActivity.of(ActivitySeconds(40, 3200, 1500, 0, 900, 18000, 5640))!!
        assertEquals(5640, a.activeSeconds)
        assertEquals(40, a.seconds[DayPart.RUN])
        assertEquals(900, DayActivity.of(ActivitySeconds(40, 3200, 1500, 30, 900, 18000, 5670))!!.seconds[DayPart.OTHER])
    }

    @Test fun aStoredDayWithoutCycleAndOtherHasTheRestAsOther() {
        val a = DayActivity.of(DayRow("2026-11-20", activeMin = 62, walkSec = 3000, runSec = 120))!!
        assertEquals(62 * 60 - 3120, a.seconds[DayPart.OTHER])
        assertEquals(0, a.seconds[DayPart.CYCLE])
        assertEquals(62 * 60, a.activeSeconds)
        // Read back through the store's ActivitySeconds (cycle and other 0): the same rest, not lost.
        assertEquals(600, DayActivity.of(ActivitySeconds(120, 3000, 0, 0, 0, 20000, 3720))!!.seconds[DayPart.OTHER])
        // A day that has them stored keeps them apart.
        val split = DayActivity.of(DayRow("2026-11-21", activeMin = 65, walkSec = 3000, runSec = 0, cycleSec = 300, otherSec = 600))!!
        assertEquals(300, split.seconds[DayPart.CYCLE])
        assertEquals(600, split.seconds[DayPart.OTHER])
    }

    @Test fun nothingMeasuredIsNoDay() {
        assertNull(DayActivity.of(DayRow("2026-11-20", steps = 5000)))
        assertNull(DayActivity.of(DayRow("2026-11-20")))
        assertEquals(0, DayActivity.of(ActivitySeconds(0, 0, 0, 0, 0, 0, 0))!!.activeSeconds)
    }

    @Test fun durationsAreWholeMinutes() {
        // As the steps card's active minutes: 4920 s is 82 min there and 1 h 22 m here.
        assertEquals(1 to 22, DayActivity.hoursMinutes(4920))
        assertEquals(0 to 0, DayActivity.hoursMinutes(59))
        assertEquals(0 to 1, DayActivity.hoursMinutes(60))
        assertEquals(6 to 56, DayActivity.hoursMinutes(25000))
    }

    @Test fun aTinySliceStaysVisibleAndTheRingStaysWhole() {
        val sweeps = donutSweeps(listOf(30000, 16))
        assertEquals(360f, sweeps.sum(), 0.01f)
        assertEquals(MIN_SWEEP, sweeps[1], 0.01f)
    }

    @Test fun theComparisonAveragesTheEarlierDays() {
        val today = LocalDate.of(2026, 11, 28)
        val rows = listOf(
            DayRow("2026-11-27", activeMin = 100, walkSec = 3000, runSec = 0, cycleSec = 1800, otherSec = 1200),
            DayRow("2026-11-26", activeMin = 60, walkSec = 2000, runSec = 0),
        )
        val c = DayCompare.of(rows, today, 7, DayActivity.of(watch))
        assertEquals(7, c.days.size)
        assertEquals(2, c.earlierDays)
        assertEquals(2500, c.averages[DayPart.WALK])
        // Cycling on the day that has it; the day stored before the split has its rest as other.
        assertEquals(900, c.averages[DayPart.CYCLE])
        assertEquals((1200 + 1600) / 2, c.averages[DayPart.OTHER])
        assertEquals(4920, c.days.last()!!.activeSeconds)
        assertNull(c.days.first())
    }

    @Test
    fun aFewSecondsOfACategoryAreNotShown() {
        val a = DayActivity.of(ActivitySeconds(runSeconds = 0, walkSeconds = 40, cycleSeconds = 90, sittingSeconds = 0, otherSeconds = 600, stillSeconds = 0, activeSeconds = 730))!!
        assertEquals(listOf(DayPart.OTHER), a.shownSlices.map { it.first })
        assertEquals(730, a.activeSeconds)
        val noise = DayActivity.of(ActivitySeconds(runSeconds = 0, walkSeconds = 40, cycleSeconds = 90, sittingSeconds = 0, otherSeconds = 70, stillSeconds = 0, activeSeconds = 200))!!
        assertEquals(emptyList<Pair<DayPart, Int>>(), noise.shownSlices)
    }
}
