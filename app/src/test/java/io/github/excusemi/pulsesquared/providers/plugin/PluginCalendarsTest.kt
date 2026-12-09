package io.github.excusemi.pulsesquared.providers.plugin

import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.FreeKind
import io.github.excusemi.pulsesquared.conditions.WhenStore
import io.github.excusemi.pulsesquared.plugin.api.CalendarEvent
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalEvent
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.SharedCalendars
import io.github.excusemi.pulsesquared.plugins.TestSources
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarData
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarFacts
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarProvider
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarSetup
import io.github.excusemi.pulsesquared.providers.builtin.calendar.ReminderEngine
import io.github.excusemi.pulsesquared.providers.builtin.calendar.ReminderEnv
import io.github.excusemi.pulsesquared.providers.builtin.calendar.ReminderNote
import io.github.excusemi.pulsesquared.providers.builtin.calendar.ReminderStore
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The plugins' calendars (role DATA): a published calendar is in CalendarData next to the phone's and the links (its
 * events, its source, its "In an event of" fact), listed on Manage calendars with its plugin's name, kept across a
 * restart, not used while its plugin is off, refused when an event is bad; and a reminder comes from it like from any
 * shared calendar.
 */
class PluginCalendarsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone = ZoneId.of("Europe/Brussels")
    private val rota = ProviderId.js("rota")
    private val ha = ProviderId.plugin("home_assistant_mqtt")
    private var running = mutableSetOf(rota, ha)
    private fun cals(dir: File = tmp.root) = PluginCalendars(dir) { it in running }

    private fun ms(h: Int, mi: Int = 0, d: Int = 2) = LocalDateTime.of(2026, 12, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private val early = CalendarEvent("e1", "Early shift", ms(7), ms(15), location = "Ward 3")
    private val todo = CalendarEvent("t1", "Hand in rota", ms(12), ms(12), todo = true)
    private val leave = CalendarEvent("l1", "Leave", ms(0, d = 4), ms(0, d = 5), allDay = true)

    /** The phone's calendars and links, as the runtime gives them. */
    private val phone = object : SharedCalendars {
        override fun calendars() = listOf(CalendarInfo("phone:1", "Personal", CalendarSource.PHONE))
        override fun events(from: Long, to: Long, filter: Set<String>?) = listOf(CalEvent("p1", "phone:1", "Personal", "Dentist", ms(9), ms(10), false, "", emptyList()))
            .filter { filter == null || it.calendarId in filter }
    }

    @Test fun aPublishedCalendarIsSharedNextToThePhonesOwn() {
        val c = cals()
        assertEquals(PluginResult.Ok("calendar shifts published (3 events)"), c.publish(rota, "Rota", "shifts", "Shifts", listOf(early, todo, leave), ms(6)))
        val before = CalendarData.base
        CalendarData.base = { phone }
        CalendarData.add(c)
        try {
            val shared = CalendarData.shared()!!
            assertEquals(listOf("phone:1", "js:rota.shifts"), shared.calendars().map { it.id })
            val info = shared.calendars().last()
            assertEquals(Triple("Shifts", CalendarSource.PLUGIN, "Rota"), Triple(info.name, info.source, info.plugin))
            val day = shared.events(ms(0), ms(0, d = 3), null)
            assertEquals(listOf("js:rota.shifts:e1", "p1", "js:rota.shifts:t1"), day.map { it.id })
            assertTrue(day.single { it.id.endsWith("t1") }.todo)
            assertEquals(listOf("js:rota.shifts:l1"), shared.events(ms(0, d = 4), ms(0, d = 5), setOf("js:rota.shifts")).map { it.id })
            // The calendar becomes a source of Calendars and gets the "In an event of" fact.
            val p = CalendarProvider.provider(shared.calendars())
            assertTrue(p.sources.any { it.id == "js:rota.shifts" && it.name == "Shifts" })
            assertTrue(p.conditions.any { it.id == CalendarFacts.id("js:rota.shifts") })
            assertEquals(true, CalendarFacts.of(day, "js:rota.shifts", ms(8)).first)
            assertEquals("a to-do is not busy", false, CalendarFacts.of(day, "js:rota.shifts", ms(15, 30)).first)
        } finally {
            CalendarData.remove(c)
            CalendarData.base = before
        }
    }

    @Test fun manageCalendarsListsItWithThePluginsNameAlsoWhileOff() {
        val c = cals()
        c.publish(rota, "Rota", "shifts", "Shifts", listOf(early, todo), ms(6))
        c.publish(ha, "Home Assistant", "bins", "Bins", listOf(leave), ms(6, 30))
        assertEquals(
            listOf(Triple("Bins", "Home Assistant", 1), Triple("Shifts", "Rota", 2)),
            c.rows().map { Triple(it.name, it.plugin, it.events) },
        )
        running.remove(rota)
        assertEquals(listOf(true, false), c.rows().map { it.on })
        assertEquals("off: not used", listOf("plugin:home_assistant_mqtt.bins"), c.calendars().map { it.id })
        assertTrue(c.events(0, Long.MAX_VALUE, null).none { it.calendarId == "js:rota.shifts" })
        assertEquals(listOf("js:rota.shifts"), c.of(rota))
    }

    @Test fun itIsKeptAcrossARestartAndCanBeRemoved() {
        cals().publish(rota, "Rota", "shifts", "Shifts", listOf(early, todo), ms(6))
        val again = cals()
        assertEquals(listOf(early, todo), again.published().single().events)
        assertEquals("the same again: nothing to say", PluginResult.Ok(null), again.publish(rota, "Rota", "shifts", "Shifts", listOf(early, todo), ms(7)))
        assertEquals(PluginResult.Ok("calendar shifts: 1 events, renamed (were 2)"), again.publish(rota, "Rota", "shifts", "My shifts", listOf(early), ms(7)))
        assertTrue(again.remove(rota, "shifts"))
        assertTrue(cals().published().isEmpty())
        assertFalse(again.remove(rota, "shifts"))
    }

    @Test fun aBadCalendarOrEventIsRefusedAndChangesNothing() {
        val c = cals()
        fun reason(r: PluginResult<*>) = (r as PluginResult.Failed).let { it.reason to it.message }
        assertEquals(FailReason.INVALID to "events[0]: its end is before its start", reason(c.publish(rota, "Rota", "shifts", "S", listOf(early.copy(end = early.start - 1)), 0)))
        assertEquals(FailReason.INVALID to "events[1]: id e1 twice", reason(c.publish(rota, "Rota", "shifts", "S", listOf(early, early), 0)))
        assertEquals(FailReason.INVALID, reason(c.publish(rota, "Rota", "Shifts!", "S", listOf(early), 0)).first)
        assertEquals(FailReason.INVALID, reason(c.publish(rota, "Rota", "shifts", "S", List(CalendarEvent.MAX_EVENTS + 1) { early.copy(id = "e$it") }, 0)).first)
        repeat(CalendarEvent.MAX_CALENDARS) { assertTrue(c.publish(ha, "HA", "c$it", "C", emptyList(), 0) is PluginResult.Ok) }
        assertEquals(FailReason.INVALID to "at most ${CalendarEvent.MAX_CALENDARS} calendars", reason(c.publish(ha, "HA", "one_more", "C", emptyList(), 0)))
        assertTrue(c.of(rota).isEmpty())
    }

    @Test fun aReminderComesFromAPluginsCalendar() {
        val c = cals()
        val start = ms(15)
        c.publish(rota, "Rota", "shifts", "Shifts", listOf(CalendarEvent("late", "Late shift", start, ms(23))), ms(6))
        val kv = TestSources.Mem()
        ReminderStore(WatchStore(kv)).saveSetup("W1", "js:rota.shifts", CalendarSetup(on = true, leads = listOf(10)))
        val sent = mutableListOf<ReminderNote>()
        val lines = mutableListOf<String>()
        var now = start - 10 * 60_000L
        val env = object : ReminderEnv {
            override fun now() = now
            override fun zone(): ZoneId = zone
            override fun calendars() = c
            override fun snapshot(watch: String) = ConditionsSnapshot(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), zone), FreeKind.WORK, false, false, setOf("home"), worn = true)
            override fun showsNotifications(watch: String) = true
            override fun connected(watch: String) = true
            override suspend fun send(watch: String, n: ReminderNote, kindCalendar: Boolean): String? { sent += n; return null }
            override fun notifyPhone(watch: String, calendar: String, key: String, n: ReminderNote): String? = null
            override fun quiet(watch: String, ms: Long): Boolean? = null
            override fun log(line: String) { lines += line }
        }
        runBlocking { ReminderEngine(ReminderStore(WatchStore(kv)), WhenStore(WatchStore(kv)), env).check(listOf("W1")) }
        val n = sent.single()
        assertEquals("Late shift", n.title)
        assertTrue(lines.toString(), lines.any { it.startsWith("Calendar reminders (W1, Shifts): event at 15:00 sent to the watch") })
        // Its plugin off: no reminder from it.
        running.clear()
        sent.clear()
        now += 60_000L
        runBlocking { ReminderEngine(ReminderStore(WatchStore(kv)), WhenStore(WatchStore(kv)), env).check(listOf("W1")) }
        assertTrue(sent.isEmpty())
        assertNull(c.calendars().firstOrNull())
    }
}
