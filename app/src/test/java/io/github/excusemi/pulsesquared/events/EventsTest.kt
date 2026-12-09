package io.github.excusemi.pulsesquared.events

import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executor
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class EventsTest {
    private var now = 1_000_000L
    private val ha = Actor.plugin("home_assistant", "Home Assistant", "0.1.3")
    private val trmnl = Actor.plugin("trmnl", "TRMNL", "0.1.0")

    @Before fun setUp() {
        Events.install(null, Executor { it.run() })
        Events.clear()
        Events.clock = { now++ }
        Events.sink = {}
    }

    @After fun reset() {
        Events.clear()
        Events.install(null, Executor { it.run() })
        Events.clock = System::currentTimeMillis
        Events.sink = { io.github.excusemi.pulsesquared.log.AppLog.eventLine(it) }
    }

    private fun fact(kind: EventKind, actor: Actor, watch: String = "A") = Events.emit(kind, actor, watch = watch)!!

    @Test fun aQueryFiltersBySourceKindFamilyWatchAndTime() {
        val a = fact(EventKind.PLUGIN_ERROR_RECEIVED, ha)
        val b = fact(EventKind.PLUGIN_ERROR_RECEIVED, trmnl, watch = "B")
        val c = fact(EventKind.WATCH_CONNECTION_CHANGED, Actor.watch("A"))
        val d = Events.request(EventKind.WATCH_SETTING_CHANGE_REQUESTED, ha, watch = "A")!!
        assertEquals(listOf(d, c, b, a), Events.query())
        assertEquals(listOf(b), Events.query(EventFilter(actorIds = setOf("trmnl"))))
        assertEquals(listOf(d, b, a), Events.query(EventFilter(actorTypes = setOf(ActorType.PLUGIN))))
        assertEquals(listOf(c), Events.query(EventFilter(families = setOf(EventFamily.WATCH))))
        assertEquals(listOf(d), Events.query(EventFilter(kinds = setOf(EventKind.WATCH_SETTING_CHANGE_REQUESTED))))
        assertEquals(listOf(d, c, a), Events.query(EventFilter(watch = "A")))
        assertEquals(listOf(c, b), Events.query(EventFilter(since = b.createdAt, until = c.createdAt)))
        assertEquals(listOf(d), Events.query(EventFilter(limit = 1)))
        assertEquals(listOf(d, b, a), Events.query(EventFilter(pluginKinds = setOf(PluginKind.OFFICIAL))))
    }

    @Test fun aResultCarriesItsRequestsCorrelationIdAndReason() {
        val req = Events.request(EventKind.WATCH_SETTING_CHANGE_REQUESTED, ha, reason = "User went outside")!!
        val ok = Events.result(req, Outcome(OutcomeStatus.OK))!!
        val bad = Events.result(req, Outcome(OutcomeStatus.FAILED, "TIMEOUT", "the watch did not answer in time"))!!
        assertEquals(req.id, req.correlationId)
        assertEquals(EventKind.WATCH_SETTING_CHANGE_DONE, ok.kind)
        assertEquals(EventKind.WATCH_SETTING_CHANGE_FAILED, bad.kind)
        assertEquals(listOf(req.id, req.id), listOf(ok.correlationId, bad.correlationId))
        assertEquals("User went outside", ok.reason)
        assertEquals(ha, ok.actor)
        assertNull("no reason given: absent", Events.request(EventKind.WATCH_SETTING_CHANGE_REQUESTED, ha)!!.reason)
    }

    @Test fun aWatchEventHasItsReceivedTimeAndNoExecutedTime() {
        val e = fact(EventKind.WATCH_CONNECTION_CHANGED, Actor.watch("A"))
        assertEquals(e.createdAt, e.receivedAt)
        assertNull(e.executedAt)
        assertNull(e.reason)
    }

    @Test fun aChainOfReactionsDeeperThanTheLimitIsDropped() {
        var cause = fact(EventKind.PLUGIN_ERROR_RECEIVED, ha)
        repeat(Events.MAX_DEPTH) { cause = Events.request(EventKind.WATCH_COMMAND_REQUESTED, trmnl, causedBy = cause.id)!! }
        assertEquals(Events.MAX_DEPTH, cause.depth)
        val before = Events.query().size
        assertNull(Events.request(EventKind.WATCH_COMMAND_REQUESTED, ha, causedBy = cause.id))
        assertEquals(before, Events.query().size)
    }

    @Test fun aSecretLookingValueIsRedactedAtWrite() {
        val e = Events.emit(
            EventKind.PLUGIN_ERROR_RECEIVED, ha,
            mapOf(
                "message" to EventField("POST https://example.org/api/webhook?token=abc123def456 failed"),
                "url" to EventField("mqtt://user:hunter2@broker.local:1883"),
                "header" to EventField("Authorization: Bearer abcdefghijklmnop123"),
                "key" to EventField("sk_live_51HxYzAbCdEfGhIjKlMnOpQrStUvWx0123456789"),
                "mqtt_password" to EventField("plainword"),
                "steps" to EventField(6420L, "6,420", "steps"),
                "words" to EventField("Light duration: Long, at the next connection"),
            ),
            outcome = Outcome(OutcomeStatus.FAILED, "INTERNAL", "password=hunter2 refused"),
            reason = "api_key=abcd1234 for the lights",
        )!!
        val texts = e.fields.values.map { it.value.toString() } + e.outcome!!.why!! + e.reason!!
        for (t in texts) {
            for (secret in listOf("abc123def456", "hunter2", "abcdefghijklmnop123", "sk_live_51HxYz", "plainword", "abcd1234")) assertFalse(t, secret in t)
        }
        assertEquals("POST https://example.org/api/webhook?token=[redacted] failed", e.fields["message"]!!.value)
        assertEquals("mqtt://[redacted]@broker.local:1883", e.fields["url"]!!.value)
        assertEquals("plain values stay", EventField(6420L, "6,420", "steps"), e.fields["steps"])
        assertEquals("Light duration: Long, at the next connection", e.fields["words"]!!.value)
        assertEquals("the stored copy is the redacted one", e, Events.byId(e.id))
    }

    @Test fun theStoreKeepsAWeekAndAtMostItsBoundPerWatch() {
        val store = EventStore(null, maxPerWatch = 3, maxAgeMs = 1_000)
        val evs = (0 until 10).map { i ->
            Event("e$i", EventKind.PLUGIN_ERROR_RECEIVED, ha, createdAt = 10_000L - i * 100, zone = "UTC", watch = if (i % 2 == 0) "A" else "B")
        }
        val kept = store.bound(evs, now = 10_000L)
        assertEquals(listOf("e0", "e1", "e2", "e3", "e4", "e5"), kept.map { it.id })
        val old = store.bound(evs, now = 10_850L)
        assertEquals("older than the bound: gone", listOf("e0", "e1"), old.map { it.id })
        // The app's own bound.
        repeat(EventStore.MAX_PER_WATCH + 20) { fact(EventKind.PLUGIN_ERROR_RECEIVED, ha, watch = "A") }
        repeat(5) { fact(EventKind.PLUGIN_ERROR_RECEIVED, ha, watch = "B") }
        assertEquals(EventStore.MAX_PER_WATCH, Events.query(EventFilter()).count { it.watch == "A" })
        assertEquals("an old watch keeps its own", 5, Events.query().count { it.watch == "B" })
    }

    @Test fun theEventsSurviveARestartAndAnUnknownLineIsLeftOut() {
        val dir = Files.createTempDirectory("events").toFile()
        val file = File(dir, "events.jsonl")
        try {
            Events.install(file, Executor { it.run() })
            val req = Events.request(EventKind.WATCH_SETTING_CHANGE_REQUESTED, ha.copy(via = listOf("mqtt")), mapOf("light_duration" to EventField(2L, "Long")), watch = "A", reason = "User went outside")!!
            val done = Events.result(req, Outcome(OutcomeStatus.OK), req.fields, startedAt = now, executedAt = now + 5)!!
            file.appendText("{\"id\":\"x\",\"kind\":\"A_KIND_FROM_LATER\"}\nnot json\n")
            Events.install(null, Executor { it.run() })
            Events.clear()
            Events.install(file, Executor { it.run() })
            assertEquals(listOf(done, req), Events.query())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun anAbsentValueIsLeftOutOfTheStoredLine() {
        val e = fact(EventKind.PLUGIN_ERROR_RECEIVED, ha)
        val line = EventJson.write(e)
        for (absent in listOf("reason", "outcome", "executedAt", "queuedAt", "startedAt", "watchTime", "causedBy", "null")) assertFalse(line, absent in line)
        assertEquals(e, EventJson.read(line))
        assertTrue(line, "\"actor\":{\"type\":\"PLUGIN\",\"id\":\"home_assistant\"" in line)
    }

    @Test fun eachEventGoesLiveToo() = kotlinx.coroutines.runBlocking {
        val got = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { Events.live.first() }
        val e = fact(EventKind.WATCH_CONNECTION_CHANGED, Actor.watch("A"))
        assertEquals(e, withTimeout(2_000) { got.await() })
    }
}
