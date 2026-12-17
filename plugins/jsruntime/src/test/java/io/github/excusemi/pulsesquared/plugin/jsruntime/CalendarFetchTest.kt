package io.github.excusemi.pulsesquared.plugin.jsruntime

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import timber.log.Timber
import java.time.ZoneId

/**
 * Calendar links fresh but cheap: fetched hourly with If-None-Match / If-Modified-Since, a 304 keeps the cached copy
 * without a body, a failure keeps it too, and nothing is fetched while nothing uses calendars.
 */
class CalendarFetchTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private var now = 1_800_000_000_000L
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
    private val body = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:e1\r\nSUMMARY:Dentist\r\nDTSTART:${stamp(now + 3_600_000L)}\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"

    /** A server that answers 304 when the ETag matches; [asked] what each request sent. */
    private inner class Server : IcsFetcher {
        val asked = mutableListOf<IcsValidators?>()
        var fail = false
        override fun fetch(url: String): String = error("only conditional fetches")
        override fun fetchIf(url: String, kept: IcsValidators?): IcsResult {
            asked += kept
            if (fail) throw IcsFetchError("offline")
            return if (kept?.etag == "\"v1\"") IcsResult.NotModified else IcsResult.Body(body, "\"v1\"", "Wed, 02 Dec 2026 10:00:00 GMT")
        }
    }

    @Test fun anUnchangedLinkIsA304AndKeepsItsEvents() {
        val server = Server()
        val hub = CalendarHub(CalendarStore(FakeHost().storage(), null), noPhone, server, { now }, { zone })
        assertNull(hub.addLink("Family", "https://example.org/f.ics"))
        assertEquals(listOf<IcsValidators?>(null), server.asked)
        assertTrue(lines.toString(), lines.contains("Calendar link Family: fetched, 1 events (0 ms)"))
        val link = hub.links().single()
        assertEquals("\"v1\"", link.etag)
        assertEquals("Wed, 02 Dec 2026 10:00:00 GMT", link.lastModified)
        // Not due within the hour.
        now += 59 * 60_000L
        hub.refreshDue()
        assertEquals(1, server.asked.size)
        // Due after an hour: conditional, and the server says unchanged.
        now += 2 * 60_000L
        hub.refreshDue()
        assertEquals(IcsValidators("\"v1\"", "Wed, 02 Dec 2026 10:00:00 GMT"), server.asked.last())
        assertTrue(lines.toString(), lines.contains("Calendar link Family: unchanged (304) (0 ms)"))
        assertEquals(now, hub.links().single().fetchedAt)
        assertEquals(1, hub.events(now - 7_200_000L, now + 7_200_000L).size)
        // A failure keeps the cached copy.
        server.fail = true
        now += 3_600_000L
        hub.refreshDue()
        assertEquals("offline", hub.links().single().error)
        assertEquals(1, hub.events(now - 7_200_000L, now + 7_200_000L).size)
        assertEquals("\"v1\"", hub.links().single().etag)
    }

    @Test fun nothingIsFetchedWhileNothingUsesCalendars() {
        val server = Server()
        val hub = CalendarHub(CalendarStore(FakeHost().storage(), null), noPhone, server, { now }, { zone })
        hub.addLink("Family", "https://example.org/f.ics")
        var used = false
        hub.inUse = { used }
        now += 2 * 3_600_000L
        assertTrue(hub.refreshDue())
        hub.refreshDue()
        assertEquals(1, server.asked.size)
        assertEquals(1, lines.count { it == CalendarNotes.UNUSED })
        // The page's own refresh still fetches; and once something uses them, the hourly fetch comes back.
        hub.refreshDue(force = true)
        assertEquals(2, server.asked.size)
        now += 2 * 3_600_000L
        used = true
        hub.refreshDue()
        assertEquals(3, server.asked.size)
    }

    @Test fun theRefreshIsHourly() = assertEquals(3_600_000L, CalendarHub.REFRESH_MS)
}
