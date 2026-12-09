package io.github.excusemi.pulsesquared.history

import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The per-day heart rate range as Room reads it is the same as the pure one: trusted samples of 30 to 220 bpm only. */
@RunWith(RobolectricTestRunner::class)
class HrDayRangeDbTest {
    private lateinit var db: HistoryDb

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), HistoryDb::class.java).allowMainThreadQueries().build()
    }

    @After fun close() = db.close()

    @Test fun theQueryLeavesOutUntrustedAndImpossibleSamplesAsThePureOneDoes() = runBlocking {
        val rows = listOf(
            HrSlotRow("2026-12-01", 0, 55), HrSlotRow("2026-12-01", 2, 140, 75), HrSlotRow("2026-12-01", 4, 190, 25),
            HrSlotRow("2026-12-01", 6, 250, 100), HrSlotRow("2026-12-02", 0, 160, 0), HrSlotRow("2026-12-03", 0, 70, 50),
        )
        db.dao().putHrSlots(rows)
        val read = db.dao().hrDayRanges().first().associate { it.date to HrRange(it.low, it.high, Math.round(it.avg).toInt()) }
        assertEquals(HourlyHeart.days(rows), read)
        assertEquals(setOf("2026-12-01", "2026-12-03"), read.keys)
    }
}
