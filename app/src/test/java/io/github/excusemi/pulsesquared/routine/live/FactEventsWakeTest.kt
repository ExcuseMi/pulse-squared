package io.github.excusemi.pulsesquared.routine.live

import io.github.excusemi.pulsesquared.events.EventKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Review 12-18 slice 03 M1: an event that fires a trigger and changes a fact (asleep, a place, the connection) also
 * checks the waiting routines again.
 */
class FactEventsWakeTest {
    @Test fun factEventsWakeAlsoWhenTheyFired() {
        for (k in listOf(EventKind.SLEEP_STOPPED, EventKind.SLEEP_STARTED, EventKind.HOME_ENTERED, EventKind.HOME_LEFT,
            EventKind.AREA_ENTERED, EventKind.AREA_LEFT, EventKind.WATCH_CONNECTION_CHANGED))
            assertTrue(k.name, LiveRoutines.wakes(k, fired = true))
    }

    @Test fun aButtonPressThatFiredDoesNot() {
        assertFalse(LiveRoutines.wakes(EventKind.WATCH_BUTTON_PRESSED, fired = true))
        assertTrue(LiveRoutines.wakes(EventKind.WATCH_BUTTON_PRESSED, fired = false))
    }
}

/** Review 12-18 slice 03 M2 (part): a calendar read that throws publishes nothing (no empty feed that retracts reminders). */
class CalendarReadFailedTest {
    @Test fun aFailedReadIsNoEmptyFeed() {
        org.junit.Assert.assertNull(LiveRoutines.calendarEvents<Int> { throw IllegalStateException("no calendar") })
        org.junit.Assert.assertEquals(listOf(1), LiveRoutines.calendarEvents { listOf(1) })
    }
}
