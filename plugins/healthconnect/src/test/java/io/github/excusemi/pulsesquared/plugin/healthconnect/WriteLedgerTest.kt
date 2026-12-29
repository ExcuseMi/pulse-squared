package io.github.excusemi.pulsesquared.plugin.healthconnect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class WriteLedgerTest {
    private val storageRule = Regex("[A-Za-z0-9._-]{1,200}")

    @Test fun storageKeysAreValidForEveryRecordKey() {
        val keys = listOf(
            "steps/2026-11-28T09:00", "hr/2026-11-28", "hr/2026-11-28T08:10+01:00", "rhr/2026-11-28", "spo2/2026-11-28", "spo2/2026-11-28T03:15:30",
            RecordPlanner.nightKey(LocalDate.parse("2026-11-28")), "resp/2026-11-28",
            RecordPlanner.workoutKey("1764320400000-12"), "kcal/1764320400000-12", "distance/1764320400000-12", "odd key_ü",
        )
        keys.forEach { assertTrue(WriteLedger.storageKey(it), storageRule.matches(WriteLedger.storageKey(it))) }
        assertEquals("written.sleep_2F2026-11-28", WriteLedger.storageKey("sleep/2026-11-28"))
        assertEquals("written.steps_2F2026-11-28T09_3A00", WriteLedger.storageKey("steps/2026-11-28T09:00"))
    }

    @Test fun differentRecordKeysNeverShareAStorageKey() {
        assertNotEquals(WriteLedger.storageKey("a/b"), WriteLedger.storageKey("a_2Fb"))
        assertNotEquals(WriteLedger.storageKey("a_b"), WriteLedger.storageKey("a/b"))
    }

    /**
     * Health Connect drops an update whose version is lower than the one it has, without an error. So the first write
     * after the ledger was lost (the app installed again) has a higher version than any before.
     */
    @Test fun aLostLedgerNeverWritesALowerVersion() {
        fun distance(m: Double) = listOf(PlannedDistance("distance/w1", Instant.EPOCH, Instant.EPOCH.plusSeconds(60), m))
        val ledger = WriteLedger(MemoryStorage()) { 1_000 }
        val versions = listOf(5000.0, 5100.0, 5200.0).map { m -> ledger.pending(distance(m)).also(ledger::commit).single().version }
        assertEquals("each change above the one before, also within the same moment", versions.sorted().distinct(), versions)
        val lost = WriteLedger(MemoryStorage()) { 2_000 }.pending(distance(6000.0)).single().version
        assertTrue("$lost after $versions", lost > versions.last())
    }

    /**
     * A session without its route (or a night without its stages) and without a ledger entry never replaces one that may
     * have it: below every version ever written, which began at 0. What changes later has the time.
     */
    @Test fun aFirstWriteThatKnowsLessReplacesNothing() {
        val at = Instant.EPOCH
        val route = listOf(PlannedLocation(at.plusSeconds(1), 56.0, 3.0))
        val walk = PlannedExercise("exercise/w1", at, at.plusSeconds(60), 79, "Walking")
        val night = PlannedSleep("sleep/1970-01-01", at, at.plusSeconds(60), emptyList())
        val stages = listOf(PlannedStage(at, at.plusSeconds(60), SleepKind.LIGHT))
        for ((bare, full) in listOf(walk to walk.copy(route = route), night to night.copy(stages = stages))) {
            val ledger = WriteLedger(MemoryStorage()) { 1_000 }
            val first = ledger.pending(listOf(bare))
            assertTrue("$first", first.single().version < 0)
            ledger.commit(first)
            assertEquals("not again", emptyList<Pending>(), ledger.pending(listOf(bare)))
            assertEquals("more arrives", 1_000L, ledger.pending(listOf(full)).single().version)
            assertEquals(1_000L, WriteLedger(MemoryStorage()) { 1_000 }.pending(listOf(full)).single().version)
        }
    }

    /** A clock set back does not lower the version of a record the ledger has. */
    @Test fun aClockSetBackStillRaisesTheVersion() {
        val storage = MemoryStorage()
        fun oxygen(p: Double) = listOf(PlannedOxygen("spo2/x", Instant.EPOCH, p))
        val first = WriteLedger(storage) { 9_000 }.run { pending(oxygen(95.0)).also(::commit).single().version }
        assertTrue(WriteLedger(storage) { 10 }.pending(oxygen(96.0)).single().version > first)
    }

    /** The ledger is kept: a record committed once is not pending again, under a storage that refuses bad keys. */
    @Test fun committedRecordsAreKeptAndNotWrittenAgain() {
        val storage = MemoryStorage()
        val ledger = WriteLedger(storage)
        val steps = PlannedSteps("steps/2026-11-28T09:00", Instant.parse("2026-11-28T09:00:00Z"), Instant.parse("2026-11-28T10:00:00Z"), 900)
        val oxygen = PlannedOxygen(RecordPlanner.dayOxygenKey(LocalDate.parse("2026-11-28")), Instant.parse("2026-11-28T23:59:59Z"), 97.0)
        val pending = ledger.pending(listOf(steps, oxygen))
        assertEquals(2, pending.size)
        ledger.commit(pending)
        assertEquals("no key refused", emptyList<String>(), storage.refused)
        assertEquals(emptyList<Pending>(), WriteLedger(storage).pending(listOf(steps, oxygen)))
        assertTrue(ledger.has(oxygen.key))
        assertEquals(HcRecords.ID_PREFIX, ledger.idPrefix(steps.key))

        ledger.forget(listOf(oxygen.key))
        assertEquals(emptyList<String>(), storage.refused)
        assertFalse(ledger.has(oxygen.key))
        assertTrue(ledger.has(steps.key))
    }

    /**
     * A full ledger: the oldest entries leave first, but those only the entry knows (a daily heart rate record, a record
     * under the old id prefix) after all others, else their records stay in Health Connect beside new ones. Never the last days.
     */
    @Test fun aFullLedgerLetsGoOfTheOldestAndLastOfWhatOnlyItKnows() {
        val storage = MemoryStorage()
        val first = LocalDate.parse("2020-01-01")
        fun night(n: Int) = WriteLedger.storageKey("sleep/${first.plusDays(n.toLong())}")
        val daily = WriteLedger.storageKey("hr/$first")
        val under = "5:fp:${HcRecords.ID_PREFIX}"
        // The two oldest nights are from before the rename: no prefix in the entry.
        storage.putAll((0 until WriteLedger.KEEP_KEYS - 1).associate { night(it) to if (it < 2) "5:fp" else under } + (daily to "5:fp:${HcRecords.ID_PREFIX}"))
        val now = first.plusDays(5_000).atTime(12, 0).toInstant(java.time.ZoneOffset.UTC)
        val ledger = WriteLedger(storage) { now.toEpochMilli() }
        val before = storage.keys()
        fun oxygen(n: Int) = PlannedOxygen("spo2/${first.plusDays(5_000)}T0$n:00", now, 95.0)
        ledger.commit(ledger.pending((1..3).map(::oxygen)))
        assertEquals(setOf(night(2), night(3), night(4)), before - storage.keys())

        // Nothing else is left: now they go too, oldest first, and not what was written in the last days.
        storage.putAll((5 until WriteLedger.KEEP_KEYS - 1).associate { night(it) to null })
        val recent = (0 until WriteLedger.KEEP_KEYS - 6).associate { WriteLedger.storageKey("steps/${first.plusDays(4_990L + it % 10)}T09:$it") to under }
        storage.putAll(recent)
        ledger.commit(ledger.pending((4..5).map(::oxygen)))
        assertEquals("the oldest day's", setOf(night(1)), storage.keys().filter { it == night(0) || it == night(1) || it == daily }.toSet())
        assertTrue(storage.keys().containsAll(recent.keys))
    }
}
