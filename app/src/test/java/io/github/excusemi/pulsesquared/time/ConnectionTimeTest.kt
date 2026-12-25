package io.github.excusemi.pulsesquared.time

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The time at a connection: only when the watch or the person asks, or the phone's zone or DST offset changed. */
class ConnectionTimeTest {
    private val zone = "Europe/Brussels|3600"
    private val last = zone to 5L

    @After fun tearDown() {
        ConnectionTime.log = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }
        NightTime.reset()
        io.github.excusemi.pulsesquared.utils.NightGuard.reset()
    }

    /** The night window 22:00 to 09:00 of watch w1, the guard as in the app, now at [day] [h]:[m]. */
    private fun night(day: Int, h: Int, m: Int) {
        val g = io.github.excusemi.pulsesquared.utils.NightGuard
        g.install { null }
        g.log = {}
        g.known = { mapOf("night_start" to "22:00", "night_end" to "09:00") }
        g.date = { java.time.LocalDate.of(2026, 3, day) }
        g.clock = { java.time.LocalTime.of(h, m) }
    }

    /**
     * In the quiet night the time goes only when the watch asks or the zone/DST offset changed (the
     * person's own ask too); "no time was sent to this watch yet" waits until the night is read and goes then.
     */
    @Test fun inTheQuietNightOnlyTheWatchsAskAndAZoneChangeSendTheTime() {
        val lines = ArrayList<String>()
        ConnectionTime.log = { lines += it }
        NightTime.log = { lines += it }
        // 21:59: not yet the night, a first sync goes.
        night(28, 21, 59)
        assertTrue(ConnectionTime.decide("w1", 2, { null }, zone))
        // 22:00, the window's first minute: held, one line however often the link comes back.
        night(28, 22, 0)
        assertFalse(ConnectionTime.decide("w1", 2, { null }, zone))
        night(29, 0, 0)
        assertFalse("midnight", ConnectionTime.decide("w1", 4, { null }, zone))
        assertEquals(1, lines.count { it.startsWith("Time: not sent, quiet night: no time was sent to this watch yet, it goes once the night is read") })
        // The watch asks, and the DST change of the night (+1 h to +2 h at 02:00): they go.
        night(29, 3, 0)
        assertTrue(ConnectionTime.decide("w1", 3, { "$zone|5" }, zone))
        assertTrue(ConnectionTime.decide("w1", 2, { "$zone|5" }, "Europe/Brussels|7200"))
        assertTrue("the person's connect press", ConnectionTime.decide("w1", 1, { "$zone|5" }, zone))
        assertTrue(lines.contains("Time: allowed in the quiet night, the watch asked (its automatic time adjustment) [w1]"))
        assertTrue(lines.contains("Time: allowed in the quiet night, the phone's time zone or DST offset changed (Europe/Brussels|3600 to Europe/Brussels|7200) [w1]"))
        // Nothing to send: no line of the night.
        assertFalse(ConnectionTime.decide("w1", 2, { "$zone|5" }, zone))
        // 09:00, the window's last minute: still held.
        night(29, 9, 0)
        assertFalse(ConnectionTime.decide("w1", 2, { null }, zone))
        // The night read: the held time goes once at the quiet night's end, and a new link sends it as by day.
        night(29, 9, 2)
        io.github.excusemi.pulsesquared.utils.NightGuard.nightReadAt = {
            io.github.excusemi.pulsesquared.utils.NightGuard.NightRead(java.time.LocalDateTime.of(2026, 3, 29, 9, 1), java.time.LocalDateTime.of(2026, 3, 29, 7, 30))
        }
        assertTrue(NightTime.takeHeld("w1"))
        assertFalse("once", NightTime.takeHeld("w1"))
        assertTrue(ConnectionTime.decide("w1", 2, { null }, zone))
    }

    /** The library's 39 02 (the watch asks, kinds 13 and 14) and the automatic adjustment ask the same rule: allowed. */
    @Test fun theWatchsOwnAskIsAllowedInTheQuietNight() {
        night(29, 2, 30)
        val lines = ArrayList<String>()
        NightTime.log = { lines += it }
        assertTrue(NightTime.allows(NightTime.Cause.WATCH_ASKED, "w1", "the watch asked (39 02)"))
        assertEquals(listOf("Time: allowed in the quiet night, the watch asked (39 02) [w1]"), lines)
        // Every time path asks the rule.
        val src = java.io.File("src/main/java/io/github/excusemi/pulsesquared/ActionContainer.kt").readText()
        assertTrue(src.substringAfter("inner class SetTimeAction").substringBefore("override fun run(").contains("NightTime.allows("))
        assertTrue(java.io.File("src/main/java/io/github/excusemi/pulsesquared/ui/time/TimeViewModel.kt").readText().contains("NightTime.allows("))
        assertTrue(java.io.File("src/main/java/io/github/excusemi/pulsesquared/time/ConnectionTime.kt").readText().contains("TimeAtSetup.watchAsks ="))
    }

    @Test fun theWatchsAskAndThePersonsPressSendIt() {
        assertEquals("the watch asked (its automatic time adjustment)", connectionTimeReason(3, zone, last))
        assertEquals("the person asked (the watch's connect press)", connectionTimeReason(0, zone, last))
        assertEquals("the person asked (the watch's connect press)", connectionTimeReason(1, zone, last))
    }

    /**
     * Kinds 9 and 10 (the link right after pairing, an always-connect link) write the time like the connect press, as the
     * watch's own app does: without it the watch never sent 47 01 there and ended the link after about 45 s. Not held at night.
     */
    @Test fun theAlwaysConnectKindsWriteTheTimeLikeTheConnectPress() {
        for (k in listOf(9, 10)) {
            assertEquals("kind $k", NightTime.Cause.PERSON_ASKED, connectionTimeCause(k, zone, last)?.first)
            assertEquals("the person asked (the always-connect link, kind $k)", connectionTimeReason(k, zone, last))
        }
        night(29, 2, 30)
        val lines = ArrayList<String>()
        ConnectionTime.log = { lines += it }
        NightTime.log = { lines += it }
        assertTrue(ConnectionTime.decide("w1", 10, { null }, zone))
        assertTrue(lines.toString(), lines.contains("Time: sent at the connection, the person asked (the always-connect link, kind 10) [w1]"))
    }

    @Test fun otherConnectionsSendNoneUnlessTheZoneOrItsOffsetChanged() {
        // The action button, find phone: none.
        for (k in listOf(2, 4, null)) assertNull("kind $k", connectionTimeReason(k, zone, last))
        // Daylight saving time: the offset changed.
        assertEquals("the phone's time zone or DST offset changed (Europe/Brussels|3600 to Europe/Brussels|7200)",
            connectionTimeReason(2, "Europe/Brussels|7200", last))
        assertEquals("the phone's time zone or DST offset changed (Europe/Brussels|3600 to Asia/Tokyo|32400)",
            connectionTimeReason(4, "Asia/Tokyo|32400", last))
        // Never sent to this watch yet.
        assertEquals("no time was sent to this watch yet", connectionTimeReason(2, zone, null))
    }

    @Test fun eachDecisionIsOneLineWithItsReason() {
        val lines = ArrayList<String>()
        ConnectionTime.log = { lines += it }
        assertFalse(ConnectionTime.decide("w1", 2, { "$zone|5" }, zone))
        assertTrue(ConnectionTime.decide("w1", 3, { "$zone|5" }, zone))
        assertEquals(listOf(
            "Time: not sent at the connection, the watch did not ask [w1]",
            "Time: sent at the connection, the watch asked (its automatic time adjustment) [w1]",
        ), lines)
    }

    /** The app ended a busy link and connected again: the watch reports kind 0, but nobody pressed its connect button. */
    @Test fun theAppsOwnRelinkIsNoConnectPress() {
        assertNull(connectionTimeCause(0, zone, last, ownRelink = true))
        assertEquals(NightTime.Cause.ZONE_CHANGED, connectionTimeCause(0, "Asia/Tokyo|32400", last, ownRelink = true)?.first)
        assertEquals(NightTime.Cause.PERSON_ASKED, connectionTimeCause(0, zone, last)?.first)

        val lines = ArrayList<String>()
        ConnectionTime.log = { lines += it }
        val r = io.github.excusemi.pulsesquared.session.BusyRelink
        var now = 1_000_000L
        r.reset(); r.clock = { now }
        try {
            r.onLeft("AA:BB", "w1", "GBX-H5600", busy = true)
            now += 5_000L
            assertFalse(ConnectionTime.decide("w1", 0, { "$zone|5" }, zone))
            assertEquals(listOf("Time: not sent at the connection, the app's own relink after a busy watch [w1]"), lines)
        } finally {
            r.reset(); r.clock = System::currentTimeMillis
        }
    }

    /** A watch in a measurement or exercise screen (0x28 b8 bit 04) gets no time, as the watch's own app leaves it out. */
    @Test fun noTimeWhileTheWatchMeasures() {
        val lines = ArrayList<String>()
        ConnectionTime.log = { lines += it }
        val gate = io.github.excusemi.pulsesquared.catalog.WatchBusyGate()
        assertFalse(ConnectionTime.measuring("w1", gate))
        gate.onCondition("w1", "AA:01", byteArrayOf(0x28, 0x05, 0x20, 0, 0, 0xFA.toByte(), 0, 0, 0x04, 0))
        assertTrue(ConnectionTime.measuring("w1", gate))
        assertEquals("Time: not sent, the watch is in a measurement or exercise screen (0x28 b8 bit 04) [w1]", lines.single())
    }

    /** TIME ADJUSTMENT pressed on the watch: by itself on a set up link, not half a minute past the hour. */
    @Test fun aPressOnTheWatchIsToldFromItsOwnAdjustment() {
        assertTrue(ConnectionTime.byPerson(live = true, minute = 20))
        assertEquals(false, ConnectionTime.byPerson(live = true, minute = 0))
        assertEquals(false, ConnectionTime.byPerson(live = false, minute = 20))
    }
}
