package io.github.excusemi.pulsesquared.providers.builtin.calendar

import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.FreeKind
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenStore
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalEvent
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarHub
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarStore
import io.github.excusemi.pulsesquared.plugin.jsruntime.IcsFetchError
import io.github.excusemi.pulsesquared.plugin.jsruntime.PhoneCalendar
import io.github.excusemi.pulsesquared.plugin.jsruntime.PhoneCalendarSource
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.plugin.jsruntime.SharedCalendars
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MIN = 60_000L
private const val H = 60 * MIN

/**
 * Calendar reminders as built in: what is due (a lead, at the time, the evening before; all-day events), skipped and
 * why, events of one moment merged, the "When" rule as a gate (waits, then goes out; gives up at the wait limit), the
 * watch, the phone or both, once per event and watch across restarts, phone calendars and links, and the settings of
 * before moved over (bin day too).
 */
class ReminderEngineTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private val w = "W1"

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys() = m.keys.toSet()
    }

    /** The calendars: [infos], else the ones of the events. */
    private class FakeCal(var events: List<CalEvent> = emptyList(), val infos: List<CalendarInfo>? = null) : SharedCalendars {
        override fun calendars() = infos ?: events.map { CalendarInfo(it.calendarId, it.calendar, CalendarSource.LINK) }.distinct()
        override fun events(from: Long, to: Long, filter: Set<String>?) =
            events.filter { it.start < to && it.end > from && (filter == null || it.calendarId in filter) }.sortedBy { it.start }
    }

    private inner class Env(var cal: SharedCalendars) : ReminderEnv {
        var now = ms(2026, 12, 2, 14, 0)
        var asleep: Boolean? = false
        var driving: Boolean? = false
        var areas: Set<String>? = setOf("home")
        var worn: Boolean? = true
        var connected = true
        var shows = true
        /** Wednesday 2 Dec; the weekend from Saturday. */
        var quiet: (Long) -> Boolean? = { ms -> java.time.Instant.ofEpochMilli(ms).atZone(zone).dayOfWeek.value.let { if (it >= 6) false else null } }
        val sent = mutableListOf<ReminderNote>()
        val phone = mutableListOf<ReminderNote>()
        val lines = mutableListOf<String>()
        override fun now() = now
        override fun zone(): ZoneId = zone
        override fun calendars() = cal
        override fun snapshot(watch: String) = ConditionsSnapshot(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), zone), FreeKind.WORK, asleep, driving, areas, worn = worn)
        override fun showsNotifications(watch: String) = shows
        override fun connected(watch: String) = connected
        override suspend fun send(watch: String, n: ReminderNote, kindCalendar: Boolean): String? { sent += n; return null }
        override fun notifyPhone(watch: String, calendar: String, key: String, n: ReminderNote): String? { phone += n; return null }
        override fun quiet(watch: String, ms: Long) = quiet(ms)
        override fun log(line: String) { lines += line }
    }

    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0) = LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private fun ev(id: String, start: Long, cal: String = "link:fam", name: String = "Family", title: String = "Dentist", allDay: Boolean = false,
        place: String = "", work: Boolean = false) = CalEvent(id, cal, name, title, start, start + H, allDay, place, emptyList(), work)

    private val kv = Mem()
    private fun engine(env: Env) = ReminderEngine(ReminderStore(WatchStore(kv)), WhenStore(WatchStore(kv)), env)

    private fun store() = ReminderStore(WatchStore(kv))

    private fun calendarOn(lead: Int = CalendarSetup.DEFAULT_LEAD, skip: String = "", id: String = "link:fam", allDay: Boolean = true,
        wait: WaitUntil = WaitUntil.START, on: RemindOn = RemindOn.WATCH) =
        store().saveSetup(w, id, CalendarSetup(on = true, leads = listOf(lead), skipTitles = skip, allDay = allDay, waitUntil = wait, remindOn = on))

    private fun check(env: Env, e: ReminderEngine = engine(env)) = runBlocking { e.check(listOf(w)); e }

    @Test fun theReminderComesAtTheLeadWithThePluginsText() {
        val start = ms(2026, 12, 2, 15, 0)
        val env = Env(FakeCal(listOf(ev("a", start, title = "Tandarts afspraak met de kinderen", place = "Praktijk De Molenstraat 12, Oakvale", name = "Familieagenda"))))
        calendarOn()
        env.now = start - 11 * MIN
        val e = check(env)
        assertTrue(env.sent.isEmpty())
        assertEquals(start - 10 * MIN, e.nextAt)
        env.now = start - 10 * MIN
        check(env, e)
        val n = env.sent.single()
        assertEquals("Familieagend", n.app)
        assertEquals("Tandarts afspraak", n.title)
        assertEquals("15:00 · Praktijk De Molenstraat", n.text)
        assertTrue(env.lines.toString(), env.lines.any { it == "Calendar reminders (W1, Familieagenda): event at 15:00 sent to the watch (10 min before; rule on: not asleep, not driving; pattern normal)" })
    }

    @Test fun pausedNotificationsDropTheReminderAndItIsNotSentAfterThePause() {
        val pause = io.github.excusemi.pulsesquared.notifications.NotificationPause
        val start = ms(2026, 12, 2, 15, 0)
        val env = Env(FakeCal(listOf(ev("a", start))))
        calendarOn()
        try {
            pause.reset()
            pause.clock = { env.now }
            pause.zone = { zone }
            env.now = start - 10 * MIN
            pause.pause(start - 5 * MIN)
            val e = check(env)
            assertTrue(env.sent.isEmpty())
            assertTrue(env.lines.toString(), env.lines.any { it.startsWith("Notification held: paused until 14:55 (app:calendar") && it.endsWith("), dropped, not sent later") })
            // The pause is over before the event: the reminder of the pause does not come late.
            env.now = start - 4 * MIN
            check(env, e)
            assertTrue(env.sent.isEmpty())
        } finally {
            pause.reset()
        }
    }

    @Test fun eachLeadTimeIsHonoured() {
        for (lead in CalendarSetup.LEADS) {
            kv.m.clear()
            val start = ms(2026, 12, 2, 16, 0)
            val env = Env(FakeCal(listOf(ev("a", start))))
            calendarOn(lead)
            env.now = start - lead * MIN - MIN
            check(env)
            assertTrue("lead $lead", env.sent.isEmpty())
            env.now = start - lead * MIN
            check(env)
            assertEquals("lead $lead", 1, env.sent.size)
        }
    }

    @Test fun skippedEventsSayWhy() {
        val start = ms(2026, 12, 2, 15, 0)
        val events = listOf(
            ev("allday", ms(2026, 12, 3, 0, 0), allDay = true),
            ev("other", start, cal = "phone:9", name = "Other"),
            ev("skip", start, title = "Lunch with team"),
            ev("ok", start, title = "Dentist"),
        )
        val env = Env(FakeCal(events))
        calendarOn(skip = "lunch, gym", allDay = false)
        env.now = start - 5 * MIN
        check(env)
        assertEquals(listOf("Dentist"), env.sent.map { it.title })
        // A calendar not set up is off: not a word about it.
        assertTrue(env.lines.toString(), env.lines.none { it.contains("Other") })
        assertTrue(env.lines.toString(), env.lines.any { it.contains("skipped (skip word)") })
        // The all-day event, all-day events on Skip: due at 08:00 on its day, skipped.
        env.now = ms(2026, 12, 3, 8, 0)
        check(env)
        assertTrue(env.lines.toString(), env.lines.any { it.contains("skipped (all-day)") })
        assertEquals(1, env.sent.size)
    }

    @Test fun aWorkCalendarIsHeldOnDaysOff() {
        val sat = ms(2026, 12, 5, 10, 0)
        val env = Env(FakeCal(listOf(ev("w", sat, work = true), ev("f", sat + H))))
        calendarOn()
        env.now = sat - 10 * MIN
        check(env)
        assertTrue(env.sent.isEmpty())
        assertTrue(env.lines.toString(), env.lines.any { it.contains("skipped (day off (weekend))") })
        env.quiet = { true }
        env.now = sat + H - 10 * MIN
        check(env)
        // Not a work calendar: the holiday does not hold it.
        assertEquals(1, env.sent.size)
    }

    @Test fun oncePerEventAcrossARestart() {
        val start = ms(2026, 12, 2, 15, 0)
        val env = Env(FakeCal(listOf(ev("a", start))))
        calendarOn()
        env.now = start - 10 * MIN
        check(env)
        env.now = start - 5 * MIN
        // A new engine on the same store: the app started again.
        check(env, engine(env))
        assertEquals(1, env.sent.size)
    }

    @Test fun severalLeadsEachComeOnce() {
        val start = ms(2026, 12, 2, 15, 0)
        val env = Env(FakeCal(listOf(ev("a", start))))
        store().saveSetup(w, "link:fam", CalendarSetup(on = true, leads = listOf(10, 0)))
        env.now = start - 11 * MIN
        val e = check(env)
        assertEquals(start - 10 * MIN, e.nextAt)
        env.now = start - 10 * MIN
        check(env, e)
        assertEquals(1, env.sent.size)
        assertEquals(start, e.nextAt)
        env.now = start - 5 * MIN
        // A restart in between gives nothing twice.
        check(env, engine(env))
        assertEquals(1, env.sent.size)
        env.now = start
        check(env, e)
        env.now = start + 5 * MIN
        check(env, engine(env))
        assertEquals(2, env.sent.size)
        assertEquals("15:00", env.sent[1].text)
        assertTrue(env.lines.toString(), env.lines.any { it.startsWith("Calendar reminders (W1, Family): event at 15:00 (10 min before) sent to the watch (rule on:") })
        assertTrue(env.lines.toString(), env.lines.any { it.startsWith("Calendar reminders (W1, Family): event at 15:00 (at the time) sent to the watch (rule on:") })
    }

    @Test fun aHeldReminderGivesWayToTheNextOne() {
        val start = ms(2026, 12, 2, 15, 0)
        val env = Env(FakeCal(listOf(ev("a", start))))
        store().saveSetup(w, "link:fam", CalendarSetup(on = true, leads = listOf(10, 0), waitUntil = WaitUntil.END))
        env.asleep = true
        env.now = start - 10 * MIN
        val e = check(env)
        assertTrue(env.sent.isEmpty())
        env.asleep = false
        env.now = start
        check(env, e)
        // The one of 10 min before waited until the next was due: only the one at the start comes.
        assertEquals(1, env.sent.size)
        assertTrue(env.lines.toString(), env.lines.any { it.contains("(10 min before) not sent, it waited until the next reminder") })
        env.now = start + 10 * MIN
        check(env, e)
        assertEquals(1, env.sent.size)
    }

    @Test fun addingALeadKeepsTheReminderGivenBefore() {
        val start = ms(2026, 12, 2, 15, 0)
        val env = Env(FakeCal(listOf(ev("a", start))))
        calendarOn(15)
        env.now = start - 15 * MIN
        check(env)
        assertEquals(1, env.sent.size)
        store().saveSetup(w, "link:fam", store().setup(w, "link:fam").copy(leads = listOf(15, 0)))
        env.now = start - 10 * MIN
        check(env)
        assertEquals(1, env.sent.size)
        env.now = start
        check(env)
        assertEquals(2, env.sent.size)
        // Another set of leads: the one of 15 min before keeps its key, the others get their own.
        store().saveSetup(w, "link:fam", store().setup(w, "link:fam").copy(leads = listOf(30, 15)))
        env.now = start + MIN
        check(env)
        assertEquals(2, env.sent.size)
    }

    @Test fun theLeadsAreKeptAsAListWithTheirKeyLead() {
        val ws = WatchStore(kv)
        store().saveSetup(w, "link:fam", store().setup(w, "link:fam").copy(on = true, leads = listOf(0, 120, 120), keyLead = 120))
        // Under the watch, or under all watches while it is the same on all.
        val o = listOf(w, SourceStore.ALL).firstNotNullOf { ws.get(it, ReminderStore.SETUPS)?.value?.let { v -> com.google.gson.JsonParser.parseString(v).asJsonObject.getAsJsonObject("link:fam") } }
        assertEquals("[120,0]", o.get("leads").toString())
        assertEquals(120, o.get("lead").asInt)
        assertEquals(CalendarSetup(on = true, leads = listOf(120, 0), keyLead = 120), store().setup(w, "link:fam"))
    }

    @Test fun leadsAreSortedOnceEachInRange() {
        assertEquals(listOf(60, 10, 0), CalendarSetup.leads(listOf(0, 10, 60, 10, -1, 20_000)))
        assertEquals(listOf(CalendarSetup.DEFAULT_LEAD), CalendarSetup.leads(emptyList()))
        assertEquals(5, CalendarSetup.leads((1..9).toList()).size)
    }

    @Test fun aDueReminderWaitsForItsRuleThenGoesOutOnce() {
        val start = ms(2026, 12, 2, 15, 0)
        val env = Env(FakeCal(listOf(ev("a", start))))
        calendarOn()
        env.asleep = true
        env.now = start - 10 * MIN
        val e = check(env)
        assertTrue(env.sent.isEmpty())
        assertTrue(env.lines.toString(), env.lines.any { it == "Calendar reminders (W1, Family): event at 15:00 due, waits (off: asleep) until 15:00" })
        // The same reason again: no new line.
        val before = env.lines.size
        env.now += MIN
        check(env, e)
        assertEquals(before, env.lines.size)
        env.asleep = false
        env.now += MIN
        check(env, e)
        assertEquals(1, env.sent.size)
        check(env, e)
        assertEquals(1, env.sent.size)
    }

    @Test fun aRuleThatStaysFalseGivesUpAtTheStart() {
        val start = ms(2026, 12, 2, 15, 0)
        val env = Env(FakeCal(listOf(ev("a", start))))
        calendarOn()
        env.driving = true
        env.now = start - 10 * MIN
        check(env)
        env.now = start + MIN
        env.driving = false
        check(env)
        assertTrue(env.sent.isEmpty())
        assertTrue(env.lines.toString(), env.lines.any { it == "Calendar reminders (W1, Family): event at 15:00 not sent, it waited until the event starts (15:00) and still off: driving" })
    }

    @Test fun aWatchAwayOrNotWornWaits() {
        val start = ms(2026, 12, 2, 15, 0)
        val env = Env(FakeCal(listOf(ev("a", start))))
        calendarOn()
        env.connected = false
        env.now = start - 10 * MIN
        check(env)
        assertTrue(env.lines.any { it.contains("waits (the watch is not connected)") })
        env.connected = true
        env.worn = false
        env.now += MIN
        check(env)
        assertTrue(env.lines.any { it.contains("waits (the watch is not worn)") })
        env.worn = true
        env.now += MIN
        check(env)
        assertEquals(1, env.sent.size)
    }

    @Test fun aWatchThatShowsNoNotificationsGetsNone() {
        val start = ms(2026, 12, 2, 15, 0)
        val env = Env(FakeCal(listOf(ev("a", start))))
        calendarOn()
        env.shows = false
        env.now = start - 10 * MIN
        check(env)
        assertTrue(env.sent.isEmpty())
    }

    @Test fun theCustomRuleIsTheGate() {
        val start = ms(2026, 12, 2, 15, 0)
        val env = Env(FakeCal(listOf(ev("a", start))))
        calendarOn()
        // Only at home: away, it waits.
        WhenStore(WatchStore(kv)).saveChoice(w, WhenFeature.CALENDAR_REMINDERS, WhenChoice(true, null,
            io.github.excusemi.pulsesquared.conditions.Rule(listOf(io.github.excusemi.pulsesquared.conditions.Condition.InArea("home")))), "link:fam")
        env.areas = emptySet()
        env.now = start - 10 * MIN
        check(env)
        assertTrue(env.sent.isEmpty())
        env.areas = setOf("home")
        check(env)
        assertEquals(1, env.sent.size)
    }

    /** A phone calendar (the calendar provider) reminds as a link does: the picker's id is `phone:<n>`. */
    @Test fun aPhoneCalendarReminds() {
        val start = ms(2026, 12, 2, 15, 0)
        val phone = object : PhoneCalendarSource {
            override fun hasPermission() = true
            override fun calendars() = listOf(PhoneCalendar("3", "Personal", "me@example.org"))
            override fun events(ids: Set<String>, names: Map<String, String>, from: Long, to: Long, zone: ZoneId) =
                listOf(CalEvent("phone:3:77", "phone:3", "Personal", "Haircut", start, start + H, false, "Salon", emptyList())).filter { it.calendarId.removePrefix("phone:") in ids && it.start < to }
        }
        val hub = CalendarHub(CalendarStore(MemStorage(), null), phone, { throw IcsFetchError("http:404") }, { start - 10 * MIN }, { zone })
        hub.setPhone("3", true)
        assertEquals(listOf(CalendarInfo("phone:3", "Personal", CalendarSource.PHONE)), hub.calendars())
        val env = Env(hub)
        calendarOn(id = "phone:3")
        env.now = start - 10 * MIN
        check(env)
        assertEquals(ReminderNote("Personal", "Haircut", "15:00 · Salon"), env.sent.single())
    }

    private class MemStorage : PluginStorage {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
        override fun putAll(values: Map<String, String?>) { values.forEach { (k, v) -> if (v == null) m.remove(k) else m[k] = v } }
    }


    // --- The trash calendar (the bin day of before)

    private fun trash(title: String, day: Int) = ev("t$title$day", ms(2026, 12, day, 19, 0), cal = "link:bins", name = "Afval", title = title)

    /** The feed as events: 19:00-20:00 on the collection day; Tuinafvalbak Tuesday 8 Dec, four bins Wednesday 9 Dec. */
    private val feed = listOf(trash("Tuinafvalbak", 8)) + listOf("GF(t)/keukenafval", "Papier-karton", "Restafval", "PMD").map { trash(it, 9) }

    /** The feed as to-dos (VTODO), each due at the moment to put the bins out: the evening before at 19:00. */
    private fun todo(title: String, day: Int): CalEvent {
        val due = ms(2026, 12, day, 19, 0)
        return CalEvent("todo$title$day", "link:bins", "Afval", title, due, due, false, "", emptyList(), todo = true)
    }
    private val todos = listOf(todo("Tuinafvalbak", 7)) + listOf("Restafval", "GF(t)/keukenafval", "PMD", "Papier-karton").map { todo(it, 8) }

    private fun trashOn(s: CalendarSetup = ReminderStore.BIN_DAY_SETUP) {
        store().saveSetup(w, "link:bins", s)
        WhenStore(WatchStore(kv)).saveChoice(w, WhenFeature.CALENDAR_REMINDERS, WhenChoice(true, "home_awake"), "link:bins")
    }

    @Test fun theTrashEventsComeTheEveningBeforeMergedAndWaitForHome() {
        val env = Env(FakeCal(feed))
        trashOn()
        env.now = ms(2026, 12, 7, 18, 59)
        val e = check(env)
        assertTrue(env.sent.isEmpty())
        assertEquals(ms(2026, 12, 7, 19, 0), e.nextAt)
        // Monday 19:00: the garden bin of Tuesday.
        env.now = ms(2026, 12, 7, 19, 0)
        check(env, e)
        assertEquals(ReminderNote("Afval", "Tuinafvalbak", "19:00"), env.sent.single())
        // Tuesday 19:00, away: the four bins of Wednesday wait.
        env.areas = emptySet()
        env.now = ms(2026, 12, 8, 19, 0)
        check(env, e)
        assertEquals(1, env.sent.size)
        assertTrue(env.lines.toString(), env.lines.any { it == "Calendar reminders (W1, Afval): 4 events at 19:00 due, waits (off: not in home) until 2026-12-09 07:00" })
        // Home at 22:00: one notification for the four.
        env.areas = setOf("home")
        env.now = ms(2026, 12, 8, 22, 0)
        check(env, e)
        assertEquals(ReminderNote("Afval", "GFT+Papier+Rest+PMD", "19:00"), env.sent.last())
        assertTrue(env.lines.toString(), env.lines.any { it.startsWith("Calendar reminders (W1, Afval): 4 events at 19:00 sent to the watch (the evening before at 19:00; rule on:") })
        // Once, also after a restart.
        env.now += H
        check(env, engine(env))
        assertEquals(2, env.sent.size)
    }

    @Test fun theTrashToDosComeAtTheirTimeMerged() {
        val env = Env(FakeCal(todos))
        trashOn(ReminderStore.BIN_DAY_TODOS)
        env.now = ms(2026, 12, 7, 19, 0)
        val e = check(env)
        assertEquals(ReminderNote("Afval", "Tuinafvalbak", "19:00"), env.sent.single())
        env.now = ms(2026, 12, 8, 18, 59)
        check(env, e)
        assertEquals(1, env.sent.size)
        env.now = ms(2026, 12, 8, 19, 0)
        check(env, e)
        assertEquals(ReminderNote("Afval", "Rest+GFT+PMD+Papier", "19:00"), env.sent.last())
        assertTrue(env.lines.toString(), env.lines.any { it.startsWith("Calendar reminders (W1, Afval): 4 events at 19:00 sent to the watch (at the time;") })
    }

    @Test fun awayAllNightTheTrashGivesUpAtSevenAndSaysWhy() {
        val env = Env(FakeCal(feed))
        trashOn()
        env.areas = emptySet()
        env.now = ms(2026, 12, 8, 19, 0)
        check(env)
        env.now = ms(2026, 12, 9, 7, 0)
        env.areas = setOf("home")
        check(env)
        assertTrue(env.sent.isEmpty())
        assertTrue(env.lines.toString(), env.lines.any { it == "Calendar reminders (W1, Afval): 4 events at 19:00 not sent, it waited until 07:00 the next morning (07:00) and still off: not in home" })
        env.now = ms(2026, 12, 9, 8, 0)
        check(env)
        assertTrue(env.sent.isEmpty())
    }

    // --- Timing

    @Test fun allDayEventsByDefaultWithTheirDateWord() {
        assertTrue(CalendarSetup().allDay)
        val env = Env(FakeCal(listOf(ev("a", ms(2026, 12, 3, 0, 0), allDay = true, title = "Birthday"))))
        calendarOn()
        // A minutes lead: 08:00 on the day, "Today".
        env.now = ms(2026, 12, 3, 7, 59)
        val e = check(env)
        assertTrue(env.sent.isEmpty())
        assertEquals(ms(2026, 12, 3, 8, 0), e.nextAt)
        env.now = ms(2026, 12, 3, 8, 0)
        check(env, e)
        assertEquals(ReminderNote("Family", "Birthday", "Today"), env.sent.single())
        assertTrue(env.lines.toString(), env.lines.any { it.startsWith("Calendar reminders (W1, Family): all-day event on 2026-12-03 sent to the watch (08:00 on the day;") })
        // The evening before: the day before at its time, "Tomorrow".
        kv.m.clear()
        store().saveSetup(w, "link:fam", CalendarSetup(on = true, eveningBefore = true, eveningMinutes = 20 * 60))
        env.now = ms(2026, 12, 2, 20, 0)
        check(env, engine(env))
        assertEquals(ReminderNote("Family", "Birthday", "Tomorrow"), env.sent.last())
    }

    @Test fun anAllDayReminderSaysTheDayAsDelivered() {
        val env = Env(FakeCal(listOf(ev("a", ms(2026, 12, 3, 0, 0), allDay = true, title = "Birthday"))))
        store().saveSetup(w, "link:fam", CalendarSetup(on = true, eveningBefore = true, eveningMinutes = 20 * 60, waitUntil = WaitUntil.NEXT_MORNING))
        // Due the evening before but waits (asleep) until after midnight: then it is today.
        env.asleep = true
        env.now = ms(2026, 12, 2, 20, 0)
        val e = check(env)
        assertTrue(env.sent.isEmpty())
        env.asleep = false
        env.now = ms(2026, 12, 3, 0, 30)
        check(env, e)
        assertEquals(ReminderNote("Family", "Birthday", "Today"), env.sent.single())
        val wed = java.time.LocalDate.of(2026, 12, 2)
        val en = java.util.Locale.ENGLISH
        assertEquals("Tomorrow", ReminderText.day(wed.plusDays(1), wed, "Today", "Tomorrow", en))
        assertEquals("Saturday", ReminderText.day(wed.plusDays(3), wed, "Today", "Tomorrow", en))
        assertEquals("Zaterdag", ReminderText.day(wed.plusDays(3), wed, "Vandaag", "Morgen", java.util.Locale.forLanguageTag("nl")))
        assertEquals("Dec 12, 2026", ReminderText.day(wed.plusDays(10), wed, "Today", "Tomorrow", en))
    }

    @Test fun aNewItemAtAMomentAlreadyGivenComesOnItsOwn() {
        val start = ms(2026, 12, 2, 15, 0)
        val cal = FakeCal(listOf(ev("a", start, title = "Dentist")))
        val env = Env(cal)
        calendarOn()
        env.now = start - 10 * MIN
        val e = check(env)
        assertEquals(1, env.sent.size)
        cal.events = cal.events + ev("b", start, title = "Call mum")
        env.now = start - 8 * MIN
        check(env, e)
        assertEquals(2, env.sent.size)
        assertEquals("Call mum", env.sent.last().title)
        // Given once: not again.
        env.now = start - 6 * MIN
        check(env, engine(env))
        assertEquals(2, env.sent.size)
    }

    @Test fun theEveningBeforeAppliesToTimedEventsToo() {
        val env = Env(FakeCal(listOf(ev("a", ms(2026, 12, 3, 9, 30)))))
        store().saveSetup(w, "link:fam", CalendarSetup(on = true, eveningBefore = true, eveningMinutes = 18 * 60 + 30))
        env.now = ms(2026, 12, 2, 18, 29)
        val e = check(env)
        assertEquals(ms(2026, 12, 2, 18, 30), e.nextAt)
        env.now = ms(2026, 12, 2, 18, 30)
        check(env, e)
        assertEquals(ReminderNote("Family", "Dentist", "09:30"), env.sent.single())
    }

    @Test fun atTheTimeWaitsUntilTheEnd() {
        val start = ms(2026, 12, 2, 15, 0)
        val env = Env(FakeCal(listOf(ev("a", start))))
        calendarOn(lead = 0)
        env.asleep = true
        env.now = start
        check(env)
        assertTrue(env.lines.toString(), env.lines.any { it == "Calendar reminders (W1, Family): event at 15:00 due, waits (off: asleep) until 16:00" })
        env.asleep = false
        env.now = start + 30 * MIN
        check(env)
        assertEquals(1, env.sent.size)
    }

    @Test fun eachWaitLimit() {
        val e = ev("a", ms(2026, 12, 2, 15, 0))
        assertEquals(e.start, CalendarReminderPlan.until(e, CalendarSetup(on = true), zone))
        assertEquals(e.end, CalendarReminderPlan.until(e, CalendarSetup(on = true, waitUntil = WaitUntil.END), zone))
        assertEquals(ms(2026, 12, 3, 7, 0), CalendarReminderPlan.until(e, CalendarSetup(on = true, waitUntil = WaitUntil.NEXT_MORNING), zone))
        // Due before 07:00: that same morning.
        val early = ev("b", ms(2026, 12, 3, 6, 30))
        assertEquals(ms(2026, 12, 3, 7, 0), CalendarReminderPlan.until(early, CalendarSetup(on = true, leads = listOf(30), waitUntil = WaitUntil.NEXT_MORNING), zone))
    }

    @Test fun mergedTitlesTooLongKeepEveryNameInTheText() {
        val events = listOf("Team planning session", "Budget review meeting", "Quarterly roadmap", "Marketing sync").map { ev(it, 0L, title = it) }
        val (_, title, text) = ReminderText.note(events, "10:00", "Calendar", "Event")
        assertEquals("Team+Budget", title)
        assertEquals("10:00 · Team+Budget+Quarterl+Marketin", text)
        // Short enough: the title has them all, the text only the time.
        assertEquals(Triple("Family", "Team+Budget+Quarterl", "10:00"), ReminderText.note(events.take(3), "10:00", "Calendar", "Event"))
        assertEquals("GFT", ReminderText.shortName("GF(T)/keukenafval"))
        assertEquals("Papier+Tuin", ReminderText.merge(listOf("Papier en karton", "tuinafval", "papier")))
    }

    // --- Watch, phone or both

    @Test fun phoneOnlyNeedsNoWatch() {
        val start = ms(2026, 12, 2, 15, 0)
        val env = Env(FakeCal(listOf(ev("a", start))))
        calendarOn(on = RemindOn.PHONE)
        env.connected = false
        env.worn = false
        env.now = start - 10 * MIN
        check(env)
        assertTrue(env.sent.isEmpty())
        assertEquals(ReminderNote("Family", "Dentist", "15:00"), env.phone.single())
        assertTrue(env.lines.toString(), env.lines.any { it.startsWith("Calendar reminders (W1, Family): event at 15:00 sent to the phone (10 min before;") })
        check(env)
        assertEquals(1, env.phone.size)
    }

    @Test fun bothSendsThePhoneAtOnceAndTheWatchWhenItCan() {
        val start = ms(2026, 12, 2, 15, 0)
        val env = Env(FakeCal(listOf(ev("a", start))))
        calendarOn(on = RemindOn.BOTH)
        env.connected = false
        env.now = start - 10 * MIN
        val e = check(env)
        assertEquals(1, env.phone.size)
        assertTrue(env.sent.isEmpty())
        assertTrue(env.lines.toString(), env.lines.any { it.endsWith("event at 15:00 due, waits (the watch is not connected) until 15:00") })
        env.connected = true
        env.now += MIN
        check(env, e)
        assertEquals(1, env.phone.size)
        assertEquals(1, env.sent.size)
        // A rule that is false holds both.
        kv.m.clear()
        calendarOn(on = RemindOn.BOTH)
        env.asleep = true
        check(env, engine(env))
        assertEquals(1, env.phone.size)
    }

    // --- Each calendar its own

    /** Two calendars with their own lead and rule, a bins calendar the evening before at its own time; one not set up gives nothing. */
    @Test fun eachCalendarHasItsOwnLeadAndRule() {
        val fam = ms(2026, 12, 2, 16, 0)
        val work = ms(2026, 12, 2, 15, 30)
        val bins = listOf("PMD", "GFT").map { ev("b$it", ms(2026, 12, 3, 0, 0), cal = "link:bins", name = "Afval", title = it, allDay = true) }
        val env = Env(FakeCal(listOf(ev("f", fam), ev("w", work, cal = "link:work", name = "Work"), ev("o", fam, cal = "link:other", name = "Other")) + bins))
        calendarOn(lead = 5)
        calendarOn(lead = 30, id = "link:work")
        // Work reminds while driving too (only not asleep); Family keeps the default (not asleep, not driving).
        WhenStore(WatchStore(kv)).saveChoice(w, WhenFeature.CALENDAR_REMINDERS, WhenChoice(true, "awake"), "link:work")
        store().saveSetup(w, "link:bins", CalendarSetup(on = true, eveningBefore = true, eveningMinutes = 19 * 60 + 30))
        env.driving = true
        env.now = work - 30 * MIN
        val e = check(env)
        assertEquals(listOf("Dentist"), env.sent.map { it.title })
        assertEquals("Work", env.sent.single().app)
        assertTrue(env.lines.toString(), env.lines.any { it == "Calendar reminders (W1, Work): event at 15:30 sent to the watch (30 min before; rule on: not asleep; pattern normal)" })
        // Family: its 5 minutes, then it waits for the driving to stop.
        assertEquals(fam - 5 * MIN, e.nextAt)
        env.now = fam - 5 * MIN
        check(env, e)
        assertTrue(env.lines.toString(), env.lines.any { it == "Calendar reminders (W1, Family): event at 16:00 due, waits (off: driving) until 16:00" })
        env.driving = false
        env.now += MIN
        check(env, e)
        assertEquals(2, env.sent.size)
        assertTrue(env.lines.none { it.contains("Other") })
        // The bins at their own time, merged: 19:30 the evening before.
        env.now = ms(2026, 12, 2, 19, 29)
        check(env, e)
        assertEquals(2, env.sent.size)
        env.now = ms(2026, 12, 2, 19, 30)
        check(env, e)
        assertEquals(ReminderNote("Afval", "PMD+GFT", "Tomorrow"), env.sent.last())
    }

    @Test fun aCalendarNotSetUpIsOff() {
        assertEquals(CalendarSetup(), store().setup(w, "link:fam"))
        assertTrue(!CalendarSetup().on)
        assertEquals(RemindOn.WATCH, CalendarSetup().remindOn)
        val start = ms(2026, 12, 2, 15, 0)
        val env = Env(FakeCal(listOf(ev("a", start))))
        env.now = start - 10 * MIN
        val e = engine(env)
        assertTrue(!e.anyOn(listOf(w)))
        check(env, e)
        assertTrue(env.sent.isEmpty())
    }

    @Test fun aWaitLimitCutsTheCalendarsDeadline() {
        val start = ms(2026, 12, 2, 15, 0)
        val env = Env(FakeCal(listOf(ev("a", start))))
        store().saveSetup(w, "link:fam", CalendarSetup(on = true, leads = listOf(60), waitMinutes = 15))
        env.now = start - 60 * MIN
        env.asleep = true
        val e = check(env)
        assertTrue(env.lines.toString(), env.lines.any { it == "Calendar reminders (W1, Family): event at 15:00 due, waits (off: asleep) until 14:15" })
        env.now = start - 45 * MIN
        check(env, e)
        assertTrue(env.lines.toString(), env.lines.any { it == "Calendar reminders (W1, Family): event at 15:00 not sent, it waited until 15 min (14:15) and still off: asleep" })
        env.asleep = false
        env.now += MIN
        check(env, e)
        assertTrue(env.sent.isEmpty())
    }

    @Test fun cutKeepsWholeWordsWhenItCan() {
        assertEquals("Tandarts afspraak", ReminderText.cut("Tandarts afspraak met de kinderen", 20))
        assertEquals("Supercalifragilistic", ReminderText.cut("Supercalifragilisticexpialidocious", 20))
        assertEquals("Short", ReminderText.cut("  Short ", 20))
    }

    // --- Earlier when you get home: the bins of Tuesday 8 Dec, a to-do due at 19:00 (the put-out time), only when at home.

    private val bin = todo("Restafval", 8)
    private val due = ms(2026, 12, 8, 19, 0)

    /** The bins ready-made routine on a to-do feed: at the time, earlier on arriving home up to 2 h before, until 07:00. */
    private fun binsEarly(env: Env, setup: CalendarSetup = ReminderStore.BINS_TODOS): ReminderEngine {
        store().saveSetup(w, "link:bins", setup)
        WhenStore(WatchStore(kv)).saveChoice(w, WhenFeature.CALENDAR_REMINDERS, WhenChoice(on = true, custom = Rule(listOf(Condition.InArea("home")))), "link:bins")
        return engine(env)
    }

    /** Checks at each of [times], at home from [homeAt] (null: never), and the times sent; [events] and [setup]: the feed's. */
    private fun day(homeAt: Long?, vararg times: Long, events: List<CalEvent> = listOf(bin), setup: CalendarSetup = ReminderStore.BINS_TODOS): List<Long> {
        val env = Env(FakeCal(events))
        val e = binsEarly(env, setup)
        val sentAt = mutableListOf<Long>()
        for (t in times) {
            env.now = t
            env.areas = if (homeAt != null && t >= homeAt) setOf("home") else emptySet()
            val n = env.sent.size
            check(env, e)
            if (env.sent.size > n) sentAt += t
        }
        lastLines = env.lines
        return sentAt
    }
    private var lastLines: List<String> = emptyList()
    private fun at(h: Int, m: Int = 0, d: Int = 8) = ms(2026, 12, d, h, m)

    @Test fun homeAllAfternoonComesAtTheTime() {
        val sent = day(at(0), at(14), at(17, 15), at(18), at(18, 59), at(19), at(20))
        assertEquals(listOf(due), sent)
        assertTrue(lastLines.toString(), lastLines.any { it.endsWith("already there when the 2 h before the event at 19:00 began: it comes at 19:00") })
    }

    @Test fun arrivingHomeAt18ComesAt18AndOnce() {
        val sent = day(at(18), at(14), at(17, 30), at(18), at(19), at(20))
        assertEquals(listOf(at(18)), sent)
        assertTrue(lastLines.toString(), lastLines.any { it.endsWith("arrived at home at 18:00") })
        assertTrue(lastLines.toString(), lastLines.any { it.endsWith("arrived at 18:00, within 2 h before the event at 19:00: it comes now") })
        // The send says it came early and why, not "at the time".
        assertTrue(lastLines.toString(), lastLines.any { it.contains("event at 19:00 sent to the watch (60 min early, Earlier when you get home: arrived at 18:00;") })
        assertTrue(lastLines.toString(), lastLines.none { it.contains("sent to the watch (at the time;") })
    }

    @Test fun arrivingEarlyBringsOnlyTheFirstOfSeveralForward() {
        val two = ReminderStore.BINS_TODOS.copy(leads = listOf(30, 0))
        val sent = day(at(18), at(14), at(17, 30), at(18), at(18, 15), at(18, 30), at(18, 45), at(19), at(20), setup = two)
        assertEquals(listOf(at(18), due), sent)
    }

    @Test fun arrivingBeforeTheWindowComesAtTheTime() {
        val sent = day(at(16, 30), at(14), at(16, 30), at(17, 30), at(18, 30), at(19))
        assertEquals(listOf(due), sent)
        assertTrue(lastLines.toString(), lastLines.any { it.endsWith("already there when the 2 h before the event at 19:00 began: it comes at 19:00") })
    }

    @Test fun arrivingAfterTheTimeComesOnArriving() {
        val sent = day(at(20), at(14), at(18), at(19), at(20), at(21))
        assertEquals(listOf(at(20)), sent)
        assertTrue(lastLines.toString(), lastLines.any { it.endsWith("not there in the 2 h before the event at 19:00: it comes on arriving, else at 19:00") })
    }

    @Test fun arrivingAfterTheMorningGivesNothing() {
        val sent = day(at(8, d = 9), at(14), at(18), at(19), at(23), at(7, d = 9), at(8, d = 9))
        assertEquals(emptyList<Long>(), sent)
    }

    // A feed of collection days (Wednesday 9 Dec): the evening before at 19:00, earlier on arriving home up to 2 h before.

    /** Timed events on the collection day (19:00-20:00), as [feed] has them; and the same day as all-day events. */
    private val collection = listOf("Restafval", "PMD").map { trash(it, 9) }
    private val allDay = listOf("Restafval", "PMD").map { t -> CalEvent("ad$t", "link:bins", "Afval", t, ms(2026, 12, 9, 0, 0), ms(2026, 12, 10, 0, 0), true, "", emptyList()) }

    private fun eventDay(events: List<CalEvent>, homeAt: Long?, vararg times: Long) = day(homeAt, *times, events = events, setup = ReminderStore.BINS_EVENTS)

    @Test fun collectionDaysHomeAllAfternoonComeAt19TheEveningBefore() {
        for (events in listOf(collection, allDay)) {
            kv.m.clear()
            assertEquals(listOf(due), eventDay(events, at(0), at(14), at(17, 30), at(18, 30), at(19), at(20)))
        }
    }

    @Test fun collectionDaysArrivingAt18ComeAt18() {
        for (events in listOf(collection, allDay)) {
            kv.m.clear()
            assertEquals(listOf(at(18)), eventDay(events, at(18), at(14), at(17, 30), at(18), at(19), at(20)))
            assertTrue(lastLines.toString(), lastLines.any { it.contains("arrived at 18:00, within 2 h before the") && it.endsWith(": it comes now") })
        }
    }

    @Test fun collectionDaysArrivingAt21ComeAt21() {
        for (events in listOf(collection, allDay)) {
            kv.m.clear()
            assertEquals(listOf(at(21)), eventDay(events, at(21), at(14), at(18), at(19), at(21), at(22)))
        }
    }

    @Test fun collectionDaysAfterTheMorningGiveNothing() {
        for (events in listOf(collection, allDay)) {
            kv.m.clear()
            assertEquals(emptyList<Long>(), eventDay(events, at(7, 30, d = 9), at(14), at(19), at(23), at(7, d = 9), at(7, 30, d = 9), at(8, d = 9)))
        }
    }

    @Test fun earlierWhenHomeIsOffByDefaultAndKept() {
        assertEquals(0, CalendarSetup().earlyHomeMinutes)
        store().saveSetup(w, "link:fam", CalendarSetup(on = true, earlyHomeMinutes = 60))
        assertEquals(60, store().setup(w, "link:fam").earlyHomeMinutes)
        assertTrue(ReminderStore.describe(store().setup(w, "link:fam")).contains("earlier when arriving at the place up to 1 h before"))
        // Off: arriving early does nothing early.
        assertTrue(!CalendarReminderPlan.early(due, CalendarSetup(on = true), due - H, due - H))
        assertTrue(CalendarReminderPlan.early(due, CalendarSetup(on = true, earlyHomeMinutes = 60), due - 30 * MIN, due - H))
        assertTrue(!CalendarReminderPlan.early(due, CalendarSetup(on = true, earlyHomeMinutes = 60), due - 30 * MIN, due - 61 * MIN))
    }

    /** A to-do calendar that waits until "the event starts" with an Only when rule can never wait: a hint, once; the choice kept. */
    @Test fun aToDoCalendarOnTheStartGetsAHintOnce() {
        val env = Env(FakeCal(listOf(bin)))
        trashOn(ReminderStore.BIN_DAY_TODOS.copy(waitUntil = WaitUntil.START))
        env.now = at(12)
        val e = check(env)
        env.now += H
        check(env, e)
        check(env, engine(env))
        assertEquals(1, env.lines.count { it.contains("hint: its items are to-dos") })
        assertEquals(WaitUntil.START, store().setup(w, "link:bins").waitUntil)
    }

    // --- The alert pattern: the one logged is the one sent

    /** Set back to Normal on the calendar's page: one buzz, the line says normal, and nothing is moved again. */
    @Test fun normalOnThePageIsSentAsNormal() {
        val start = ms(2026, 12, 2, 15, 0)
        val env = Env(FakeCal(listOf(ev("a", start))))
        store().saveSetup(w, "link:fam", CalendarSetup(on = true, pattern = "urgent"))
        store().saveSetup(w, "link:fam", store().setup(w, "link:fam").copy(pattern = "normal"))
        env.now = start - 10 * MIN
        check(env)
        assertEquals(listOf("normal"), env.sent.map { it.pattern })
        assertTrue(env.lines.toString(), env.lines.none { it.contains("moved to its source setup") })
        assertTrue(env.lines.toString(), env.lines.any { it.endsWith("pattern normal)") })
    }

}
