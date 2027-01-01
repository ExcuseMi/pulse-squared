package io.github.excusemi.pulsesquared.events

import io.github.excusemi.pulsesquared.log.EventText
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A burst of events is one write of the history; what the app reads back after its process ended is written at once. */
class EventSaveDelayTest {
    @get:Rule val tmp = TemporaryFolder()

    private val writer = HandWriter()
    private val plugin = Actor.plugin("made_up", "Made up", "1.0")
    private val file get() = File(tmp.root, "events/events.jsonl")

    @Before fun setUp() {
        Events.install(null, Executor { it.run() })
        Events.clear()
        Events.sink = {}
        Events.install(file, writer)
    }

    @After fun reset() {
        Events.install(null, Executor { it.run() })
        Events.clear()
        Events.sink = { io.github.excusemi.pulsesquared.log.AppLog.eventLine(it) }
        writer.shutdownNow()
    }

    private fun plain() = Events.emit(EventKind.PLUGIN_ERROR_RECEIVED, plugin, watch = "A")!!

    /** The file's events, newest first: its lines are in the order the events came (new ones are added at its end). */
    private fun stored() = if (file.exists()) file.readLines().mapNotNull { EventJson.read(it)?.id }.asReversed() else emptyList()

    @Test fun aBurstIsOneWriteWithAllItsEvents() {
        val before = Events.saves.get()
        val ids = (1..40).map { plain().id }
        assertEquals("read back at once from memory", ids.reversed(), Events.query().map { it.id })
        assertEquals("nothing written yet", before, Events.saves.get())
        assertEquals("one write waits", listOf(Events.SAVE_DELAY_MS), writer.waiting.map { it.first })
        writer.tick()
        assertEquals(before + 1, Events.saves.get())
        assertEquals(ids.reversed(), stored())
        // The next event waits for a write of its own.
        val next = plain().id
        assertEquals(1, writer.waiting.size)
        writer.tick()
        assertEquals(next, stored().first())
        assertEquals(before + 2, Events.saves.get())
    }

    @Test fun asleepIsWrittenAtOnceWithTheEventsThatWaited() {
        val waited = plain().id
        val asleep = Events.emit(EventKind.SLEEP_STARTED, Actor.phone(), watch = "")!!.id
        assertEquals(listOf(asleep, waited), stored())
        val saves = Events.saves.get()
        writer.tick()
        assertEquals("the write that waited has nothing left to do", saves, Events.saves.get())
    }

    @Test fun whatIsReadBackAfterARestartIsWrittenAtOnce() {
        fun event(kind: EventKind, actor: Actor, fields: Map<String, EventField> = emptyMap()) = Event("x", kind, actor, 1L, "UTC", fields = fields)
        val watch = Actor.watch("A")
        for (kind in listOf(EventKind.SLEEP_STARTED, EventKind.SLEEP_STOPPED, EventKind.PHONE_ACTIVITY_CHANGED, EventKind.HOME_LEFT, EventKind.DRIVING_STOPPED, EventKind.HOLIDAY_STARTED))
            assertTrue(kind.name, Events.savedAtOnce(event(kind, Actor.phone())))
        for (kind in listOf(EventKind.WATCH_BUTTON_PRESSED, EventKind.WATCH_HEALTH_READ_DONE, EventKind.WAKEUP_ALARM_STOPPED, EventKind.AWAKE_CHECK_CONFIRMED, EventKind.AWAKE_CHECK_MISSED))
            assertTrue(kind.name, Events.savedAtOnce(event(kind, watch)))
        fun setting(change: EventText.Change) = event(EventKind.WATCH_SETTING_CHANGED, watch, mapOf(EventText.CHANGE to EventField(change.name)))
        assertTrue("changed on the watch", Events.savedAtOnce(setting(EventText.Change.WATCH)))
        assertTrue("written by the app: who changed it", Events.savedAtOnce(setting(EventText.Change.WRITE)))
        assertFalse(Events.savedAtOnce(setting(EventText.Change.FIRST)))
        for (kind in listOf(EventKind.PHONE_NOTIFICATION_RECEIVED, EventKind.WATCH_VALUES_CHANGED, EventKind.WATCH_SETTING_CHANGE_DONE, EventKind.CONDITION_CHANGED))
            assertFalse(kind.name, Events.savedAtOnce(event(kind, watch)))
    }

    @Test fun saveNowWritesWhatWaitsOnce() {
        val id = plain().id
        Events.saveNow()
        assertEquals(listOf(id), stored())
        val saves = Events.saves.get()
        Events.saveNow()
        writer.tick()
        assertEquals(saves, Events.saves.get())
    }

    @Test fun aWipeWithAWriteWaitingLeavesNothingBehind() {
        plain()
        Events.clear()
        writer.tick()
        assertEquals(emptyList<String>(), stored())
        assertEquals(emptyList<Event>(), Events.query())
    }

    @Test fun anotherFileGetsNothingOfTheOneBeforeAndLosesNothing() {
        val id = plain().id
        Events.install(null, Executor { it.run() })
        assertEquals("written before the change of file", listOf(id), stored())
        Events.clear()
        writer.tick()
        assertEquals("the old write leaves its file alone", listOf(id), stored())
    }

    /** The writer the app itself uses (none given): a wrong one would write each event at once, or never. */
    @Test fun theAppsOwnWriterWaitsAndThenWritesTheBurst() {
        try {
            Events.install(file)
            val saves = Events.saves.get()
            val from = System.nanoTime()
            val ids = (1..5).map { plain().id }
            while (Events.saves.get() == saves && System.nanoTime() - from < TimeUnit.SECONDS.toNanos(30)) Thread.sleep(20)
            val waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - from)
            assertTrue("written after $waited ms", waited >= Events.SAVE_DELAY_MS - 100)
            assertEquals("one write", saves + 1, Events.saves.get())
            assertEquals(ids.reversed(), stored())
        } finally {
            Events.install(null, Executor { it.run() })
        }
    }
}
