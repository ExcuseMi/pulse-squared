package io.github.excusemi.pulsesquared.plugins

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import io.github.excusemi.pulsesquared.plugins.CommandScheduler.Companion.DONE
import io.github.excusemi.pulsesquared.plugins.CommandScheduler.Companion.NOT_CONNECTED
import io.github.excusemi.pulsesquared.plugins.CommandScheduler.Companion.QUEUED
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.Delivery
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.events.ActorType
import io.github.excusemi.pulsesquared.events.EventFilter
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.RecentWords
import io.github.excusemi.pulsesquared.ui.recent.RecentText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class CommandSchedulerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val w = WatchId("gshock-aabbccddeeff")
    private val other = WatchId("gshock-112233445566")
    private val lines: MutableList<String> = Collections.synchronizedList(mutableListOf())

    @After fun tearDown() = scope.cancel()

    private fun scheduler(
        connected: (WatchId) -> Boolean = { true },
        transfer: () -> Boolean = { false },
        clock: () -> Long = System::currentTimeMillis,
        timeoutMs: Long = 2_000,
        busyMs: Long = 2_000,
    ) = CommandScheduler(scope, connected, transfer, { p, l -> lines += "$p: $l" }, clock, timeoutMs, busyMs, pollMs = 5)

    @Test fun commandsFromTwoPluginsNeverRunAtTheSameTimeAndTakeTurns() = runBlocking {
        val s = scheduler()
        val running = AtomicInteger(0)
        var overlap = false
        val order: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val gate = CompletableDeferred<Unit>()
        fun work(name: String): suspend () -> WriteResult = {
            if (running.incrementAndGet() > 1) overlap = true
            if (name == "a1") gate.await()
            delay(5)
            order += name
            running.decrementAndGet()
            DONE
        }
        val first = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { s.submit("a", w, Delivery.Now, "a1", work = work("a1")) }
        delay(50) // a1 runs and holds the queue
        val rest = listOf("a2", "a3", "b1", "b2", "b3").map { n -> async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { s.submit(n.take(1), w, Delivery.Now, n, work = work(n)) } }
        delay(50)
        gate.complete(Unit)
        (rest + first).awaitAll().forEach { assertEquals(DONE, it) }
        assertTrue("two writes ran at once", !overlap)
        assertEquals(listOf("a1", "b1", "a2", "b2", "a3", "b3"), order.toList())
    }

    @Test fun nothingRunsDuringATransferAndALongTransferGivesBusy() = runBlocking {
        var transfer = true
        val s = scheduler(transfer = { transfer }, busyMs = 100)
        assertEquals(FailReason.BUSY, (s.submit("a", w, Delivery.Now, "x") { DONE } as PluginResult.Failed).reason)
        val ran = async { s.submit("a", w, Delivery.Now, "y") { DONE } }
        delay(30)
        transfer = false
        assertEquals(DONE, ran.await())
    }

    @Test fun aWatchThatIsNotConnectedGivesNotConnected() = runBlocking {
        val s = scheduler(connected = { false })
        var ran = false
        assertEquals(NOT_CONNECTED, s.submit("a", w, Delivery.Now, "x") { ran = true; DONE })
        assertTrue(!ran)
    }

    @Test fun aWriteThatHangsEndsWithAFailureAndTheNextOneStillRuns() = runBlocking {
        val s = scheduler(timeoutMs = 50)
        val r = s.submit("a", w, Delivery.Now, "x") { awaitCancellation() }
        assertTrue(r is PluginResult.Failed)
        assertEquals(DONE, s.submit("b", w, Delivery.Now, "y") { DONE })
    }

    @Test fun aThrowingWriteIsAFailureNotACrash() = runBlocking {
        val s = scheduler()
        assertTrue(s.submit("a", w, Delivery.Now, "x") { error("boom") } is PluginResult.Failed)
        assertEquals(DONE, s.submit("a", w, Delivery.Now, "y") { DONE })
    }

    @Test fun nextConnectionWritesWaitForTheirWatchAndRunWhenItConnects() = runBlocking {
        val up = mutableSetOf<WatchId>()
        val s = scheduler(connected = { it in up })
        val ran: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val later = Delivery.NextConnection(key = "face")
        assertEquals(QUEUED, s.submit("a", w, later, "face 1") { ran += "face 1"; DONE })
        assertEquals(QUEUED, s.submit("a", w, later, "face 2") { ran += "face 2"; DONE })
        assertEquals(QUEUED, s.submit("a", w, Delivery.NextConnection(), "note") { ran += "note"; DONE })
        assertEquals(QUEUED, s.submit("a", other, Delivery.NextConnection(), "other") { ran += "other"; DONE })
        up += w
        s.onConnected(w)
        withTimeout(2_000) { while (ran.size < 2) delay(5) }
        delay(50)
        assertEquals("the newer write of the same key replaced the older one; the other watch's waits", listOf("face 2", "note"), ran.toList())
        assertEquals(1, s.parkedCount())
    }

    @Test fun anExpiredNextConnectionWriteIsDroppedWithALine() = runBlocking {
        var now = 0L
        val up = mutableSetOf<WatchId>()
        val s = scheduler(connected = { it in up }, clock = { now })
        var ran = false
        s.submit("a", w, Delivery.NextConnection(keepMillis = 1_000), "note") { ran = true; DONE }
        now = 5_000
        up += w
        s.onConnected(w)
        delay(50)
        assertTrue(!ran)
        assertTrue(lines.any { it.contains("expired") })
    }

    @Test fun aStoppedPluginsWritesAreDropped() = runBlocking {
        val s = scheduler(connected = { false })
        s.submit("a", w, Delivery.NextConnection(), "note") { DONE }
        s.drop("a")
        assertEquals(0, s.parkedCount("a"))
    }

    /**
     * The link is up but the watch is not ready for writes (its setup not done): a write for the next connection waits
     * for it, never fails with "not connected".
     */
    @Test fun aWriteThatFindsTheWatchNotReadyWaitsForTheNextConnection() = runBlocking {
        val s = scheduler()
        var ready = false
        val runs = AtomicInteger(0)
        val work: suspend () -> WriteResult = { runs.incrementAndGet(); if (ready) DONE else NOT_CONNECTED }
        assertEquals(QUEUED, s.submit("ha", w, Delivery.NextConnection(key = "face"), "settings watch_face", work = work))
        assertEquals(1, s.parkedCount("ha"))
        assertEquals("a write for now still says so", NOT_CONNECTED, s.submit("ha", w, Delivery.Now, "settings x", work = work))
        ready = true
        s.onConnected(w)
        withTimeout(2_000) { while (runs.get() < 3) delay(5) }
        assertEquals(0, s.parkedCount("ha"))
    }

    /** A command that waits behind a LifeLog transfer (40 s and more) says so in the log, once. */
    @Test fun aWriteWaitingForATransferSaysSoOnce() = runBlocking {
        var transfer = true
        val s = scheduler(transfer = { transfer })
        val r = async { s.submit("ha", w, Delivery.Now, "settings watch_face", work = { DONE }) }
        withTimeout(2_000) { while (lines.none { it.contains("waits") }) delay(5) }
        transfer = false
        assertEquals(DONE, r.await())
        assertEquals(lines.toString(), 1, lines.count { it.contains("settings watch_face waits: a transfer holds the watch") })
    }

    /** Each write is a request event and a result event with its correlation id; the Recent words are the result's rendering. */
    @Test fun eachWriteIsARequestAndAResultWithItsRecentWords() = runBlocking {
        Events.clear()
        val s = CommandScheduler(scope, { true }, { false })
        s.submit("ha", w, Delivery.Now, "settings light_duration", request = EventKind.WATCH_SETTING_CHANGE_REQUESTED,
            fields = RecentWords.settingFields(mapOf("light_duration" to "long")), reason = "User went outside") { DONE }
        s.submit(CommandScheduler.HOST, w, Delivery.Now, "read values", request = EventKind.WATCH_READ_REQUESTED) { DONE }
        s.submit("ha", w, Delivery.Now, "notification", request = EventKind.WATCH_NOTIFICATION_REQUESTED) { PluginResult.Failed(FailReason.INTERNAL, "IllegalStateException") }
        val all = Events.query(EventFilter(watch = w.key)).reversed()
        assertEquals(
            listOf("WATCH_SETTING_CHANGE_REQUESTED", "WATCH_SETTING_CHANGE_DONE", "WATCH_READ_REQUESTED", "WATCH_READ_DONE", "WATCH_NOTIFICATION_REQUESTED", "WATCH_NOTIFICATION_FAILED"),
            all.map { it.kind.name },
        )
        assertEquals(listOf("ha: Light duration: Long", "ha: Notification failed: an error in the app"),
            RecentText.rows(all.reversed()).reversed().map { "${it.actor.id}: ${EventText.line(it)}" })
        for ((req, res) in all.chunked(2).map { it[0] to it[1] }) {
            assertEquals(req.id, res.correlationId)
            assertEquals(req.actor, res.actor)
        }
        assertEquals("a plugin's write: actor PLUGIN with its id", ActorType.PLUGIN to "ha", all[0].actor.type to all[0].actor.id)
        assertEquals("the host's own read: the app", ActorType.APP, all[2].actor.type)
        assertEquals("User went outside", all[1].reason)
        assertEquals("no reason: absent", null, all[3].reason)
    }

    /** A write asked while the watch is away waits for the next connection; its times show the wait. */
    @Test fun aWriteQueuedWhileDisconnectedIsCarriedOutLaterAndItsTimesSaySo() = runBlocking {
        Events.clear()
        var t = 1_000L
        var connected = false
        Events.clock = { t }
        try {
            val s = scheduler(connected = { connected }, clock = { t })
            val fields = RecentWords.settingFields(mapOf("light_duration" to "long"))
            assertEquals(QUEUED, s.submit("ha", w, Delivery.NextConnection(), "settings light_duration", request = EventKind.WATCH_SETTING_CHANGE_REQUESTED, fields = fields) { DONE })
            t = 61_000L
            connected = true
            s.onConnected(w)
            withTimeout(2_000) { while (Events.query(EventFilter(kinds = setOf(EventKind.WATCH_SETTING_CHANGE_DONE))).size < 2) delay(5) }
            val (done, parked) = Events.query(EventFilter(kinds = setOf(EventKind.WATCH_SETTING_CHANGE_DONE)))
            val req = Events.query(EventFilter(kinds = setOf(EventKind.WATCH_SETTING_CHANGE_REQUESTED))).single()
            assertEquals("Light duration: Long, at the next connection", EventText.line(parked))
            assertEquals(null, parked.executedAt)
            assertEquals("Light duration: Long", EventText.line(done))
            assertEquals(req.createdAt, done.queuedAt)
            assertEquals(61_000L, done.startedAt)
            assertEquals(61_000L, done.executedAt)
            assertTrue(req.createdAt < done.executedAt!!)
            assertEquals(req.id, done.correlationId)
        } finally {
            Events.clock = System::currentTimeMillis
        }
    }
}
