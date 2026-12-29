package io.github.excusemi.pulsesquared.plugin.healthconnect

import androidx.health.connect.client.records.NutritionRecord
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.FoodRecord
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** The app's food entries (plugin interface 0.4.27) as nutrition: written once, changed in place, deleted when removed, one record for every watch. */
class FoodNutritionTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-08T12:00:00Z"), ZoneOffset.UTC)
    private val day = LocalDate.parse("2026-12-08")
    private val range = HistoryRange.days(day, day)
    private val apple = FoodRecord("f1", Instant.parse("2026-12-08T08:00:00Z"), 52.0, "Apple", 1.0, "piece", protein = 0.3, carbs = 14.0, fat = 0.2, plugin = "js:calories")
    private val soup = FoodRecord("f2", Instant.parse("2026-12-08T11:30:00Z"), 180.0, plugin = "js:calories")

    @Test fun entriesAreWrittenChangedAndRemoved() = runTest {
        val host = FakeHost().apply { records[DataKind.Food] = listOf(apple, soup) }
        val sink = FakeSink()
        val writer = HealthWriter(host, sink, clock, host::log)
        writer.healthRead(H5600, range, setOf(DataKind.Food))
        assertEquals(listOf("food/f1", "food/f2"), sink.written.map { it.record.key })
        assertEquals(HealthWriter.FOOD_KEY, sink.writers.single().first.key)
        // Unchanged: nothing again. Changed: the same record, a new version.
        writer.healthRead(H5600, range, setOf(DataKind.Food))
        assertEquals(1, sink.batches.size)
        host.records[DataKind.Food] = listOf(apple.copy(kcal = 95.0))
        writer.healthRead(H5600, range, setOf(DataKind.Food))
        assertEquals(clock.millis() + 1, sink.batches.last().single().version)
        assertEquals(listOf(RecordType.NUTRITION to listOf("pulsesquared/food/food/f2")), sink.deleted)
        assertTrue(host.logs.last(), host.logs.last().startsWith("Health Connect: food 2026-12-08 to 2026-12-08: 1 written, 1 removed"))
    }

    /** After a change of time zone an entry is on the day beside: it stays, until the app has it no more. */
    @Test fun anEntryThatMovesToTheNextDayStays() = runTest {
        val late = FoodRecord("f3", Instant.parse("2026-12-08T23:30:00Z"), 90.0, plugin = "js:calories")
        val host = FakeHost().apply { records[DataKind.Food] = listOf(apple, late) }
        val sink = FakeSink()
        suspend fun read(zone: String) = HealthWriter(host, sink, Clock.fixed(Instant.parse("2026-12-09T12:00:00Z"), java.time.ZoneId.of(zone)), host::log).healthRead(H5600, range, setOf(DataKind.Food))
        read("UTC")
        read("Asia/Tokyo")
        assertEquals("on the 9th there", emptyList<Any>(), sink.deleted)
        host.records[DataKind.Food] = listOf(apple)
        read("Asia/Tokyo")
        assertEquals(listOf(RecordType.NUTRITION to listOf("pulsesquared/food/food/f3")), sink.deleted)
    }

    /** Two years of twelve entries a day: the days long ago are forgotten, the last weeks never, and the storage never refuses. */
    @Test fun oldFoodDaysAreForgotten() = runTest {
        val host = FakeHost(); val sink = FakeSink()
        val store = host.storage() as MemoryStorage
        fun of(d: LocalDate) = (8 until 20).map { FoodRecord("$d-$it", d.atTime(it, 0).toInstant(ZoneOffset.UTC), 100.0, plugin = "js:calories") }
        suspend fun read(d: LocalDate, food: List<FoodRecord>, now: LocalDate = d) {
            host.records[DataKind.Food] = food
            HealthWriter(host, sink, Clock.fixed(now.atTime(22, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC), host::log).healthRead(H5600, HistoryRange.days(d, d), setOf(DataKind.Food))
        }
        val last = day.plusDays(729)
        for (n in 0L..729L) read(day.plusDays(n), of(day.plusDays(n)))
        assertEquals(emptyList<String>(), store.refused)
        assertTrue("${store.map.size} keys", store.map.size < 1500)
        sink.batches.clear()
        read(last.minusDays(60), of(last.minusDays(60)).drop(1), last)
        assertEquals("known: only the delete", emptyList<Any>(), sink.batches)
        assertEquals(listOf("pulsesquared/food/food/${last.minusDays(60)}-8"), sink.deleted.last().second)
    }

    @Test fun noPermissionNoNutrition() = runTest {
        val host = FakeHost().apply { records[DataKind.Food] = listOf(apple) }
        val sink = FakeSink(allowed = RecordType.entries.toSet() - RecordType.NUTRITION)
        HealthWriter(host, sink, clock, host::log).healthRead(H5600, range, setOf(DataKind.Food))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun anEntryIsANutritionRecordWithItsMacros() {
        val p = PlannedNutrition("food/f1", apple.time, apple.kcal, apple.name, apple.protein, apple.carbs, apple.fat)
        val r = HcRecords.toRecord(Pending(p, 2), "ignored", null, ZoneOffset.UTC) as NutritionRecord
        assertEquals(52.0, r.energy!!.inKilocalories, 0.001)
        assertEquals("Apple", r.name)
        assertEquals(14.0, r.totalCarbohydrate!!.inGrams, 0.001)
        assertEquals(apple.time.plusSeconds(60), r.endTime)
        assertEquals("pulsesquared/food/food/f1", r.metadata.clientRecordId)
        val plain = HcRecords.toRecord(Pending(PlannedNutrition("food/f2", soup.time, 180.0, null, null, null, null), 0), "x", null, ZoneOffset.UTC) as NutritionRecord
        assertNull(plain.protein)
    }
}
