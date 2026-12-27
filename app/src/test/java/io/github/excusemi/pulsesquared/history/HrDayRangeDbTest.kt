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

    @Test fun aLoneDipIsNotTheDaysLowInTheQueryAsInThePureOne() = runBlocking {
        val rows = listOf(
            HrSlotRow("2026-12-04", 600, 80), HrSlotRow("2026-12-04", 602, 46, 50), HrSlotRow("2026-12-04", 604, 50, 25),
            HrSlotRow("2026-12-04", 606, 81), HrSlotRow("2026-12-04", 700, 64, 75), HrSlotRow("2026-12-04", 702, 66, 100),
            // A day without close neighbours keeps its trusted low.
            HrSlotRow("2026-12-05", 0, 70), HrSlotRow("2026-12-05", 10, 90),
        )
        db.dao().putHrSlots(rows)
        val read = db.dao().hrDayRanges().first().associate { it.date to HrRange(it.low, it.high, Math.round(it.avg).toInt()) }
        assertEquals(HourlyHeart.days(rows), read)
        assertEquals(64, read["2026-12-04"]!!.low)
        assertEquals(70, read["2026-12-05"]!!.low)
    }

    @Test fun gapsUntrustedSlotsAndTheMeanAreAsInThePureOne() = runBlocking {
        val rows = listOf(
            // Every other slot untrusted: 58 counts by its trusted neighbour 4 minutes on.
            HrSlotRow("2026-12-06", 600, 58), HrSlotRow("2026-12-06", 602, 90, 20), HrSlotRow("2026-12-06", 604, 60),
            HrSlotRow("2026-12-06", 606, 40, 0), HrSlotRow("2026-12-06", 608, 61),
            // A gap of 6 minutes still counts; 12 does not.
            HrSlotRow("2026-12-07", 0, 60), HrSlotRow("2026-12-07", 6, 62), HrSlotRow("2026-12-07", 100, 70), HrSlotRow("2026-12-07", 112, 75),
            // A lone dip across gaps (80, 45, 81 four minutes apart): 79 is steady but above the mean 71.25, so the low is 45.
            HrSlotRow("2026-12-08", 0, 80), HrSlotRow("2026-12-08", 4, 45), HrSlotRow("2026-12-08", 8, 81), HrSlotRow("2026-12-08", 12, 79),
            // Only the nearest value on each side: 60's next is 90, so 60 is no low.
            HrSlotRow("2026-12-09", 0, 60), HrSlotRow("2026-12-09", 2, 90), HrSlotRow("2026-12-09", 4, 61), HrSlotRow("2026-12-09", 6, 63),
            // A steady low over the mean: the trusted low instead, a measured value.
            HrSlotRow("2026-12-10", 0, 70), HrSlotRow("2026-12-10", 2, 70), HrSlotRow("2026-12-10", 30, 40),
            // A pair exactly 10 minutes apart counts: 60 is the low, not the lone 55.
            HrSlotRow("2026-12-11", 0, 60), HrSlotRow("2026-12-11", 10, 62), HrSlotRow("2026-12-11", 300, 55), HrSlotRow("2026-12-11", 400, 90),
            // A steady low equal to the mean stays.
            HrSlotRow("2026-12-12", 0, 60), HrSlotRow("2026-12-12", 2, 60),
        )
        db.dao().putHrSlots(rows)
        val read = db.dao().hrDayRanges().first().associate { it.date to HrRange(it.low, it.high, Math.round(it.avg).toInt()) }
        assertEquals(HourlyHeart.days(rows), read)
        assertEquals(58, read["2026-12-06"]!!.low)
        assertEquals(60, read["2026-12-07"]!!.low)
        assertEquals(45, read["2026-12-08"]!!.low)
        assertEquals(61, read["2026-12-09"]!!.low)
        assertEquals(40, read["2026-12-10"]!!.low)
        assertEquals(60, read["2026-12-11"]!!.low)
        assertEquals(60, read["2026-12-12"]!!.low)
    }

    /** The neighbour look-ups go by the (date, minute) key, never a scan of the table per slot. */
    @Test fun theNeighbourLookUpsUseTheKey() {
        val plan = db.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN " + HourlyHeart.DAY_QUERY).use { c ->
            generateSequence { if (c.moveToNext()) c.getString(c.getColumnIndexOrThrow("detail")) else null }.toList()
        }
        println(plan.joinToString("\n"))
        val lookUps = plan.filter { Regex("\\bn\\b").containsMatchIn(it) }
        assertEquals(plan.joinToString("\n"), 2, lookUps.size)
        lookUps.forEach { org.junit.Assert.assertTrue(it, it.startsWith("SEARCH") && it.contains("date=? AND minute")) }
    }

    @Test fun theDaysPeakIsTheHighestTrustedSampleAndTheEarliestOfEqualOnes() {
        val rows = listOf(
            HrSlotRow("2026-12-01", 0, 120), HrSlotRow("2026-12-01", 600, 140, 75), HrSlotRow("2026-12-01", 900, 140), HrSlotRow("2026-12-01", 1000, 190, 25), HrSlotRow("2026-12-01", 1002, 250, 100),
            HrSlotRow("2026-12-02", 0, 90), HrSlotRow("2026-12-02", 1438, 60), HrSlotRow("2026-12-03", 0, 60), HrSlotRow("2026-12-03", 1438, 99), HrSlotRow("2026-12-04", 5, 99, 10), HrSlotRow("2026-12-09", 5, 99),
        )
        db.dao().putHrSlots(rows)
        val read = db.dao().hrDayPeaks("2026-12-01", "2026-12-04")
        assertEquals(listOf(HrDayPeak.of("2026-12-01", 140, 600, 3), HrDayPeak.of("2026-12-02", 90, 0, 2), HrDayPeak.of("2026-12-03", 99, 1438, 2)), read)
        assertEquals(listOf(140 to 600, 90 to 0, 99 to 1438), read.map { it.bpm to it.minute })
    }

    @Test fun oxygenOfTheDaysAsked() {
        db.dao().putSpo2(listOf("2026-12-01T23:50:00", "2026-12-02T03:00:00", "2026-12-03T04:00:00").map { Spo2Row(it, it.take(10), 96) })
        assertEquals(listOf("2026-12-02T03:00:00", "2026-12-03T04:00:00"), db.dao().spo2Between("2026-12-02", "2026-12-03").map { it.time })
    }
}
