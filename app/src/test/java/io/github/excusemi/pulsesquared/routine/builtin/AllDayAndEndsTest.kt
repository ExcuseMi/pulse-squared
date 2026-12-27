package io.github.excusemi.pulsesquared.routine.builtin

import io.github.excusemi.pulsesquared.plugin.jsruntime.CalEvent
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Params
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** T1: an all-day event's time of day (09:00 unless set, shown with all-day events picked). T13: which start ends which. */
class AllDayAndEndsTest {
    private val b = BuiltinRoutines({ "" })
    private val cal = b.triggers().first { it.key == B.CAL_EVENT }

    @Test fun theCalendarTriggerPlacesAWholeDayAtNineUnlessSet() {
        assertEquals(B.DAY_TIME, cal.dayTime)
        val p = cal.param(B.DAY_TIME)!!
        assertFalse("an older routine has none: it is not unfinished", p.required)
        assertEquals("09:00", Params.text(Params.of(Call(B.CAL_EVENT), p)))
    }

    @Test fun theTimeRowShowsOnlyWithAllDayEventsPicked() {
        val timed = Call(B.CAL_EVENT)
        assertFalse(B.shownParams(timed, cal.params).any { it.id == B.DAY_TIME })
        val allDay = Call(B.CAL_EVENT, mapOf(B.KINDS to Arg.Ids(listOf(B.TIMED, B.ALL_DAY))))
        assertTrue(B.shownParams(allDay, cal.params).any { it.id == B.DAY_TIME })
    }

    @Test fun anAllDayEventIsAWholeDayInTheFeed() {
        val zone = ZoneId.of("Europe/Brussels")
        val feed = BuiltinFeeds.calendar(listOf(
            CalEvent("u1", "c1", "Bins", "Paper", 0, 86_400_000, true, "", emptyList()),
            CalEvent("u2", "c1", "Work", "Stand-up", 0, 900_000, false, "", emptyList()),
        ), zone)
        assertEquals(listOf(true, false), feed.map { it.wholeDay })
    }

    /** Only an event with a time of its own ends at a moment; an all-day event and a to-do do not. */
    @Test fun anEventEndsAtItsEnd() {
        val feed = BuiltinFeeds.calendarEnds(listOf(
            CalEvent("u1", "c1", "Bins", "Paper", 0, 86_400_000, true, "", emptyList()),
            CalEvent("u2", "c1", "Work", "Stand-up", 0, 900_000, false, "", emptyList()),
            CalEvent("u3", "c1", "Work", "No length", 5, 5, false, "", emptyList()),
        ), ZoneId.of("Europe/Brussels"))
        assertEquals(listOf(900_000L to "Stand-up"), feed.map { it.at to it.values["title"] })
        assertTrue("the calendars are read for it", B.CAL_END in B.CAL_STARTS)
    }

    @Test fun startsThatEndAndTheirEnds() {
        val t = b.triggers().associateBy { it.key }
        assertEquals(B.LEFT, t.getValue(B.ARRIVED).endedBy)
        assertEquals(B.ARRIVED, t.getValue(B.LEFT).endedBy)
        assertEquals(B.DISCONNECTED, t.getValue(B.CONNECTED).endedBy)
        assertEquals(B.WOKE_UP, t.getValue(B.FELL_ASLEEP).endedBy)
        assertEquals(B.FACT, b.factTrigger(emptyList()).endedBy)
        assertEquals(B.TO, b.factTrigger(emptyList()).endedByFlip)
        // A press, a message, an email: nothing ends them, they wait their hours.
        assertNull(t.getValue(B.BUTTON).endedBy)
        assertNull(t.getValue(B.NTFY).endedBy)
    }

    @Test fun skipWordsSplitOnCommasOnly() {
        val r = io.github.excusemi.pulsesquared.routine.model.Routine("r", trigger = Call(B.CAL_EVENT, mapOf(B.SKIP_WORDS to Arg.Scalar("lunch pauze, Vrij"))))
        assertFalse(BuiltinFeeds.noSkipWord(r, "Lunch pauze met Jan"))
        assertTrue("one phrase: both words together", BuiltinFeeds.noSkipWord(r, "Lunch met Jan"))
        assertFalse(BuiltinFeeds.noSkipWord(r, "vrijdag"))
    }
}
