package io.github.excusemi.pulsesquared.zones

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ZoneTimeTest {
    // Zones 100, 120, 140, 160, 180.
    private val zones = HeartZones.zones(200, MaxSource.OWN, ZoneMethod.PERCENT_MAX, null)

    @Test fun eachSampleHoldsUntilTheNext() {
        val s = listOf(Triple(0, 90, false), Triple(10, 125, false), Triple(20, 145, false), Triple(30, 150, false), Triple(40, 185, false))
        val t = ZoneTimes.of(s, zones)
        assertEquals(listOf(10, 0, 10, 20, 0, 0), t.seconds)
        assertEquals(30, t.inZones)
    }

    @Test fun pausesMissingHeartRateAndLongGapsCountNothing() {
        val s = listOf(Triple(0, 125, true), Triple(10, null, false), Triple(20, 125, false), Triple(200, 125, false), Triple(205, 130, false))
        assertEquals(listOf(0, 0, 5, 0, 0, 0), ZoneTimes.of(s, zones).seconds)
        assertEquals(0, ZoneTimes.of(emptyList(), zones).total)
    }

    @Test fun liveClockCountsBetweenBeats() {
        val c = ZoneClock(zones)
        c.beat(125, 0)
        c.beat(125, 5_000)
        c.beat(165, 10_000)
        c.beat(165, 13_000)
        // A gap over a minute: nothing.
        c.beat(165, 100_000)
        assertEquals(listOf(0, 0, 10, 0, 3, 0), c.time().seconds)
    }

    @Test fun spansFillTheWidthInZoneOrder() {
        val sp = ZoneTimes.spans(ZoneTime(listOf(0, 10, 0, 30, 0, 0)), 400f)
        assertEquals(listOf(1, 3), sp.map { it.first })
        assertEquals(100f, sp[0].third, 0.01f)
        assertEquals(100f, sp[1].second, 0.01f)
        assertEquals(300f, sp[1].third, 0.01f)
        assertEquals(emptyList<Any>(), ZoneTimes.spans(ZoneTime.EMPTY, 400f))
    }

    @Test fun minutesInWords() {
        assertEquals("40 s", ZoneTimes.minutes(40))
        assertEquals("12 min", ZoneTimes.minutes(12 * 60 + 10))
        assertEquals("1 h 05", ZoneTimes.minutes(3600 + 5 * 60))
    }

    @Test fun minutesRoundOnceAcrossTheHour() {
        // Review 12-18 06-M4: the hours were not rounded with the minutes.
        assertEquals("2 h 00", ZoneTimes.minutes(7180))
        assertEquals("1 h 00", ZoneTimes.minutes(3570))
        assertEquals("59 min", ZoneTimes.minutes(3569))
        assertEquals("1 h 59", ZoneTimes.minutes(7169))
    }

    @Test fun zoneAlertLogLineIsEnglish() {
        assertEquals("Zones: 172 bpm, zone 5: above target zone 3", ZoneAlert.TOO_HIGH.logLine(172, 5, 3))
        assertEquals("Zones: 100 bpm, zone 1: below target zone 3", ZoneAlert.TOO_LOW.logLine(100, 1, 3))
    }
}

class ZoneAlertsTest {
    private val zones = HeartZones.zones(200, MaxSource.OWN, ZoneMethod.PERCENT_MAX, null)

    /** Beats every second from [from] s to [to] s at [bpm]; the alerts with their second. */
    private fun ZoneAlerts.run(from: Int, to: Int, bpm: Int): List<Pair<Int, ZoneAlert>> =
        (from..to).mapNotNull { s -> beat(bpm, s * 1000L)?.let { s to it } }

    @Test fun outForMoreThan20SecondsBuzzesOnceAMinute() {
        val a = ZoneAlerts(zones, target = 3)
        assertEquals(emptyList<Any>(), a.run(0, 30, 150))
        // Too high from 31 s: the alert after more than 20 s, then once a minute while it stays high.
        assertEquals(listOf(52 to ZoneAlert.TOO_HIGH, 112 to ZoneAlert.TOO_HIGH), a.run(31, 150, 170))
    }

    @Test fun backInTheZoneStartsTheCountAgain() {
        val a = ZoneAlerts(zones, target = 3)
        assertEquals(emptyList<Any>(), a.run(0, 15, 170))
        assertEquals(emptyList<Any>(), a.run(16, 17, 150))
        assertEquals(emptyList<Any>(), a.run(18, 38, 170))
        assertEquals(listOf(39 to ZoneAlert.TOO_HIGH), a.run(39, 39, 170))
    }

    @Test fun tooLowAndTooHighAreTold() {
        val a = ZoneAlerts(zones, target = 3)
        assertEquals(listOf(21 to ZoneAlert.TOO_LOW), a.run(0, 21, 110))
        // Straight to too high: a new count, and the minute since the last alert still holds.
        assertEquals(listOf(81 to ZoneAlert.TOO_HIGH), a.run(22, 81, 175))
    }

    @Test fun exactly20SecondsIsNotYetOut() {
        val a = ZoneAlerts(zones, target = 2)
        a.beat(170, 0)
        assertNull(a.beat(170, 20_000))
        assertEquals(ZoneAlert.TOO_HIGH, a.beat(170, 20_001))
    }
}
