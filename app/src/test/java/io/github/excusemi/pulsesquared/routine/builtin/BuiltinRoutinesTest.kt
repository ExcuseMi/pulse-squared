package io.github.excusemi.pulsesquared.routine.builtin

import android.content.res.Configuration
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.notifications.AppFilter
import io.github.excusemi.pulsesquared.notifications.Who
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalEvent
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.engine.RoutinePlanner
import io.github.excusemi.pulsesquared.routine.live.PhoneRoutines
import io.github.excusemi.pulsesquared.routine.live.RoutineEvents
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.Routine
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The app's own declarations: keys once, every sentence place a param, in English, Dutch and German; the calendar and clock
 * feeds; the app's events as fires; a phone app chip's filter; conditions on a snapshot and their clock edges.
 */
@RunWith(RobolectricTestRunner::class)
class BuiltinRoutinesTest {
    private fun builtin(lang: String): BuiltinRoutines {
        val app = RuntimeEnvironment.getApplication()
        val conf = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) }
        val res = app.createConfigurationContext(conf).resources
        return BuiltinRoutines({ res.getString(it) })
    }

    private val zone = ZoneId.of("Europe/Brussels")

    @Test fun declarationsInAllLanguages() {
        for (lang in listOf("en", "nl", "de")) {
            val b = builtin(lang)
            val keys = b.triggers().map { it.key } + b.conditions().map { it.key } + b.steps().map { it.key }
            assertEquals(keys.size, keys.toSet().size)
            for (t in b.triggers()) {
                val places = Regex("""\{([a-z_]+)\}""").findAll(t.sentence).map { it.groupValues[1] }.toList()
                assertTrue("$lang ${t.key}: ${t.sentence}", places.all { p -> t.params.any { it.id == p } })
                assertFalse("$lang ${t.key}", '—' in t.sentence || '—' in t.name)
            }
            for (c in b.conditions()) {
                val places = Regex("""\{([a-z_]+)\}""").findAll(c.sentence + c.notSentence).map { it.groupValues[1] }.toSet()
                assertTrue("$lang ${c.key}", places.all { p -> c.params.any { it.id == p } })
            }
        }
        assertEquals("Melding van apps", builtin("nl").triggers().first { it.key == B.NOTIFICATION }.name)
        assertEquals("Benachrichtigung von Apps", builtin("de").triggers().first { it.key == B.NOTIFICATION }.name)
        assertEquals("De melding op het horloge tonen", builtin("nl").steps().first { it.key == B.FORWARD }.name)
    }

    @Test fun calendarFeedOnePerEvent() {
        val at = LocalDateTime.of(2030, 3, 4, 14, 50).atZone(zone).toInstant().toEpochMilli()
        val events = listOf(
            CalEvent("u1", "c1", "Work", "Stand-up", at, at + 900_000, false, "", emptyList()),
            CalEvent("u2", "c1", "Work", "Review", at, at + 1_800_000, false, "Room 2", emptyList()),
            CalEvent("u3", "c2", "Bins", "Paper", at, at + 86_400_000, true, "", emptyList()),
        )
        val feed = BuiltinFeeds.calendar(events, zone)
        assertEquals("same minute: one each", listOf("cal:c1:u1", "cal:c1:u2", "cal:c2:u3"), feed.map { it.key })
        assertEquals(LocalDateTime.of(2030, 3, 4, 0, 0).atZone(zone).toInstant().toEpochMilli(), feed[2].at)
        assertEquals(listOf(B.ALL_DAY), feed[2].attrs[B.KINDS])
        assertEquals("Room 2", feed[1].values["location"])
        val cal = builtin("en").triggers().first { it.key == B.CAL_EVENT }
        val only = Call(B.CAL_EVENT, mapOf(B.CALENDARS to Arg.Refs(listOf(Ref(RefKinds.CALENDAR, "c2", "Bins"))), B.KINDS to Arg.Ids(listOf(B.ALL_DAY))))
        assertEquals(listOf("cal:c2:u3"), feed.filter { RoutinePlanner.matches(cal, only, it.attrs) }.map { it.key })
        val words = Routine("r", trigger = only.with(B.SKIP_WORDS, Arg.Scalar("paper, glass")))
        assertFalse(BuiltinFeeds.noSkipWord(words, "Paper bin"))
        assertTrue(BuiltinFeeds.noSkipWord(words, "Plastic"))
    }

    @Test fun clockFeed() {
        val now = LocalDateTime.of(2030, 3, 4, 12, 0).atZone(zone).toInstant().toEpochMilli()
        val r = Routine("r", on = true, trigger = Call(B.TIME_AT, mapOf(B.TIME to Arg.Scalar("07:30"))))
        val feed = BuiltinFeeds.times(listOf(r, r.copy(id = "r2", on = false, trigger = Call(B.TIME_AT, mapOf(B.TIME to Arg.Scalar("09:00"))))), now, zone)
        assertTrue(feed.all { it.attrs[B.TIME] == listOf("07:30") })
        assertTrue(feed.any { it.key == "time:07:30:2030-03-05" })
        val t = builtin("en").triggers().first { it.key == B.TIME_AT }
        val tuesday = r.trigger.with(B.DAYS, Arg.Ids(listOf("tue")))
        assertEquals("only Tuesday 07:30", listOf("time:07:30:2030-03-05"), feed.filter { it.at > now && RoutinePlanner.matches(t, tuesday, it.attrs) }.map { it.key })
    }

    private fun event(kind: EventKind, fields: Map<String, Any> = emptyMap(), watch: String? = null, reason: String? = null) =
        Event("e1", kind, Actor.phone(), 1000L, "UTC", watch = watch, reason = reason, fields = fields.mapValues { EventField(it.value) })

    @Test fun eventsAsFires() {
        val areas = mapOf("Work" to "a1")
        fun of(e: Event) = RoutineEvents.of(e, places = { areas[it] })
        assertEquals(B.ARRIVED to listOf(B.HOME), of(event(EventKind.HOME_ENTERED))?.let { it.first to it.second.attrs[B.PLACES] })
        assertEquals(B.LEFT to listOf("a1"), of(event(EventKind.AREA_LEFT, mapOf("area" to "Work")))?.let { it.first to it.second.attrs[B.PLACES] })
        assertNull("an edited place", of(event(EventKind.HOME_ENTERED, reason = io.github.excusemi.pulsesquared.phoneevents.PhoneFacts.PLACE_EDITED)))
        assertEquals(B.CONNECTED, of(event(EventKind.WATCH_CONNECTION_CHANGED, mapOf("connected" to true), watch = "w1"))?.first)
        assertEquals("w1", of(event(EventKind.WATCH_CONNECTION_CHANGED, mapOf("connected" to false), watch = "w1"))?.second?.watch)
        val turned = of(event(EventKind.CONDITION_CHANGED, mapOf("key" to "plugin:ha/door", "value" to "yes", "said_before" to "no")))
        assertEquals(listOf(B.ON), turned?.second?.attrs?.get(B.TO))
        assertNull("the same again", of(event(EventKind.CONDITION_CHANGED, mapOf("key" to "k", "value" to "yes", "said_before" to "yes"))))
        assertEquals(B.SLEEP_LEFT to listOf("420"), of(event(EventKind.TRIGGER_FIRED, mapOf("trigger" to "app:sleep/left_below:420")))?.let { it.first to it.second.attrs[B.MINUTES] })
    }

    @Test fun appChipFilter() {
        val f = PhoneRoutines.fire("k", 1L, "com.chat", "Chat", "Ann", "hi", Who(sender = "Ann", text = "hi there"))
        fun r(filter: AppFilter?) = Routine("r", trigger = Call(B.NOTIFICATION, mapOf(B.APPS to Arg.Refs(listOf(
            Ref(RefKinds.APP, "com.chat", "Chat", filter?.let { mapOf(PhoneRoutines.FILTER to it.encode()) }.orEmpty()))))))
        assertTrue(PhoneRoutines.accepts(r(null), f.attrs, f.values))
        assertTrue(PhoneRoutines.accepts(r(AppFilter(people = listOf("Ann"))), f.attrs, f.values))
        assertFalse(PhoneRoutines.accepts(r(AppFilter(people = listOf("Bob"))), f.attrs, f.values))
        assertFalse(PhoneRoutines.accepts(r(AppFilter(never = listOf("there"))), f.attrs, f.values))
        // A type kept on the phone: that type stays, the others go on.
        val typed = PhoneRoutines.fire("k", 1L, "com.chat", "Chat", "Ann", "hi", Who(sender = "Ann", text = "hi"), channel = "promo")
        assertFalse(PhoneRoutines.accepts(r(AppFilter(off = listOf("promo"))), typed.attrs, typed.values))
        assertTrue(PhoneRoutines.accepts(r(AppFilter(off = listOf("other"))), typed.attrs, typed.values))
    }

    @Test fun appChipKeepsOnlyItsFilter() {
        val chip = Ref(RefKinds.APP, "com.chat", "Chat")
        val f = AppFilter(people = listOf("Ann"), off = listOf("promo"), style = "urgent", limitCount = 1, limitMinutes = 5)
        val kept = PhoneRoutines.filterOf(PhoneRoutines.withFilter(chip, f))
        assertEquals(listOf("Ann"), kept.people)
        assertEquals(listOf("promo"), kept.off)
        assertEquals("the pattern is the routine's, not the chip's", AppFilter().style, kept.style)
        assertFalse(kept.limited)
        assertTrue("an empty filter is no option", PhoneRoutines.withFilter(chip, AppFilter()).opts.isEmpty())
    }

    @Test fun theHolidayOfFreeDaysHoldsTheHolidayCondition() {
        val kv = object : io.github.excusemi.pulsesquared.watch.KeyValueStore {
            val m = HashMap<String, String>()
            override fun get(key: String) = m[key]
            override fun put(key: String, value: String) { m[key] = value }
            override fun delete(key: String) { m.remove(key) }
            override fun keys(): Set<String> = m.keys.toSet()
        }
        val settings = io.github.excusemi.pulsesquared.notifications.HolidaySettings(kv)
        val today = java.time.LocalDate.of(2030, 3, 4)
        settings.set(io.github.excusemi.pulsesquared.notifications.Holiday(today.minusDays(3), today.plusDays(20)), today)
        // The wake-up alarms read the holiday of FreeDays through current(); the routines through active(): the same one.
        val free = io.github.excusemi.pulsesquared.smartalarm.FreeDays(holiday = settings.current(today))
        assertEquals(true, free.holiday?.isOn(today))
        val s = ConditionsSnapshot(LocalDateTime.of(2030, 3, 4, 10, 55))
        val extra = BuiltinConditions.Extra(holiday = settings.active(today) != null)
        assertEquals("on holiday: \"not on holiday\" blocks", true, BuiltinConditions.holds(Call(B.HOLIDAY), null, s, extra))
        settings.clear()
        assertEquals(false, BuiltinConditions.holds(Call(B.HOLIDAY), null, s, BuiltinConditions.Extra(holiday = settings.active(today) != null)))
    }

    @Test fun conditionsOnASnapshot() {
        val s = ConditionsSnapshot(LocalDateTime.of(2030, 3, 4, 22, 30), asleep = true, areas = setOf("home"), dnd = null)
        assertEquals(true, BuiltinConditions.holds(Call(B.ASLEEP), null, s))
        assertNull("unknown stays unknown", BuiltinConditions.holds(Call(B.DND), null, s))
        assertEquals(true, BuiltinConditions.holds(Call(B.AT, mapOf(B.PLACES to Arg.Refs(listOf(Ref(RefKinds.PLACE, "home", "Home"))))), null, s))
        assertEquals(true, BuiltinConditions.holds(Call(B.WINDOW, mapOf(B.FROM to Arg.Scalar("22:00"), B.TO to Arg.Scalar("07:00"))), null, s))
        assertEquals(true, BuiltinConditions.holds(Call(B.DAYS_C, mapOf(B.DAYS to Arg.Ids(listOf("mon")))), null, s))
        val now = LocalDateTime.of(2030, 3, 4, 22, 30).atZone(zone).toInstant().toEpochMilli()
        val edge = BuiltinConditions.nextEdge(Call(B.WINDOW, mapOf(B.FROM to Arg.Scalar("22:00"), B.TO to Arg.Scalar("07:00"))), now, zone)
        assertEquals(LocalDateTime.of(2030, 3, 5, 7, 0).atZone(zone).toInstant().toEpochMilli(), edge)
        assertNull(BuiltinConditions.nextEdge(Call(B.ASLEEP), now, zone))
    }

    @Test fun anIncomingCallTakesTheCallersOfItsWho() {
        fun call(who: Who) = PhoneRoutines.call("k", 1L, "com.dialer", "Phone", who.sender ?: "Unknown caller", "Incoming call", who)
        val ann = call(Who(sender = "Ann", text = "Ann\n+32400000000"))
        val unknown = call(Who.NONE)
        assertEquals("the caller for the texts", listOf("Ann", "Unknown caller"), listOf(ann, unknown).map { it.values[B.CALLER] })
        fun takes(f: AppFilter?, fire: io.github.excusemi.pulsesquared.routine.engine.Fire) =
            PhoneRoutines.acceptsCall(Routine("r", trigger = Call(B.CALL, f?.let { mapOf(B.WHO to PhoneRoutines.callers(it)!!) }.orEmpty())), fire.values)
        assertTrue("everyone", takes(null, ann) && takes(null, unknown))
        assertTrue(takes(AppFilter(people = listOf("ann")), ann))
        assertFalse(takes(AppFilter(people = listOf("Bob")), ann) || takes(AppFilter(people = listOf("Ann")), unknown))
        assertTrue("part of the number", takes(AppFilter(only = listOf("+32")), ann))
        assertFalse(takes(AppFilter(never = listOf("Ann")), ann) || takes(AppFilter(only = listOf("call")), ann))
        assertTrue("an unknown caller passes a never", takes(AppFilter(never = listOf("Ann")), unknown))
        assertEquals("nothing set is everyone", null, PhoneRoutines.callers(AppFilter(off = listOf("x"))))
    }
}
