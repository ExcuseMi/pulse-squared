package io.github.excusemi.pulsesquared.history

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * One food entry a plugin wrote (plugin interface 0.4.27): app data, the person's, of no watch ([watch] only says which
 * one the plugin wrote it for). [date] is the local day of [timeMs] when it was written, for the day totals. [plugin]
 * is the writer (`plugin:<id>` or `js:<id>`): only it changes or removes the entry.
 */
@Entity(tableName = "food", indices = [Index("date"), Index("timeMs")])
data class FoodRow(
    @PrimaryKey val id: String,
    val timeMs: Long,
    val date: String,
    val kcal: Double,
    val name: String? = null,
    val amount: Double? = null,
    val unit: String? = null,
    val protein: Double? = null,
    val carbs: Double? = null,
    val fat: Double? = null,
    val plugin: String,
    val watch: String? = null,
    val savedAtMs: Long = 0,
)

/** One day's eaten energy ([FoodDao.dayTotals]). */
data class FoodDayTotal(val date: String, val kcal: Double)

@Dao
interface FoodDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun put(row: FoodRow)
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putAll(rows: List<FoodRow>)
    @Query("SELECT * FROM food WHERE id = :id") fun byId(id: String): FoodRow?
    @Query("DELETE FROM food WHERE id = :id") fun delete(id: String): Int
    @Query("SELECT * FROM food WHERE timeMs >= :fromMs AND timeMs < :toMs ORDER BY timeMs") fun between(fromMs: Long, toMs: Long): List<FoodRow>
    @Query("SELECT * FROM food ORDER BY timeMs") fun all(): List<FoodRow>
    @Query("SELECT date, SUM(kcal) AS kcal FROM food WHERE date >= :from AND date <= :to GROUP BY date ORDER BY date") fun dayTotals(from: String, to: String): List<FoodDayTotal>
    @Query("DELETE FROM food") fun clear()
}

/**
 * The food entries, one file for the app (food is the person's, not a watch's). Version 1; a later column comes with
 * its migration like [HistoryDb]'s. In the databases folder, so Android's backup has it; the export has it as
 * food.json and food.csv ([io.github.excusemi.pulsesquared.backup.AppDataArchive]).
 */
@Database(entities = [FoodRow::class], version = 1, exportSchema = false)
abstract class FoodDb : RoomDatabase() {
    abstract fun dao(): FoodDao

    companion object {
        const val NAME = "food.db"

        @Volatile private var instance: FoodDb? = null

        fun get(context: Context): FoodDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, FoodDb::class.java, NAME).build().also { instance = it }
        }
    }
}
