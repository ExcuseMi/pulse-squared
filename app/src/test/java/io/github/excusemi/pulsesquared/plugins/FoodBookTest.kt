package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.backup.AppDataArchive
import io.github.excusemi.pulsesquared.backup.AppDataContent
import io.github.excusemi.pulsesquared.backup.ArchiveManifest
import io.github.excusemi.pulsesquared.backup.ArchiveRead
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.FoodDao
import io.github.excusemi.pulsesquared.history.FoodDayTotal
import io.github.excusemi.pulsesquared.history.FoodRow
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.DayRecord
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.FoodEntry
import io.github.excusemi.pulsesquared.plugin.api.FoodRecord
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** The app's food entries (plugin interface 0.4.27): checked, owned by their writer, summed per day, exported. Made-up meals. */
class FoodBookTest {
    /** food.db in memory. */
    class MemDao : FoodDao {
        val rows = linkedMapOf<String, FoodRow>()
        override fun put(row: FoodRow) { rows[row.id] = row }
        override fun putAll(rows: List<FoodRow>) = rows.forEach(::put)
        override fun byId(id: String) = rows[id]
        override fun delete(id: String) = if (rows.remove(id) != null) 1 else 0
        override fun between(fromMs: Long, toMs: Long) = rows.values.filter { it.timeMs in fromMs until toMs }.sortedBy { it.timeMs }
        override fun all() = rows.values.sortedBy { it.timeMs }
        override fun dayTotals(from: String, to: String) =
            rows.values.filter { it.date in from..to }.groupBy { it.date }.map { (d, l) -> FoodDayTotal(d, l.sumOf { it.kcal }) }.sortedBy { it.date }
        override fun clear() = rows.clear()
    }

    private val now = Instant.parse("2026-12-08T12:00:00Z").toEpochMilli()
    private var n = 0
    private val logs = mutableListOf<String>()
    private val changed = mutableListOf<Set<LocalDate>>()
    private val dao = MemDao()
    private val book = FoodBook(dao, { ZoneOffset.UTC }, { now }, { "id${++n}" }, { logs += it }, { changed += it })
    private fun at(t: String) = Instant.parse(t)

    @Test fun aPluginChangesAndRemovesOnlyItsOwn() {
        val id = (book.add("js:calories", "Calories", FoodEntry(at("2026-12-08T08:00:00Z"), 52.0, "Apple"), null) as PluginResult.Ok).value
        val other = (book.add("js:other", "Other", FoodEntry(at("2026-12-08T09:00:00Z"), 300.0), null) as PluginResult.Ok).value
        assertEquals(FailReason.INVALID, (book.update("js:calories", "Calories", other, FoodEntry(at("2026-12-08T09:00:00Z"), 1.0)) as PluginResult.Failed).reason)
        assertEquals(FailReason.INVALID, (book.remove("js:calories", "Calories", other) as PluginResult.Failed).reason)
        assertEquals(300.0, dao.rows.getValue(other).kcal, 0.0)
        assertTrue(book.update("js:calories", "Calories", id, FoodEntry(at("2026-12-07T20:00:00Z"), 95.0, "Apple")) is PluginResult.Ok)
        assertEquals("2026-12-07", dao.rows.getValue(id).date)
        assertTrue(book.remove("js:calories", "Calories", id) is PluginResult.Ok)
        assertNull(dao.rows[id])
        assertEquals(
            listOf(
                "Food: Calories added an entry (id1, 52 kcal)", "Food: Other added an entry (id2, 300 kcal)",
                "Food: Calories changed an entry (id1, 52 to 95 kcal)", "Food: Calories removed an entry (id1)",
            ),
            logs,
        )
        assertEquals(listOf(LocalDate.parse("2026-12-08"), LocalDate.parse("2026-12-07")), changed[2].toList())
    }

    @Test fun aBadEntryIsRefused() {
        fun no(e: FoodEntry) = (book.add("js:a", "A", e, null) as PluginResult.Failed).message
        val t = at("2026-12-08T08:00:00Z")
        assertEquals("food: kcal from 0 to 20000", no(FoodEntry(t, -1.0)))
        assertEquals("food: kcal from 0 to 20000", no(FoodEntry(t, Double.NaN)))
        assertEquals("food: a time within a year back and a day ahead", no(FoodEntry(at("2026-12-10T08:00:00Z"), 1.0)))
        assertEquals("food: a name of at most 100 characters", no(FoodEntry(t, 1.0, "x".repeat(101))))
        assertEquals("food: protein, carbs and fat from 0 to 5000 g", no(FoodEntry(t, 1.0, fat = -2.0)))
        assertTrue(dao.rows.isEmpty())
    }

