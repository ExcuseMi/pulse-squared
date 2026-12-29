package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugin.api.HeartRateSample
import io.github.excusemi.pulsesquared.plugin.api.HourRecord
import io.github.excusemi.pulsesquared.plugin.api.NightRecord
import io.github.excusemi.pulsesquared.plugin.api.OxygenReading
import io.github.excusemi.pulsesquared.plugin.api.WorkoutRecord
import io.github.excusemi.pulsesquared.plugin.healthconnect.DayZone
import io.github.excusemi.pulsesquared.plugin.healthconnect.RecordPlanner
import io.github.excusemi.pulsesquared.plugin.healthconnect.WriteLedger
import io.github.excusemi.pulsesquared.watch.WatchStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Four years of a watch worn day and night in the Health Connect plugin's real storage: its bounds are never reached. */
class HealthConnectLedgerYearTest {
    /** Four workouts a day for three years: the oldest leave, the last weeks stay, nothing is refused. */
    @Test fun manyWorkoutsNeverFillTheStorage() {
        val kv = TestMem()
        val refused = mutableListOf<String>()
        val store = WatchStorage(kv, WatchStore(kv), PluginNamespaces.perWatchPrefixOf("health_connect"), "gshock-aabbccddeeff") { refused += it }
        val planner = RecordPlanner(ZoneOffset.UTC) { java.time.Instant.parse("2040-01-01T00:00:00Z") }
        val first = LocalDate.parse("2026-01-01")
        var now = 0L
        val ledger = WriteLedger(store) { now }
        fun of(d: LocalDate) = planner.night(NightRecord(d, fellAsleep = d.atTime(0, 10), wokeUp = d.atTime(7, 0))) + (8..20 step 4).flatMap { h ->
            val start = d.atTime(h, 0).toInstant(ZoneOffset.UTC)
            planner.workout(WorkoutRecord("${start.toEpochMilli()}-5", start, start.plusSeconds(1800), 5, "Walking", distanceM = 2000.0, kcal = 100))
        }
        for (n in 0L until 3 * 365L) {
            val d = first.plusDays(n)
            now = d.atTime(22, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
            ledger.commit(ledger.pending(of(d)))
            ledger.prune(d.minusDays(14), emptyMap())
            assertEquals("$d", emptyList<String>(), refused)
        }
        val last = first.plusDays(3 * 365L - 1)
        assertEquals("the last weeks", emptyList<String>(), ledger.pending((0L..13L).flatMap { of(last.minusDays(it)) }).map { it.record.key })
        assertTrue(ledger.has("sleep/${last.minusDays(300)}"))
    }

    @Test fun yearsOfAllDayHeartRateFitTheStorage() {
        val kv = TestMem()
        val refused = mutableListOf<String>()
        val store = WatchStorage(kv, WatchStore(kv), PluginNamespaces.perWatchPrefixOf("health_connect"), "gshock-aabbccddeeff") { refused += it }
        val planner = RecordPlanner(ZoneOffset.UTC) { java.time.Instant.parse("2040-01-01T00:00:00Z") }
        var now = 0L
        val ledger = WriteLedger(store) { now }
        val first = LocalDate.parse("2026-01-01")
        fun heart(d: LocalDate, count: Int) = planner.heartRate((0 until count).map { HeartRateSample(d.atStartOfDay().plusMinutes(it * 2L), 50 + (it * 7 + d.dayOfYear) % 90) })
        var most = 0
        var afterYear = 0
        for (n in 0L until 4 * 365L) {
            val d = first.plusDays(n)
            now = d.atTime(22, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
            val start = d.atTime(18, 0).toInstant(ZoneOffset.UTC)
            val planned = planner.steps((7..23).map { HourRecord(d.atTime(it, 0), steps = 100 + it) }) + heart(d, 720) +
                planner.oxygen((0..5).map { OxygenReading(d.atTime(it, 14), 96) }) +
                planner.night(NightRecord(d, fellAsleep = d.atTime(0, 10), wokeUp = d.atTime(7, 0), breathing = 14f)) +
                planner.workout(WorkoutRecord("${start.toEpochMilli()}-5", start, start.plusSeconds(1800), 5, "Walking", distanceM = 2000.0, kcal = 100))
            ledger.keep(mapOf(d to DayZone(java.time.ZoneId.of("Europe/Brussels"))))
            ledger.commit(ledger.pending(planned))
            ledger.prune(d.minusDays(14), emptyMap())
            most = maxOf(most, store.keys().size)
            if (n == 364L) afterYear = kv.m.entries.sumOf { it.key.length + it.value.length }
        }
        val chars = kv.m.entries.sumOf { it.key.length + it.value.length }
        val hrChars = kv.m.entries.filter { "hrp" in it.key }.sumOf { it.key.length + it.value.length }
        // A normal sync: two days of heart rate read, one piece grown.
        val today = first.plusDays(4 * 365)
        ledger.commit(ledger.pending(heart(today, 400)))
        val times = (401..450).map { c ->
            val t = System.nanoTime()
            val p = ledger.pending(heart(today.minusDays(1), 720) + heart(today, c))
            ledger.commit(p)
            assertEquals("only the piece that grew", 1, p.size)
            System.nanoTime() - t
        }.sorted()
        println("LEDGER: after a year $afterYear characters, after four $chars (heart rate $hrChars), most $most of ${StorageRules.MAX_KEYS} keys; a sync's planning and ledger ${times[25] / 1000} us (median)")
        assertEquals("nothing refused", emptyList<String>(), refused)
        assertTrue("$most keys", most < StorageRules.MAX_KEYS)
        assertTrue("$hrChars characters of heart rate", hrChars < 20_000)
    }
}
