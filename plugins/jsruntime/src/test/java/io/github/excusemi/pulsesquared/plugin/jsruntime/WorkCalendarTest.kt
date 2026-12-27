package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ContextEntry
import io.github.excusemi.pulsesquared.plugin.api.ContextScope
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventValue
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

private const val H = 3_600_000L
private const val MIN = 60_000L

/** Work calendars: the flag in `calendar.list` and `calendar.events`, and no CALENDAR_EVENT_SOON for them in a quiet window. */
class WorkCalendarTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private var clockNow = 1_800_000_000_000L

    private class FakePhone : PhoneCalendarSource {
        var events = emptyList<CalEvent>()
        override fun hasPermission() = true
        override fun calendars() = listOf(PhoneCalendar("1", "Family", "me@example.org"), PhoneCalendar("2", "Office", "me@example.org"))
        override fun events(ids: Set<String>, names: Map<String, String>, from: Long, to: Long, zone: ZoneId) =
            events.filter { it.calendarId.removePrefix("phone:") in ids && it.start < to && it.end > from }
    }

    private fun event(id: String, cal: String, start: Long) = CalEvent(id, "phone:$cal", if (cal == "1") "Family" else "Office", "Title $id", start, start + H, false, "", emptyList())

    private val manifest = """
        id: cal
        name: Cal
        version: 0.1.0
        spi: ${PluginApi.VERSION}
        calendarLeadMinutes: [10]
        permissions:
          events: [CALENDAR_EVENT_SOON]
          reads: [CALENDAR]
    """.trimIndent()

    private fun setup(code: String, phone: FakePhone): Triple<JsRuntimePlugin, FakeHost, CalendarHub> {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(StoredPlugin("cal", PluginFiles(mapOf(Manifest.FILE to manifest, "index.js" to code)), on = true, approved = setOf("read:CALENDAR")))
        val hub = CalendarHub(CalendarStore(host.storage(), null), phone, { throw IcsFetchError("http:404") }, { clockNow }, { zone })
        val rt = JsRuntimePlugin(QuickJsEngine()) { clockNow }
        rt.calendars = hub
        return Triple(rt, host, hub)
    }

    private fun logs(rt: JsRuntimePlugin, forMs: Long = 3_000, until: (List<String>) -> Boolean): List<String> {
        val end = System.currentTimeMillis() + forMs
        while (true) {
            val all = rt.views["cal"]?.runs.orEmpty().reversed().flatMap { it.lines }.filter { it.startsWith("log: ") }.map { it.removePrefix("log: ") }
            if (until(all) || System.currentTimeMillis() > end) return all
            Thread.sleep(20)
        }
    }

    private val code = "on('CALENDAR_EVENT_SOON', (e) => { log(e.payload.event.title + ' work=' + e.payload.event.work); });"

    @Test fun theFlagIsInTheListAndInTheEvents() {
        val phone = FakePhone().apply { events = listOf(event("a", "1", clockNow + H), event("b", "2", clockNow + H)) }
        val (_, _, hub) = setup(code, phone)
        hub.setPhone("1", true); hub.setPhone("2", true)
        hub.setWork("phone:2", true)
        val list = JsCalendar.calendarsJson(hub.calendars())
        assertEquals(listOf("Family" to false, "Office" to true), list.map { it.asJsonObject["name"].asString to it.asJsonObject["work"].asBoolean })
        val events = JsCalendar.eventsJson(hub.events(clockNow, clockNow + 2 * H))
        assertEquals(listOf("Family" to false, "Office" to true), events.map { it.asJsonObject["calendar"].asString to it.asJsonObject["work"].asBoolean })
        // Unmarking takes it back; the flag is kept in the runtime's storage (exported as a setting).
        hub.setWork("phone:2", false)
        assertFalse(hub.workIds().contains("phone:2"))
    }

    @Test fun aWorkCalendarGivesNoReminderInTheWeekendOrOnHolidayButAnotherDoes() = runBlocking {
        val phone = FakePhone().apply { events = listOf(event("a", "1", clockNow + 5 * MIN), event("b", "2", clockNow + 5 * MIN)) }
        val (rt, host, hub) = setup(code, phone)
        hub.setPhone("1", true); hub.setPhone("2", true)
        hub.setWork("phone:2", true)
        rt.workQuiet = WorkQuietness { QuietWindow(holiday = true, key = "holiday:2026-11-27") }
        rt.activate(host)
        rt.deliverCalendarDue()
        assertEquals(listOf("Title a work=false"), logs(rt) { it.isNotEmpty() })
        Thread.sleep(150)
        assertEquals("the work one was held back", 1, logs(rt, NOTHING_MORE_MS) { false }.size)
        // Asked again: the held one is not delivered late either.
        rt.deliverCalendarDue()
        Thread.sleep(150)
        assertEquals(1, logs(rt, NOTHING_MORE_MS) { false }.size)
    }

    @Test fun aWorkCalendarGivesItsReminderOnAWeekday() = runBlocking {
        val phone = FakePhone().apply { events = listOf(event("b", "2", clockNow + 5 * MIN)) }
        val (rt, host, hub) = setup(code, phone)
        hub.setPhone("2", true)
        hub.setWork("phone:2", true)
        rt.workQuiet = WorkQuietness { null }
        rt.activate(host)
        rt.deliverCalendarDue()
        assertEquals(listOf("Title b work=true"), logs(rt) { it.isNotEmpty() })
    }

    @Test fun quietnessIsJudgedWhenTheReminderWasDueNotWhenItIsMade() = runBlocking {
        // The event starts 5 minutes from now: its reminder was due 5 minutes ago. The weekend was on then, over now.
        val phone = FakePhone().apply { events = listOf(event("b", "2", clockNow + 5 * MIN)) }
        val (rt, host, hub) = setup(code, phone)
        hub.setPhone("2", true)
        hub.setWork("phone:2", true)
        val dueAt = clockNow + 5 * MIN - 10 * MIN
        rt.workQuiet = WorkQuietness { ms -> if (ms <= dueAt) QuietWindow(false, "2026-11-27") else null }
        rt.activate(host)
        rt.deliverCalendarDue()
        Thread.sleep(150)
        assertTrue(logs(rt, NOTHING_MORE_MS) { false }.isEmpty())
    }

    @Test fun contextHasThePhoneHolidayWithThePhoneStateRead() {
        fun entry(name: String, v: Any) = ContextEntry(ContextScope.PHONE, null, name, EventValue(v), EventKind.HOLIDAY_STARTED, "e", 1, 0)
        val ctx = EventContext(1, listOf(entry("holiday", true), entry("holiday.until", "2026-11-30")))
        fun phone(c: EventContext, uses: Set<DataUse>) = com.google.gson.JsonParser.parseString(JsState.json(c, emptyList(), uses)).asJsonObject["phone"]?.asJsonObject
        val on = phone(ctx, setOf(DataUse.PHONE_STATE))!!
        assertTrue(on["holiday"].asBoolean)
        assertEquals("2026-11-30", on["holidayUntil"].asString)
        // Not approved: no phone part at all.
        assertEquals(null, phone(ctx, emptySet()))
        // Nothing known: false, no end day. Until turned off: no end day.
        assertFalse(phone(EventContext.EMPTY, setOf(DataUse.PHONE_STATE))!!["holiday"].asBoolean)
        val open = phone(EventContext(1, listOf(entry("holiday", true))), setOf(DataUse.PHONE_STATE))!!
        assertTrue(open["holiday"].asBoolean)
        assertFalse(open.has("holidayUntil"))
    }
}