    @Test fun theDaysHaveTheirEatenTotalOnlyForAFoodReader() {
        book.add("js:a", "A", FoodEntry(at("2026-12-07T08:00:00Z"), 400.4, "Porridge"), null)
        book.add("js:b", "B", FoodEntry(at("2026-12-07T19:00:00Z"), 700.0, "Pasta"), null)
        book.add("js:a", "A", FoodEntry(at("2026-12-08T08:00:00Z"), 250.0), null)
        val rows = object : HistoryRecords.Rows {
            override fun days() = listOf(DayRow("2026-12-07", steps = 9000, kcal = 650))
            override fun hours() = emptyList<io.github.excusemi.pulsesquared.history.HourRow>()
            override fun hrSlots(date: String) = emptyList<io.github.excusemi.pulsesquared.history.HrSlotRow>()
            override fun nights() = emptyList<io.github.excusemi.pulsesquared.history.NightRow>()
            override fun workouts() = emptyList<io.github.excusemi.pulsesquared.history.WorkoutRow>()
            override fun food(range: HistoryRange) = book.records(range)
            override fun eaten(first: LocalDate, last: LocalDate) = book.dayTotals(first, last)
        }
        val range = HistoryRange.days(LocalDate.parse("2026-12-06"), LocalDate.parse("2026-12-08"))
        val days = HistoryRecords.read(rows, DataKind.Days, range, ZoneOffset.UTC)
        assertEquals(listOf(DayRecord(LocalDate.parse("2026-12-07"), steps = 9000, kcal = 650, eatenKcal = 1100), DayRecord(LocalDate.parse("2026-12-08"), eatenKcal = 250)), days)
        val food: List<FoodRecord> = HistoryRecords.read(rows, DataKind.Food, range, ZoneOffset.UTC)
        assertEquals(listOf("Porridge", "Pasta", null), food.map { it.name })
        assertEquals(listOf("js:a", "js:b", "js:a"), food.map { it.plugin })
        // Without the food read the total is left out; with it, it stays.
        assertNull(AccessGuard.record(PluginAccess(reads = setOf(DataUse.STEPS)), days[0]).eatenKcal)
        assertEquals(1100, AccessGuard.record(PluginAccess(reads = setOf(DataUse.STEPS, DataUse.FOOD)), days[0]).eatenKcal)
        assertTrue(AccessGuard.mayRead(PluginAccess(reads = setOf(DataUse.FOOD)), DataKind.Food))
        assertTrue(!AccessGuard.mayRead(PluginAccess(reads = DataUse.ALL), DataKind.Food))
    }

    @Test fun theExportCarriesTheEntriesAsJsonAndCsv() {
        book.add("js:a", "A", FoodEntry(at("2026-12-08T08:00:00Z"), 52.0, "Apple, red", 1.0, "piece", 0.3, 14.0, 0.2), null)
        book.add("js:a", "A", FoodEntry(at("2026-12-08T09:00:00Z"), 120.0), null)
        val manifest = ArchiveManifest(AppDataArchive.FORMAT, "test", now, emptyList(), 0, 0, emptyList(), food = 2)
        val out = java.io.ByteArrayOutputStream()
        AppDataArchive.write(out, AppDataContent(manifest, emptyMap(), emptyMap(), food = dao.all()))
        val back = (AppDataArchive.read(java.io.ByteArrayInputStream(out.toByteArray())) as ArchiveRead.Ok).content
        assertEquals(dao.all(), back.food)
        assertEquals(2, back.manifest.food)
        val csv = AppDataArchive.foodCsv(dao.all()).lines()
        assertEquals("id,time,date,kcal,name,amount,unit,protein,carbs,fat,plugin,watch", csv[0])
        assertEquals("id1,2026-12-08T08:00:00Z,2026-12-08,52,\"Apple, red\",1,piece,0.3,14,0.2,js:a,", csv[1])
    }
}
