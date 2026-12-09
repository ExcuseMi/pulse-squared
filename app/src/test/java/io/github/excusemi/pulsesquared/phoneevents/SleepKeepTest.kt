package io.github.excusemi.pulsesquared.phoneevents

import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Asleep across an app restart: the kept state, and an old night's segment handed again after the restart. */
class SleepKeepTest {
    private val h = 3_600_000L
    private fun ev(kind: EventKind, at: Long) = Event("e$at", kind, Actor.phone(), at, "UTC")

    @Test fun aRecentKeptStateCountsWhenTheHistoryHasNothingNewer() {
        val now = 10 * h
        // The history lost the night's start (or was not read yet): asleep as kept 30 minutes ago.
        assertEquals(true, SleepKeep.decide(null, SleepKeep.Saved(true, now - h / 2), now))
        // The history's own start, older than the kept time: the kept state.
        assertEquals(true, SleepKeep.decide(ev(EventKind.SLEEP_STOPPED, now - 5 * h), SleepKeep.Saved(true, now - h), now))
        // Newer in the history: the history.
        assertEquals(false, SleepKeep.decide(ev(EventKind.SLEEP_STOPPED, now - 10 * 60_000), SleepKeep.Saved(true, now - h), now))
        // Kept more than 2 hours ago: the history, or nothing.
        assertNull(SleepKeep.decide(null, SleepKeep.Saved(true, now - 3 * h), now))
        assertEquals(true, SleepKeep.decide(ev(EventKind.SLEEP_STARTED, now - 6 * h), SleepKeep.Saved(false, now - 3 * h), now))
    }

    @Test fun theKeptStateIsReadBackAfterARestart() {
        val mem = object : io.github.excusemi.pulsesquared.watch.KeyValueStore {
            val m = HashMap<String, String>()
            override fun get(key: String) = m[key]
            override fun put(key: String, value: String) { m[key] = value }
            override fun delete(key: String) { m.remove(key) }
        }
        try {
            SleepKeep.store = mem
            SleepKeep.now = { 5 * h }
            SleepKeep.save(true)
            assertEquals("1|${5 * h}", mem.m[SleepKeep.KEY])
            // The new process: the same store, 40 minutes later.
            SleepKeep.now = { 5 * h + 40 * 60_000 }
            assertEquals(SleepKeep.Saved(true, 5 * h), SleepKeep.saved())
            assertEquals(true, SleepKeep.decide(null, SleepKeep.saved(), SleepKeep.now()))
        } finally {
            SleepKeep.store = null
            SleepKeep.now = System::currentTimeMillis
        }
    }

    @Test fun anOldNightsSegmentAfterARestartDoesNotWakeThePersonUp() {
        val got = ArrayList<EventKind>()
        val said = ArrayList<String>()
        val started = 30 * h
        val d = SleepDetector(asleepNow = { true }, lastStopMs = { 20 * h }, startedMs = { started }, log = { said += it }) { k, _: Map<String, EventField> -> got += k }
        // Last night's segment (ended at 15 h), handed again when the app registers after a restart at 32 h.
        d.onSegment(PhoneSignals.sleepSegment(8 * h, 15 * h, true), nowMs = 32 * h)
        assertTrue(got.isEmpty())
        assertEquals(1, said.size)
        // This night's own segment still ends it.
        d.onSegment(PhoneSignals.sleepSegment(30 * h, 37 * h, true), nowMs = 38 * h)
        assertEquals(listOf(EventKind.SLEEP_STOPPED), got)
        assertFalse(said.size > 1)
    }
}
