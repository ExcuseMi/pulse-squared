package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

private const val H = 3_600_000L
private const val MIN = 60_000L

private fun event(id: String, start: Long, allDay: Boolean = false, calendar: String = "Family", reminders: List<Int> = emptyList()) =
    CalEvent(id, "phone:1", calendar, "Title $id", start, start + H, allDay, "", reminders)

/** `CALENDAR_EVENT_SOON`: the lead time is start minus lead, only the next 24 hours, each once, never after the start. */
class CalendarLeadTest {
    private val now = 1_800_000_000_000L

    @Test fun theDeliveryIsAtTheStartMinusTheLead() {
        val e = event("a", now + 3 * H)
        val plan = CalendarLead.plan(listOf(e), listOf(10, 60), now)
        assertTrue(plan.due.isEmpty())
        assertEquals(now + 3 * H - 60 * MIN, plan.nextAt)
        // 10 minutes before the start: the 60 minute lead is late by 50 minutes (too late), the 10 minute one is due.
        val at = CalendarLead.plan(listOf(e), listOf(10, 60), now + 3 * H - 10 * MIN)
        assertEquals(listOf(10), at.due.map { it.lead })
        assertEquals(now + 3 * H - 10 * MIN, at.due.single().fireAt)
        assertNull(at.nextAt)
    }

    @Test fun eventsOutsideTwentyFourHoursAreSkipped() {
        val inside = event("in", now + 23 * H)
        val outside = event("out", now + 25 * H)
        val plan = CalendarLead.plan(listOf(inside, outside), listOf(10), now)
        assertEquals(now + 23 * H - 10 * MIN, plan.nextAt)
        // When the first is due, the second (2 hours later, 25 hours from the start of the plan) is still not looked at, and nothing is planned for it.
        val later = CalendarLead.plan(listOf(inside, outside), listOf(10), now + 23 * H - 10 * MIN)
        assertEquals(listOf("in"), later.due.map { it.event.id })
        assertEquals(now + 25 * H - 10 * MIN, later.nextAt)
        val never = CalendarLead.plan(listOf(outside), listOf(10), now)
        assertTrue(never.due.isEmpty())
        assertNull(never.nextAt)
    }

    @Test fun aDoneDeliveryIsNotRepeatedAndALeadAfterTheStartIsNotMade() {
        val e = event("a", now + 8 * MIN)
        val due = CalendarLead.plan(listOf(e), listOf(10), now)
        assertEquals(listOf(10), due.due.map { it.lead })
        assertTrue(CalendarLead.plan(listOf(e), listOf(10), now, setOf(due.due.single().key)).due.isEmpty())
        // The event started: a 10 minute lead is not made any more, a lead of 0 is (it is late by a few minutes only).
        val started = CalendarLead.plan(listOf(e), listOf(10, 0), now + 12 * MIN)
        assertEquals(listOf(0), started.due.map { it.lead })
        assertTrue(CalendarLead.plan(listOf(e), listOf(0), now + 30 * MIN).due.isEmpty())
    }

    @Test fun anAllDayEventIsDeliveredWithItsFlagSoThePluginCanSkipIt() {
        val e = event("d", now + 5 * H, allDay = true)
        val d = CalendarLead.plan(listOf(e), listOf(10), now + 5 * H - 10 * MIN).due.single()
        val json = com.google.gson.JsonParser.parseString(JsCalendar.soonJson(d, now)).asJsonObject
        assertEquals("CALENDAR_EVENT_SOON", json["kind"].asString)
        assertEquals(10, json["payload"].asJsonObject["leadMinutes"].asInt)
        assertTrue(json["payload"].asJsonObject["event"].asJsonObject["allDay"].asBoolean)
    }
}

/** How long a test looks for a delivery that must not come: deliverCalendarDue hands them out before it returns. */
internal const val NOTHING_MORE_MS = 500L

