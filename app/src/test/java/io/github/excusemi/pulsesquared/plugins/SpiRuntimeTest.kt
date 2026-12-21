package io.github.excusemi.pulsesquared.plugins

import io.mockk.mockk
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import io.github.excusemi.pulsesquared.plugin.api.ConnectionKind
import io.github.excusemi.pulsesquared.plugin.api.Control
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.Delivery
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginNeeds
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The plugin interface's runtime guards: revoked hosts, blocked and cancelled callbacks, limits. */
class SpiRuntimeTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lines: MutableList<String> = CopyOnWriteArrayList()
    private val w = WatchId("gshock-aabbccddeeff")

    @After fun tearDown() = scope.cancel()

    private open class Fake(
        open val pid: String,
        override val access: PluginAccess = PluginAccess(reads = DataUse.entries.toSet(), controls = Control.entries.toSet()),
        val start: suspend () -> Unit = {},
        val handle: suspend (WatchEvent) -> Unit = {},
    ) : WatchPlugin {
        override val id: String get() = pid
        override val name: String get() = pid
        override val version = "1"
        override val apiVersion = PluginApi.VERSION
        val seen: MutableList<WatchEvent> = CopyOnWriteArrayList()
        @Volatile var running = false
        @Volatile var deactivatedWhileRunning: Boolean? = null
        override suspend fun activate(host: PluginHost) = start()
        override suspend fun deactivate() { deactivatedWhileRunning = running }
        override suspend fun onEvent(event: WatchEvent) { handle(event); seen += event }
    }

    private class Revocable : PluginHost by mockk<PluginHost>(relaxed = true), RevocableHost {
        @Volatile var revoked = false
        override fun revoke() { revoked = true }
    }

    private fun runtime(limits: PluginLimits = PluginLimits(graceMs = 300), hosts: MutableList<Revocable> = mutableListOf(), dropped: MutableList<String> = mutableListOf(), restartable: Set<String> = emptySet()) =
        PluginRuntime(scope, hostFor = { Revocable().also { hosts += it } }, log = { n, l -> lines += "$n: $l" }, limits = limits,
            dropCommands = { dropped += it }, restartable = { it in restartable })


    // The host a plugin holds is revoked when it stops.
    @Test fun stoppingRevokesThePluginsHost() = runBlocking {
        val hosts = mutableListOf<Revocable>()
        val rt = runtime(hosts = hosts)
        rt.register(listOf(Fake("p")))
        rt.activate("p")
        assertFalse(hosts.single().revoked)
        rt.deactivate("p")
        assertTrue("the kept host is revoked", hosts.single().revoked)
        rt.activate("p")
        assertEquals("a new host per activation", 2, hosts.size)
        assertFalse(hosts[1].revoked)
    }

    @Test fun theSchedulerAnswersStoppedForADroppedWrite() = runBlocking {
        val s = CommandScheduler(scope, connected = { false }, transferRunning = { false })
        val r = async { s.submit("p", w, Delivery.Now, "x") { CommandScheduler.DONE } }
        assertEquals(CommandScheduler.NOT_CONNECTED, r.await())
        val parked = async { s.submit("p", w, Delivery.NextConnection(), "x") { CommandScheduler.DONE } }
        assertEquals(CommandScheduler.QUEUED, parked.await())
        assertEquals(1, s.parkedCount("p"))
        s.drop("p")
        assertEquals(0, s.parkedCount("p"))
    }

    // A plugin blocked in activate (not suspending) holds only its own start.
    @Test fun aBlockedStartDoesNotHoldTheOtherPlugins() = runBlocking {
        val inside = CompletableDeferred<Unit>()
        val sleepy = Fake("sleepy", start = { inside.complete(Unit); Thread.sleep(3_000) })
        val quick = Fake("quick")
        val rt = runtime(PluginLimits(activateTimeoutMs = 200, graceMs = 1_500))
        rt.register(listOf(sleepy, quick))
        val first = scope.async { rt.activate("sleepy") }
        withTimeout(2_000) { inside.await() }
        val t0 = System.currentTimeMillis()
        assertTrue(rt.activate("quick"))
        val took = System.currentTimeMillis() - t0
        assertTrue("the second plugin started in $took ms", took < 1_000)
        assertFalse(first.await())
        assertEquals(PluginState.Failed("blocked while starting"), rt.state("sleepy"))
    }

    @Test fun aCallbackBlockedInAnEventTurnsThePluginOffAtOnce() = runBlocking {
        val p = Fake("stuck", handle = { Thread.sleep(2_000) })
        val rt = runtime(PluginLimits(eventTimeoutMs = 100, graceMs = 200, stopWaitMs = 100))
        rt.register(listOf(p))
        rt.activate("stuck")
        rt.dispatch(WatchEvent.Disconnected(w))
        until("turned off") { rt.state("stuck") is PluginState.Failed }
        assertTrue(lines.toString(), lines.any { it.contains("blocked") })
    }

    // A callback still running at stop: the plugin is not left half stopped, deactivate runs once it ended.
    @Test fun aBlockedPluginIsDeactivatedOnceItsCallbackEnds() = runBlocking {
        lateinit var p: Fake
        p = Fake("stuck", handle = { p.running = true; try { Thread.sleep(800) } finally { p.running = false } })
        val rt = runtime(PluginLimits(eventTimeoutMs = 100, graceMs = 100, stopWaitMs = 100))
        rt.register(listOf(p))
        rt.activate("stuck")
        rt.dispatch(WatchEvent.Disconnected(w))
        until("turned off") { rt.state("stuck") is PluginState.Failed }
        assertFalse("no new start while the callback runs", rt.activate("stuck"))
        until("deactivated") { p.deactivatedWhileRunning != null }
        assertEquals(false, p.deactivatedWhileRunning)
        assertTrue(lines.toString(), lines.any { it.contains("the callback ended, deactivated") })
        assertTrue("started again by hand", rt.activate("stuck"))
    }

    // A built-in runtime has no switch: blocked, it starts again after its callback ended; past its budget a block turns it off.
    @Test fun aRestartableRuntimeStartsAgainAfterOneBlock() = runBlocking {
        lateinit var p: Fake
        var starts = 0
        p = Fake("runtime", start = { starts++ }, handle = { p.running = true; try { Thread.sleep(500) } finally { p.running = false } })
        val rt = runtime(PluginLimits(eventTimeoutMs = 100, graceMs = 100, stopWaitMs = 100, restartsPerWindow = 1), restartable = setOf("runtime"))
        rt.register(listOf(p))
        rt.activate("runtime")
        rt.dispatch(WatchEvent.Disconnected(w))
        until("started again") { starts == 2 && rt.state("runtime") == PluginState.Active }
        assertEquals(false, p.deactivatedWhileRunning)
        assertTrue(lines.toString(), lines.none { it.contains("turned off") })
        rt.dispatch(WatchEvent.Disconnected(w))
        until("turned off the second time") { rt.state("runtime") is PluginState.Failed }
        assertEquals(2, starts)
    }

    // Review 12-18 04-M3: the one restart was never given back; within the budget a second block starts it again too.
    @Test fun aRestartableRuntimeStartsAgainWithinItsBudget() = runBlocking {
        lateinit var p: Fake
        var starts = 0
        p = Fake("runtime", start = { starts++ }, handle = { p.running = true; try { Thread.sleep(300) } finally { p.running = false } })
        val rt = runtime(PluginLimits(eventTimeoutMs = 100, graceMs = 100, stopWaitMs = 100, restartsPerWindow = 2), restartable = setOf("runtime"))
        rt.register(listOf(p))
        rt.activate("runtime")
        rt.dispatch(WatchEvent.Disconnected(w))
        until("started again") { starts == 2 && rt.state("runtime") == PluginState.Active }
        rt.dispatch(WatchEvent.Disconnected(w))
        until("started a third time") { starts == 3 && rt.state("runtime") == PluginState.Active }
        rt.dispatch(WatchEvent.Disconnected(w))
        until("turned off past the budget") { rt.state("runtime") is PluginState.Failed }
    }

    // Review 12-18 04-M3 follow-up: past its budget the runtime was off until the process ended; after the window its next event starts it.
    @Test fun aRestartableRuntimePastItsBudgetStartsAgainAfterTheWindow() = runBlocking {
        lateinit var p: Fake
        var starts = 0
        p = Fake("runtime", start = { starts++ }, handle = { p.running = true; try { Thread.sleep(300) } finally { p.running = false } })
        val rt = runtime(PluginLimits(eventTimeoutMs = 100, graceMs = 100, stopWaitMs = 100, restartsPerWindow = 1, restartWindowMs = 1_500), restartable = setOf("runtime"))
        rt.register(listOf(p))
        rt.activate("runtime")
        rt.dispatch(WatchEvent.Disconnected(w))
        until("started again") { starts == 2 && rt.state("runtime") == PluginState.Active }
        rt.dispatch(WatchEvent.Disconnected(w))
        until("off past the budget") { rt.state("runtime") is PluginState.Failed }
        // Within the window an event does not start it.
        rt.dispatch(WatchEvent.Connected(w, ConnectionKind.USER))
        delay(200)
        assertTrue(rt.state("runtime") is PluginState.Failed)
        delay(1_500)
        rt.dispatch(WatchEvent.Connected(w, ConnectionKind.USER))
        until("started after the window") { starts == 3 && rt.state("runtime") == PluginState.Active }
        assertTrue(lines.toString(), lines.any { it.contains("started again: the hour after its blocks passed") })
    }

    @Test fun theRestartBudgetComesBackAfterItsWindow() {
        val b = RestartBudget(max = 2, windowMs = 1_000)
        assertTrue(b.take(0))
        assertTrue(b.take(100))
        assertFalse(b.take(500))
        assertTrue(b.take(1_000))
        assertFalse(b.take(1_050))
        assertTrue(b.take(5_000))
        assertEquals(6_000L, RestartBudget(max = 1, windowMs = 1_000).also { it.take(5_000) }.freeAt(5_500))
        assertEquals(null, RestartBudget(max = 1, windowMs = 1_000).also { it.take(5_000) }.freeAt(6_000))
    }

    // The plugin's own CancellationException is a failure, not the end of its queue.
    @Test fun aPluginsOwnCancellationIsCountedAndTheQueueGoesOn() = runBlocking {
        var first = true
        val p = Fake("c", handle = { if (first) { first = false; throw kotlinx.coroutines.CancellationException("its own job") } })
        val rt = runtime()
        rt.register(listOf(p))
        rt.activate("c")
        rt.dispatch(WatchEvent.Disconnected(w))
        rt.dispatch(WatchEvent.Connected(w, ConnectionKind.USER))
        until("the second event arrived") { p.seen.size == 1 }
        assertEquals(PluginState.Active, rt.state("c"))
        assertTrue(lines.any { it.contains("Disconnected failed") })
    }

    // Deactivate never runs while onEvent does.
    @Test fun deactivateWaitsForARunningEvent() = runBlocking {
        lateinit var p: Fake
        p = Fake("slowstop", handle = {
            p.running = true
            try { awaitCancellation() } finally { withContext(NonCancellable) { delay(300) }; p.running = false }
        })
        val rt = runtime()
        rt.register(listOf(p))
        rt.activate("slowstop")
        rt.dispatch(WatchEvent.Disconnected(w))
        until("onEvent runs") { p.running }
        rt.deactivate("slowstop")
        assertEquals(false, p.deactivatedWhileRunning)
    }

    // Time in host calls does not count against the callback's limit.
    @Test fun timeInAHostCallDoesNotCount() = runBlocking {
        lateinit var rt: PluginRuntime
        val p = Fake("waits", handle = { rt.enterHost("waits"); try { delay(400) } finally { rt.exitHost("waits") } })
        rt = runtime(PluginLimits(eventTimeoutMs = 150, graceMs = 300))
        rt.register(listOf(p))
        rt.activate("waits")
        rt.dispatch(WatchEvent.Disconnected(w))
        until("handled") { p.seen.size == 1 }
        assertTrue(lines.toString(), lines.none { it.contains("failed") })
    }

    @Test fun aCancelledCallersWriteIsNeverWrittenLater() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var lateRan = false
        val s = CommandScheduler(scope, connected = { true }, transferRunning = { false })
        val holder = async { s.submit("a", w, Delivery.Now, "hold") { gate.await(); CommandScheduler.DONE } }
        delay(50)
        val caller = scope.launch { s.submit("b", w, Delivery.Now, "late") { lateRan = true; CommandScheduler.DONE } }
        delay(50)
        assertEquals(1, s.queuedCount("b"))
        caller.cancel()
        delay(50)
        assertEquals(0, s.queuedCount("b"))
        gate.complete(Unit)
        holder.await()
        delay(100)
        assertFalse(lateRan)
    }

    @Test fun aPluginsQueueIsBounded() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val s = CommandScheduler(scope, connected = { true }, transferRunning = { false }, maxQueuedPerPlugin = 3)
        val holder = scope.async { s.submit("a", w, Delivery.Now, "hold") { gate.await(); CommandScheduler.DONE } }
        delay(50)
        val waiting = (1..3).map { scope.async { s.submit("a", w, Delivery.Now, "w$it") { CommandScheduler.DONE } } }
        delay(50)
        val over = s.submit("a", w, Delivery.Now, "over") { CommandScheduler.DONE }
        assertEquals(FailReason.BUSY, (over as PluginResult.Failed).reason)
        gate.complete(Unit)
        holder.await(); waiting.forEach { it.await() }
    }

    @Test fun aHugeKeepTimeDoesNotExpireAtOnce() = runBlocking {
        var up = false
        var ran = false
        val s = CommandScheduler(scope, connected = { up }, transferRunning = { false })
        assertEquals(CommandScheduler.QUEUED, s.submit("a", w, Delivery.NextConnection(keepMillis = Long.MAX_VALUE), "x") { ran = true; CommandScheduler.DONE })
        up = true
        s.onConnected(w)
        until("written at the connection") { ran }
    }

    // Events during activate are queued, a Connected seen then is not sent twice.
    @Test fun eventsDuringTheStartAreQueued() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val p = Fake("late", start = { gate.await() })
        val rt = runtime()
        rt.register(listOf(p))
        val starting = scope.async { rt.activate("late") }
        delay(50)
        rt.dispatch(WatchEvent.Connected(w, ConnectionKind.WATCH))
        rt.dispatch(WatchEvent.Disconnected(w))
        rt.dispatch(WatchEvent.Connected(w, ConnectionKind.WATCH))
        gate.complete(Unit)
        assertTrue(starting.await())
        rt.dispatchTo("late", WatchEvent.Connected(w, ConnectionKind.USER))
        until("three events") { p.seen.size == 3 }
        delay(100)
        assertEquals(listOf("Connected", "Disconnected", "Connected"), p.seen.map { it.javaClass.simpleName })
        assertEquals(ConnectionKind.WATCH, (p.seen.last() as WatchEvent.Connected).kind)
    }

    // A need the declaration does not cover counts for nothing.
    @Test fun healthReadsNeedAHealthKind() = runBlocking {
        val rt = runtime()
        rt.register(listOf(Fake("phone", access = PluginAccess(reads = setOf(DataUse.PHONE)))))
        rt.activate("phone")
        rt.declareNeeds("phone", PluginNeeds(healthReads = true))
        assertFalse(rt.needs().healthReads)
    }

    // The id is the one read at registration.
    @Test fun aPluginWhoseIdChangesKeepsItsFirstId() = runBlocking {
        val dropped = mutableListOf<String>()
        val p = object : Fake("first") { var now = "first"; override val pid: String get() = now }
        val rt = runtime(dropped = dropped)
        rt.register(listOf(p))
        p.now = "other"
        assertTrue(rt.activate("first"))
        rt.deactivate("first")
        assertEquals(listOf("first"), dropped)
    }

    @Test fun reservedIdsAreSkipped() {
        val rt = runtime()
        rt.register(listOf(Fake("app"), Fake("webhooks"), Fake("ok")))
        assertEquals(listOf("ok"), rt.ids())
    }

    // A wake-up when its interval passed, never more often.
    @Test fun aPluginIsWokenOnItsInterval() = runBlocking {
        val p = Fake("timer")
        val q = Fake("quiet")
        val rt = runtime()
        rt.register(listOf(p, q))
        rt.activate("timer"); rt.activate("quiet")
        rt.declareNeeds("timer", PluginNeeds(wakeEveryMinutes = 5))
        assertEquals("at least 15 minutes", 15, rt.needs().wakeEveryMinutes)
        val t = 1_000_000_000L
        assertEquals(listOf("timer"), rt.wake(t))
        assertEquals(emptyList<String>(), rt.wake(t + 10 * 60_000))
        assertEquals(listOf("timer"), rt.wake(t + 15 * 60_000))
        until("two wake-ups") { p.seen.count { it == WatchEvent.Wake } == 2 }
        assertTrue(q.seen.none { it == WatchEvent.Wake })
    }

    // Turned on while its watch connects: told at its start, the session's own Connected after it is not a second one.
    @Test fun aPluginToldAtItsStartIsNotToldTwice() = runBlocking {
        val p = Fake("twice")
        val rt = runtime()
        rt.register(listOf(p))
        assertTrue(rt.activate("twice"))
        rt.dispatchTo("twice", WatchEvent.Connected(w, ConnectionKind.USER))
        rt.dispatch(WatchEvent.Connected(w, ConnectionKind.USER))
        rt.dispatch(WatchEvent.Disconnected(w))
        rt.dispatch(WatchEvent.Connected(w, ConnectionKind.WATCH))
        until("three events") { p.seen.size == 3 }
        delay(100)
        assertEquals(listOf("Connected", "Disconnected", "Connected"), p.seen.map { it.javaClass.simpleName })
    }

    // A watch whose link went down (its session kept) or whose session ended is told Connected again when it is back.
    @Test fun aLinkDownLetsTheNextConnectedThrough() = runBlocking {
        val p = Fake("again")
        val rt = runtime()
        rt.register(listOf(p))
        assertTrue(rt.activate("again"))
        rt.dispatch(WatchEvent.Connected(w, ConnectionKind.USER))
        rt.forgetConnected(w)
        rt.dispatch(WatchEvent.Connected(w, ConnectionKind.WATCH))
        until("two events") { p.seen.size == 2 }
        assertEquals(ConnectionKind.WATCH, (p.seen.last() as WatchEvent.Connected).kind)
    }
}
