package io.github.excusemi.pulsesquared.watchkept

import io.github.excusemi.pulsesquared.sync.SyncVisits
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What is kept of a watch's values: when they were read, and the store that keeps them per watch. */
class ClassicModelTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    private val zone = ZoneId.of("Europe/Brussels")
    // Tuesday 1 December 2026, 14:20.
    private val now = ZonedDateTime.of(2026, 12, 1, 14, 20, 0, 0, zone)

    @After fun clear() {
        SyncVisits.kept = null
        SyncVisits.resetForTest()
    }

    @Test fun readAtSaysTheTimeTodayAndTheDayBefore() {
        val ms = now.toInstant().toEpochMilli()
        assertEquals("06:31", ReadAt.text(now.withHour(6).withMinute(31).toInstant().toEpochMilli(), ms, zone, Locale.UK, true))
        assertEquals("Mon 18:31", ReadAt.text(now.minusDays(1).withHour(18).withMinute(31).toInstant().toEpochMilli(), ms, zone, Locale.UK, true))
        assertEquals("3 Nov", ReadAt.text(now.withMonth(11).withDayOfMonth(3).toInstant().toEpochMilli(), ms, zone, Locale.UK, true))
    }

    @Test fun theKeptValuesOfAWatchSurviveAndKeepTheirTime() {
        val kv = Mem()
        var t = 1_000L
        val store = WatchKeptStore(kv) { t }
        store.alarms("aa:bb:cc:dd:ee:03", listOf(KeptAlarm(7, 0, true, "Run")))
        t = 2_000L
        store.cities("AA:BB:CC:DD:EE:03", listOf("TOKYO", "LONDON"))
        store.reminders("AA:BB:CC:DD:EE:03", listOf(KeptReminder("Bins", "2026-11-02", repeat = "weekly", days = listOf("THURSDAY"))))
        store.timer("AA:BB:CC:DD:EE:03", 300)
        val k = WatchKeptStore(kv).load("AA:BB:CC:DD:EE:03")!!
        assertEquals(listOf(KeptAlarm(7, 0, true, "Run")), k.alarms)
        assertEquals(1_000L, k.alarmsAt)
        assertEquals(listOf("TOKYO", "LONDON"), k.cities)
        assertEquals(2_000L, k.citiesAt)
        assertEquals("Bins", k.reminders?.single()?.title)
        assertEquals(listOf(java.time.DayOfWeek.THURSDAY), k.reminders?.single()?.weekdays)
        assertEquals(300, k.timer)
        assertNull(WatchKeptStore(kv).load("AA:BB:CC:DD:EE:04"))
    }

    @Test fun aReminderOfTheLibraryIsKeptByItsFields() {
        val e = org.avmedia.gshockapi.model.Event("Bins", org.avmedia.gshockapi.model.EventDate(2026, java.time.Month.NOVEMBER, 2), null,
            org.avmedia.gshockapi.model.RepeatPeriod.WEEKLY, listOf(java.time.DayOfWeek.THURSDAY), true, false)
        assertEquals(KeptReminder("Bins", "2026-11-02", "2026-11-02", "weekly", listOf("THURSDAY"), true), KeptReminder.of(e))
    }

    @Test fun theLastSyncOutlivesTheProcess() {
        val kv = Mem()
        SyncVisits.kept = KeptSyncs(kv)
        SyncVisits.recordSync("aa:bb:cc:dd:ee:03", 5_000L)
        SyncVisits.resetForTest()
        assertEquals(5_000L, SyncVisits.lastVisit("AA:BB:CC:DD:EE:03"))
        // A short connection outside a visit does not hold the next visit back.
        assertEquals(true, SyncVisits.due("AA:BB:CC:DD:EE:03", 6_000L))
        SyncVisits.kept = null
        assertNull(SyncVisits.lastVisit("AA:BB:CC:DD:EE:03"))
    }
}
