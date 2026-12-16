package io.github.excusemi.pulsesquared.ui.health

import io.github.excusemi.pulsesquared.history.HistoryMapper
import io.github.excusemi.pulsesquared.history.HistoryStore
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import org.avmedia.gshockapi.model.H5600HealthData
import org.avmedia.gshockapi.model.HeartRateSlot
import org.avmedia.gshockapi.model.StepCounterData
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * The history gets each read as it came from the watch, not laid over the stored day: before, it got the merged day,
 * so the hours' steps could not be added and "N of M samples of this read" counted every sample of the day (209 of 555
 * at 18:40, 219 of 611 at 21:43, for reads of about 8 samples), on every read.
 */
class H5600SessionFreshReadTest {
    private val key = "gshock-aa0000000001"
    private val at = LocalDateTime.of(2026, 12, 7, 18, 40)

    @After fun tearDown() {
        H5600Session.onStored = null
        H5600Session.dayMerger = { it }
        H5600Session.dayMergerOf = null
        H5600Session.clear()
    }

    private fun slot(minutesBefore: Long, reliability: Int) = HeartRateSlot(at.minusMinutes(minutesBefore), 70, reliability)

    private fun read(slots: List<HeartRateSlot>, hour18: Int) = StepCounterData(
        timestamp = at, hourlySteps = emptyList(), dailyHistory = emptyList(), currentDaySteps = 4100,
        hourlyByHour = List(24) { if (it == 18) hour18 else null }, h5600 = H5600HealthData(heartRateSlots = slots),
    )

    @Test fun theHistoryGetsTheReadItselfAndItsLineCountsItsOwnSamples() = runBlocking {
        // This read: 8 samples of the last 16 minutes, one of them low.
        val fresh = read((0 until 8).map { slot(it * 2L, if (it == 3) 25 else 100) }, hour18 = 90)
        // The stored day: 200 low samples and 1500 steps in hour 18 so far.
        val day = read((0 until 200).map { slot(20L + it * 2, 0) } + fresh.h5600!!.heartRateSlots, hour18 = 1590)
        H5600Session.dayMergerOf = { _, _ -> day }
        var got: StepCounterData? = null
        H5600Session.onStored = { d, _ -> got = d }
        val shown = H5600Session.store(fresh, key)
        assertSame("the screens show the merged day", day, shown)
        assertSame(fresh, got)
        assertEquals(90, HistoryMapper.map(got).hours.single { it.hour == 18 }.steps)
        val line = HistoryStore.lowReliabilityLine(HistoryMapper.map(got).hrSlots)
        assertEquals(true, line?.startsWith("Heart rate: 1 of 8 samples of this read"))
        assertNull(HistoryStore.lowReliabilityLine(HistoryMapper.map(read(listOf(slot(0, 100)), 10)).hrSlots))
    }
}
