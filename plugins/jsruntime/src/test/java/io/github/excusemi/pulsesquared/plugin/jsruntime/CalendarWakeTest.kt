package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import timber.log.Timber
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * A slow calendar server never holds the Wake past its bound: the timers and due reminders go out at once, the Wake
 * waits for the fetch up to [JsRuntimePlugin.calendarWaitMs], then the fetch goes on in the background (one fetch at a
 * time, a due refresh skips while one runs), and each feed has a total deadline.
 */
class CalendarWakeTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private var now = 1_800_000_000_000L
    private val lines = mutableListOf<String>()
    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { synchronized(lines) { lines += message } }
    }

    @Before fun plant() = Timber.plant(tree)
    @After fun uproot() = Timber.uproot(tree)

    private fun said(text: String) = synchronized(lines) { lines.any { text in it } }

    private val noPhone = object : PhoneCalendarSource {
        override fun hasPermission() = false
        override fun calendars() = emptyList<PhoneCalendar>()
        override fun events(ids: Set<String>, names: Map<String, String>, from: Long, to: Long, zone: ZoneId) = emptyList<CalEvent>()
    }

    private fun stamp(ms: Long) = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.ofEpochMilli(ms))
    private fun feed(title: String, start: Long) = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:$title\r\nSUMMARY:$title\r\nDTSTART:${stamp(start)}\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"

    private fun until(what: () -> Boolean) { val end = System.currentTimeMillis() + 5_000; while (!what() && System.currentTimeMillis() < end) Thread.sleep(10) }

    /** A fetcher that waits on [release] once [entered]; [fetches] counts the calls. */
    private class Held(val body: () -> String) : IcsFetcher {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val fetches = AtomicInteger()
        override fun fetch(url: String): String {
            fetches.incrementAndGet(); entered.countDown()
            release.await(30, TimeUnit.SECONDS)
            return body()
        }
    }

    private fun stored(code: String) = StoredPlugin("cal", PluginFiles(mapOf(Manifest.FILE to """
        id: cal
        name: Cal
        version: 0.1.0
        spi: ${PluginApi.VERSION}
        calendarLeadMinutes: [10]
        permissions:
          timers: true
          events: [CALENDAR_EVENT_SOON]
          reads: [CALENDAR]
    """.trimIndent(), "index.js" to code)), on = true, approved = setOf("timers", "read:CALENDAR"))

    @Test fun aWakeWithAHungFetchReturnsAtItsBoundAndTheFetchEndsInTheBackground() = runBlocking {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(stored("every(15, () => log('tick')); on('CALENDAR_EVENT_SOON', (e) => log('soon ' + e.payload.event.title));"))
        val phoneEvent = CalEvent("p1", "phone:1", "Family", "Dentist", now + 15 * 60_000L + 8 * 60_000L, now + 2 * 3_600_000L, false, "", emptyList())
        val phone = object : PhoneCalendarSource {
            override fun hasPermission() = true
            override fun calendars() = listOf(PhoneCalendar("1", "Family", "me@example.org"))
            override fun events(ids: Set<String>, names: Map<String, String>, from: Long, to: Long, zone: ZoneId) = listOf(phoneEvent).filter { it.start < to && it.end > from }
        }
        val store = CalendarStore(host.storage(), null)
        val fetcher = Held { feed("Bins", now + 9 * 60_000L) }
        val hub = CalendarHub(store, phone, fetcher, { now }, { zone })
        hub.setPhone("1", true)
        val rt = JsRuntimePlugin(QuickJsEngine()) { now }
        rt.calendarWaitMs = 300
        rt.calendars = hub
        rt.activate(host)
        val changes = AtomicInteger()
        val inner = hub.onChange
        hub.onChange = { changes.incrementAndGet(); inner() }
        // The first Wake starts the timer's pace; the link is added afterwards, never fetched yet (due).
        rt.onEvent(WatchEvent.Wake)
        store.add("Bins", "https://example.org/bins.ics")
        now += 15 * 60_000L
        try {
            // The Wake waits for the hung fetch up to its bound, then returns (far within the app's 30 s limit: no
            // failure). The timer ran and the due phone reminder went out.
            val t0 = System.nanoTime()
            withTimeout(2_000) { rt.onEvent(WatchEvent.Wake) }
            val took = (System.nanoTime() - t0) / 1_000_000
            assertTrue("took $took ms", took >= 250)
            assertTrue(fetcher.entered.await(5, TimeUnit.SECONDS))
            val runs = { rt.views["cal"]!!.runs.flatMap { it.lines } }
            until { "log: soon Dentist" in runs() }
            assertTrue(runs().toString(), "log: tick" in runs())
            assertTrue(runs().toString(), "log: soon Dentist" in runs())
            // A second Wake while the fetch hangs returns too and starts no second fetch.
            withTimeout(2_000) { rt.onEvent(WatchEvent.Wake) }
            assertEquals(1, fetcher.fetches.get())
            assertNull(hub.links().single().fetchedAt)
            assertEquals(0, changes.get())
        } finally {
            fetcher.release.countDown()
        }
        // Once the server answers, the link is stored, onChange fires and its reminder is delivered.
        until { hub.links().single().fetchedAt != null && changes.get() > 0 }
        assertEquals(now, hub.links().single().fetchedAt)
        assertTrue(changes.get() > 0)
        until { "log: soon Bins" in rt.views["cal"]!!.runs.flatMap { it.lines } }
        assertTrue("log: soon Bins" in rt.views["cal"]!!.runs.flatMap { it.lines })
        assertEquals(1, fetcher.fetches.get())
        assertFalse(said("the app stopped waiting"))
        rt.deactivate()
    }

    @Test fun aWakeWaitsForAQuickFetchSoItsWakeUpHoldsTheNetwork() = runBlocking {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(stored("on('CALENDAR_EVENT_SOON', (e) => log('soon ' + e.payload.event.title));"))
        val store = CalendarStore(host.storage(), null)
        val fetches = AtomicInteger()
        val fetcher = IcsFetcher { fetches.incrementAndGet(); Thread.sleep(300); feed("Bins", now + 9 * 60_000L) }
        val hub = CalendarHub(store, noPhone, fetcher, { now }, { zone })
        val rt = JsRuntimePlugin(QuickJsEngine()) { now }
        rt.calendars = hub
        rt.activate(host)
        rt.onEvent(WatchEvent.Wake)
        store.add("Bins", "https://example.org/bins.ics")
        now += 15 * 60_000L
        // The default bound (18 s): the Wake returns once the fetch ended, the link stored.
        withTimeout(5_000) { rt.onEvent(WatchEvent.Wake) }
        assertEquals(1, fetches.get())
        assertEquals(now, hub.links().single().fetchedAt)
        rt.deactivate()
    }

    @Test fun aBodyCompleteJustPastTheDeadlineIsKept() {
        val body = feed("Bins", now + 3_600_000L).toByteArray()
        val server = java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())
        Thread {
            runCatching {
                server.accept().use { s ->
                    val input = s.getInputStream().bufferedReader()
                    while (input.readLine()?.isNotEmpty() == true) { }
                    val out = s.getOutputStream()
                    // Its whole length, the link left open: only the declared length says it is complete.
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: text/calendar\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray())
                    out.write(body); out.flush()
                    Thread.sleep(3_000)
                }
            }
        }.apply { isDaemon = true; start() }
        // The clock is past the deadline from the first read on.
        var calls = 0
        val http = IcsHttpFetcher(connectMs = 2_000, readMs = 2_000, totalMs = 100, now = { if (calls++ == 0) 0L else 1_000L })
        try {
            val r = http.fetchIf("http://127.0.0.1:${server.localPort}/feed.ics", null)
            assertTrue(r is IcsResult.Body)
            assertEquals(String(body), (r as IcsResult.Body).text)
        } finally {
            server.close()
        }
    }

    @Test fun aDueRefreshDuringAFetchReturnsWithoutWaiting() {
        val fetcher = Held { feed("Bins", now + 3_600_000L) }
        val hub = CalendarHub(CalendarStore(FakeHost().storage(), null), noPhone, fetcher, { now }, { zone })
        val add = Thread { hub.addLink("Bins", "https://example.org/bins.ics") }.apply { start() }
        try {
            assertTrue(fetcher.entered.await(5, TimeUnit.SECONDS))
            val t0 = System.nanoTime()
            assertTrue(hub.refreshDue())
            assertTrue((System.nanoTime() - t0) / 1_000_000 < 500)
            assertTrue(said(CalendarNotes.BUSY))
        } finally {
            fetcher.release.countDown()
        }
        add.join(5_000)
        assertEquals(1, fetcher.fetches.get())
        assertTrue(said("Calendar link Bins: fetched, 1 events (0 ms)"))
    }

    @Test fun aTricklingFeedEndsAtItsTotalDeadlineAndKeepsTheEarlierCopy() {
        val server = java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())
        val serving = Thread {
            runCatching {
                server.accept().use { s ->
                    val input = s.getInputStream().bufferedReader()
                    while (input.readLine()?.isNotEmpty() == true) { }
                    val out = s.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: text/calendar\r\nConnection: close\r\n\r\nBEGIN:VCALENDAR\r\n".toByteArray()); out.flush()
                    while (true) { Thread.sleep(50); out.write('X'.code); out.flush() }
                }
            }
        }.apply { isDaemon = true; start() }
        val http = IcsHttpFetcher(connectMs = 2_000, readMs = 2_000, totalMs = 300)
        var first = true
        val fetcher = object : IcsFetcher {
            override fun fetch(url: String): String = error("only conditional fetches")
            override fun fetchIf(url: String, kept: IcsValidators?): IcsResult =
                if (first) { first = false; IcsResult.Body(feed("Bins", now + 3 * 3_600_000L)) }
                else http.fetchIf("http://127.0.0.1:${server.localPort}/feed.ics", kept)
        }
        val hub = CalendarHub(CalendarStore(FakeHost().storage(), null), noPhone, fetcher, { now }, { zone })
        try {
            assertNull(hub.addLink("Bins", "https://example.org/bins.ics"))
            now += 2 * 3_600_000L
            val t0 = System.nanoTime()
            hub.refreshDue()
            val took = (System.nanoTime() - t0) / 1_000_000
            assertTrue("took $took ms", took < 2_000)
            assertEquals("too_slow", hub.links().single().error)
            assertEquals(1, hub.events(now, now + 2 * 3_600_000L).size)
            assertTrue(lines.toString(), said("Calendar link Bins: not fetched (too_slow) (0 ms)"))
        } finally {
            server.close()
            serving.interrupt()
        }
    }
}
