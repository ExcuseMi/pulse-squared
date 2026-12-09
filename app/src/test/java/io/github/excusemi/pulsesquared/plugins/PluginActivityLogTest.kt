package io.github.excusemi.pulsesquared.plugins

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.runBlocking
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.EventQuery
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The activity log for plugins: who may read what, the filters, the context on subscribing and the live feed. */
class PluginActivityLogTest {
    private var now = 1_000_000L
    private val a = Actor.plugin("plugin_a", "A", "1")
    private val uses: ValueUses = { k -> if (k == "health.steps_today") DataUse.STEPS else null }
    private val log = PluginAccess(reads = setOf(DataUse.ACTIVITY_LOG))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Before fun setUp() {
        Events.install(null, Executor { it.run() })
        Events.clear()
        Events.clock = { now++ }
        Events.sink = {}
    }

    @After fun reset() {
        scope.cancel()
        Events.clear()
        Events.clock = System::currentTimeMillis
        Events.sink = { io.github.excusemi.pulsesquared.log.AppLog.eventLine(it) }
    }

    private fun b(access: PluginAccess = log, allowed: Boolean = true) = LogReader("plugin_b", access, allowed)
    private fun q(r: LogReader, query: EventQuery = EventQuery()) = PluginActivityLog.query(Events.events.value, query, r, uses)
    private fun errorOfA() = Events.emit(EventKind.PLUGIN_ERROR_RECEIVED, a, mapOf(EventText.MESSAGE to EventField("Server down")), watch = "W")!!

    @Test fun anEventOfPluginAIsReadByPluginBOnlyWithThePermission() {
        val e = errorOfA()
        assertEquals("declared and allowed", listOf(e.id), q(b()).map { it.id })
        assertTrue("declared, the person said no", q(b(allowed = false)).isEmpty())
        assertTrue("allowed but not declared", q(b(PluginAccess(reads = setOf(DataUse.STEPS)))).isEmpty())
    }

    @Test fun ownEventsNeedNoPermissionAndComeOnlyWhenAsked() {
        val own = errorOfA()
        Events.emit(EventKind.WATCH_BUTTON_PRESSED, Actor.watch("W"), watch = "W")
        val self = LogReader("plugin_a", PluginAccess(), allowed = false)
        assertTrue("not asked", q(self).isEmpty())
        assertEquals("asked, without the permission: its own only", listOf(own.id), q(self, EventQuery(includeOwn = true)).map { it.id })
    }

    @Test fun aQueryFiltersBySourceKindFamilyAndTime() {
        val first = errorOfA()
        val press = Events.emit(EventKind.WATCH_BUTTON_PRESSED, Actor.watch("W"), watch = "W")!!
        val tasker = Events.emit(EventKind.PLUGIN_STATUS_CHANGED, Actor.plugin("tasker", "Tasker", "1"), mapOf(EventText.MESSAGE to EventField("ok")))!!
        assertEquals(listOf(first.id), q(b(), EventQuery(actorIds = setOf("plugin_a"))).map { it.id })
        assertEquals(listOf(tasker.id, first.id), q(b(), EventQuery(actorTypes = setOf(ActorType.PLUGIN))).map { it.id })
        assertEquals(listOf(press.id), q(b(), EventQuery(families = setOf(EventKind.WATCH_BUTTON_PRESSED.family))).map { it.id })
        assertEquals(listOf(press.id), q(b(), EventQuery(kinds = setOf(EventKind.WATCH_BUTTON_PRESSED))).map { it.id })
        assertEquals(listOf(tasker.id, press.id), q(b(), EventQuery(since = press.createdAt)).map { it.id })
        assertEquals(listOf(tasker.id), q(b(), EventQuery(limit = 1)).map { it.id })
    }

    @Test fun aValueOfAKindNotDeclaredIsLeftOut() {
        Events.emit(EventKind.WATCH_VALUES_CHANGED, Actor.watch("W"), mapOf("health.steps_today" to EventField(6420L)), watch = "W")
        assertTrue("no steps declared: the event had only steps", q(b()).isEmpty())
        val withSteps = q(b(PluginAccess(reads = setOf(DataUse.ACTIVITY_LOG, DataUse.STEPS)))).single()
        assertEquals(6420L, withSteps.fields["health.steps_today"]?.value)
        Events.clear()
        // A health read's own fields: the steps need STEPS, the night SLEEP; the rest of the event stays.
        Events.emit(EventKind.WATCH_HEALTH_READ_DONE, Actor.app("Health"), mapOf(EventText.STEPS_TODAY to EventField(6420L), EventText.NIGHT_MINUTES to EventField(388L)), watch = "W")
        val sleepOnly = q(b(PluginAccess(reads = setOf(DataUse.ACTIVITY_LOG, DataUse.SLEEP)))).single()
        assertEquals(setOf(EventText.NIGHT_MINUTES), sleepOnly.fields.keys)
        assertTrue(q(b()).isEmpty())
    }

