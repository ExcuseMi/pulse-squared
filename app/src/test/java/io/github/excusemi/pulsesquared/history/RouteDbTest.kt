package io.github.excusemi.pulsesquared.history

import androidx.room.Room
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The phone's route positions in the history: found by the workout's time, deleted with it, kept in the export. */
@RunWith(RobolectricTestRunner::class)
class RouteDbTest {
    private lateinit var db: HistoryDb
    private val dao get() = db.dao()
    private val start = WorkoutTestData.START
    private val day = 86_400_000L

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), HistoryDb::class.java).allowMainThreadQueries().build()
    }

    @After fun close() = db.close()

    private fun points(from: Long, n: Int) = List(n) { RoutePointRow(from + it * 3_000L, from, 52.0 + it * 1e-4, 5.0, 4f) }

    @Test fun aWorkoutFindsOnlyThePositionsOfItsOwnTime() {
        dao.upsert(WorkoutMapper.map(WorkoutTestData.session(start = start), 1L))
        dao.upsert(WorkoutMapper.map(WorkoutTestData.session(start = start + day), 1L))
        // 30 s before the first one (its clock differs a little), during it, and during the next day's.
        dao.putRoutePoints(points(start - 30_000, 5) + points(start + 600_000, 10) + points(start + day + 60_000, 7))
        val (second, first) = dao.allWorkouts()
        assertEquals(15, dao.routePointsOf(first).size)
        assertEquals(7, dao.routePointsOf(second).size)
        assertEquals(2, WorkoutRoute.phoneStretches(dao.routePointsOf(first)).size)
    }

    @Test fun deletingAWorkoutDeletesItsRouteOnly() {
        dao.upsert(WorkoutMapper.map(WorkoutTestData.session(start = start), 1L))
        dao.upsert(WorkoutMapper.map(WorkoutTestData.session(start = start + day), 1L))
        dao.putRoutePoints(points(start + 60_000, 10) + points(start + day + 60_000, 4))
        val (second, first) = dao.allWorkouts()
        dao.deleteWorkout(first)
        assertEquals(listOf(second), dao.allWorkouts())
        assertEquals(0, dao.samplesOf(first.startMs, first.sport).size)
        assertEquals(4, dao.allRoutePoints().size)
        assertEquals(4, dao.routePointsOf(second).size)
    }

    @Test fun theExportKeepsTheRouteAndAReplacingImportDropsTheOldOne() {
        dao.upsert(WorkoutMapper.map(WorkoutTestData.session(start = start), 1L))
        dao.putRoutePoints(points(start + 60_000, 6))
        val snap = dao.snapshot()
        assertEquals(6, snap.routePoints.size)
        dao.putRoutePoints(points(start + 2 * day, 3))
        dao.restore(snap, replace = true)
        assertEquals(snap.routePoints, dao.allRoutePoints())
    }

    @Test fun oldPositionsWithoutAWorkoutAreDropped() {
        dao.upsert(WorkoutMapper.map(WorkoutTestData.session(start = start), 1L))
        dao.putRoutePoints(points(start + 60_000, 5) + points(start + 3 * day, 4) + points(start + 40 * day, 2))
        assertEquals(4, dao.pruneLooseRoutePoints(start + 10 * day))
        assertEquals(7, dao.allRoutePoints().size)
    }

    @Test fun theSessionEndKeepsTheRouteOfAWorkoutNotReadYet() {
        // The session ends before the watch's workout is read: its positions have no workout yet and stay.
        val now = start + 600_000
        dao.putRoutePoints(points(start, 20))
        assertEquals(0, dao.pruneLooseRoutePoints(now - 30 * day))
        assertEquals(20, dao.allRoutePoints().size)
        dao.upsert(WorkoutMapper.map(WorkoutTestData.session(start = start), 1L))
        assertEquals(20, dao.routePointsOf(dao.allWorkouts().single()).size)
    }

    @Test fun theRouteGoesToTheWatchIdNotItsAddress() {
        val idOf = { a: String -> "gshock-" + a.filter { it.isLetterOrDigit() }.lowercase() }
        assertEquals("gshock-aabbccdd063d", RouteHistory.keyOf("AA:BB:CC:DD:06:3D", idOf))
        assertEquals("gshock-aabbccdd063d", RouteHistory.keyOf("gshock-aabbccdd063d", idOf))
    }

}
