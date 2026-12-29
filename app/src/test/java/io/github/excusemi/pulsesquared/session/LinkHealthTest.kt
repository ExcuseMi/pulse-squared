package io.github.excusemi.pulsesquared.session

import io.github.excusemi.pulsesquared.session.LinkHealth.Status
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** The link health the Watch tab and the Watches page show: the status line and today's outages. */
class LinkHealthTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(h: Int, m: Int, day: Int = 28) = ZonedDateTime.of(2026, 11, day, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private val min = 60_000L

    @Test
    fun theStatusIsConnectedReconnectingForAKeptWatchElseNotConnected() {
        val open = listOf(Outage(at(2, 59)))
        assertEquals(Status.Connected, LinkHealth.status(true, open, kept = true, bluetoothOn = true))
        assertEquals(Status.Reconnecting(at(2, 59)), LinkHealth.status(false, open, kept = true, bluetoothOn = true))
        assertEquals("Bluetooth off: nothing to reconnect", Status.NotConnected(at(2, 59)), LinkHealth.status(false, open, kept = true, bluetoothOn = false))
        assertEquals("a watch that is not kept", Status.NotConnected(at(2, 59)), LinkHealth.status(false, open, kept = false, bluetoothOn = true))
        assertEquals("let go on purpose", Status.NotConnected(at(2, 59)),
            LinkHealth.status(false, listOf(Outage(at(2, 59), intended = true)), kept = true, bluetoothOn = true))
        assertEquals("no drop seen: no time", Status.Reconnecting(null), LinkHealth.status(false, listOf(Outage(at(1, 0), at(1, 5))), kept = true, bluetoothOn = null))
    }

    /** 28 Nov: the 15-min drops that are back in seconds, and the outage from 02:59 to 09:36. */
    @Test
    fun aShortDropIsNotReallyDown() {
        val now = at(3, 30)
        assertEquals(false, LinkHealth.reallyDown(Status.Connected, now))
        assertEquals("a second or two of the family's drops", false, LinkHealth.reallyDown(Status.Reconnecting(now - 5_000), now))
        assertEquals("since when is not known", false, LinkHealth.reallyDown(Status.Reconnecting(null), now))
        assertEquals("a kept watch away for half an hour", true, LinkHealth.reallyDown(Status.Reconnecting(at(3, 0)), now))
        assertEquals(true, LinkHealth.reallyDown(Status.NotConnected(null), now))
    }

    @Test
    fun todayCountsOutagesOfTwoMinutesOrMoreAndTheLongest() {
        val outages = listOf(
            Outage(at(23, 0, day = 27), at(23, 30, day = 27)),
            Outage(at(0, 10), at(0, 10) + 2_000),
            Outage(at(2, 59), at(9, 36)),
            Outage(at(13, 50), at(15, 51)),
            Outage(at(16, 13), at(16, 13) + 3_000),
            Outage(at(17, 0), at(17, 30), intended = true),
        )
        assertEquals(LinkHealth.Day(2, at(9, 36) - at(2, 59)), LinkHealth.day(outages, at(18, 0), zone))
        assertEquals(LinkHealth.Day(0, 0), LinkHealth.day(outages.take(2), at(18, 0), zone))
    }

    @Test
    fun anOutageStillRunningCountsUpToNowAndOneFromYesterdayEvening() {
        val outages = listOf(Outage(at(22, 0, day = 27)))
        assertEquals(LinkHealth.Day(1, at(7, 0) - at(22, 0, day = 27)), LinkHealth.day(outages, at(7, 0), zone))
    }

    @Test
    fun aDropOpensAnOutageAndTheLinkUpClosesItOldOnesGo() {
        var o = LinkHealth.dropped(emptyList(), at(2, 59), intended = false)
        assertEquals(listOf(Outage(at(2, 59))), o)
        assertEquals("a second drop while down keeps the first start", o, LinkHealth.dropped(o, at(3, 5), intended = false))
        o = LinkHealth.up(o, at(9, 36))
        assertEquals(listOf(Outage(at(2, 59), at(9, 36))), o)
        assertEquals("up while up: nothing", o, LinkHealth.up(o, at(9, 40)))
        val later = LinkHealth.dropped(o, at(9, 36) + LinkHealth.KEEP_MS + min, intended = true)
        assertEquals(listOf(Outage(at(9, 36) + LinkHealth.KEEP_MS + min, intended = true)), later)
    }

    @Test
    fun theStoredTextReadsBack() {
        val o = listOf(Outage(1, 2), Outage(3, null, intended = true))
        assertEquals(o, LinkHealth.decode(LinkHealth.encode(o)))
        assertEquals(emptyList<Outage>(), LinkHealth.decode(null))
        assertEquals(emptyList<Outage>(), LinkHealth.decode("x;"))
    }

    @Test
    fun theSinceTimeIsTheClockTodayWithTheDayBefore() {
        val today = LocalDate.of(2026, 11, 28)
        assertEquals("02:59", LinkHealth.sinceText(at(2, 59), today, zone, Locale.UK, true))
        assertEquals("Fri 22:10", LinkHealth.sinceText(at(22, 10, day = 27), today, zone, Locale.UK, true))
        assertEquals("12 Nov 22:10", LinkHealth.sinceText(at(22, 10, day = 12), today, zone, Locale.UK, true))
    }

    @Test
    fun hoursAndMinutesForTheTexts() {
        assertEquals(5L to 0L, LinkHealth.hoursMinutes(5 * 60 * min + 20_000))
        assertEquals(6L to 37L, LinkHealth.hoursMinutes(at(9, 36) - at(2, 59)))
        assertEquals(0L to 25L, LinkHealth.hoursMinutes(25 * min))
    }
}
