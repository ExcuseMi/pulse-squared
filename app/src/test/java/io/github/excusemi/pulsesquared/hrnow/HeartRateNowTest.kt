package io.github.excusemi.pulsesquared.hrnow

import java.time.LocalDateTime
import java.time.ZoneId
import org.avmedia.gshockapi.model.HeartRateSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeartRateNowTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun ms(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
    private val t = LocalDateTime.of(2026, 11, 28, 10, 40)
    private val min = 60_000L

    @Test fun aSlotStandsForItsEndOrTheReadTimeWhenStillOpen() {
        val slots = listOf(HeartRateSlot(t.plusMinutes(2), 92), HeartRateSlot(t, 70))
        assertEquals(HrSample(70, ms(t.plusMinutes(2))), HeartRateNow.latest(slots.drop(1), t.plusMinutes(3), zone))
        assertEquals(HrSample(92, ms(t.plusMinutes(3))), HeartRateNow.latest(slots, t.plusMinutes(3), zone))
        assertEquals(HrSample(92, ms(t.plusMinutes(4))), HeartRateNow.latest(slots, null, zone))
        assertNull(HeartRateNow.latest(emptyList(), t, zone))
    }

    /** 29 Nov: a read at 00:40:33 with header 00:40 put the 00:38 slot (83) and the open 00:40 slot (90) at one x. */
    @Test fun theOpenSlotNeverSharesItsTimeWithTheSlotBefore() {
        val read = LocalDateTime.of(2026, 11, 29, 0, 40)
        val slots = listOf(HeartRateSlot(read.minusMinutes(2), 83), HeartRateSlot(read, 90))
        // The open slot a minute after its start; the closed slot before it keeps its end.
        assertEquals(HrSample(90, ms(read) + min), HeartRateNow.latest(slots, read, zone))
        assertEquals(HrSample(83, ms(read)), HeartRateNow.latest(slots.take(1), read, zone))
    }
}
