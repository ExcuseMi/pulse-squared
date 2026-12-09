package io.github.excusemi.pulsesquared.tide

import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.abs
import org.avmedia.gshockapi.io.TideSettingCodec
import org.avmedia.gshockapi.io.TideStations
import org.avmedia.gshockapi.io.TideUserPointCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixed ports: the high tide of an own point slot, which slot gets which port, the kept mode and picks, the daily refresh. */
class FixedPortsTest {
    private val oostende = TideStations.ALL.first { it.name == "Oostende" }
    private val others = TideStations.ALL.filter { it.name != "Oostende" }.take(3)
    private val brussels = ZoneId.of("Europe/Brussels")

    @Test fun theHighTideMinuteFollowsTheRules() {
        assertEquals(125, FixedPorts.highTideMinute(125, summer = false))
        // Summer time: an hour earlier.
        assertEquals(65, FixedPorts.highTideMinute(125, summer = true))
        // An hour earlier leaves the day: 12 h 25 min later.
        assertEquals(-30 + 745, FixedPorts.highTideMinute(30, summer = true))
        // The nearest high was before midnight: the next one of the cycle.
        assertEquals(-40 + 745, FixedPorts.highTideMinute(-40, summer = false))
        assertEquals(-260 + 745, FixedPorts.highTideMinute(-200, summer = true))
    }

    @Test fun oostendeInWinterIsTheHighNearestMidnightInStandardTime() {
        // Published for 29 Nov 2026 (CET): high 04:25.
        val p = FixedPorts.userPoint(oostende, LocalDate.of(2026, 11, 29), brussels)!!
        val minutes = p.hour * 60 + p.minute
        assertTrue("high at $minutes min", abs(minutes - (4 * 60 + 25)) <= 25)
        assertFalse(p.summerTime)
        assertEquals(1f, p.utcOffsetHours)
        assertEquals(51.23, p.latitude, 0.01)
        assertEquals(2.92, p.longitude, 0.02)
    }

    @Test fun inSummerTimeThePointIsTheHighInStandardTimeWithTheFlag() {
        val cet = ZoneOffset.ofHours(1)
        var wrapped = 0
        for (day in 1..31) {
            val date = LocalDate.of(2026, 7, day)
            val p = FixedPorts.userPoint(oostende, date, brussels)!!
            assertTrue(p.summerTime)
            val start = date.atStartOfDay(brussels).toEpochSecond()
            val high = TideCurve.extremes(TideHarmonics.levels(oostende, start - 9 * 3600, start + 9 * 3600)).filter { it.high }.minBy { abs(it.atSec - start) }
            val std = java.time.Instant.ofEpochSecond(high.atSec).atZone(cet)
            val stdMinutes = std.hour * 60 + std.minute
            val got = p.hour * 60 + p.minute
            if (std.toLocalDate() == date) {
                // On the day itself: the standard time clock of that high.
                assertEquals("2026-07-$day", stdMinutes, got)
            } else {
                // Before 01:00 summer time (or before midnight): 12 h 25 min later, inside the day.
                wrapped++
                assertEquals("2026-07-$day", Math.floorDiv(high.atSec - start, 60L) - 60 + 745, got.toLong())
            }
        }
        // The month has days with the high before 01:00 summer time: the 12 h 25 min rule ran.
        assertTrue(wrapped > 0)
    }

    @Test fun aDstChangeDayUsesTheNewSummerTime() {
        // 29 Mar 2026: summer time from 02:00. At noon it is on.
        assertTrue(FixedPorts.summer(brussels, LocalDate.of(2026, 3, 29)))
        assertFalse(FixedPorts.summer(brussels, LocalDate.of(2026, 3, 28)))
        assertFalse(FixedPorts.summer(brussels, LocalDate.of(2026, 10, 25)))
    }

    @Test fun thePortZoneIsThePhonesOnlyWithTheSameStandardOffset() {
        val at = java.time.Instant.parse("2026-07-01T12:00:00Z")
        assertEquals(brussels, FixedPorts.portZone(oostende, brussels, at))
        assertEquals(ZoneOffset.ofHours(1), FixedPorts.portZone(oostende, ZoneId.of("America/New_York"), at))
        val p = FixedPorts.userPoint(oostende, LocalDate.of(2026, 7, 1), ZoneOffset.ofHours(1))!!
        assertFalse(p.summerTime)
    }

    @Test fun port1GoesToTheAppSlotAndTheOthersToTheOwnPoints() {
        val now = ZonedDateTime.of(2026, 11, 29, 9, 0, 0, 0, brussels).toInstant()
        val plan = FixedPorts.plan(listOf(oostende, null, others[0], others[1]), brussels, now)
        assertEquals(3, plan.size)
        assertEquals(SlotWrite.AppPort(oostende), plan[0])
        val u = plan.drop(1).map { it as SlotWrite.UserPoint }
        assertEquals(listOf(2, 3), u.map { it.n })
        assertEquals(listOf(others[0], others[1]), u.map { it.station })
        assertEquals(listOf(TideSettingCodec.SOURCE_APP_PORT, 1, 2, 3), (1..4).map(FixedPorts::source))
        assertEquals(listOf(null, 2, 3, 4, 1), listOf(0, 1, 2, 3, 4).map(FixedPorts::slotOf))
    }

