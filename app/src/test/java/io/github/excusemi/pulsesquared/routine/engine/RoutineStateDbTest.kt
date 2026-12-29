package io.github.excusemi.pulsesquared.routine.engine

import io.github.excusemi.pulsesquared.routine.model.Part
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The SQLite state: occurrences round trip, the claim moves once, runs and messages newest first, feeds, pruning. */
@RunWith(RobolectricTestRunner::class)
class RoutineStateDbTest {
    private lateinit var db: RoutineStateDb
    private val t0 = 1_800_000_000_000L

    @Before fun open() { db = RoutineStateDb(RuntimeEnvironment.getApplication(), name = null) }
    @After fun close() = db.close()

    private val o = Occurrence("r1", "all", "js:weather/precipitation", "spell:1", t0, 15, t0 - 900_000, t0, values = mapOf("start" to "1"), changedAt = t0)

    @Test fun occurrenceRoundTripAndClaim() {
        db.put(o)
        assertEquals(o, db.occurrence(o.id))
        assertEquals(listOf(o), db.occurrences("r1", setOf(OccState.PENDING)))
        assertTrue(db.claim(o.id, setOf(OccState.PENDING), o.copy(state = OccState.FIRED, run = "n1")))
        assertFalse("claimed once only", db.claim(o.id, setOf(OccState.PENDING, OccState.WAITING), o.copy(state = OccState.FIRED, run = "n2")))
        assertEquals("n1", db.occurrence(o.id)?.run)
        val moved = o.copy(instant = t0 + 60_000)
        db.put(o.copy(state = OccState.WAITING))
        assertTrue("a claim may move it to a new id", db.claim(o.id, setOf(OccState.WAITING), moved))
        assertNull(db.occurrence(o.id))
        assertEquals(moved, db.occurrence(moved.id))
    }

    @Test fun theFiringWatchIsKeptApartFromTheValues() {
        val w = o.copy(firedBy = "AA:00:00:00:00:01")
        db.put(w)
        assertEquals(w, db.occurrence(w.id))
        assertEquals(mapOf("start" to "1"), db.occurrence(w.id)?.values)
    }

    @Test fun runsMessagesFeeds() {
        db.addRun(Run("n1", "r1", "all", t0, "occ", RunEnd.HELD, Part.Condition(1), "condition:app:sleep/asleep"))
        db.addRun(Run("n2", "r1", "all", t0 + 1, "occ", RunEnd.FIRED, null, "", listOf(StepRecord("s1", true, "sent", 7), StepRecord("s2", null, "not_run")), mapOf("a" to "b")))
        assertEquals(listOf("n2", "n1"), db.runs("r1").map { it.id })
        assertEquals(listOf(StepRecord("s1", true, "sent", 7), StepRecord("s2", null, "not_run")), db.run("n2")?.steps)
        assertEquals(Part.Condition(1), db.run("n1")?.part)
        assertEquals(mapOf("a" to "b"), db.run("n2")?.values)
        db.addMessage(WatchMessageRecord(7, "k", "r1", "n2", "s1", "w1", t0, "sent", "T", "x", t0 + 1))
        assertEquals("T", db.messages("w1").single().title)
        // Only the one that waits for the mirror layer moves with it, never one of the routine queue.
        db.addMessage(WatchMessageRecord(0, "p", "r1", "n2", "s1", "all", t0, WatchMessageRecord.MIRROR_LATER, "P", "x", t0 + 1))
        db.addMessage(WatchMessageRecord(0, "p", "r1", "n2", "s1", "w2", t0, WatchMessageRecord.QUEUED, "Q", "x", t0 + 1))
        db.mirrored("p", "w1", WatchMessageRecord.SENT)
        assertEquals(WatchMessageRecord.SENT, db.messages("all").single().outcome)
        assertEquals(WatchMessageRecord.QUEUED, db.messages("w2").single().outcome)
        db.setOutcome("p", "w2", WatchMessageRecord.FAILED, 0)
        assertEquals(WatchMessageRecord.FAILED, db.messages("w2").single().outcome)
        db.putFeed("a/b", "[1]"); db.putFeed("a/b", "[2]")
        assertEquals(mapOf("a/b" to "[2]"), db.feeds())
    }

    @Test fun prune() {
        db.put(o.copy(state = OccState.FIRED))
        db.put(o.copy(source = "open"))
        repeat(205) { db.addRun(Run("n$it", "r1", "all", t0 + it, "occ", RunEnd.FIRED)) }
        db.prune(t0 + RoutineState.OCC_KEEP_MS + 1)
        assertEquals(listOf("open"), db.occurrences().map { it.source })
        assertEquals(RoutineState.RUNS_PER_ROUTINE, db.runs("r1", 1000).size)
        assertEquals("n204", db.runs("r1", 1).single().id)
    }

    /** A moment fired a minute ago stays, so the next plan sees it as done and does not fire it again. */
    @Test fun pruneKeepsRecentFired() {
        val fired = o.copy(state = OccState.FIRED, run = "n1")
        db.put(fired)
        db.prune(t0 + 60_000)
        assertEquals(OccState.FIRED, db.occurrence(fired.id)?.state)
    }

    /** What tells a notification that came back after a restart from a new one is in the database. */
    @Test fun whatAFiredNotificationToldIsKept() {
        val fired = o.copy(state = OccState.FIRED, values = mapOf("title" to "Pills", "text" to "Take one"), changedAt = t0 + 5)
        db.put(fired)
        val back = db.occurrences("r1").single()
        assertEquals(fired.values to t0 + 5, back.values to back.changedAt)
    }
}
