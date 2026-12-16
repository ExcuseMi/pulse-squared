package io.github.excusemi.pulsesquared.providers.builtin.calendar

import android.provider.CalendarContract
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The phone calendars are watched, so a new event is planned at once and not only by the 15-minute safety net. */
@RunWith(RobolectricTestRunner::class)
class CalendarRuntimeTest {
    @Test fun watchesThePhoneCalendarsOnce() {
        val app = RuntimeEnvironment.getApplication()
        CalendarRuntime.resetObserver(app)
        CalendarRuntime.observe(app)
        CalendarRuntime.observe(app)
        assertEquals(1, shadowOf(app.contentResolver).getContentObservers(CalendarContract.CONTENT_URI).size)
    }
}
