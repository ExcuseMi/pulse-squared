package io.github.excusemi.pulsesquared.events

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Field 0.1.520: every save wrote the whole history, up to 1,000 events per watch, 12 to 58 times an hour at 170 ms
 * each. A save adds the new events as lines; the file is written whole only when it must be.
 */
class EventStoreAppendTest {
    @get:Rule val tmp = TemporaryFolder()

    private val actor = Actor.plugin("home_assistant", "Home Assistant", "0.1.3")
    private val file get() = File(tmp.root, "events/events.jsonl")

    private fun event(i: Int, watch: String = "A") = Event("e$i", EventKind.PLUGIN_ERROR_RECEIVED, actor, createdAt = 1_000L + i, zone = "UTC", watch = watch)

    /** Newest first, as the app keeps them. */
    private fun events(range: IntRange) = range.map(::event).asReversed()

    @Test fun aSaveAddsOnlyTheNewEvents() {
        val store = EventStore(file)
        store.save(events(1..50), now = 5_000)
        assertEquals("the first save writes the file", 1, store.rewrites)
        val first = file.readLines()
        for (n in 51..60) store.save(events(1..n), now = 5_000)
        assertEquals("ten saves of one new event: ten lines added, the file not written again", 1 to 10, store.rewrites to store.appends)
        assertEquals("the lines before stay as they are", first, file.readLines().take(50))
        assertEquals(60, file.readLines().size)
        store.save(events(1..60), now = 5_000)
        assertEquals("nothing new: nothing written", 1 to 10, store.rewrites to store.appends)
        assertEquals("a restart reads them newest first", events(1..60), EventStore(file).load(now = 5_000))
        // Two events of one millisecond: the one that came later is the newer one, after a restart too.
        val twins = listOf(event(62).copy(createdAt = 2_000), event(61).copy(createdAt = 2_000))
        store.save(twins.drop(1) + events(1..60), now = 5_000)
        store.save(twins + events(1..60), now = 5_000)
        assertEquals(listOf("e62", "e61", "e60"), EventStore(file).load(now = 5_000).take(3).map { it.id })
    }

    @Test fun aRestartGoesOnAddingLines() {
        EventStore(file).save(events(1..20), now = 5_000)
        val store = EventStore(file)
        assertEquals(events(1..20), store.load(now = 5_000))
        store.save(events(1..21), now = 5_000)
        assertEquals(0 to 1, store.rewrites to store.appends)
        assertEquals(events(1..21), EventStore(file).load(now = 5_000))
    }

    @Test fun eventsNoLongerKeptLeaveTheFileWhenItHoldsTwiceTheKept() {
        val store = EventStore(file, maxPerWatch = 10)
        var kept = store.bound(events(1..10), now = 5_000)
        store.save(kept, now = 5_000)
        for (n in 11..19) {
            kept = store.bound(events(1..n), now = 5_000)
            store.save(kept, now = 5_000)
            assertEquals("what a restart reads is what is kept, with the old lines still in the file", kept, EventStore(file, maxPerWatch = 10).load(now = 5_000))
        }
        assertEquals("nine lines added", 1 to 9, store.rewrites to store.appends)
        assertEquals(19, file.readLines().size)
        kept = store.bound(events(1..20), now = 5_000)
        store.save(kept, now = 5_000)
        assertEquals("twice the kept lines: written whole", 2, store.rewrites)
        assertEquals("oldest first, as the events came", kept.asReversed().map { EventJson.write(it) }, file.readLines())
    }

    @Test fun aFileWithOldLinesIsWrittenWholeOnceADay() {
        val store = EventStore(file, maxPerWatch = 100)
        store.save(events(1..100), now = 5_000)
        store.save(store.bound(events(1..101), now = 5_000), now = 5_000 + EventStore.REWRITE_EVERY_MS - 1)
        assertEquals(1 to 1, store.rewrites to store.appends)
        store.save(store.bound(events(1..102), now = 5_000), now = 5_000 + EventStore.REWRITE_EVERY_MS)
        assertEquals(2 to 1, store.rewrites to store.appends)
        assertEquals(100, file.readLines().size)
    }

    @Test fun aClearedHistoryIsGoneFromTheFileAtOnce() {
        val store = EventStore(file)
        store.save(events(1..5), now = 5_000)
        store.save(emptyList(), now = 5_000)
        assertEquals(emptyList<String>(), file.readLines())
        store.save(events(6..6), now = 5_000)
        assertEquals(events(6..6), EventStore(file).load(now = 5_000))
    }

    @Test fun aLineCutOffByACrashCostsOnlyItself() {
        val store = EventStore(file)
        store.save(events(1..3), now = 5_000)
        file.appendText("{\"id\":\"e4\",\"kind\":\"PLUGIN_ERR")
        store.save(events(1..3) .let { listOf(event(5)) + it }, now = 5_000)
        assertEquals(listOf("e5", "e3", "e2", "e1"), EventStore(file).load(now = 5_000).map { it.id })
    }
}
