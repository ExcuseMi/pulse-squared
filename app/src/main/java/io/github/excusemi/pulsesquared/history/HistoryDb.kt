package io.github.excusemi.pulsesquared.history

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * What one history file holds, counted by SQLite: days with data (a day row, an hour or a heart rate sample) with
 * their first and last date, nights, workouts and days with heart rate.
 */
data class HistoryCounts(
    val days: Int,
    val firstDay: String?,
    val lastDay: String?,
    val nights: Int,
    val workouts: Int,
    val hrDays: Int,
) {
    companion object {
        private const val DATES = "(SELECT date FROM day UNION SELECT date FROM hour UNION SELECT date FROM hr_slot)"
        const val QUERY = "SELECT (SELECT COUNT(*) FROM $DATES) AS days, (SELECT MIN(date) FROM $DATES) AS firstDay, " +
            "(SELECT MAX(date) FROM $DATES) AS lastDay, (SELECT COUNT(*) FROM night) AS nights, " +
            "(SELECT COUNT(*) FROM workout) AS workouts, " +
            "(SELECT COUNT(*) FROM (SELECT date FROM hr_slot UNION SELECT date FROM day WHERE hrRest IS NOT NULL OR hrMax IS NOT NULL)) AS hrDays"
    }
}

/** What one decoded transfer adds to the history. */
class HistoryBatch(
    val days: List<DayRow>,
    val hours: List<HourRow>,
    val nights: List<NightRow>,
    val hrSlots: List<HrSlotRow> = emptyList(),
    val spo2: List<Spo2Row> = emptyList(),
    /** Still or moving per minute (section 0x56), laid over each day's stored minutes ([DayMinutes]). */
    val minutes: List<DayMinutes.Code> = emptyList(),
)

/** The heart rate slots stored in one hour of a day. */
data class HrHourSlots(val date: String, val hour: Int, val slots: Int)

@Dao
abstract class HistoryDao {
    @Query("SELECT * FROM day WHERE date = :date") abstract fun day(date: String): DayRow?
    @Query("SELECT * FROM night WHERE date = :date") abstract fun night(date: String): NightRow?
    @Query("SELECT * FROM hour WHERE date = :date AND hour = :hour") abstract fun hourRow(date: String, hour: Int): HourRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract fun putDay(row: DayRow)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract fun putHour(row: HourRow)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract fun putNight(row: NightRow)

    /** One row per day, hour and night however often the same data is read: the new row is laid over the old one. */
    @Transaction
    open fun upsert(batch: HistoryBatch) {
        batch.days.forEach { putDay(it.over(day(it.date))) }
        batch.hours.forEach { putHour(it.over(hourRow(it.date, it.hour))) }
        batch.nights.forEach { putNight(it.over(night(it.date))) }
        // A heart rate slot is a reading of its own: the newest read of the same slot replaces it, other slots stay.
        if (batch.hrSlots.isNotEmpty()) putHrSlots(batch.hrSlots)
        // The minutes of a day are one row: the read's minutes laid over the stored ones; the last [DayMinutes.KEEP_DAYS] days stay.
        if (batch.minutes.isNotEmpty()) {
            batch.minutes.groupBy { it.date }.forEach { (date, fresh) -> putMinuteDay(MinuteDayRow(date, DayMinutes.lay(minuteDay(date)?.runs, fresh))) }
            DayMinutes.keepFrom(batch.minutes.maxOf { it.date })?.let(::dropMinuteDaysBefore)
        }
        // A blood oxygen reading is kept with its own time: the same reading read again is the same row. One stored while
        // its time was kept as UTC (as the watch sends it) is the same reading too: that row goes, the one in the phone's
        // clock stays.
        if (batch.spo2.isNotEmpty()) {
            batch.spo2.forEach { r -> Spo2Times.asUtc(r.time, SleepTimeline.zone())?.let { deleteSpo2(it, r.percent) } }
            putSpo2(batch.spo2)
        }
    }

    @Query("DELETE FROM spo2 WHERE time = :time AND percent = :percent") abstract fun deleteSpo2(time: String, percent: Int)

