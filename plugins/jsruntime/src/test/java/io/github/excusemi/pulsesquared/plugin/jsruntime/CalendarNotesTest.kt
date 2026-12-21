package io.github.excusemi.pulsesquared.plugin.jsruntime

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import timber.log.Timber
import java.time.ZoneId

/** The App log's calendar lines and Remote help's calendars: counts and names, never an address or a title. */
class CalendarNotesTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private val now = 1_800_000_000_000L
    private val lines = mutableListOf<String>()
    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { synchronized(lines) { lines += message } }
    }

    @Before fun plant() = Timber.plant(tree)
    @After fun uproot() = Timber.uproot(tree)

    private val noPhone = object : PhoneCalendarSource {
        override fun hasPermission() = false
        override fun calendars() = emptyList<PhoneCalendar>()
        override fun events(ids: Set<String>, names: Map<String, String>, from: Long, to: Long, zone: ZoneId) = emptyList<CalEvent>()
    }

    private fun stamp(ms: Long) = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.ofEpochMilli(ms))
    private val body = "BEGIN:VCALENDAR\r\n" + listOf(1L, 30L).joinToString("") { h -> "BEGIN:VEVENT\r\nUID:e$h\r\nSUMMARY:Dentist $h\r\nDTSTART:${stamp(now + h * 3_600_000L)}\r\nEND:VEVENT\r\n" } + "END:VCALENDAR\r\n"

    @Test fun theNextDeliveryIsSaidOnlyWhenItChanges() {
        val log = CalendarNotes.NextLog()
        assertTrue(log.changed("cal", 5L))
        assertFalse(log.changed("cal", 5L))
        assertTrue(log.changed("cal", null))
        assertFalse(log.changed("cal", null))
        assertTrue(log.changed("other", null))
        log.keep(setOf("other"))
        assertEquals(mapOf("other" to null), log.last)
        // A plugin that stops and runs again says its next delivery again.
        assertTrue(log.changed("cal", null))
    }

    @Test fun theLines() {
        assertEquals("Calendar link Work: fetched, 12 events", CalendarNotes.fetched("Work", 12, null))
        assertEquals("Calendar link Work: not fetched (http:404)", CalendarNotes.notFetched("Work", "http:404"))
        assertEquals("Calendar reminders: 2 due for cal, 1 held back (weekend)", CalendarNotes.due("cal", 2, 1, false))
        assertEquals("Calendar reminders: 1 due for cal, 0 held back", CalendarNotes.due("cal", 1, 0, null))
        // 1_800_000_000_000 is 2027-01-15 08:00 UTC, 09:00 in Brussels.
        assertEquals("Calendar reminders: next at 09:00 (cal)", CalendarNotes.next("cal", now, zone, 0, 0))
        assertEquals("Calendar reminders: none in the next 24 hours (3 events seen in 2 calendars)", CalendarNotes.next("cal", null, zone, 3, 2))
    }

    @Test fun aFetchSaysHowManyEventsAndNeverTheAddress() {
        val secret = "https://example.org/private/TOKEN123.ics"
        val hub = CalendarHub(CalendarStore(FakeHost().storage(), null), noPhone, { url -> if ("TOKEN" in url) body else throw IcsFetchError("http:403") }, { now }, { zone })
        hub.addLink("Home", secret)
        hub.addLink("Gone", "https://example.org/gone.ics")
        assertEquals(listOf("Calendar link Home: fetched, 2 events (0 ms)", "Calendar link Gone: not fetched (http:403) (0 ms)"), lines)

        val state = hub.stateJson().toString()
        assertFalse("TOKEN" in state || "example.org" in state || "Dentist" in state)
        val home = hub.stateJson().map { it.asJsonObject }.first { it["name"].asString == "Home" }
        assertEquals("link", home["source"].asString)
        assertEquals(1, home["next24h"].asInt)
        assertEquals(java.time.Instant.ofEpochMilli(now).toString(), home["fetchedAt"].asString)
    }
}