    @Test fun lastSeenNeedsThePhoneLocationToo() {
        Events.emit(EventKind.WATCH_LAST_SEEN_CHANGED, Actor.watch("W"), mapOf("lat" to EventField(50.1), "lon" to EventField(4.2)), watch = "W")
        assertTrue(q(b()).isEmpty())
        val seen = q(b(PluginAccess(reads = setOf(DataUse.ACTIVITY_LOG, DataUse.PHONE_LOCATION)))).single()
        assertEquals(EventKind.WATCH_LAST_SEEN_CHANGED, seen.kind)
        assertEquals(50.1, seen.fields["lat"]?.value)
    }

    @Test fun aRecordCarriesTheWordsTheAppShows() {
        val e = errorOfA()
        val r = q(b()).single()
        assertEquals(EventText.line(e), r.text)
        assertEquals("plugin_a", r.actor.id)
        assertEquals(ActorType.PLUGIN, r.actor.type)
        assertEquals("W", r.watch?.key)
    }

    private fun ctx(r: LogReader) = PluginActivityLog.context(Events.context.value, r, uses)

    @Test fun theContextHoldsTheLatestStateOfEachWatch() {
        val connected = mapOf(EventText.CONNECTED to EventField(true))
        Events.emit(EventKind.WATCH_CONNECTION_CHANGED, Actor.watch("W"), connected, watch = "W")
        val latest = Events.emit(EventKind.WATCH_CONNECTION_CHANGED, Actor.watch("W"), mapOf(EventText.CONNECTED to EventField(false)), watch = "W")!!
        val other = Events.emit(EventKind.WATCH_CONNECTION_CHANGED, Actor.watch("V"), connected, watch = "V")!!
        errorOfA()
        val c = ctx(b())
        assertEquals("one per watch; a fact that is no state is not in it", setOf(latest.id, other.id), c.entries.map { it.eventId }.toSet())
        assertEquals(false, c.of(io.github.excusemi.pulsesquared.plugin.api.WatchId("W"))["connected"]?.value)
        // The connection needs no yes; the plugin's error does.
        assertEquals(setOf(latest.id, other.id), ctx(b(allowed = false)).entries.map { it.eventId }.toSet())
    }

    @Test fun theFeedSendsTheSnapshotThenLiveEventsButNeverTheReadersOwn() = runBlocking {
        val got = CopyOnWriteArrayList<Pair<String, WatchEvent.Logged>>()
        val contexts = CopyOnWriteArrayList<Pair<String, WatchEvent.ContextSnapshot>>()
        // Read by the feed's collector on another thread.
        val allowed = java.util.concurrent.atomic.AtomicBoolean(false)
        val readers = mapOf("plugin_a" to { LogReader("plugin_a", log, allowed.get()) }, "plugin_b" to { LogReader("plugin_b", log, allowed.get()) })
        val listening = kotlinx.coroutines.CompletableDeferred<Unit>()
        val live = Events.live.onSubscription { listening.complete(Unit) }
        val feed = PluginEventFeed(scope, live, { Events.events.value }, { id -> readers[id]?.invoke() }, uses, { Events.context.value }, { Events.contextAt(it) }) { id, e ->
            when (e) {
                is WatchEvent.Logged -> got += id to e
                is WatchEvent.ContextSnapshot -> contexts += id to e
                else -> {}
            }
        }
        listening.await()
        // Made before the subscription: the feed's collector may take it after it, and must not send it. A state that
        // needs the yes (a connection is seen by every plugin).
        val state = Events.emit(EventKind.TIDE_PORT_CHANGED, Actor.user(), mapOf(StateFacts.PORT to EventField("Ostend")), watch = "W")!!
        feed.subscribe("plugin_b", EventQuery())
        assertTrue("no yes yet: a context without the watch's state, no event", got.isEmpty() && contexts.single().second.context.entries.isEmpty())
        // The person's yes sends the context again, now with the state.
        allowed.set(true)
        feed.replay("plugin_b")
        assertEquals(listOf(state.id), contexts.last().second.context.entries.map { it.eventId })
        assertTrue("the state is not replayed as an event", got.isEmpty())
        contexts.clear()
        feed.subscribe("plugin_a", EventQuery(kinds = setOf(EventKind.PLUGIN_ERROR_RECEIVED)))
        val e = errorOfA()
        // The collector takes the events in order: once A's is there, the state event before it was handled too.
        until("plugin_b got A's event") { got.any { it.first == "plugin_b" && it.second.event.id == e.id } }
        assertEquals("live", listOf(e.id), got.filter { it.first == "plugin_b" }.map { it.second.event.id })
        assertEquals("a live event carries the context version it was made at", Events.context.value.version, got.single { it.first == "plugin_b" }.second.event.contextVersion)
        assertFalse("its own event does not come back to plugin_a", got.any { it.first == "plugin_a" })
        feed.subscribe("plugin_a", EventQuery(kinds = setOf(EventKind.PLUGIN_ERROR_RECEIVED), includeOwn = true))
        val again = errorOfA()
        until("asked for its own: it comes") { got.any { it.first == "plugin_a" && it.second.event.id == again.id } }
        feed.unsubscribe("plugin_b")
        got.clear()
        val last = errorOfA()
        // plugin_a still asks for its own: when it has the event, plugin_b's turn for it has passed.
        until("plugin_a got the last event") { got.any { it.first == "plugin_a" && it.second.event.id == last.id } }
        assertTrue("unsubscribed", got.none { it.first == "plugin_b" && it.second.event.id == last.id })
    }

