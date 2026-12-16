package io.github.excusemi.pulsesquared.ui.today

import io.github.excusemi.pulsesquared.history.NightRow
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

/** The sleep card's state of last night: read, still on the watch, not received, or none. */
class LastNightStateTest {
    private val friday = LocalDate.of(2026, 3, 13)

    /** A night that ended on the morning of [morning]. */
    private fun night(morning: LocalDate) = NightRow(morning.toString(), totalMin = 359, fellAsleep = morning.minusDays(1).atTime(23, 30).toString(),
        wokeUp = morning.atTime(5, 29).toString())

    private fun state(n: NightRow?, now: LocalDateTime) = TodayModel.lastNightState(n, now.toLocalDate(), now)

    @Test fun unreadLastNightInTheMorningIsLastNightStillOnTheWatchNotTheOlderNight() {
        // Newest stored night is the one before last (Wed to Thu); Thu to Fri is not read yet at 08:44.
        assertEquals(LastNightState.ON_WATCH, state(night(friday.minusDays(1)), friday.atTime(8, 44)))
    }

    @Test fun readLastNightIsShownAsLastNightAllDayAndAfterBedtime() {
        val read = night(friday)
        assertEquals(LastNightState.READ, state(read, friday.atTime(8, 44)))
        assertEquals(LastNightState.READ, state(read, friday.atTime(15, 0)))
        assertEquals(LastNightState.READ, state(read, friday.atTime(23, 30)))
        // After midnight, before or during the next night: still the same last night.
        assertEquals(LastNightState.READ, state(read, friday.plusDays(1).atTime(1, 30)))
    }

    @Test fun unreadLastNightLaterInTheDayIsNotReceived() {
        assertEquals(LastNightState.NOT_RECEIVED, state(night(friday.minusDays(1)), friday.atTime(15, 0)))
        assertEquals(LastNightState.NOT_RECEIVED, state(night(friday.minusDays(1)), friday.atTime(23, 0)))
    }

    @Test fun noNightAtAll() {
        assertEquals(LastNightState.NONE, state(null, friday.atTime(8, 44)))
    }
}
