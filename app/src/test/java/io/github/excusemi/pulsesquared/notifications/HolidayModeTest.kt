package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.backup.ExportRules
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Holiday mode: the window, its events and its export. */
class HolidayModeTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private fun d(day: Int) = LocalDate.of(2026, 11, 1).plusDays(day - 1L)

    @Test fun theEndDayIsInsideAndTheDayAfterIsOut() {
        val h = Holiday(d(24), d(30))
        assertFalse(h.isOn(d(23)))
        assertTrue(h.isOn(d(24)))
        assertTrue(h.isOn(d(30)))
        assertFalse(h.isOn(d(31)))
        assertFalse(h.isOver(d(30)))
        assertTrue(h.isOver(d(31)))
    }

    @Test fun untilTurnedOffNeverEnds() {
        val h = Holiday(d(24), null)
        assertTrue(h.isOn(d(24)))
        assertTrue(h.isOn(LocalDate.of(2031, 1, 1)))
        assertFalse(h.isOver(LocalDate.of(2031, 1, 1)))
        assertFalse(h.isOn(d(23)))
    }

    @Test fun itEndsByItselfAfterTheEndDayAndIsDropped() {
        val s = HolidaySettings(Mem())
        s.set(Holiday(d(24), d(30)), d(24))
        assertNotNull(s.active(d(30)))
        assertNull("the day after: off", s.active(d(31)))
        assertNull("and gone from the store", s.stored())
    }

    @Test fun aPastEndDayTurnsItOffAndABackwardsOneToo() {
        val s = HolidaySettings(Mem())
        s.set(Holiday(d(24), d(30)), d(24))
        s.set(Holiday(d(20), d(25)), d(27))
        assertNull(s.stored())
        s.set(Holiday(d(24), d(30)), d(24))
        s.set(Holiday(d(28), d(26)), d(24))
        assertNull(s.stored())
        // One that starts later is kept, but not on yet.
        s.set(Holiday(d(28), d(30)), d(24))
        assertNull(s.active(d(24)))
        assertEquals(Holiday(d(28), d(30)), s.current(d(24)))
        assertNotNull(s.active(d(29)))
    }

    @Test fun turningItOffAndOnAgainKeepsItsDates() {
        val s = HolidaySettings(Mem())
        assertEquals("never set: a week", Holiday(d(24), d(30)), s.again(d(24)))
        s.set(Holiday(d(20), d(40)), d(24))
        s.clear()
        assertNull(s.current(d(24)))
        assertEquals(Holiday(d(20), d(40)), s.again(d(24)))
        assertEquals("the last day still counts", Holiday(d(20), d(40)), s.again(d(40)))
        assertEquals("past: a week from today", Holiday(d(41), d(47)), s.again(d(41)))
    }

    @Test fun anOpenEndedOneIsNotBroughtBackNorOneFromBeforeTheLastChange() {
        val s = HolidaySettings(Mem())
        s.set(Holiday(d(1), null), d(1))
        s.clear()
        assertEquals(Holiday(d(24), d(30)), s.again(d(24)))
        s.set(Holiday(d(20), d(40)), d(20))
        s.clear()
        s.set(Holiday(d(20), d(24)), d(24))
        assertNull("ended by itself", s.active(d(25)))
        assertEquals("not the older dates", Holiday(d(25), d(31)), s.again(d(25)))
    }

    @Test fun theStoredTextRoundTripsAndABadOneIsNoHoliday() {
        assertEquals(Holiday(d(24), d(30)), Holiday.decode(Holiday(d(24), d(30)).encode()))
        assertEquals(Holiday(d(24), null), Holiday.decode(Holiday(d(24), null).encode()))
        assertNull(Holiday.decode("soon"))
        assertNull(Holiday.decode("2026-11-24,tomorrow"))
        assertNull(Holiday.decode(null))
    }

    @Test fun holidayWinsOverTheWeekendAndEachIsNamed() {
        val weekend = WeekendWindow()
        val sat = LocalDateTime.of(2026, 11, 28, 12, 0)
        assertEquals(WorkQuiet(false, "2026-11-27"), WorkQuiet.at(sat, weekend, null))
        assertEquals(WorkQuiet(true, "holiday:2026-11-24"), WorkQuiet.at(sat, weekend, Holiday(d(24), d(30))))
        // A weekday in the holiday is quiet too; one outside it is not.
        assertEquals(WorkQuiet(true, "holiday:2026-11-24"), WorkQuiet.at(LocalDateTime.of(2026, 11, 25, 10, 0), weekend, Holiday(d(24), d(30))))
        assertNull(WorkQuiet.at(LocalDateTime.of(2026, 12, 1, 10, 0), weekend, Holiday(d(24), d(30))))
    }

    // The forwarder: work apps are not forwarded on holiday, and the line comes once per app and holiday.
    private val own = "io.github.excusemi.pulsesquared"
    private val watch = "gshock-aaaaaaaaaa01"
    private val zone = ZoneId.of("Europe/Brussels")

    private fun ms(day: Int, h: Int) = ZonedDateTime.of(2026, 11, day, h, 0, 0, 0, zone).toInstant().toEpochMilli()

    // Events: STARTED with the last day, ENDED once, nothing again and again.
    private fun event(kind: EventKind, fields: Map<String, EventField> = emptyMap()) = Event("e", kind, Actor.phone(), 0, "", fields = fields)

    @Test fun theEventsSayStartedOnceAndEndedOnce() {
        val until = mapOf(PhoneEventKinds.UNTIL to EventField("2026-11-30"))
        assertEquals(EventKind.HOLIDAY_STARTED to until, HolidaySync.plan(Holiday(d(24), d(30)), null))
        assertEquals(EventKind.HOLIDAY_STARTED to emptyMap<String, EventField>(), HolidaySync.plan(Holiday(d(24), null), null))
        assertNull("already said", HolidaySync.plan(Holiday(d(24), d(30)), event(EventKind.HOLIDAY_STARTED, until)))
        assertEquals("the end day moved", EventKind.HOLIDAY_STARTED to until, HolidaySync.plan(Holiday(d(24), d(30)), event(EventKind.HOLIDAY_STARTED, mapOf(PhoneEventKinds.UNTIL to EventField("2026-11-28")))))
        assertEquals(EventKind.HOLIDAY_ENDED to emptyMap<String, EventField>(), HolidaySync.plan(null, event(EventKind.HOLIDAY_STARTED, until)))
        assertNull("ended already", HolidaySync.plan(null, event(EventKind.HOLIDAY_ENDED)))
        assertNull("never was", HolidaySync.plan(null, null))
    }

    @Test fun recentSaysWhenItStartsAndEnds() {
        val started = io.github.excusemi.pulsesquared.phoneevents.PhoneEventText.words(event(EventKind.HOLIDAY_STARTED, mapOf(PhoneEventKinds.UNTIL to EventField("2026-11-30"))))
        assertTrue(started, started!!.startsWith("Holiday started, until "))
        assertEquals("Holiday started", io.github.excusemi.pulsesquared.phoneevents.PhoneEventText.words(event(EventKind.HOLIDAY_STARTED)))
        assertEquals("Holiday ended", io.github.excusemi.pulsesquared.phoneevents.PhoneEventText.words(event(EventKind.HOLIDAY_ENDED)))
    }

    @Test fun theHolidayAndTheWorkFlagsAreExportedAndALinkAddressStaysASecret() {
        val all = mapOf(
            HolidaySettings.KEY to Holiday(d(24), d(30)).encode(),
            "plugin.jsruntime.calendar.work" to """["link:l1","phone:2"]""",
            "plugin.jsruntime.calendar.link.l1.secret_url" to "https://example.org/private/abc",
            "phone_notifications.work@$watch" to """{"v":"com.teams","at":1}""",
        )
        val (exported, secrets) = ExportRules.split(all)
        assertEquals(setOf(HolidaySettings.KEY, "plugin.jsruntime.calendar.work", "phone_notifications.work@$watch"), exported.keys)
        assertEquals(1, secrets.size)
    }
}
