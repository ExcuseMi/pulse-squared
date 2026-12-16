package io.github.excusemi.pulsesquared.history

import androidx.room.Room
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.RemovedWatchData
import io.github.excusemi.pulsesquared.watch.WatchKeys
import io.github.excusemi.pulsesquared.watch.WatchStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Removed watches: what a watch's history files hold, counted; history that joined another watch is not counted. */
@RunWith(RobolectricTestRunner::class)
class RemovedWatchCountsTest {
    private class Mem : KeyValueStore {
        val m = LinkedHashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val app = RuntimeEnvironment.getApplication()

    private fun write(file: String, block: (HistoryDao) -> Unit) {
        val db = Room.databaseBuilder(app, HistoryDb::class.java, file).addMigrations(*HistoryDb.MIGRATIONS).allowMainThreadQueries().build()
        try { block(db.dao()) } finally { db.close() }
    }

    /** Off the main thread, as the screen counts (Room refuses the main thread). */
    private fun <T> off(block: () -> T): T {
        var out: Result<T>? = null
        Thread { out = runCatching(block) }.apply { start(); join() }
        return out!!.getOrThrow()
    }

    @Test fun daysNightsWorkoutsAndHeartRateDaysAreCounted() {
        val file = "health_history-gshock-aa0000000011.db"
        write(file) { dao ->
            dao.putDay(DayRow("2026-11-12", steps = 4000, hrRest = 55))
            dao.putDay(DayRow("2026-11-13", steps = 6000))
            // A day with only hours, and one with only heart rate samples: both days with data.
            dao.putHour(HourRow("2026-11-20", 9, steps = 300))
            dao.putHrSlots(listOf(HrSlotRow("2026-12-15", 600, 62), HrSlotRow("2026-12-15", 602, 64)))
            dao.putNight(NightRow("2026-11-13", score = 80))
            dao.putNight(NightRow("2026-11-14", score = 70))
            dao.putWorkout(WorkoutRow(1_000_000L, 1, "Run"))
        }
        val c = off { HistoryDb.countsOf(app, listOf(file, "health_history-missing.db")) }
        assertEquals(RemovedWatchData.History(days = 4, firstDay = "2026-11-12", lastDay = "2026-12-15", nights = 2, workouts = 1, hrDays = 2), c)
    }

    @Test fun anEmptyFileHasNoHealthData() {
        val file = "health_history-gshock-aa0000000012.db"
        write(file) { }
        assertTrue(off { HistoryDb.countsOf(app, listOf(file)) }.isEmpty)
    }

    @Test fun historyThatJoinedThePairedWatchIsNotCounted() {
        val kv = Mem()
        val store = WatchStore(kv)
        val live = "gshock-aa0000000021"
        val temp = WatchKeys.of("D2:00:00:00:00:22")
        val liveFile = HistoryDb.fileFor(store, live)
        val tempFile = HistoryDb.fileFor(store, temp)
        write(liveFile) { it.putDay(DayRow("2026-12-01", steps = 5000)) }
        write(tempFile) { it.putDay(DayRow("2026-12-02", steps = 800)); it.putNight(NightRow("2026-12-02", score = 75)) }
        val data = RemovedWatchData(kv)
        assertEquals(1, off { HistoryDb.countsOf(app, data.historyFiles(temp, app.databaseList().toList())) }.days)

        // Paired again ("Replace"): its history joins the paired watch's.
        off { HistoryDb.join(app, store, temp, live) }
        store.mergeInto(temp, live)

        val files = data.historyFiles(temp, app.databaseList().toList())
        assertEquals(emptyList<String>(), files)
        assertTrue(off { HistoryDb.countsOf(app, files) }.isEmpty)
    }
}