    @Test fun pointsThePersonSetAreForeignTheAppsAndTheFactoryOnesAreNot() {
        val mine = TideUserPointCodec.Point(4, 20, 51.23, 2.93, 1f, false)
        val apps = TideUserPointCodec.Point(7, 10, 52.0, 4.0, 1f, false)
        val written = mapOf(2 to WrittenPoint("h", "2026-11-29", false, 7, 10, 52.0, 4.0))
        assertEquals(listOf(1), FixedPorts.foreign(listOf(mine, apps, TideUserPointCodec.FACTORY), written))
        assertEquals(emptyList<Int>(), FixedPorts.foreign(listOf(null, apps, null), written))
    }

    @Test fun theModePicksAndWritesAreKeptPerWatch() {
        val kv = MemStore()
        val store = FixedPortsStore(WatchStore(kv))
        assertEquals(TideMode.AUTOMATIC, store.mode("w1"))
        store.setMode("w1", TideMode.FIXED)
        store.setPicks("w1", listOf(FixedPorts.key(oostende), null, FixedPorts.key(others[0])))
        store.setActive("w1", 3)
        store.setWritten("w1", 2, WrittenPoint("abc", "2026-11-29", true, 5, 6, 51.0, 3.0))
        val again = FixedPortsStore(WatchStore(kv))
        assertEquals(TideMode.FIXED, again.mode("w1"))
        assertEquals(TideMode.AUTOMATIC, again.mode("w2"))
        assertEquals(listOf(FixedPorts.key(oostende), null, FixedPorts.key(others[0]), null), again.picks("w1"))
        assertEquals(oostende, FixedPorts.find(again.picks("w1")[0], TideStations.ALL))
        assertEquals(3, again.active("w1"))
        assertEquals(5, again.written("w1")[2]!!.hour)
        // Switching back keeps the picks.
        again.setMode("w1", TideMode.AUTOMATIC)
        assertEquals(FixedPorts.key(oostende), again.picks("w1")[0])
    }

    @Test fun theRefreshIsDueOncePerPortDayAndAfterASummerTimeChange() {
        val picks = listOf(oostende, oostende, null, null)
        val hash = TidePorts.hash(oostende)
        fun at(m: Int, d: Int, h: Int, min: Int) = ZonedDateTime.of(2026, m, d, h, min, 0, 0, brussels).toInstant()
        fun written(date: String, summer: Boolean) = mapOf(1 to WrittenPoint(hash, date, summer, 3, 0, 51.23, 2.92))
        // Nothing written yet; only in fixed mode.
        assertTrue(FixedPorts.refreshDue(TideMode.FIXED, picks, emptyMap(), brussels, at(11, 29, 9, 0)))
        assertFalse(FixedPorts.refreshDue(TideMode.AUTOMATIC, picks, emptyMap(), brussels, at(11, 29, 9, 0)))
        // Written today: not again until the port's next day.
        assertFalse(FixedPorts.refreshDue(TideMode.FIXED, picks, written("2026-11-29", false), brussels, at(11, 29, 23, 59)))
        assertTrue(FixedPorts.refreshDue(TideMode.FIXED, picks, written("2026-11-29", false), brussels, at(11, 30, 0, 1)))
        // Written with the old summer time for the same day (the change happened since): again.
        assertTrue(FixedPorts.refreshDue(TideMode.FIXED, picks, written("2026-03-29", false), brussels, at(3, 29, 9, 0)))
        // Another station in the slot: again.
        assertTrue(FixedPorts.refreshDue(TideMode.FIXED, listOf(null, others[0], null, null), written("2026-11-29", false), brussels, at(11, 29, 9, 0)))
        // Only port 1 (the exact record): nothing to refresh.
        assertFalse(FixedPorts.refreshDue(TideMode.FIXED, listOf(oostende, null, null, null), emptyMap(), brussels, at(11, 29, 9, 0)))
    }

    @Test fun theSearchFindsByNameNearestFirst() {
        val here = Place("", 51.2, 2.9)
        assertEquals(TidePorts.pickList(here, TideStations.ALL, emptyList()), FixedPorts.search("  ", here, TideStations.ALL, emptyList()))
        assertEquals("Oostende", FixedPorts.search("oost", here, TideStations.ALL, emptyList()).first().name)
        val own = oostende.copy(name = "My pier")
        assertEquals("My pier", FixedPorts.search("pier", null, TideStations.ALL, listOf(own)).single().name)
        assertNull(FixedPorts.find("nope|0.0|0.0", TideStations.ALL))
    }
}
