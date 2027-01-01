package io.github.excusemi.pulsesquared.wakeup

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Instances
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.plugin.jsruntime.PhoneCalendarSource
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/** An event the person declined in the phone's calendar: still an event for reminders, no first appointment for the wake-up alarm. */
@RunWith(RobolectricTestRunner::class)
class DeclinedEventTest {
    /** Answers the columns asked for, as Android's calendar provider does. */
    class Calendars : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor = MatrixCursor(projection!!).apply {
            if ("instances" !in uri.path.orEmpty()) return@apply
            listOf(Attendees.ATTENDEE_STATUS_DECLINED, Attendees.ATTENDEE_STATUS_ACCEPTED, Attendees.ATTENDEE_STATUS_TENTATIVE, Attendees.ATTENDEE_STATUS_INVITED,
                Attendees.ATTENDEE_STATUS_NONE, null).forEachIndexed { i, self ->
                val row = mapOf<String, Any?>(Instances.EVENT_ID to i, Instances.CALENDAR_ID to 1, Instances.TITLE to "Made up $i", Instances.BEGIN to i * 1000L, Instances.END to i * 1000L + 500,
                    Instances.ALL_DAY to 0, Instances.STATUS to 1, Instances.SELF_ATTENDEE_STATUS to self)
                addRow(projection.map { row[it] })
            }
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
    }

    @Test fun onlyADeclinedEventIsNoAppointment() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        Shadows.shadowOf(context).grantPermissions(android.Manifest.permission.READ_CALENDAR)
        Robolectric.buildContentProvider(Calendars::class.java).create(android.provider.CalendarContract.AUTHORITY)
        // The source is the plugin module's own.
        val source = Class.forName("io.github.excusemi.pulsesquared.plugin.jsruntime.AndroidPhoneCalendars").constructors.first { it.parameterCount == 1 }
            .newInstance({ context as Context? }) as PhoneCalendarSource
        val events = source.events(setOf("1"), mapOf("1" to "Made up"), 0, 10_000, ZoneId.of("UTC"))
        assertEquals("all stay events", 6, events.size)
        assertEquals(listOf(true, false, false, false, false, false), events.map { it.declined })
        assertEquals((1L..5L).map { Instant.ofEpochMilli(it * 1000) }, WakeUpRuntime.appointmentsOf(events).map { it.start })
    }
}
