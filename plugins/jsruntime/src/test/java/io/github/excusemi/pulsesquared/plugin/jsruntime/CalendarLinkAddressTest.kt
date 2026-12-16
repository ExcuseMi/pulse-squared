package io.github.excusemi.pulsesquared.plugin.jsruntime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId

/** Remote help restores a link's address (left out of an export): kept as a secret, the old validators dropped, fetched. */
class CalendarLinkAddressTest {
    private val noPhone = object : PhoneCalendarSource {
        override fun hasPermission() = false
        override fun calendars() = emptyList<PhoneCalendar>()
        override fun events(ids: Set<String>, names: Map<String, String>, from: Long, to: Long, zone: ZoneId) = emptyList<CalEvent>()
    }

    private class Server : IcsFetcher {
        val urls = mutableListOf<Pair<String, IcsValidators?>>()
        override fun fetch(url: String): String = error("only conditional fetches")
        override fun fetchIf(url: String, kept: IcsValidators?): IcsResult { urls += url to kept; return IcsResult.Body("BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n", "\"v1\"") }
    }

    @Test fun anAddressIsSetAndFetched() {
        val host = FakeHost()
        val server = Server()
        val hub = CalendarHub(CalendarStore(host.storage(), null), noPhone, server)
        assertNull(hub.addLink("Family", "https://old.example.org/a.ics"))
        val id = hub.links().single().id
        // As after an import: the address is gone.
        host.storage().delete(CalendarStore.urlKey(id))
        hub.refresh(hub.links().single())
        assertEquals("address_missing", hub.links().single().error)

        assertNull(hub.setLinkAddress(id, "webcal://cal.example.org/made-up.ics"))
        assertEquals("https://cal.example.org/made-up.ics", host.storage().get(CalendarStore.urlKey(id)))
        assertEquals("fetched without the old address's validators", "https://cal.example.org/made-up.ics" to null, server.urls.last())
        assertNull(hub.links().single().error)
        assertEquals("not_https", hub.setLinkAddress(id, "ftp://cal.example.org/a.ics"))
        assertEquals("no_link", hub.setLinkAddress("lnone", "https://cal.example.org/a.ics"))
    }
}
