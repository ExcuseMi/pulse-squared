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
    }

    @Test fun theWatchsAskAndThePersonsPressSendIt() {
        assertEquals("the watch asked (its automatic time adjustment)", connectionTimeReason(3, zone, last))
        assertEquals("the person asked (the watch's connect press)", connectionTimeReason(0, zone, last))
        assertEquals("the person asked (the watch's connect press)", connectionTimeReason(1, zone, last))
    }

    @Test fun otherConnectionsSendNoneUnlessTheZoneOrItsOffsetChanged() {
        // The action button, find phone, the always-connected links: none.
        for (k in listOf(2, 4, 9, 10, null)) assertNull("kind $k", connectionTimeReason(k, zone, last))
        // Daylight saving time: the offset changed.
        assertEquals("the phone's time zone or DST offset changed (Europe/Brussels|3600 to Europe/Brussels|7200)",
            connectionTimeReason(9, "Europe/Brussels|7200", last))
        assertEquals("the phone's time zone or DST offset changed (Europe/Brussels|3600 to Asia/Tokyo|32400)",
            connectionTimeReason(10, "Asia/Tokyo|32400", last))
        // Never sent to this watch yet.
        assertEquals("no time was sent to this watch yet", connectionTimeReason(9, zone, null))
    }

    @Test fun eachDecisionIsOneLineWithItsReason() {
        val lines = ArrayList<String>()
        ConnectionTime.log = { lines += it }
        assertFalse(ConnectionTime.decide("w1", 9, { "$zone|5" }, zone))
        assertTrue(ConnectionTime.decide("w1", 3, { "$zone|5" }, zone))
        assertEquals(listOf(
            "Time: not sent at the connection, the watch did not ask [w1]",
            "Time: sent at the connection, the watch asked (its automatic time adjustment) [w1]",
        ), lines)
    }
}
