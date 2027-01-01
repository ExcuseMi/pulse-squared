package io.github.excusemi.pulsesquared.plugin.jsruntime

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The phone's own calendars through Android's calendar provider (READ_CALENDAR, asked when the person shares the first
 * one). Recurring events come expanded by the provider; each event's own reminders ([CalendarContract.Reminders], the
 * minutes before) go with it. Android has no standard store for reminders or tasks: nothing else is read.
 */
internal class AndroidPhoneCalendars(private val context: () -> Context?) : PhoneCalendarSource {
    override fun hasPermission(): Boolean = context()?.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    override fun calendars(): List<PhoneCalendar> {
        val c = context()?.takeIf { hasPermission() } ?: return emptyList()
        val out = mutableListOf<PhoneCalendar>()
        runCatching {
            c.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, CalendarContract.Calendars.ACCOUNT_NAME),
                null, null, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            )?.use { q -> while (q.moveToNext()) out += PhoneCalendar(q.getLong(0).toString(), q.getString(1).orEmpty(), q.getString(2).orEmpty()) }
        }
        return out
    }

    override fun events(ids: Set<String>, names: Map<String, String>, from: Long, to: Long, zone: ZoneId): List<CalEvent> {
        val c = context()?.takeIf { hasPermission() && ids.isNotEmpty() } ?: return emptyList()
        val numeric = ids.mapNotNull { it.toLongOrNull() }
        if (numeric.isEmpty()) return emptyList()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, from); ContentUris.appendId(it, to) }.build()
        val rows = mutableListOf<Row>()
        runCatching {
            c.contentResolver.query(
                uri,
                arrayOf(
                    CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.CALENDAR_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
                    CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.STATUS,
                    CalendarContract.Instances.SELF_ATTENDEE_STATUS,
                ),
                "${CalendarContract.Instances.CALENDAR_ID} IN (${numeric.joinToString(",")})", null, CalendarContract.Instances.BEGIN,
            )?.use { q ->
                while (q.moveToNext() && rows.size < JsCalendar.MAX_EVENTS + 1) {
                    if (q.getInt(7) == CalendarContract.Events.STATUS_CANCELED) continue
                    rows += Row(q.getLong(0), q.getLong(1), q.getString(2).orEmpty(), q.getLong(3), q.getLong(4), q.getInt(5) != 0, q.getString(6).orEmpty(),
                        q.getInt(8) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED)
                }
            }
        }
        val reminders = reminders(c, rows.map { it.eventId }.distinct())
        return rows.map { r ->
            // An all-day event is stored from midnight UTC to midnight UTC: it is a date, so it starts at local midnight.
            val (start, end) = if (r.allDay) day(r.begin, zone) to day(r.end, zone) else r.begin to r.end
            CalEvent(
                "phone:${r.calendarId}:${r.eventId}:${r.begin}", "phone:${r.calendarId}", names[r.calendarId.toString()].orEmpty(), r.title, start, end, r.allDay, r.location,
                reminders[r.eventId].orEmpty(), declined = r.declined,
            )
        }
    }

    private class Row(val eventId: Long, val calendarId: Long, val title: String, val begin: Long, val end: Long, val allDay: Boolean, val location: String,
        val declined: Boolean)

    private fun day(utcMillis: Long, zone: ZoneId): Long = Instant.ofEpochMilli(utcMillis).atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

    /** Each event's own reminder minutes, longest first; a default reminder of the calendar (-1) is not an own one. */
    private fun reminders(c: Context, eventIds: List<Long>): Map<Long, List<Int>> {
        if (eventIds.isEmpty()) return emptyMap()
        val out = mutableMapOf<Long, MutableList<Int>>()
        runCatching {
            eventIds.chunked(200).forEach { chunk ->
                c.contentResolver.query(
                    CalendarContract.Reminders.CONTENT_URI, arrayOf(CalendarContract.Reminders.EVENT_ID, CalendarContract.Reminders.MINUTES),
                    "${CalendarContract.Reminders.EVENT_ID} IN (${chunk.joinToString(",")})", null, null,
                )?.use { q -> while (q.moveToNext()) q.getInt(1).takeIf { it >= 0 }?.let { out.getOrPut(q.getLong(0)) { mutableListOf() } += it } }
            }
        }
        return out.mapValues { (_, v) -> v.distinct().sortedDescending() }
    }
}
