package io.github.excusemi.pulsesquared.history

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** [NightEvening]: a night is named by its evening, the date 12 h before falling asleep. */
class NightEveningTest {
    private val sat = LocalDate.of(2026, 11, 28)

    @Test fun aNightIsTheEveningItBelongsTo() {
        // Nights 02:47 to 07:59 on Saturday and 04:31 to 10:02 on Thursday morning.
        assertEquals(sat.minusDays(1), NightEvening.of(NightRow("2026-11-28", fellAsleep = "2026-11-28T02:47:00", wokeUp = "2026-11-28T07:59:00")))
        assertEquals(LocalDate.of(2026, 11, 25), NightEvening.of(NightRow("2026-11-26", fellAsleep = "2026-11-26T04:31:00")))
        assertEquals(sat.minusDays(1), NightEvening.of(NightRow("2026-11-28", fellAsleep = "2026-11-27T23:10:00")))
        assertEquals("no time asleep: the evening before its morning", sat.minusDays(1), NightEvening.of(NightRow("2026-11-28")))
        assertEquals("a nap after noon: that day", sat, NightEvening.of(NightRow("2026-11-28", fellAsleep = "2026-11-28T14:00:00")))
    }

    @Test fun theAxisEndsYesterdayUntilANightBeganToday() {
        val night = NightRow("2026-11-28", fellAsleep = "2026-11-28T02:47:00", totalMin = 240)
        assertEquals(sat.minusDays(1), NightEvening.last(listOf(night), sat))
        assertEquals(sat, NightEvening.last(listOf(night, NightRow("2026-11-29", fellAsleep = "2026-11-28T22:30:00")), sat))
    }

    @Test fun twoNightsOnOneEveningKeepTheLonger() {
        val a = NightRow("2026-11-27", fellAsleep = "2026-11-27T13:00:00", totalMin = 60)
        val b = NightRow("2026-11-28", fellAsleep = "2026-11-27T23:00:00", totalMin = 400)
        assertEquals(mapOf(sat.minusDays(1) to b), NightEvening.byEvening(listOf(a, b)))
    }
    @Test fun noNightSinceWhenTheNewestNightEndedBeforeToday() {
        // The newest stored night is the one of Wed 25 Nov (morning Thu 26), today is Sun 29 Nov.
        val wed = NightRow("2026-11-26", fellAsleep = "2026-11-26T04:31:00", wokeUp = "2026-11-26T08:15:00", totalMin = 251)
        val older = NightRow("2026-11-25", fellAsleep = "2026-11-24T23:30:00", totalMin = 400)
        val sun = LocalDate.of(2026, 11, 29)
        assertEquals(LocalDate.of(2026, 11, 25), NightEvening.noNightSince(listOf(older, wed), sun))
        assertEquals("one day late is late too", LocalDate.of(2026, 11, 25), NightEvening.noNightSince(listOf(wed), LocalDate.of(2026, 11, 27)))
    }

    @Test fun noMessageWhenLastNightIsInOrNothingIsStored() {
        val sun = LocalDate.of(2026, 11, 29)
        val last = NightRow("2026-11-29", fellAsleep = "2026-11-28T23:10:00", wokeUp = "2026-11-29T07:05:00")
        assertEquals(null, NightEvening.noNightSince(listOf(NightRow("2026-11-26", fellAsleep = "2026-11-26T04:31:00"), last), sun))
        assertEquals("after midnight, before the alarm", null, NightEvening.noNightSince(listOf(NightRow("2026-11-29", fellAsleep = "2026-11-29T02:47:00")), sun))
        assertEquals(null, NightEvening.noNightSince(emptyList(), sun))
    }

    @Test fun theNewestNightIsTheLatestEveningNotTheLatestRowOnly() {
        // A night without times sorts on the evening before its date, among the timed ones.
        val a = NightRow("2026-11-28", fellAsleep = "2026-11-27T23:00:00")
        val b = NightRow("2026-11-27")
        assertEquals(listOf(a, b), NightEvening.newestFirst(listOf(b, a)))
    }
}