/** `calendar.events` and `calendar.list`: the permission, the range cap, the shape of an answer, the delivery through the runtime. */
class CalendarServiceTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private var clockNow = 1_800_000_000_000L

    private class FakePhone(var allowed: Boolean = true) : PhoneCalendarSource {
        val asked = mutableListOf<Triple<Set<String>, Long, Long>>()
        override fun hasPermission() = allowed
        var family = "Family"
        override fun calendars() = if (allowed) listOf(PhoneCalendar("1", family, "me@example.org"), PhoneCalendar("2", "Work", "me@example.org")) else emptyList()
        var events = emptyList<CalEvent>()
        override fun events(ids: Set<String>, names: Map<String, String>, from: Long, to: Long, zone: ZoneId): List<CalEvent> {
            asked += Triple(ids, from, to)
            return events.filter { it.calendarId.removePrefix("phone:") in ids && it.start < to && it.end > from }
        }
    }

    private fun manifest(reads: String = "[CALENDAR]", events: String = "", lead: String = "") = """
        id: cal
        name: Cal
        version: 0.1.0
        spi: ${PluginApi.VERSION}
        ${if (lead.isEmpty()) "" else "calendarLeadMinutes: $lead"}
        permissions:
          ${if (events.isEmpty()) "" else "events: $events"}
          reads: $reads
    """.trimIndent()

    private fun stored(code: String, manifest: String, approved: Set<String> = setOf("read:CALENDAR", "event:CALENDAR_EVENT_SOON")) =
        StoredPlugin("cal", PluginFiles(mapOf(Manifest.FILE to manifest, "index.js" to code)), on = true, approved = approved)

    private fun setup(p: StoredPlugin, phone: FakePhone = FakePhone(), links: Map<String, String> = emptyMap()): Triple<JsRuntimePlugin, FakeHost, CalendarHub> {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(p)
        val hub = CalendarHub(CalendarStore(host.storage(), null), phone, { url -> links[url] ?: throw IcsFetchError("http:404") }, { clockNow }, { zone })
        val rt = JsRuntimePlugin(QuickJsEngine()) { clockNow }
        rt.calendars = hub
        return Triple(rt, host, hub)
    }

    private fun lines(rt: JsRuntimePlugin, forMs: Long = 5_000, until: (List<String>) -> Boolean): List<String> {
        val end = System.currentTimeMillis() + forMs
        while (true) {
            val all = rt.views["cal"]?.runs.orEmpty().reversed().flatMap { r -> r.lines + listOfNotNull(r.error?.let { "error: $it" }) }
            if (until(all) || System.currentTimeMillis() > end) return all
            Thread.sleep(20)
        }
    }

    private fun logs(all: List<String>) = all.filter { it.startsWith("log: ") }.map { it.removePrefix("log: ") }

    /** A plugin that asks for the calendar when a locale event arrives (no permission needed to listen) and logs the answer or the refusal. */
    private fun asking(call: String) = """
        on('LOCALE_CHANGED', async () => {
          try { const r = await $call; log('ok ' + JSON.stringify(r)); } catch (e) { log('refused ' + e.message); }
        });
    """.trimIndent()

    private fun poke(rt: JsRuntimePlugin) = runBlocking {
        rt.onEvent(io.github.excusemi.pulsesquared.plugin.api.WatchEvent.LocaleChanged(io.github.excusemi.pulsesquared.plugin.api.PluginLocale.DEFAULT))
    }

    @Test fun eventsOfOnlyTheSharedCalendarsComeBackWithTheirReminders() = runBlocking {
        val phone = FakePhone().apply { events = listOf(event("1", clockNow + H, reminders = listOf(30, 10)).copy(calendarId = "phone:1"), event("2", clockNow + H).copy(calendarId = "phone:2", calendar = "Work")) }
        val ics = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:bins\r\nSUMMARY:Bins\r\nDTSTART;VALUE=DATE:20270301\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
        val (rt, host, hub) = setup(stored(asking("calendar.events({ from: ${clockNow}, to: ${clockNow + 2 * H} })"), manifest()), phone, mapOf("https://example.org/bins.ics" to ics))
        hub.setPhone("1", true)
        assertNull(hub.addLink("Bins", "webcal://example.org/bins.ics"))
        rt.activate(host)
        poke(rt)
        val all = lines(rt) { logs(it).isNotEmpty() }
        val answer = com.google.gson.JsonParser.parseString(logs(all).single().removePrefix("ok ")).asJsonArray
        // Work (2) is not shared: only Family's event.
        assertEquals(all.toString(), 1, answer.size())
        val e = answer[0].asJsonObject
        assertEquals("Family", e["calendar"].asString)
        assertEquals(clockNow + H, e["start"].asLong)
        assertEquals(listOf(30, 10), e["reminders"].asJsonArray.map { it.asInt })
        // Only the shared calendar is asked (by the call, and by the runtime's own look at start).
        assertEquals(setOf(setOf("1")), phone.asked.map { it.first }.toSet())
    }

    /** A calendar setting: the page lists the shared calendars, the id is kept, the code reads {id, name} and can pass it to calendar.events. */
    @Test fun aCalendarSettingKeepsTheIdAndTheCodeReadsIdAndNameAlsoAfterARename() = runBlocking {
        val phone = FakePhone().apply { events = listOf(event("1", clockNow + H), event("2", clockNow + H).copy(calendarId = "phone:2", calendar = "Work")) }
        val m = manifest() + "\nsettings:\n  - key: only\n    type: calendars\n  - key: main\n    type: calendar\n"
        val code = asking("calendar.events({ from: ${clockNow}, to: ${clockNow + 2 * H}, calendars: settings.only }).then((ev) => ({ only: settings.only, main: settings.main ?? null, got: ev.map((e) => e.calendarId) }))")
        val (rt, host, hub) = setup(stored(code, m), phone)
        hub.setPhone("1", true)
        hub.setPhone("2", true)
        rt.activate(host)
        rt.refreshCalendarView()
        assertEquals(listOf("phone:1" to "Family", "phone:2" to "Work"), rt.sharedCalendars.map { it.id to it.name })
        fun q(s: String) = s.replace('~', '"')
        var n = 0
        fun answer(): String { poke(rt); n++; return logs(lines(rt) { logs(it).size >= n }).last() }
        // One poke for each check: the page keeps the last 10 runs, an answer whose first ones left is waited for in vain (5 s).
        fun answers(part: String) = answer().let { assertTrue(it, it.contains(part)) }
        // Nothing picked: an empty list and no calendar (what empty means is the plugin's own choice).
        assertEquals(q("ok {~only~:[],~main~:null,~got~:[]}"), answer())
        rt.setSetting("cal", "only", listOf("phone:2"), pack = false)
        rt.setSetting("cal", "main", "phone:1", pack = false)
        // A name is not an id: refused, the id stays.
        rt.setSetting("cal", "main", "Family", pack = false)
        assertEquals(q("ok {~only~:[{~id~:~phone:2~,~name~:~Work~}],~main~:{~id~:~phone:1~,~name~:~Family~},~got~:[~phone:2~]}"), answer())
        assertEquals("phone:1", rt.views["cal"]!!.values["main"])
        assertEquals(listOf("phone:2"), rt.views["cal"]!!.values["only"])
        // Renamed on the phone: the same calendar stays picked, under its new name.
        phone.family = "Home"
        rt.refreshCalendarView()
        answers(q("~main~:{~id~:~phone:1~,~name~:~Home~}"))
        assertEquals("phone:1", rt.views["cal"]!!.values["main"])
        // Not shared any more: its id stays (so "none picked" does not become "all"), it matches no event.
        hub.setPhone("2", false)
        rt.refreshCalendarView()
        answers(q("~only~:[{~id~:~phone:2~,~name~:~~}],~main~:{~id~:~phone:1~,~name~:~Home~},~got~:[]"))
        rt.deactivate()
    }

    @Test fun anEventNamesItsCalendarById() {
        val e = JsCalendar.eventJson(event("1", clockNow))
        assertEquals("phone:1", e["calendarId"].asString)
        assertEquals("Family", e["calendar"].asString)
    }

    @Test fun listNamesTheSharedCalendarsWithTheirSource() = runBlocking {
        val (rt, host, hub) = setup(stored(asking("calendar.list()"), manifest()), links = mapOf("https://example.org/a.ics" to "BEGIN:VCALENDAR\r\nEND:VCALENDAR"))
        hub.setPhone("2", true)
        hub.addLink("Family", "https://example.org/a.ics")
        rt.activate(host)
        poke(rt)
        val answer = com.google.gson.JsonParser.parseString(logs(lines(rt) { logs(it).isNotEmpty() }).single().removePrefix("ok ")).asJsonArray
        assertEquals(listOf("Work" to "phone", "Family" to "link"), answer.map { it.asJsonObject["name"].asString to it.asJsonObject["source"].asString })
    }

    @Test fun withoutTheCalendarReadTheRequestIsRefused() = runBlocking {
        // Not in the manifest.
        val (rt, host, hub) = setup(stored(asking("calendar.list()"), manifest(reads = "[PHONE]"), approved = setOf("read:PHONE")))
        hub.setPhone("1", true)
        rt.activate(host)
        poke(rt)
        assertEquals(listOf("refused not in manifest.yaml: read:CALENDAR"), logs(lines(rt) { logs(it).isNotEmpty() }))
        // In the manifest, not approved by the person (who approved another read: one with nothing approved never starts).
        val (rt2, host2, _) = setup(stored(asking("calendar.events({ from: 1, to: 2 })"), manifest(reads = "[CALENDAR, PHONE]"), approved = setOf("read:PHONE")))
        rt2.activate(host2)
        poke(rt2)
        assertEquals(listOf("refused not approved: read:CALENDAR"), logs(lines(rt2) { logs(it).isNotEmpty() }))
    }

    @Test fun aRangeOverSixtyTwoDaysIsRefusedAndSixtyTwoIsNot() = runBlocking {
        val day = 24 * H
        val (rt, host, _) = setup(stored(asking("calendar.events({ from: 0, to: ${63 * day} })"), manifest()))
        rt.activate(host)
        poke(rt)
        assertEquals(listOf("refused calendar.events: at most 62 days"), logs(lines(rt) { logs(it).isNotEmpty() }))
        val (rt2, host2, _) = setup(stored(asking("calendar.events({ from: '2026-11-01', to: '2026-12-31' })"), manifest()))
        rt2.activate(host2)
        poke(rt2)
        assertEquals(listOf("ok []"), logs(lines(rt2) { logs(it).isNotEmpty() }))
    }

    @Test fun theLinkAddressIsChecked() {
        assertEquals("https://example.org/a.ics", CalendarUrl.normalize("  webcal://example.org/a.ics "))
        assertEquals("https://example.org/a.ics", CalendarUrl.normalize("webcals://example.org/a.ics"))
        assertNull(CalendarUrl.normalize("http://example.org/a.ics"))
        assertNull(CalendarUrl.normalize("file:///etc/passwd"))
        assertNull(CalendarUrl.normalize("https://"))
    }

    @Test fun aLinkKeepsItsAddressUnderASecretKeyAndShowsAFailure() {
        val host = FakeHost()
        val hub = CalendarHub(CalendarStore(host.storage(), null), FakePhone(), { throw IcsFetchError("http:403") }, { clockNow }, { zone })
        assertNull(hub.addLink("Secret", "https://example.org/private/abc123"))
        val link = hub.links().single()
        assertEquals("https://example.org/private/abc123", link.url)
        assertEquals("http:403", link.error)
        assertNull(link.fetchedAt)
        // The address is under a key whose name says secret, so Export data leaves it out (app ExportRules).
        assertTrue(host.storage().keys().any { it.contains("secret") && host.storage().get(it)?.startsWith("https://example.org/private") == true })
        hub.removeLink(link.id)
        assertTrue(hub.links().isEmpty())
        assertTrue(host.storage().keys().none { it.startsWith("calendar.link") })
    }

    /** A link restored without its address (backups leave it out) gets it back in place: same id, so its reminders, Work mark and copy stay. */
    @Test fun editingALinkKeepsItsIdWorkMarkAndCopyAndFetchesAtOnce() {
        val host = FakeHost()
        val bodies = mutableMapOf("https://example.org/old.ics" to ICS_ONE)
        val hub = CalendarHub(CalendarStore(host.storage(), null), FakePhone(), { url -> bodies[url] ?: throw IcsFetchError("http:404") }, { clockNow }, { zone })
        assertNull(hub.addLink("Team", "https://example.org/old.ics"))
        val id = hub.links().single().id
        hub.setWork("link:$id", true)
        // As after a restore: the address is gone, the rest is there.
        host.storage().delete(CalendarStore.urlKey(id))
        hub.refreshDue(force = true)
        assertEquals("address_missing", hub.links().single().error)
        assertTrue(hub.links().single().url == null)

        bodies["https://example.org/new.ics"] = ICS_ONE
        assertNull(hub.editLink(id, "Teams", "webcal://example.org/new.ics"))
        val after = hub.links().single()
        assertEquals(id, after.id)
        assertEquals("Teams", after.name)
        assertEquals("https://example.org/new.ics", after.url)
        assertNull(after.error)
        assertNotNull("fetched right after saving", after.fetchedAt)
        assertEquals(setOf("link:$id"), hub.workIds())
        assertEquals(listOf("link:$id"), hub.calendars().map { it.id })
        assertTrue(hub.calendars().single().work)

        // A blank address keeps the one there; a wrong one is refused and changes nothing.
        assertNull(hub.editLink(id, "Team rota", "  "))
        assertEquals("https://example.org/new.ics", hub.links().single().url)
        assertEquals("Team rota", hub.links().single().name)
        assertEquals("not_https", hub.editLink(id, "X", "http://example.org/x.ics"))
        assertEquals("Team rota", hub.links().single().name)
        assertEquals("unknown", hub.editLink("nope", "X", "https://example.org/x.ics"))
    }

    @Test fun theRuntimeDeliversTheSoonEventOnceWithItsLeadAndAllDayEventsToo() = runBlocking {
        val code = """
            on('CALENDAR_EVENT_SOON', (e) => { log(e.payload.leadMinutes + ' ' + e.payload.event.title + ' ' + e.payload.event.allDay); });
        """.trimIndent()
        val phone = FakePhone().apply {
            events = listOf(event("1", clockNow + 12 * MIN), event("2", clockNow + 30 * H), event("3", clockNow + 9 * MIN, allDay = true))
        }
        val (rt, host, hub) = setup(stored(code, manifest(events = "[CALENDAR_EVENT_SOON]", lead = "[10]"), approved = setOf("read:CALENDAR")), phone)
        hub.setPhone("1", true)
        rt.activate(host)
        // 12 minutes before the first: nothing yet. The all-day one starts in 9 minutes: its 10 minute lead is late by one minute and is made.
        rt.deliverCalendarDue()
        assertEquals(listOf("10 Title 3 true"), logs(lines(rt) { logs(it).isNotEmpty() }))
        clockNow += 2 * MIN
        rt.deliverCalendarDue()
        assertEquals(listOf("10 Title 3 true", "10 Title 1 false"), logs(lines(rt) { logs(it).size >= 2 }))
        // Nothing twice, nothing for the event beyond 24 hours.
        rt.deliverCalendarDue()
        clockNow += 30 * H
        rt.deliverCalendarDue()
        Thread.sleep(200)
        assertEquals(2, logs(lines(rt, NOTHING_MORE_MS) { false }).size)
    }

    @Test fun aPluginThatDoesNotReceiveTheKindGetsNothing() = runBlocking {
        val phone = FakePhone().apply { events = listOf(event("1", clockNow + 5 * MIN)) }
        // Declares the kind but the person did not approve the read.
        val (rt, host, hub) = setup(stored("on('CALENDAR_EVENT_SOON', () => log('hi'));", manifest(events = "[CALENDAR_EVENT_SOON]", lead = "[10]"), approved = emptySet()), phone)
        hub.setPhone("1", true)
        rt.activate(host)
        rt.deliverCalendarDue()
        Thread.sleep(200)
        assertTrue(logs(lines(rt, NOTHING_MORE_MS) { false }).isEmpty())
        assertNotNull(rt.views["cal"])
    }

    @Test fun theManifestAsksForTheReadAndTheLeads() {
        fun parse(text: String) = ManifestParser.parse(text)
        assertTrue(parse(manifest(events = "[CALENDAR_EVENT_SOON]", lead = "[10, 60]")) is ManifestResult.Ok)
        val noRead = parse(manifest(reads = "[PHONE]", events = "[CALENDAR_EVENT_SOON]", lead = "[10]")) as ManifestResult.Invalid
        assertTrue(noRead.errors.toString(), noRead.errors.any { it.message.contains("CALENDAR") })
        val noLead = parse(manifest(events = "[CALENDAR_EVENT_SOON]")) as ManifestResult.Invalid
        assertTrue(noLead.errors.any { it.field == "calendarLeadMinutes" })
        val four = parse(manifest(events = "[CALENDAR_EVENT_SOON]", lead = "[1, 2, 3, 4]")) as ManifestResult.Invalid
        assertTrue(four.errors.any { it.message.contains("at most 3") })
        val tooMany = parse(manifest(events = "[CALENDAR_EVENT_SOON]", lead = "[1441]")) as ManifestResult.Invalid
        assertTrue(tooMany.errors.any { it.message.contains("0 to 1440") })
        // The event kind is covered by the read: no separate event permission.
        val ok = (parse(manifest(events = "[CALENDAR_EVENT_SOON]", lead = "[10]")) as ManifestResult.Ok).manifest
        assertEquals(listOf("read:CALENDAR"), ok.permissions)
        assertEquals(listOf(10), ok.calendarLeadMinutes)
    }

    /** The exact alarm the plugins last asked the host for. */
    private fun alarm(host: FakeHost) = host.needs.lastOrNull()?.exactAlarmAt

    private fun twoPlugins(): Triple<JsRuntimePlugin, FakeHost, CalendarHub> {
        val phone = FakePhone().apply { events = listOf(event("1", clockNow + 3 * H)) }
        val (rt, host, hub) = setup(stored("on('CALENDAR_EVENT_SOON', () => log('a'));", manifest(events = "[CALENDAR_EVENT_SOON]", lead = "[10]"), approved = setOf("read:CALENDAR")), phone)
        val second = StoredPlugin("cal2", PluginFiles(mapOf(Manifest.FILE to manifest(events = "[CALENDAR_EVENT_SOON]", lead = "[60]").replace("id: cal", "id: cal2"), "index.js" to "on('CALENDAR_EVENT_SOON', () => log('b'));")), on = true, approved = setOf("read:CALENDAR"))
        UserPluginStore(host.storage()).save(second)
        hub.setPhone("1", true)
        return Triple(rt, host, hub)
    }

    @Test fun theAlarmIsTheEarliestDeliveryOfAllPluginsAndIsPlannedAgainAfterEachDelivery() = runBlocking {
        val start = clockNow
        val (rt, host, _) = twoPlugins()
        rt.activate(host)
        rt.deliverCalendarDue()
        // 60 minutes before for one plugin, 10 for the other: the earlier one is the alarm.
        assertEquals(start + 2 * H, rt.calendarAlarmAt)
        assertEquals(start + 2 * H, alarm(host))
        clockNow = start + 2 * H
        rt.deliverCalendarDue()
        assertEquals(start + 3 * H - 10 * MIN, alarm(host))
        clockNow = start + 3 * H - 10 * MIN
        rt.deliverCalendarDue()
        // Everything was delivered once: no alarm left.
        assertNull(alarm(host))
        assertEquals(listOf("a"), logs(lines(rt) { logs(it).isNotEmpty() }))
    }

    @Test fun theAlarmIsPlannedAgainAfterARefreshAndNeverFallsAfterTheStart() = runBlocking {
        val start = clockNow
        val phone = FakePhone().apply { events = listOf(event("1", start + 3 * H)) }
        val (rt, host, hub) = setup(stored("on('CALENDAR_EVENT_SOON', () => log('a'));", manifest(events = "[CALENDAR_EVENT_SOON]", lead = "[10]"), approved = setOf("read:CALENDAR")), phone)
        hub.setPhone("1", true)
        rt.activate(host)
        rt.deliverCalendarDue()
        assertEquals(start + 3 * H - 10 * MIN, alarm(host))
        // A refresh finds an event that comes first: the alarm moves to it.
        phone.events = phone.events + event("2", start + H)
        rt.calendarTick()
        assertEquals(start + H - 10 * MIN, alarm(host))
        // An event that already started has no alarm for a lead before its start.
        clockNow = start + H + MIN
        rt.deliverCalendarDue()
        assertEquals(start + 3 * H - 10 * MIN, alarm(host))
    }

    @Test fun withoutTheExactAlarmPermissionThePageSaysSoAndTheInProcessWaitStays() = runBlocking {
        val phone = FakePhone().apply { events = listOf(event("1", clockNow + 12 * MIN)) }
        val (rt, host, hub) = setup(stored("on('CALENDAR_EVENT_SOON', () => log('a'));", manifest(events = "[CALENDAR_EVENT_SOON]", lead = "[10]"), approved = setOf("read:CALENDAR")), phone)
        hub.setPhone("1", true)
        rt.activate(host)
        rt.exactAlarmsAllowed = { false }
        rt.deliverCalendarDue()
        rt.refreshCalendarView()
        assertTrue(rt.calendarView.exactAlarmsMissing)
        // The plugin still declares the time (the app decides about the alarm) and the delivery still happens when called.
        assertEquals(clockNow + 2 * MIN, alarm(host))
        clockNow += 2 * MIN
        rt.deliverCalendarDue()
        assertEquals(listOf("a"), logs(lines(rt) { logs(it).isNotEmpty() }))
        rt.exactAlarmsAllowed = { true }
        rt.refreshCalendarView()
        assertTrue(!rt.calendarView.exactAlarmsMissing)
    }

    @Test fun noRowWhenNoPluginReceivesTheEvent() = runBlocking {
        val (rt, host, _) = setup(stored("log('x');", manifest(), approved = setOf("read:CALENDAR")))
        rt.activate(host)
        rt.exactAlarmsAllowed = { false }
        rt.refreshCalendarView()
        assertTrue(!rt.calendarView.exactAlarmsMissing)
    }

    // A calendar that cannot be read, and many readers at once.

    private fun feed(vararg events: String) = "BEGIN:VCALENDAR\r\n" + events.joinToString("") { "BEGIN:VEVENT\r\n$it\r\nEND:VEVENT\r\n" } + "END:VCALENDAR\r\n"
    private fun stamp(ms: Long) = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.ofEpochMilli(ms))

    @Test fun aCalendarThatCannotBeReadDoesNotHideTheOthers() {
        val host = FakeHost()
        val good = feed("UID:g\r\nSUMMARY:Good\r\nDTSTART:${stamp(clockNow + H)}")
        // A rule java.time refuses (month 13, a year past its last) and a phone calendar whose provider throws.
        val bad = feed("UID:b\r\nSUMMARY:Bad\r\nDTSTART:${stamp(clockNow + 2 * H)}\r\nRRULE:FREQ=YEARLY;BYMONTH=13;INTERVAL=500000000")
        val phone = object : PhoneCalendarSource {
            override fun hasPermission() = true
            override fun calendars() = listOf(PhoneCalendar("1", "Family", "me@example.org"))
            override fun events(ids: Set<String>, names: Map<String, String>, from: Long, to: Long, zone: ZoneId): List<CalEvent> = throw SecurityException("no")
        }
        val hub = CalendarHub(CalendarStore(host.storage(), null), phone, { url -> if ("bad" in url) bad else good }, { clockNow }, { zone })
        hub.setPhone("1", true)
        hub.addLink("Bad", "https://example.org/bad.ics")
        hub.addLink("Good", "https://example.org/good.ics")
        val titles = hub.events(clockNow - CalendarLead.LATE_MS, clockNow + CalendarLead.HORIZON_MS).map { it.title }
        assertEquals(listOf("Good", "Bad"), titles)
    }

    @Test fun aRequestThatFailsIsAnAnswerNotACrash() = runBlocking {
        val broken = object : SharedCalendars {
            override fun calendars(): List<CalendarInfo> = throw IllegalStateException("boom")
            override fun events(from: Long, to: Long, filter: Set<String>?): List<CalEvent> = throw java.time.DateTimeException("Invalid value for MonthOfYear: 13")
        }
        val services = JsServices(calendars = broken)
        for (r in listOf(CalendarRequest(true, 0, H, null), CalendarRequest(false, 0, 0, null))) {
            val served = services.serve(HostRequest("t1", r))
            assertEquals(false, served.ok)
            assertEquals("calendar: could not be read", served.payload)
        }
        // A scan that throws is an answer too.
        services.bluetooth = { throw IllegalStateException("boom") }
        assertEquals(false, services.serve(HostRequest("t2", NearbyRequest(1_000))).ok)
    }

    @Test fun twoRefreshesAtOnceFetchALinkOnceAndReadersNeverSeeAHalfWrittenCache() {
        val host = FakeHost()
        val fetches = java.util.concurrent.atomic.AtomicInteger()
        val body = feed(*(1..200).map { "UID:e$it\r\nSUMMARY:E$it\r\nDTSTART:${stamp(clockNow + it * MIN)}" }.toTypedArray())
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val hub = CalendarHub(CalendarStore(host.storage(), null), FakePhone(allowed = false), { fetches.incrementAndGet(); entered.countDown(); release.await(); body }, { clockNow }, { zone })
        val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
        try {
            // The link is added (its first fetch waits in the fetcher) while a second refresh starts: it returns at once, the first fetches the link.
            val add = pool.submit { hub.addLink("One", "https://example.org/one.ics") }
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            val second = pool.submit<Boolean> { hub.refreshDue() }
            Thread.sleep(100)
            release.countDown()
            add.get(5, java.util.concurrent.TimeUnit.SECONDS)
            assertTrue(second.get(5, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(1, fetches.get())
            // Readers and forced refreshes together: every answer is the whole feed.
            val reads = (1..6).map { pool.submit<List<Int>> { (1..40).map { hub.events(clockNow, clockNow + 12 * H).size } } }
            val refreshes = (1..2).map { pool.submit { repeat(10) { hub.refreshDue(force = true) } } }
            refreshes.forEach { it.get(20, java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals(setOf(200), reads.flatMap { it.get(20, java.util.concurrent.TimeUnit.SECONDS) }.toSet())
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }
}

private val ICS_ONE = """
BEGIN:VCALENDAR
VERSION:2.0
BEGIN:VEVENT
UID:one@example.org
DTSTART:20270115T090000Z
DTEND:20270115T100000Z
SUMMARY:Stand-up
END:VEVENT
END:VCALENDAR
""".trimIndent().replace("\n", "\r\n")
