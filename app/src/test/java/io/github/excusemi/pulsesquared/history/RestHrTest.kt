package io.github.excusemi.pulsesquared.history

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The watch's day resting heart rate: a value set by hand on the watch is not one, nor a day far from the days around it. */
class RestHrTest {
    private val start = LocalDate.of(2026, 11, 2)
    private fun days(vararg rest: Int?) = rest.mapIndexed { i, r -> DayRow(start.plusDays(i.toLong()).toString(), steps = 6000, hrRest = r) }

    @Test fun aTwoDayDipIsLeftOut() {
        val d = days(78, 77, 79, 78, 40, 40, 78, 77)
        assertEquals(listOf(78, 77, 79, 78, null, null, 78, 77), RestHr.cleaned(d).map { it.hrRest })
        assertEquals(setOf("2026-11-06", "2026-11-07"), d.map { it.date }.toSet() - RestHr.valid(d).keys)
        // Only the resting heart rate goes; the rest of the day stays.
        assertEquals(6000, RestHr.cleaned(d)[4].steps)
    }

    @Test fun normalDaysAfterAHighWeekAreKept() {
        // Two weeks of 60, a week of 80 (ill), then 60 again: the days after are not low against the weeks before.
        val d = days(*(List(14) { 60 } + List(7) { 80 } + List(5) { 60 }).toTypedArray())
        assertEquals(d, RestHr.cleaned(d))
    }

    @Test fun aLongerTypedRunIsStillLeftOut() {
        // Ten typed days among three weeks of measured ones: the earlier days stay the measure.
        val d = days(*(List(21) { 62 } + List(10) { 40 } + List(3) { 62 }).toTypedArray())
        assertEquals(List(21) { 62 } + List<Int?>(10) { null } + List(3) { 62 }, RestHr.cleaned(d).map { it.hrRest })
    }

    @Test fun aTypedRunOverTwoWeeksIsLeftOut() {
        // Twenty typed days: the median of the days before is made of the kept days only, so it stays 62.
        val d = days(*(List(10) { 62 } + List(20) { 40 } + List(3) { 61 }).toTypedArray())
        assertEquals(List(10) { 62 } + List<Int?>(20) { null } + List(3) { 61 }, RestHr.cleaned(d).map { it.hrRest })
    }

    @Test fun aTypedRunIsKeptFromItsTwentySixthDay() {
        // After daily values: left out while four kept days are in the 28 before it.
        val d = days(*(List(28) { 62 } + List(27) { 40 }).toTypedArray())
        assertEquals(List(28) { 62 } + List<Int?>(25) { null } + List(2) { 40 }, RestHr.cleaned(d).map { it.hrRest })
    }

    @Test fun onlyTheDaysBeforeCount() {
        // A day long before (over 28 days) is no part of the days before.
        val far = DayRow(start.minusDays(40).toString(), hrRest = 90)
        val d = listOf(far, far.copy(date = start.minusDays(39).toString()), far.copy(date = start.minusDays(38).toString()), far.copy(date = start.minusDays(37).toString())) + days(60)
        assertEquals(60, RestHr.valid(d)[start.toString()])
    }

