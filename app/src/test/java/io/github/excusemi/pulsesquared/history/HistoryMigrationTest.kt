package io.github.excusemi.pulsesquared.history

import android.content.Context
import androidx.room.Room
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** A version 1 file (days, hours, nights only) opens as the newest version with its rows kept and every later table added. */
@RunWith(RobolectricTestRunner::class)
class HistoryMigrationTest {
    @Test fun versionOneFileKeepsItsDaysAndTakesWorkouts() {
        val context: Context = RuntimeEnvironment.getApplication()
        val file = context.getDatabasePath("migration-test.db").also { it.parentFile?.mkdirs(); it.delete() }
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            old.execSQL("CREATE TABLE IF NOT EXISTS `day` (`date` TEXT NOT NULL, `steps` INTEGER, `distanceM` INTEGER, `kcal` INTEGER, `activeMin` INTEGER, `walkSec` INTEGER, `runSec` INTEGER, `stillSec` INTEGER, `hrRest` INTEGER, `hrMin` INTEGER, `hrMax` INTEGER, `spo2` INTEGER, `stairsUp` INTEGER, `stairsDown` INTEGER, PRIMARY KEY(`date`))")
            old.execSQL("CREATE TABLE IF NOT EXISTS `hour` (`date` TEXT NOT NULL, `hour` INTEGER NOT NULL, `steps` INTEGER, `hr` INTEGER, PRIMARY KEY(`date`, `hour`))")
            old.execSQL("CREATE TABLE IF NOT EXISTS `night` (`date` TEXT NOT NULL, `score` INTEGER, `rechargeStatus` INTEGER, `rechargeLevel` INTEGER, `fellAsleep` TEXT, `wokeUp` TEXT, `totalMin` INTEGER, `deepMin` INTEGER, `lightMin` INTEGER, `remMin` INTEGER, `awakeMin` INTEGER, `hr` INTEGER, `breathing` REAL, `stages` TEXT, PRIMARY KEY(`date`))")
            old.execSQL("INSERT INTO day (date, steps) VALUES ('2026-11-20', 5000)")
            old.execSQL("INSERT INTO night (date, fellAsleep, wokeUp, stages) VALUES ('2026-11-20', '2026-11-20T02:22:00', '2026-11-20T06:24:00', '2026-11-20T02:22:07,light')")
            old.version = 1
        }
        val zone = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/Brussels"))
        val db = Room.databaseBuilder(context, HistoryDb::class.java, "migration-test.db")
            .addMigrations(*HistoryDb.MIGRATIONS).allowMainThreadQueries().build()
        try {
            assertEquals(5000, db.dao().allDays().single().steps)
            // Version 7: the night's UTC times are on the phone's clock now (Brussels here, UTC+1 in November).
            val n = db.dao().allNights().single()
            assertEquals("2026-11-20T03:22:00", n.fellAsleep)
            assertEquals("2026-11-20T07:24:00", n.wokeUp)
            assertEquals("2026-11-20T03:22:07,light", n.stages)
            db.dao().upsert(WorkoutMapper.map(WorkoutTestData.session(), 1L))
            assertEquals(1, db.dao().allWorkouts().size)
            // Version 6: the cardio load columns are there and empty for the old day.
            assertEquals(null, db.dao().allDays().single().cardioRatio)
            db.dao().upsert(HistoryBatch(listOf(DayRow("2026-11-20", cardioRatio = 1.25f, cardioStrain = 90, cardioTolerance = 72)), emptyList(), emptyList()))
            assertEquals(DayRow("2026-11-20", steps = 5000, cardioRatio = 1.25f, cardioStrain = 90, cardioTolerance = 72), db.dao().allDays().single())
            // Version 8: the cycling and other time columns are there, empty for the old day, and kept once written.
            assertEquals(null, db.dao().allDays().single().cycleSec)
            db.dao().upsert(HistoryBatch(listOf(DayRow("2026-11-20", cycleSec = 255, otherSec = 709)), emptyList(), emptyList()))
            assertEquals(255, db.dao().allDays().single().cycleSec)
            assertEquals(709, db.dao().allDays().single().otherSec)
            // Version 9: the night recovery detail, the cardio feedback and the step reminders, empty for the old rows.
            assertEquals(null, db.dao().allNights().single().ansCharge)
            assertEquals(null, db.dao().allDays().single().stepReminders)
            db.dao().upsert(HistoryBatch(listOf(DayRow("2026-11-20", cardioFeedback = 3, stepReminders = "10:15")),
                emptyList(), listOf(NightRow("2026-11-20", ansCharge = 2.5f, hrv = 41, tipSleep = 7))))
            assertEquals(3, db.dao().allDays().single().cardioFeedback)
            assertEquals("10:15", db.dao().allDays().single().stepReminders)
            assertEquals(2.5f, db.dao().allNights().single().ansCharge!!, 0f)
            assertEquals(7, db.dao().allNights().single().tipSleep)
            assertEquals("2026-11-20T03:22:07,light", db.dao().allNights().single().stages)
            assertEquals(2, db.dao().allLaps().size)
            db.dao().upsert(HistoryBatch(emptyList(), emptyList(), emptyList(), listOf(HrSlotRow("2026-11-20", 600, 70))))
            assertEquals(70, db.dao().hrSlotsOf("2026-11-20").single().bpm)
            // Version 10: the reliability column is there, empty (trusted) for a sample without one, and kept once written.
            assertEquals(null, db.dao().hrSlotsOf("2026-11-20").single().reliability)
            db.dao().upsert(HistoryBatch(emptyList(), emptyList(), emptyList(), listOf(HrSlotRow("2026-11-20", 602, 118, reliability = 0))))
            assertEquals(0, db.dao().hrSlotsOf("2026-11-20").first { it.minute == 602 }.reliability)
            db.dao().upsert(HistoryBatch(emptyList(), emptyList(), emptyList(), spo2 = listOf(Spo2Row("2026-11-20T03:12:00", "2026-11-20", 96))))
            assertEquals("2026-11-20T03:12:00", db.dao().spo2Of("2026-11-20").single().time)
            // Version 11: the route table is there and takes the phone's positions.
            db.dao().putRoutePoints(listOf(RoutePointRow(WorkoutTestData.START + 5_000, WorkoutTestData.START + 5_000, 52.0, 5.0, 4f)))
            assertEquals(1, db.dao().routePointsOf(db.dao().allWorkouts().single()).size)
            // Version 12: the workout's extras are there, empty for the old workout, and kept once written.
            assertEquals(null, db.dao().allWorkouts().single().runIndex)
            val extras = WorkoutMapper.map(WorkoutTestData.session(), 1L).let { WorkoutBatch(it.workout.copy(fuelCarb = 30, fuelProtein = 5, fuelFat = 65, runIndex = 50, runRating = 5, strideAvg = 100, loadFeedback = 3), it.laps, it.samples) }
            db.dao().upsert(extras)
            assertEquals(extras.workout, db.dao().allWorkouts().single())
            // Version 15: the day's own step goal, the best pace and the highest cadence are there, empty for the old
            // rows, and kept once written.
            assertEquals(null, db.dao().allDays().single().stepGoal)
            db.dao().upsert(HistoryBatch(listOf(DayRow("2026-11-20", stepGoal = 9000)), emptyList(), emptyList()))
            assertEquals(9000, db.dao().allDays().single().stepGoal)
            assertEquals(5000, db.dao().allDays().single().steps)
            db.dao().upsert(WorkoutBatch(extras.workout.copy(bestPace = null, cadenceMax = null), extras.laps, extras.samples))
            assertEquals(listOf(null, null), db.dao().allWorkouts().single().let { listOf(it.bestPace, it.cadenceMax) })
            db.dao().upsert(WorkoutBatch(extras.workout.copy(bestPace = 318, cadenceMax = 186), extras.laps, extras.samples))
            assertEquals(listOf(318, 186), db.dao().allWorkouts().single().let { listOf(it.bestPace, it.cadenceMax) })
            // Version 16: still or moving per minute, one row per day; a later read is laid over it, 60 days are kept.
            assertEquals(emptyList<MinuteDayRow>(), db.dao().allMinuteDays())
            db.dao().upsert(HistoryBatch(emptyList(), emptyList(), emptyList(), minutes = listOf(DayMinutes.Code("2026-11-20", 600, 0x10), DayMinutes.Code("2026-11-21", 0, 0x20))))
            db.dao().upsert(HistoryBatch(emptyList(), emptyList(), emptyList(), minutes = listOf(DayMinutes.Code("2026-11-20", 601, 0x20))))
            assertEquals(listOf(MinuteDayRow("2026-11-20", "-*600,10*1,20*1,-*838"), MinuteDayRow("2026-11-21", "20*1,-*1439")), db.dao().allMinuteDays())
            assertEquals(db.dao().allMinuteDays(), db.dao().snapshot().minuteDays)
            db.dao().upsert(HistoryBatch(emptyList(), emptyList(), emptyList(), minutes = listOf(DayMinutes.Code("2027-01-19", 5, 0x10))))
            assertEquals("day 60 back stays, the one before goes", listOf("2026-11-21", "2027-01-19"), db.dao().allMinuteDays().map { it.date })
        } finally {
            db.close()
            java.util.TimeZone.setDefault(zone)
        }
    }
}
