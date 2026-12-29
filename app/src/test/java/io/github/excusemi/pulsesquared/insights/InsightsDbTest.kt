package io.github.excusemi.pulsesquared.insights

import androidx.room.Room
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class InsightsDbTest {
    private lateinit var db: InsightsDb
    private val dao get() = db.dao()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), InsightsDb::class.java).allowMainThreadQueries().build()
    }

    @After fun close() = db.close()

    @Test fun oneRowPerMorningKeepsTheScoreAndItsWhy() {
        val r = ReadinessResult.Score(78, 446, 450, 4, HrSource.NIGHT, 52, Drag.AWAKE)
        dao.putReadiness(ReadinessRow.of("2026-11-30", r)!!)
        dao.putReadiness(ReadinessRow.of("2026-11-30", r)!!.copy(sentAtMs = 5L))
        assertEquals(1, dao.allReadiness().size)
        assertEquals(r, dao.readiness("2026-11-30")!!.result())
        assertEquals(5L, dao.readiness("2026-11-30")!!.sentAtMs)
        assertNull(dao.readiness("2026-11-29"))
    }

    @Test fun tooLittleHistoryIsKeptWithoutANumber() {
        val r = ReadinessResult.NotEnough(400, 2, 5)
        dao.putReadiness(ReadinessRow.of("2026-11-30", r)!!)
        assertEquals(r, dao.readiness("2026-11-30")!!.result())
        assertNull(ReadinessRow.of("2026-11-30", ReadinessResult.NoNight))
    }

    /** The watch's night came after the phone's sleep had given a readiness: that one is not this night's. */
    @Test fun aRowMadeFromThePhonesSleepIsNoReadinessOfTheNight() {
        val night = InsightTestData.night(InsightTestData.MONDAY, total = 450)
        assertNull(ReadinessRow("2026-11-30", 100, 520, 450, 0, "DAY", sentAtMs = 1L).resultFor(night))
        for (own in listOf(ReadinessResult.Score(90, 450, 450, 0, HrSource.DAY), ReadinessResult.Score(90, 446, 450, 0, HrSource.NIGHT), ReadinessResult.NotEnough(400, 2, 5)))
            assertEquals(own, ReadinessRow.of("2026-11-30", own)!!.resultFor(night))
    }

    @Test fun theWeekIsKeptByItsMonday() {
        val items = listOf(WeekInsight.Steps(1500, 6000))
        dao.putWeek(WeekRow("2026-11-30", WeekCodec.encode(items)))
        assertEquals(items, WeekCodec.decode(dao.week("2026-11-30")!!.items))
    }
}