    @Test fun aRealRiseIsKeptAndStillTellsOfIt() {
        // Usual 58 to 62 for two weeks, then two days 18 and 20 above (ill): kept, a rise is never left out.
        val usual = (0 until 14).map { listOf(58, 60, 62)[it % 3] }
        val d = days(*(usual + listOf(78, 80)).toTypedArray())
        assertEquals(d, RestHr.cleaned(d))
        // The health check still tells of today's high resting heart rate.
        val today = start.plusDays(15)
        val now = today.atTime(15, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
        val health = RestHr.cleaned(d).map { io.github.excusemi.pulsesquared.providers.builtin.health.DayHealth(LocalDate.parse(it.date), it.steps, it.hrRest) }
        val r = io.github.excusemi.pulsesquared.providers.builtin.health.HealthSignals.check(
            io.github.excusemi.pulsesquared.providers.builtin.health.HealthSnapshot("w", now, java.time.ZoneOffset.UTC, days = health),
            io.github.excusemi.pulsesquared.providers.builtin.health.HealthState(),
        )
        assertTrue(r.signals.any { it is io.github.excusemi.pulsesquared.providers.builtin.health.HealthSignal.RhrHigh && it.bpm == 80 })
    }

    @Test fun aSlowDriftIsKept() {
        // 60 down to 55 over two weeks.
        val d = days(60, 60, 59, 59, 59, 58, 58, 58, 57, 57, 57, 56, 56, 55)
        assertEquals(d, RestHr.cleaned(d))
    }

    @Test fun fewerThanFourEarlierValuesKeepTheValue() {
        assertEquals(listOf(78, 77, 79, 40), RestHr.cleaned(days(78, 77, 79, 40)).map { it.hrRest })
        assertEquals(listOf(78, 40, null, 79), RestHr.cleaned(days(78, 40, null, 79)).map { it.hrRest })
        assertEquals(emptyMap<String, Int>(), RestHr.valid(emptyList()))
    }

    @Test fun aValueSetByHandOrNotYetKnownIsNoDayValue() {
        assertNull(RestHr.watchValue(40, RestHr.Source(byHand = true, typed = 40)))
        assertNull(RestHr.watchValue(58, RestHr.Source.UNKNOWN))
        assertEquals(58, RestHr.watchValue(58, RestHr.Source.MEASURED))
        assertNull(RestHr.watchValue(0, RestHr.Source.MEASURED))
    }

    private val backDay = LocalDate.of(2026, 11, 20)
    private fun read(today: Int?, vararg closed: Pair<Int, Int?>) =
        listOf<Pair<LocalDate?, Int?>>(backDay.plusDays(2) to today) + closed.map { (ago, v) -> backDay.plusDays(2).minusDays(ago.toLong()) to v }

    @Test fun backToMeasuredTheTypedNumberWaitsForAnother() {
        var s = RestHr.profileRead(RestHr.Source.UNKNOWN, byHand = true, rest = 40, today = backDay.minusDays(5))
        assertEquals(RestHr.Source(true, 40), s)
        s = RestHr.profileRead(s, byHand = false, rest = 40, today = backDay)
        assertEquals(RestHr.Source(false, 40, "2026-11-20"), s)
        // Read again while measured: the day of the switch stays.
        assertEquals(s, RestHr.profileRead(s, byHand = false, rest = 40, today = backDay.plusDays(1)))
        // The watch still sends the typed 40: not kept, and the typed number stays known.
        assertNull(RestHr.watchValue(40, s))
        s = RestHr.afterRead(s, read(40, 1 to null))
        assertEquals(40, s.typed)
        // Its own 61: kept, and the typed number is forgotten.
        assertEquals(61, RestHr.watchValue(61, s))
        s = RestHr.afterRead(s, read(61, 1 to 40))
        assertEquals(RestHr.Source.MEASURED, s)
        assertEquals(40, RestHr.watchValue(40, s))
    }

    @Test fun oldClosedDaysBeforeTheTypedNumberDoNotEndIt() {
        val s = RestHr.Source(false, 40, backDay.toString())
        // 62 and 63 are closed days from before the number was typed (and the day of the switch): the typed 40 stays.
        assertEquals(s, RestHr.afterRead(s, read(40, 1 to 40, 2 to 62, 6 to 63)))
        assertEquals(s, RestHr.afterRead(s, read(null, 2 to 62)))
        // A closed day after the switch with another value ends it.
        assertEquals(RestHr.Source.MEASURED, RestHr.afterRead(s, read(40, 1 to 59, 6 to 63)))
        // Without the day of the switch only today's value counts.
        val noDay = RestHr.Source(false, 40)
        assertEquals(noDay, RestHr.afterRead(noDay, read(40, 1 to 59)))
        assertEquals(RestHr.Source.MEASURED, RestHr.afterRead(noDay, read(58, 1 to 40)))
    }

    @Test fun theFlagAndNumberComeFromTheProfileFrame() {
        // 0x4F: background, bedtime, wake-up, flags (2: resting heart rate by the user), highest, resting, VO2max.
        fun frame(flags: Int) = byteArrayOf(0x4F, 3, 23, 15, 6, 45, flags.toByte(), 190.toByte(), 40, 45)
        assertEquals(true to 40, RestHr.profileOf(frame(2)))
        assertFalse(RestHr.profileOf(frame(1))!!.first)
        assertNull(RestHr.profileOf(byteArrayOf(0x41, 0, 0)))
    }
}
