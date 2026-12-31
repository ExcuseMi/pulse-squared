package io.github.excusemi.pulsesquared.insights

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import io.github.excusemi.pulsesquared.history.NightRow
import java.time.DayOfWeek
import kotlinx.coroutines.flow.Flow

/**
 * One morning's readiness, key = ISO date of the morning. [score] null: not enough history ([nights] of [needed]).
 * The why line is made from the values when shown, so it reads in the app's language. [sentAtMs]: on the watch.
 */
@Entity(tableName = "readiness")
data class ReadinessRow(
    @PrimaryKey val date: String,
    val score: Int? = null,
    val asleepMin: Int = 0,
    val usualMin: Int? = null,
    val hrDelta: Int? = null,
    val hrSource: String? = null,
    val awakeMin: Int? = null,
    val drag: String? = null,
    val nights: Int? = null,
    val needed: Int? = null,
    val sentAtMs: Long? = null,
) {
    fun result(): ReadinessResult =
        if (score == null) ReadinessResult.NotEnough(asleepMin, nights ?: 0, needed ?: Readiness.MIN_NIGHTS)
        else ReadinessResult.Score(score, asleepMin, usualMin ?: asleepMin, hrDelta, hrSource?.let { runCatching { HrSource.valueOf(it) }.getOrNull() },
            awakeMin, drag?.let { runCatching { Drag.valueOf(it) }.getOrNull() })

    /**
     * [result] of a row made from the watch's [night]; null when it was made from the phone's sleep, as versions up to
     * 0.1.508 did without a night: another time asleep, and never a heart rate of the night.
     */
    fun resultFor(night: NightRow): ReadinessResult? =
        result().takeIf { it !is ReadinessResult.Score || it.hrSource == HrSource.NIGHT || it.asleepMin == night.totalMin }

    companion object {
        /** The row of [r] for [date]; null for no night. */
        fun of(date: String, r: ReadinessResult): ReadinessRow? = when (r) {
            ReadinessResult.NoNight -> null
            is ReadinessResult.NotEnough -> ReadinessRow(date, asleepMin = r.asleepMin, nights = r.nights, needed = r.needed)
            is ReadinessResult.Score -> ReadinessRow(date, r.score, r.asleepMin, r.usualMin, r.hrDelta, r.hrSource?.name, r.awakeMin, r.drag?.name)
        }
    }
}

/** The insights of the week before [monday] (ISO date): [items] as [WeekCodec] writes them, empty = much like the week before. */
@Entity(tableName = "week")
data class WeekRow(
    @PrimaryKey val monday: String,
    val items: String = "",
    val sentAtMs: Long? = null,
)

/** The week's insights as one text: "SLEEP:-40:3,4;STEPS:1200:6000". Pure. */
object WeekCodec {
    fun encode(items: List<WeekInsight>): String = items.joinToString(";") { i ->
        when (i) {
            is WeekInsight.Sleep -> "SLEEP:${i.diffMin}:${i.days.joinToString(",") { it.value.toString() }}"
            is WeekInsight.Bedtime -> "BED:${i.spreadMin}:${i.beforeMin}"
            is WeekInsight.Steps -> "STEPS:${i.diff}:${i.before}"
            is WeekInsight.RestHr -> "HR:${i.diff}"
            is WeekInsight.Workouts -> "WORKOUTS:${i.count}:${i.before}"
        }
    }

    fun decode(text: String): List<WeekInsight> = text.split(';').filter { it.isNotBlank() }.mapNotNull { row ->
        val p = row.split(':')
        fun n(i: Int) = p.getOrNull(i)?.toIntOrNull()
        runCatching {
            when (p[0]) {
                "SLEEP" -> WeekInsight.Sleep(n(1)!!, p.getOrNull(2).orEmpty().split(',').mapNotNull { it.toIntOrNull()?.let(DayOfWeek::of) })
                "BED" -> WeekInsight.Bedtime(n(1)!!, n(2)!!)
                "STEPS" -> WeekInsight.Steps(n(1)!!, n(2)!!)
                "HR" -> WeekInsight.RestHr(n(1)!!)
                "WORKOUTS" -> WeekInsight.Workouts(n(1)!!, n(2)!!)
                else -> null
            }
        }.getOrNull()
    }
}

@Dao
interface InsightsDao {
    @Query("SELECT * FROM readiness WHERE date = :date") fun readiness(date: String): ReadinessRow?
    @Query("SELECT * FROM readiness WHERE date = :date") fun watchReadiness(date: String): Flow<ReadinessRow?>
    @Query("SELECT * FROM readiness ORDER BY date") fun allReadiness(): List<ReadinessRow>
    @Query("SELECT * FROM readiness ORDER BY date") fun watchAllReadiness(): Flow<List<ReadinessRow>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putReadiness(row: ReadinessRow)
    @Query("DELETE FROM readiness WHERE date = :date") fun deleteReadiness(date: String)

    @Query("SELECT * FROM week WHERE monday = :monday") fun week(monday: String): WeekRow?
    @Query("SELECT * FROM week WHERE monday = :monday") fun watchWeek(monday: String): Flow<WeekRow?>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putWeek(row: WeekRow)
}

/** Readiness per morning and the insights per week: a database of its own, so the watch history is left as it is. */
@Database(entities = [ReadinessRow::class, WeekRow::class], version = 1, exportSchema = false)
abstract class InsightsDb : RoomDatabase() {
    abstract fun dao(): InsightsDao

    companion object {
        const val NAME = "insights.db"
        @Volatile private var instance: InsightsDb? = null

        fun get(context: Context): InsightsDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, InsightsDb::class.java, NAME).build().also { instance = it }
        }
    }
}