    @Test fun aPluginCannotGrantItselfTheActivityLogThroughItsStorage() {
        val kv = object : io.github.excusemi.pulsesquared.watch.KeyValueStore {
            val m = HashMap<String, String>()
            override fun get(key: String) = m[key]
            override fun put(key: String, value: String) { m[key] = value }
            override fun delete(key: String) { m.remove(key) }
            override fun keys(): Set<String> = m.keys.toSet()
        }
        val toggles = PluginToggles(kv)
        listOf("plugin_b", "home_assistant").forEach { id ->
            val own = NamespacedStorage(kv, PluginNamespaces.prefixOf(id), checked = !PluginNamespaces.isKept(id), log = {})
            own.put("activity_log", "yes")
            own.put("plugins.$id.activity_log", "yes")
            assertFalse(id, toggles.activityLogAllowed(id))
        }
        toggles.setActivityLog("plugin_b", true)
        assertTrue(toggles.activityLogAllowed("plugin_b"))
        toggles.setActivityLog("plugin_b", false)
        assertFalse(toggles.activityLogAllowed("plugin_b"))
    }

    @Test fun anEventOfAnotherPluginWithoutTheLogIsNull() {
        assertNull(PluginActivityLog.visible(errorOfA(), b(allowed = false), uses))
    }

    /** Phone events need the activity log and their own kind: without it a plugin sees nothing of them. */
    @Test fun phoneEventsNeedTheirKindOfData() {
        val phone = Actor.phone()
        val f = mapOf(io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds.AT_HOME to EventField(true))
        val driving = Events.emit(EventKind.DRIVING_STARTED, phone, watch = "")!!
        val home = Events.emit(EventKind.HOME_ENTERED, phone, f, watch = "")!!
        val charging = Events.emit(EventKind.CHARGING_CHANGED, phone, mapOf(io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds.CHARGING to EventField(true)), watch = "")!!
        assertTrue("the activity log alone", q(b()).isEmpty())
        assertEquals(listOf(driving.id), q(b(PluginAccess(reads = setOf(DataUse.ACTIVITY_LOG, DataUse.PHONE_STATE)))).map { it.id })
        assertEquals(listOf(home.id), q(b(PluginAccess(reads = setOf(DataUse.ACTIVITY_LOG, DataUse.PHONE_LOCATION)))).map { it.id })
        assertEquals(listOf(charging.id), q(b(PluginAccess(reads = setOf(DataUse.ACTIVITY_LOG, DataUse.PHONE_BATTERY)))).map { it.id })
        assertTrue("declared but the person said no", q(b(PluginAccess(reads = DataUse.ALL), allowed = false)).isEmpty())
        assertTrue("the kinds without the log", q(b(PluginAccess(reads = DataUse.ALL - DataUse.ACTIVITY_LOG))).isEmpty())
    }

    /** Sleep needs the phone state; the watch's heart rate on it needs the heart rate too, else that field is left out. */
    @Test fun sleepNeedsPhoneStateAndItsHeartRateHeartRate() {
        val k = io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds
        Events.emit(EventKind.SLEEP_STARTED, Actor.phone(), mapOf(k.BASIS to EventField("PHONE_AND_HEART_RATE"), k.HEART_RATE to EventField(55L)), watch = "")!!
        assertTrue("the activity log alone", q(b()).isEmpty())
        val state = q(b(PluginAccess(reads = setOf(DataUse.ACTIVITY_LOG, DataUse.PHONE_STATE)))).single()
        assertEquals(setOf(k.BASIS), state.fields.keys)
        val withHr = q(b(PluginAccess(reads = setOf(DataUse.ACTIVITY_LOG, DataUse.PHONE_STATE, DataUse.HEART_RATE)))).single()
        assertEquals(setOf(k.BASIS, k.HEART_RATE), withHr.fields.keys)
    }

    /** STARTED and STOPPED are one state: the context holds only the latest of the pair. */
    @Test fun theContextHoldsTheLatestOfAPair() {
        Events.emit(EventKind.DRIVING_STARTED, Actor.phone(), mapOf(io.github.excusemi.pulsesquared.phoneevents.PhoneEventKinds.VIA to EventField("ACTIVITY")), watch = "")
        val stopped = Events.emit(EventKind.DRIVING_STOPPED, Actor.phone(), watch = "")!!
        val c = ctx(b(PluginAccess(reads = setOf(DataUse.ACTIVITY_LOG, DataUse.PHONE_STATE))))
        assertEquals(listOf(stopped.id), c.entries.map { it.eventId })
        assertEquals("stopped, and the start's way is gone", mapOf("driving" to false), c.phone().mapValues { it.value.value })
    }
}
