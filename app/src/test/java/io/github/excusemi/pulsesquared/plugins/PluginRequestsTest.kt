package io.github.excusemi.pulsesquared.plugins

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.EventFilter
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.plugin.api.Control
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.Delivery
import io.github.excusemi.pulsesquared.plugin.api.EventQuery
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.RequestContext
import io.github.excusemi.pulsesquared.plugin.api.WatchCommand
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A plugin's reason and cause reach the request event; a chain too deep is refused; a subscription gets the context. */
class PluginRequestsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val w = WatchId("gshock-aabbccddeeff")
    private val all = PluginAccess(reads = DataUse.entries.toSet(), controls = Control.entries.toSet())
    private val note = WatchNotification(NotificationKind.GENERIC, "app", "t", "x")

    @Before fun setUp() {
        Events.install(null, Executor { it.run() })
        Events.clear()
        Events.sink = {}
    }

    @After fun tearDown() {
        scope.cancel()
        Events.clear()
        Events.sink = { io.github.excusemi.pulsesquared.log.AppLog.eventLine(it) }
    }

    private open class P(override val access: PluginAccess, override val id: String = "home_assistant") : WatchPlugin {
        override val name = "Home Assistant"
        override val version = "1"
        override val apiVersion = PluginApi.VERSION
        val seen: MutableList<WatchEvent> = CopyOnWriteArrayList()
        override suspend fun activate(host: PluginHost) {}
        override suspend fun deactivate() {}
        override suspend fun onEvent(event: WatchEvent) { seen += event }
    }

    private fun hub(): PluginHub = mockk<PluginHub>(relaxed = true).also { h ->
        every { h.scheduler } returns CommandScheduler(scope, connected = { true }, transferRunning = { false })
        io.github.excusemi.pulsesquared.plugins.TestSources().install(h)
        every { h.runtime } returns PluginRuntime(scope, hostFor = { mockk(relaxed = true) }, log = { _, _ -> })
        every { h.capsOf(any()) } returns emptySet()
        every { h.connectedWatch() } returns w
        every { h.isConnected(any()) } answers { firstArg<io.github.excusemi.pulsesquared.plugin.api.WatchId>() == w }
        every { h.watchName(any()) } returns "CASIO GBX-H5600"
        // The one watch is the first watch: its plugins are on for it.
        every { h.kv.get(any()) } answers { if (firstArg<String>() == "per_watch_owner") w.key else null }
        coEvery { h.showNotification(any(), any()) } returns CommandScheduler.DONE
        coEvery { h.writeSettings(any(), any(), any()) } returns CommandScheduler.DONE
        every { h.actorOf(any()) } answers { Actor.plugin(firstArg(), "Home Assistant", "1") }
        coEvery { h.refreshValues(any(), any(), any(), any()) } returns CommandScheduler.DONE
    }

    private fun requests(kind: EventKind) = Events.query(EventFilter(kinds = setOf(kind)))

    @Test fun theReasonOfAPluginReachesTheRequestAndItsResult() = runBlocking {
        val host = AppPluginHost(hub(), P(all))
        host.command(w, WatchCommand.ChangeSettings(mapOf("step_goal" to 8000)), Delivery.Now, RequestContext(reason = "  User went outside  "))
        assertEquals("User went outside", requests(EventKind.WATCH_SETTING_CHANGE_REQUESTED).single().reason)
        assertEquals("User went outside", requests(EventKind.WATCH_SETTING_CHANGE_DONE).single().reason)
        host.notify(w, note, Delivery.Now, RequestContext(reason = "door bell"))
        assertEquals("door bell", requests(EventKind.WATCH_NOTIFICATION_REQUESTED).single().reason)
    }

    @Test fun withoutAReasonThereIsNone() = runBlocking {
        val host = AppPluginHost(hub(), P(all))
        host.notify(w, note)
        host.notify(w, note, Delivery.Now, RequestContext(reason = " "))
        assertTrue(requests(EventKind.WATCH_NOTIFICATION_REQUESTED).all { it.reason == null })
        assertEquals(2, requests(EventKind.WATCH_NOTIFICATION_REQUESTED).size)
    }

    @Test fun aReactionNamesItsCauseAndAChainTooDeepIsNeverWritten() = runBlocking {
        val h = hub()
        val host = AppPluginHost(h, P(all))
        val cause = Events.emit(EventKind.WATCH_BUTTON_PRESSED, Actor.watch(w.key), watch = w.key)!!
        host.notify(w, note, Delivery.Now, RequestContext(causedBy = cause.id))
        val req = requests(EventKind.WATCH_NOTIFICATION_REQUESTED).single()
        assertEquals(cause.id, req.causedBy)
        assertEquals(1, req.depth)
        coVerify(exactly = 1) { h.showNotification(any(), any()) }
        // A chain of reactions at the limit: one more is refused before anything is written.
        var last = cause
        repeat(Events.MAX_DEPTH) { last = Events.emit(EventKind.PLUGIN_STATUS_CHANGED, Actor.plugin("x", "X", null), mapOf(EventText.MESSAGE to EventField("r")), causedBy = last.id)!! }
        assertEquals(Events.MAX_DEPTH, last.depth)
        val refused = host.notify(w, note, Delivery.Now, RequestContext(causedBy = last.id)) as PluginResult.Failed
        assertEquals(FailReason.INVALID, refused.reason)
        coVerify(exactly = 1) { h.showNotification(any(), any()) }
    }

    @Test fun aReceivedNotificationIsAFactAndTheRequestItCausedWithTheReason() = runBlocking {
        val h = hub()
        val host = AppPluginHost(h, P(all))
        val secret = WatchNotification(NotificationKind.MESSAGE, "Doorbell", "Front door", "Someone rang")
        val r = host.notificationReceived(w, secret, Delivery.Now, RequestContext(reason = "User went outside"))
        assertTrue(r is PluginResult.Ok)
        val fact = requests(EventKind.NOTIFICATION_RECEIVED).single()
        assertEquals(io.github.excusemi.pulsesquared.events.ActorType.PLUGIN, fact.actor.type)
        assertEquals("home_assistant", fact.actor.id)
        assertEquals(w.key, fact.watch)
        assertEquals("Doorbell", fact.fields[EventText.APP]?.value)
        assertEquals("MESSAGE", fact.fields[EventText.TYPE]?.value)
        assertEquals(EventText.SENT, fact.fields[EventText.ROUTED]?.value)
        assertTrue("never the words: ${fact.fields}", fact.fields.values.none { "Front door" in it.value.toString() || "rang" in it.value.toString() })
        val req = requests(EventKind.WATCH_NOTIFICATION_REQUESTED).single()
        assertEquals(fact.id, req.causedBy)
        assertEquals(fact.depth + 1, req.depth)
        assertEquals("User went outside", req.reason)
        assertEquals("User went outside", requests(EventKind.WATCH_NOTIFICATION_DONE).single().reason)
        coVerify(exactly = 1) { h.showNotification(w, secret) }
        assertNull("the fact has no Recent row of its own", EventText.line(fact))
    }

    @Test fun aReceivedNotificationWithoutTheControlOrTooDeepIsNeitherAFactNorSent() = runBlocking {
        val h = hub()
        val none = AppPluginHost(h, P(PluginAccess(reads = DataUse.entries.toSet())))
        assertEquals(FailReason.NOT_DECLARED, (none.notificationReceived(w, note, Delivery.Now) as PluginResult.Failed).reason)
        var last = Events.emit(EventKind.WATCH_BUTTON_PRESSED, Actor.watch(w.key), watch = w.key)!!
        repeat(Events.MAX_DEPTH) { last = Events.emit(EventKind.PLUGIN_STATUS_CHANGED, Actor.plugin("x", "X", null), mapOf(EventText.MESSAGE to EventField("r")), causedBy = last.id)!! }
        val deep = AppPluginHost(h, P(all)).notificationReceived(w, note, Delivery.Now, RequestContext(causedBy = last.id)) as PluginResult.Failed
        assertEquals(FailReason.INVALID, deep.reason)
        assertTrue(requests(EventKind.NOTIFICATION_RECEIVED).isEmpty())
        assertTrue(requests(EventKind.WATCH_NOTIFICATION_REQUESTED).isEmpty())
        coVerify(exactly = 0) { h.showNotification(any(), any()) }
    }

    @Test fun aReadAskedByAPluginIsItsRequestWithItsReason() = runBlocking {
        val h = hub()
        AppPluginHost(h, P(all)).command(w, WatchCommand.RefreshValues, Delivery.Now, RequestContext(reason = "read now", causedBy = "e1"))
        coVerify(exactly = 1) { h.refreshValues(any(), match { it.type == io.github.excusemi.pulsesquared.events.ActorType.PLUGIN && it.id == "home_assistant" }, "read now", "e1") }
    }

    @Test fun aSubscriptionMadeInActivateGetsTheContextAfterIt() = runBlocking {
        val connected = Events.emit(EventKind.WATCH_CONNECTION_CHANGED, Actor.watch(w.key), mapOf(EventText.CONNECTED to EventField(true)), watch = w.key)!!
        lateinit var rt: PluginRuntime
        val feed = PluginEventFeed(scope, Events.live, { Events.events.value }, { id -> rt.plugin(id)?.let { LogReader(id, it.access, allowed = true) } }, { null },
            { Events.context.value }, { Events.contextAt(it) }) { id, e -> rt.offer(id, e) }
        val p = object : P(PluginAccess(reads = setOf(DataUse.ACTIVITY_LOG)), id = "reader") {
            override suspend fun activate(host: PluginHost) { host.subscribe(EventQuery()) }
        }
        rt = PluginRuntime(scope, hostFor = { plugin ->
            mockk<PluginHost>(relaxed = true).also { every { it.subscribe(any()) } answers { feed.subscribe(plugin.id, firstArg()) } }
        }, log = { _, _ -> })
        rt.register(listOf(p))
        assertTrue(rt.activate("reader"))
        until("the snapshot arrived") { p.seen.isNotEmpty() }
        val got = p.seen.filterIsInstance<WatchEvent.ContextSnapshot>().single()
        val entry = got.context.entries.single { it.name == io.github.excusemi.pulsesquared.plugin.api.ContextNames.CONNECTED }
        assertEquals(connected.id, entry.eventId)
        assertEquals(true, entry.value.value)
        assertEquals(w, entry.watch)
        assertTrue("no event is replayed", p.seen.none { it is WatchEvent.Logged })
    }
}