    /**
     * One LifeLog read into the history: as [upsert], but the steps and energy of its hours are added to the stored hours
     * ([HourKcal]), since a read carries only the slots since the read before. Returns the nights of the batch as they
     * were stored before (null: new), read in the same transaction.
     */
    @Transaction
    open fun upsertRead(batch: HistoryBatch): Map<String, NightRow?> {
        val before = batch.nights.associate { it.date to night(it.date) }
        val dates = batch.hours.filter { it.kcal != null || it.steps != null }.map { it.date }.toSet()
        upsert(HourKcal.added(batch, dates.associateWith { hoursOf(it) }, dates.associateWith { day(it) }))
        return before
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract fun putSpo2(rows: List<Spo2Row>)
    @Query("SELECT * FROM spo2 WHERE date = :date ORDER BY time") abstract fun spo2Of(date: String): List<Spo2Row>
    @Query("SELECT * FROM spo2 ORDER BY time") abstract fun allSpo2(): List<Spo2Row>
    /** The newest stored readings with a valid percent; Today keeps those of the last day (a wrong future time skipped). */
    @Query("SELECT * FROM spo2 WHERE percent BETWEEN 1 AND 100 ORDER BY time DESC LIMIT 100") abstract fun watchRecentSpo2(): Flow<List<Spo2Row>>
    @Query("SELECT COUNT(*) FROM hour WHERE date = :date AND steps IS NOT NULL") abstract fun hoursWithSteps(date: String): Int
    @Query("SELECT COUNT(*) FROM hr_slot WHERE date = :date") abstract fun hrSlotCount(date: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract fun putHrSlots(rows: List<HrSlotRow>)
    @Query("SELECT * FROM hr_slot WHERE date = :date ORDER BY minute") abstract fun hrSlotsOf(date: String): List<HrSlotRow>
    /** The slots of the days [from] to [to] (ISO dates, both included): a night runs over midnight. */
    @Query("SELECT * FROM hr_slot WHERE date >= :from AND date <= :to ORDER BY date, minute") abstract fun hrSlotsBetween(from: String, to: String): List<HrSlotRow>

    /** How many slots each hour of the days [from] to [to] has. */
    @Query("SELECT date, minute / 60 AS hour, COUNT(*) AS slots FROM hr_slot WHERE date >= :from AND date <= :to GROUP BY date, minute / 60")
    abstract fun hrSlotsPerHour(from: String, to: String): List<HrHourSlots>

    /** Per day, the lowest, highest and mean trusted heart rate of its stored samples ([HourlyHeart.DAY_QUERY]). */
    @Query(HourlyHeart.DAY_QUERY) abstract fun hrDayRanges(): Flow<List<HrDayRange>>

    /** The highest trusted heart rate of each day from [from] to [to] ([HrDayPeak.QUERY]). */
    @Query(HrDayPeak.QUERY) abstract fun hrDayPeaks(from: String, to: String): List<HrDayPeak>
    /** The blood oxygen readings of the days [from] to [to] (ISO dates, both included). */
    @Query("SELECT * FROM spo2 WHERE date >= :from AND date <= :to ORDER BY time") abstract fun spo2Between(from: String, to: String): List<Spo2Row>

    @Query("SELECT * FROM day ORDER BY date") abstract fun allDays(): List<DayRow>
    @Query("SELECT * FROM hour ORDER BY date, hour") abstract fun allHours(): List<HourRow>
    @Query("SELECT * FROM night ORDER BY date") abstract fun allNights(): List<NightRow>
    @Query("SELECT * FROM night WHERE date >= :from ORDER BY date") abstract fun nightsFrom(from: String): List<NightRow>

    @Query("SELECT * FROM day ORDER BY date") abstract fun watchDays(): Flow<List<DayRow>>
    @Query("SELECT * FROM night ORDER BY date") abstract fun watchNights(): Flow<List<NightRow>>
    @Query("SELECT * FROM hour WHERE date = :date ORDER BY hour") abstract fun hoursOf(date: String): List<HourRow>
    @Query("SELECT * FROM hour WHERE date >= :from AND date <= :to ORDER BY date, hour") abstract fun hoursBetween(from: String, to: String): List<HourRow>
    @Query("SELECT * FROM hour WHERE date >= :from ORDER BY date, hour") abstract fun watchHoursFrom(from: String): Flow<List<HourRow>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract fun putWorkout(row: WorkoutRow)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract fun putLaps(rows: List<WorkoutLapRow>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract fun putSamples(rows: List<WorkoutSampleRow>)
    @Query("DELETE FROM workout_lap WHERE startMs = :startMs AND sport = :sport") abstract fun clearLaps(startMs: Long, sport: Int)
    @Query("DELETE FROM workout_sample WHERE startMs = :startMs AND sport = :sport") abstract fun clearSamples(startMs: Long, sport: Int)

    @Query("SELECT COUNT(*) FROM workout WHERE startMs = :startMs AND sport = :sport") abstract fun workoutCount(startMs: Long, sport: Int): Int

    /**
     * One row per workout (start and sport) however often it is read: laps and samples are replaced as a set, never added to.
     * True when the workout was not stored before.
     */
    @Transaction
    open fun upsert(batch: WorkoutBatch): Boolean {
        val w = batch.workout
        val isNew = workoutCount(w.startMs, w.sport) == 0
        clearLaps(w.startMs, w.sport)
        clearSamples(w.startMs, w.sport)
        putWorkout(w)
        putLaps(batch.laps)
        putSamples(batch.samples)
        return isNew
    }

    @Query("SELECT * FROM workout ORDER BY startMs DESC") abstract fun allWorkouts(): List<WorkoutRow>
    @Query("SELECT * FROM workout WHERE startMs >= :fromMs ORDER BY startMs DESC") abstract fun workoutsFrom(fromMs: Long): List<WorkoutRow>
    @Query("SELECT * FROM workout ORDER BY startMs DESC LIMIT 1") abstract fun newestWorkout(): WorkoutRow?
    @Query("SELECT * FROM workout ORDER BY startMs DESC") abstract fun watchWorkouts(): Flow<List<WorkoutRow>>
    @Query("SELECT * FROM workout_lap ORDER BY startMs, sport, idx") abstract fun allLaps(): List<WorkoutLapRow>
    @Query("SELECT * FROM workout_sample ORDER BY startMs, sport, idx") abstract fun allSamples(): List<WorkoutSampleRow>
    @Query("SELECT * FROM hr_slot ORDER BY date, minute") abstract fun allHrSlots(): List<HrSlotRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract fun putMinuteDay(row: MinuteDayRow)
    @Query("SELECT * FROM minute_day WHERE date = :date") abstract fun minuteDay(date: String): MinuteDayRow?
    @Query("SELECT * FROM minute_day ORDER BY date") abstract fun allMinuteDays(): List<MinuteDayRow>
    @Query("DELETE FROM minute_day WHERE date < :date") abstract fun dropMinuteDaysBefore(date: String)
    @Query("DELETE FROM minute_day") abstract fun clearMinuteDays()

    @Query("DELETE FROM day") abstract fun clearDays()
    @Query("DELETE FROM hour") abstract fun clearHours()
    @Query("DELETE FROM night") abstract fun clearNights()
    @Query("DELETE FROM hr_slot") abstract fun clearHrSlots()
    @Query("DELETE FROM spo2") abstract fun clearSpo2()
    @Query("DELETE FROM workout") abstract fun clearWorkouts()
    @Query("DELETE FROM workout_lap") abstract fun clearAllLaps()
    @Query("DELETE FROM workout_sample") abstract fun clearAllSamples()

    /** Every row ([HistorySnapshot]); blocking. */
    @Transaction
    open fun snapshot(): HistorySnapshot =
        HistorySnapshot(allDays(), allHours(), allNights(), allHrSlots(), allSpo2(), allWorkouts(), allLaps(), allSamples(), allRoutePoints(), allMinuteDays())

    /**
     * [s] into this history in one transaction. [replace]: every row before goes first. Else merged as a new read
     * would be: a day, hour or night laid over the stored one, a workout read again replaces itself. An hour's energy
     * only grows: a file from earlier that day does not lower the stored one.
     */
    @Transaction
    open fun restore(s: HistorySnapshot, replace: Boolean) {
        if (replace) {
            clearDays(); clearHours(); clearNights(); clearHrSlots(); clearSpo2(); clearWorkouts(); clearAllLaps(); clearAllSamples(); clearAllRoutePoints(); clearMinuteDays()
        }
        val hours = if (replace) s.hours else s.hours.map { h -> hourRow(h.date, h.hour)?.kcal?.let { k -> h.copy(kcal = maxOf(k, h.kcal ?: k)) } ?: h }
        upsert(HistoryBatch(s.days, hours, s.nights, s.hrSlots, s.spo2))
        s.workoutBatches().forEach { upsert(it) }
        if (s.routePoints.isNotEmpty()) putRoutePoints(s.routePoints)
        s.minuteDays.forEach { putMinuteDay(MinuteDayRow(it.date, DayMinutes.merge(minuteDay(it.date)?.runs, it.runs))) }
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract fun putRoutePoints(rows: List<RoutePointRow>)
    /** The phone positions from [fromMs] to [toMs], both included. */
    @Query("SELECT * FROM route_point WHERE timeMs >= :fromMs AND timeMs <= :toMs ORDER BY timeMs") abstract fun routePointsBetween(fromMs: Long, toMs: Long): List<RoutePointRow>
    @Query("SELECT * FROM route_point ORDER BY timeMs") abstract fun allRoutePoints(): List<RoutePointRow>
    @Query("DELETE FROM route_point WHERE timeMs >= :fromMs AND timeMs <= :toMs") abstract fun clearRoutePoints(fromMs: Long, toMs: Long)
    @Query("DELETE FROM route_point") abstract fun clearAllRoutePoints()
    @Query(HistoryCounts.QUERY) abstract fun counts(): HistoryCounts
    @Query("DELETE FROM workout WHERE startMs = :startMs AND sport = :sport") abstract fun deleteWorkoutRow(startMs: Long, sport: Int)

    /** The phone positions of [w] ([WorkoutRoute.window]); empty when it has no end. */
    fun routePointsOf(w: WorkoutRow): List<RoutePointRow> = WorkoutRoute.window(w)?.let { routePointsBetween(it.first, it.last) }.orEmpty()

    /** [w] with its laps, samples and phone route. */
    @Transaction
    open fun deleteWorkout(w: WorkoutRow) {
        clearLaps(w.startMs, w.sport)
        clearSamples(w.startMs, w.sport)
        WorkoutRoute.window(w)?.let { clearRoutePoints(it.first, it.last) }
        deleteWorkoutRow(w.startMs, w.sport)
    }

    /**
     * Phone positions older than [beforeMs] that no stored workout covers (the watch's workout was never read, or
     * the stretch ran without one): deleted. The count.
     */
    @Query(
        "DELETE FROM route_point WHERE timeMs < :beforeMs AND NOT EXISTS (SELECT 1 FROM workout w WHERE " +
            "route_point.timeMs >= w.startMs - ${WorkoutRoute.SLACK_MS} AND " +
            "route_point.timeMs <= COALESCE(w.endMs, w.startMs + COALESCE(w.totalSec, 0) * 1000) + ${WorkoutRoute.SLACK_MS})"
    )
    abstract fun pruneLooseRoutePoints(beforeMs: Long): Int

    @Query("SELECT * FROM workout_lap WHERE startMs = :startMs AND sport = :sport AND idx < ${WorkoutLapRow.MINUTE_IDX_BASE} ORDER BY idx") abstract fun lapsOf(startMs: Long, sport: Int): List<WorkoutLapRow>

    /** The one-minute laps of a walking workout, numbered from 0 again. */
    fun minuteLapsOf(startMs: Long, sport: Int): List<WorkoutLapRow> = storedMinuteLaps(startMs, sport).map { it.copy(idx = it.idx - WorkoutLapRow.MINUTE_IDX_BASE) }

    @Query("SELECT * FROM workout_lap WHERE startMs = :startMs AND sport = :sport AND idx >= ${WorkoutLapRow.MINUTE_IDX_BASE} ORDER BY idx") abstract fun storedMinuteLaps(startMs: Long, sport: Int): List<WorkoutLapRow>
    @Query("SELECT * FROM workout_sample WHERE startMs = :startMs AND sport = :sport ORDER BY idx") abstract fun samplesOf(startMs: Long, sport: Int): List<WorkoutSampleRow>
}

@Database(
    entities = [
        DayRow::class, HourRow::class, NightRow::class, WorkoutRow::class, WorkoutLapRow::class, WorkoutSampleRow::class, HrSlotRow::class,
        Spo2Row::class, RoutePointRow::class, MinuteDayRow::class,
    ],
    version = 18, exportSchema = false,
)
abstract class HistoryDb : RoomDatabase() {
    abstract fun dao(): HistoryDao

    companion object {
        const val NAME = "health_history.db"

        /** Version 2 adds the workout tables; days, hours and nights are left as they are. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `workout` (`startMs` INTEGER NOT NULL, `sport` INTEGER NOT NULL, `sportName` TEXT NOT NULL, `endMs` INTEGER, `utcOffsetRaw` INTEGER NOT NULL, `hasGps` INTEGER NOT NULL, `totalSec` INTEGER, `distance` REAL, `avgPace` INTEGER, `avgSpeed` REAL, `kcal` INTEGER, `hrAvg` INTEGER, `hrMax` INTEGER, `hrMin` INTEGER, `ascent` INTEGER, `descent` INTEGER, `cadenceAvg` INTEGER, `lapCount` INTEGER, `warnings` TEXT, `savedAtMs` INTEGER NOT NULL, PRIMARY KEY(`startMs`, `sport`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `workout_lap` (`startMs` INTEGER NOT NULL, `sport` INTEGER NOT NULL, `idx` INTEGER NOT NULL, `lapSec` INTEGER, `manual` INTEGER NOT NULL, `distance` REAL, `pace` INTEGER, `speed` REAL, `hrAvg` INTEGER, `hrMax` INTEGER, `hrMin` INTEGER, `ascent` INTEGER, `descent` INTEGER, `cadence` INTEGER, PRIMARY KEY(`startMs`, `sport`, `idx`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `workout_sample` (`startMs` INTEGER NOT NULL, `sport` INTEGER NOT NULL, `idx` INTEGER NOT NULL, `elapsedSec` INTEGER, `paused` INTEGER NOT NULL, `pace` INTEGER, `hr` INTEGER, `altitude` INTEGER, `cadence` INTEGER, `latitude` REAL, `longitude` REAL, `speed` REAL, `totalDistance` REAL, PRIMARY KEY(`startMs`, `sport`, `idx`))")
            }
        }

        /** Version 3 adds the heart rate per 2-minute slot; everything else is left as it is. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `hr_slot` (`date` TEXT NOT NULL, `minute` INTEGER NOT NULL, `bpm` INTEGER NOT NULL, PRIMARY KEY(`date`, `minute`))")
            }
        }

        /** Version 4 adds blood oxygen per reading (and a table version 5 drops again); everything else is left as it is. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `spo2` (`time` TEXT NOT NULL, `date` TEXT NOT NULL, `percent` INTEGER NOT NULL, PRIMARY KEY(`time`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `restored` (`kind` TEXT NOT NULL, `key` TEXT NOT NULL, `source` TEXT NOT NULL, `atMs` INTEGER NOT NULL, PRIMARY KEY(`kind`, `key`))")
            }
        }

        /** Version 5 drops the marks of history filled from Health Connect: the fill is gone. Everything else stays. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `restored`")
            }
        }

        /** Version 6 adds the watch's cardio load per day and per workout, and the highest heart rate set on the watch per workout. */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `day` ADD COLUMN `cardioRatio` REAL")
                db.execSQL("ALTER TABLE `day` ADD COLUMN `cardioStrain` INTEGER")
                db.execSQL("ALTER TABLE `day` ADD COLUMN `cardioTolerance` INTEGER")
                db.execSQL("ALTER TABLE `workout` ADD COLUMN `cardioLoad` INTEGER")
                db.execSQL("ALTER TABLE `workout` ADD COLUMN `hrHighestSet` INTEGER")
            }
        }

        /**
         * Version 7: the stored nights' times move from UTC (as the watch keeps them, stored so before) to the phone's
         * clock ([NightZone]), so they read as the nights read from now on.
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                nightsToLocal(db, java.time.ZoneId.systemDefault())
            }
        }

        /** Version 8 adds the day's cycling and other active time, so a day keeps all of the watch's activity parts. */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `day` ADD COLUMN `cycleSec` INTEGER")
                db.execSQL("ALTER TABLE `day` ADD COLUMN `otherSec` INTEGER")
            }
        }

        /**
         * Version 9 adds the night's recovery detail (charge, feedback, usual values, the day's tips), the cardio load's
         * feedback and the day's step reminder times.
         */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `day` ADD COLUMN `cardioFeedback` INTEGER")
                db.execSQL("ALTER TABLE `day` ADD COLUMN `stepReminders` TEXT")
                listOf("ansCharge" to "REAL", "ansFeedback" to "INTEGER", "hrBaseline" to "INTEGER", "beatMs" to "INTEGER",
                    "beatBaselineMs" to "INTEGER", "hrv" to "INTEGER", "hrvBaseline" to "INTEGER", "breathingBaseline" to "REAL",
                    "sleepFeedback" to "INTEGER", "tipSleep" to "INTEGER", "tipExercise" to "INTEGER", "tipVitality" to "INTEGER",
                ).forEach { (name, type) -> db.execSQL("ALTER TABLE `night` ADD COLUMN `$name` $type") }
            }
        }

        /** Version 10 keeps the watch's reliability of each heart rate sample; the samples stored before have none (trusted). */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `hr_slot` ADD COLUMN `reliability` INTEGER")
            }
        }

        /** Version 11 adds the phone's positions of workouts that used the phone's GPS; everything else is left as it is. */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `route_point` (`timeMs` INTEGER NOT NULL, `stretchMs` INTEGER NOT NULL, `lat` REAL NOT NULL, `lon` REAL NOT NULL, `accuracyM` REAL, PRIMARY KEY(`timeMs`))")
            }
        }

        /** Version 12 adds the workout's energy sources, running index and rating, stride and training effect. */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (c in listOf("fuelCarb", "fuelProtein", "fuelFat", "runIndex", "runRating", "strideAvg", "loadFeedback")) {
                    db.execSQL("ALTER TABLE `workout` ADD COLUMN `$c` INTEGER")
                }
            }
        }

        /** Version 13 adds the energy per hour; everything else is left as it is (hours stored before have none). */
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `hour` ADD COLUMN `kcal` INTEGER")
            }
        }

        /**
         * Version 14 adds the night's length counted on the watch's UTC times and the day's latest breathing exercise;
         * rows stored before have none.
         */
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `night` ADD COLUMN `inBedMin` INTEGER")
                db.execSQL("ALTER TABLE `day` ADD COLUMN `breathingAt` TEXT")
                for (c in listOf("breathingSec", "breathingOptimalSec", "breathingVeryGoodSec", "breathingGoodSec")) {
                    db.execSQL("ALTER TABLE `day` ADD COLUMN `$c` INTEGER")
                }
            }
        }

        /** Version 15 adds the workout's best pace and highest cadence and the day's step goal; rows stored before have none. */
        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `workout` ADD COLUMN `bestPace` INTEGER")
                db.execSQL("ALTER TABLE `workout` ADD COLUMN `cadenceMax` INTEGER")
                db.execSQL("ALTER TABLE `day` ADD COLUMN `stepGoal` INTEGER")
            }
        }

        /** Version 16 adds still or moving per minute of a day (section 0x56); everything else is left as it is. */
        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `minute_day` (`date` TEXT NOT NULL, `runs` TEXT NOT NULL, PRIMARY KEY(`date`))")
            }
        }

        /** Version 17 puts the stored step reminder times right ([remindersPutRight]); everything else is left as it is. */
        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) = changeReminders(db) { _, times -> remindersPutRight(times) }
        }

        /** Version 18 moves the stored step reminder times from UTC to the phone's clock on their day ([remindersToLocal]); everything else is left as it is. */
        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val zone = java.time.ZoneId.systemDefault()
                changeReminders(db) { date, times -> remindersToLocal(date, times, zone) }
            }
        }

        /** Every day's stored step reminder times as [change] gives them (its date and its times). */
        private fun changeReminders(db: SupportSQLiteDatabase, change: (String, String) -> String?) {
            val rows = mutableListOf<Pair<String, String>>()
            db.query("SELECT date, stepReminders FROM day WHERE stepReminders IS NOT NULL").use { c ->
                while (c.moveToNext()) rows += c.getString(0) to c.getString(1)
            }
            for ((date, times) in rows) db.execSQL("UPDATE day SET stepReminders = ? WHERE date = ?", arrayOf<Any?>(change(date, times), date))
        }

        /** What [MIGRATION_6_7] does, for a given zone. */
        fun nightsToLocal(db: SupportSQLiteDatabase, zone: java.time.ZoneId) {
            val rows = mutableListOf<NightRow>()
            db.query("SELECT date, fellAsleep, wokeUp, stages FROM night").use { c ->
                fun text(i: Int) = if (c.isNull(i)) null else c.getString(i)
                while (c.moveToNext()) rows += NightRow(c.getString(0), fellAsleep = text(1), wokeUp = text(2), stages = text(3))
            }
            for (n in rows.map { NightZone.toLocal(it, zone) }) {
                db.execSQL("UPDATE night SET fellAsleep = ?, wokeUp = ?, stages = ? WHERE date = ?", arrayOf<Any?>(n.fellAsleep, n.wokeUp, n.stages, n.date))
            }
        }

        /** Every migration, oldest first: the app and the tests open the file with the same list. */
        val MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)

        private val instances = java.util.concurrent.ConcurrentHashMap<String, HistoryDb>()

        /** The connected (else the last) watch's history: never another watch's. */
        fun get(context: Context): HistoryDb = forWatch(context, io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(context))

        /** The history of [watch], one database file per watch ([fileFor]); a watch [join]ed into another: that one's. */
        fun forWatch(context: Context, watch: String): HistoryDb {
            val app = context.applicationContext
            return open(app, fileFor(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(app), joinedInto(watch)))
        }

        /** The ids [join]ed into another in this run: a read that started under the old id stores into the watch's history. */
        private val joined = java.util.concurrent.ConcurrentHashMap<String, String>()

        /** The id whose history [watch] writes to: [watch], or the watch it was joined into (followed to the end). */
        internal fun joinedInto(watch: String): String {
            var w = watch
            repeat(8) { w = joined[w] ?: return w }
            return w
        }

        /**
         * An open file's key: its full path. The app has one data folder, but each Robolectric test gets its own; by name
         * alone a test reused another test's open file in another folder (HistoryJoinTest failed in some test orders).
         */
        private fun keyOf(app: Context, name: String): String = runCatching { app.getDatabasePath(name).path }.getOrDefault(name)

        private fun open(app: Context, name: String): HistoryDb = keyOf(app, name).let { key -> instances[key] ?: synchronized(this) {
            instances.getOrPut(key) {
                Room.databaseBuilder(app, HistoryDb::class.java, name).addMigrations(*MIGRATIONS).build()
            }
        } }

        /**
         * Watch [from] turned out to be watch [to] (paired again): the history written meanwhile to [from]'s file
         * joins [to]'s ([merge]) and [from]'s file is deleted. Call it before the stores merge
         * ([io.github.excusemi.pulsesquared.watch.WatchStore.mergeInto] keeps [to]'s file). Returns the rows that
         * joined; null when the two had no separate files.
         */
        fun join(context: Context, store: io.github.excusemi.pulsesquared.watch.WatchStore, from: String, to: String): Int? {
            val fromFile = store.get(from, FILE)?.value ?: return null
            val toFile = store.get(to, FILE)?.value ?: return null
            if (fromFile == toFile) return null
            val app = context.applicationContext
            // From now on [from]'s writes go to [to]'s file (a read that started before the answer stores after it).
            joined[from] = to
            val n = if (fromFile in app.databaseList()) merge(open(app, fromFile).dao(), open(app, toFile).dao()) else 0
            synchronized(this) { instances.remove(keyOf(app, fromFile))?.close() }
            app.deleteDatabase(fromFile)
            store.delete(from, FILE)
            return n
        }

        /**
         * The person deleted the data of removed watch [watch]: its history [files] are closed and deleted. Returns the
         * bytes they took.
         */
        fun delete(context: Context, watch: String, files: Collection<String>): Long {
            val app = context.applicationContext
            joined.entries.removeIf { it.key == watch || it.value == watch }
            var bytes = 0L
            for (f in files) {
                synchronized(this) { instances.remove(keyOf(app, f))?.close() }
                bytes += listOf("", "-wal", "-shm", "-journal").sumOf { s -> app.getDatabasePath(f + s).takeIf { it.isFile }?.length() ?: 0L }
                app.deleteDatabase(f)
            }
            return bytes
        }

        /**
         * What history [files] (of the app's files) hold together, for Removed watches. Throws when a file cannot be
         * read (never counted as empty). Blocking.
         */
        fun countsOf(context: Context, files: Collection<String>): io.github.excusemi.pulsesquared.watch.RemovedWatchData.History {
            val app = context.applicationContext
            val present = app.databaseList().toSet()
            return files.filter { it in present }.fold(io.github.excusemi.pulsesquared.watch.RemovedWatchData.History()) { sum, f ->
                val c = open(app, f).dao().counts()
                sum +io.github.excusemi.pulsesquared.watch.RemovedWatchData.History(c.days, c.firstDay, c.lastDay, c.nights, c.workouts, c.hrDays)
            }
        }

        /** Every row of history file [name], one of the app's files ([Context.databaseList]); null when it cannot be read. Blocking. */
        fun snapshotOf(context: Context, name: String): HistorySnapshot? {
            val app = context.applicationContext
            if (name !in app.databaseList()) return HistorySnapshot()
            return runCatching { open(app, name).dao().snapshot() }.getOrNull()
        }

        /**
         * The rows of file [from] that file [to] lacks ([HistorySnapshot.missingFrom]) into [to], in one transaction:
         * none of [to]'s rows changes. How many rows. Blocking.
         */
        fun mergeMissing(context: Context, from: String, to: String): Int {
            val app = context.applicationContext
            val source = snapshotOf(app, from) ?: error("$from cannot be read")
            val db = open(app, to)
            // Read and written in one transaction: a read storing meanwhile is not laid over.
            return db.runInTransaction<Int> {
                val missing = source.missingFrom(db.dao().snapshot())
                if (missing.rowCount() > 0) db.dao().restore(missing, replace = false)
                missing.rowCount()
            }
        }

        /** Every row of [from] into [to], as a new read would lay it ([HistoryDao.restore]); how many rows. */
        fun merge(from: HistoryDao, to: HistoryDao): Int {
            val s = from.snapshot()
            to.restore(s, replace = false)
            return s.days.size + s.hours.size + s.nights.size + s.hrSlots.size + s.spo2.size + s.workouts.size + s.laps.size + s.samples.size + s.routePoints.size + s.minuteDays.size
        }

        private const val FILE = "history.db"

        /**
         * The database file of [watch], kept with the watch's values so it moves with a re-paired watch. No watch yet:
         * an empty file of its own, never a watch's history.
         */
        fun fileFor(store: io.github.excusemi.pulsesquared.watch.WatchStore, watch: String): String {
            if (watch.isBlank()) return "health_history-none.db"
            store.get(watch, FILE)?.value?.let { return it }
            val name = "health_history-$watch.db"
            store.put(watch, FILE, name)
            return name
        }
    }
}
