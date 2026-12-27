package io.github.excusemi.pulsesquared.insights

import androidx.room.Room
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.WorkoutRow
import java.time.LocalDate
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Readiness and the week's insights from the nights and workouts they look at are the ones from the whole history. */
@RunWith(RobolectricTestRunner::class)
class InsightHistoryTest {
    private lateinit var db: HistoryDb
    private val dao get() = db.dao()
    private val zone = ZoneId.of("Europe/Brussels")
    private val monday = InsightTestData.MONDAY

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), HistoryDb::class.java).allowMainThreadQueries().build()
        // 120 days of made-up values that differ from day to day, up to the Sunday after [monday].
        for (i in 0L until 120L) {
            val d = monday.plusDays(6 - i)
            val n = i.toInt()
            dao.putDay(InsightTestData.day(d, steps = 5000 + n * 731 % 6000, hrRest = 52 + n % 5))
            if (n % 4 == 0) dao.putWorkout(WorkoutRow(startMs(d), 1, "Run"))
        }
    }

    @After fun close() = db.close()

    /** A night a day, stored under its morning ([byMorning]) or under the evening before. */
    private fun nights(byMorning: Boolean) {
        dao.clearNights()
        for (i in 0L until 120L) {
            val d = monday.plusDays(6 - i)
            val night = InsightTestData.night(d, total = 390 + i.toInt() * 37 % 110, hr = 50 + i.toInt() % 7)
            dao.putNight(if (byMorning) night.copy(date = d.toString()) else night)
        }
    }

    private fun startMs(d: LocalDate) = d.atTime(0, 5).atZone(zone).toInstant().toEpochMilli()

    @Test fun theLimitedHistoryGivesTheSameAnswers() = listOf(true, false).forEach { byMorning ->
        nights(byMorning)
        val from = InsightGate.historyFrom(monday)
        val nights = dao.nightsFrom(from.toString())
        val workouts = dao.workoutsFrom(from.atStartOfDay(zone).toInstant().toEpochMilli())
        assertTrue("fewer nights read: ${nights.size}", nights.size < 30)
        assertTrue("fewer workouts read: ${workouts.size}", workouts.size < dao.allWorkouts().size)
        assertEquals(WeeklyInsights.compute(dao.allNights(), dao.allDays(), dao.allWorkouts(), monday, zone),
            WeeklyInsights.compute(nights, dao.allDays(), workouts, monday, zone))
        // Readiness on each day of the week that starts on [monday].
        for (i in 0L..6L) {
            val today = monday.plusDays(i)
            val whole = Readiness.compute(dao.allNights(), dao.allDays(), today)
            assertTrue("a score to compare on $today: $whole", whole is ReadinessResult.Score)
            assertEquals("$today", whole, Readiness.compute(nights, dao.allDays(), today))
        }
    }

    @Test fun theQueriesTakeTheirFirstDayAlong() {
        nights(byMorning = false)
        val from = InsightGate.historyFrom(monday)
        assertEquals(LocalDate.of(2026, 11, 14), from)
        assertTrue(dao.nightsFrom(from.toString()).all { it.date >= from.toString() })
        val first = dao.allWorkouts().minOf { it.startMs }
        assertEquals(dao.allWorkouts(), dao.workoutsFrom(first))
        assertEquals(dao.allWorkouts().size - 1, dao.workoutsFrom(first + 1).size)
        val day = dao.allNights().first().date
        assertEquals(dao.allNights(), dao.nightsFrom(day))
    }

    /** The app's own look: which nights and workouts [InsightsRunner] asks the history for. */
    @Test fun theRunnerAsksForNoMoreThanThat() {
        val context = RuntimeEnvironment.getApplication()
        nights(byMorning = false)
        val seen = io.mockk.spyk(dao)
        val spied = io.mockk.mockk<HistoryDb>(relaxed = true) { io.mockk.every { dao() } returns seen }
        // The runner's own file is this test's history.
        @Suppress("UNCHECKED_CAST")
        val instances = HistoryDb::class.java.getDeclaredField("instances").apply { isAccessible = true }.get(null) as MutableMap<String, HistoryDb>
        HistoryDb.get(context)
        instances.keys.toList().forEach { instances[it] = spied }
        val settings = InsightsSettings(context)
        settings.weekly = true
        InsightsRunner.sendForTest = { null }
        try {
            val start = InsightGate.weekStartOf(monday, io.github.excusemi.pulsesquared.i18n.WeekDays.firstDay)
            kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) { InsightsRunner.run(context, start.atTime(9, 0)) }
            val from = start.minusDays(16)
            io.mockk.verify { seen.nightsFrom(from.toString()) }
            io.mockk.verify { seen.workoutsFrom(from.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()) }
            io.mockk.verify(exactly = 0) { seen.allNights() }
            io.mockk.verify(exactly = 0) { seen.allWorkouts() }
        } finally {
            settings.weekly = false
            InsightsRunner.sendForTest = null
            instances.clear()
            InsightsDb::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        }
    }
}
