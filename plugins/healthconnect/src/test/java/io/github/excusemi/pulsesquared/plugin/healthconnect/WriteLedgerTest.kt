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
            "steps/2026-11-28T09:00", "hr/2026-11-28", "rhr/2026-11-28", "spo2/2026-11-28", "spo2/2026-11-28T03:15:30",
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
}
