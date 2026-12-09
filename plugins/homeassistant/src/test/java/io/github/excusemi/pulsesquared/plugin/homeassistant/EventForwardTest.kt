package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventOutcome
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.EventValue
import io.github.excusemi.pulsesquared.plugin.api.OutcomeStatus
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The app's events reach Home Assistant as JSON with the actor and the reason; values and locale stay out. */
class EventForwardTest {
    private val host = FakeHost()
    private val link = FakeLink()
    private val node = "gshock-aabbccddeeff"
    private val gbx = host.add(node, "CASIO GBX-H5600", Watches.GBX_CAPS, Watches.GBX_CATALOG)
    private val bridge = Bridge(host, host::state, link, Watches.config(), "0.1.0") {}.also { it.onConnected() }
    private val topic = "${BrokerConfig.DEFAULT_BASE_TOPIC}/$node/event/activity"

    private fun record(kind: EventKind, watch: WatchId? = gbx, reason: String? = null) = EventRecord(
        id = "e1", kind = kind, actor = EventActor(ActorType.PLUGIN, HomeAssistantPlugin.ID, "Home Assistant", "0.1.8"),
        createdAt = 1_000L, zone = "Europe/Brussels", watch = watch, correlationId = "r1", causedBy = null, depth = 0,
        outcome = EventOutcome(OutcomeStatus.OK), reason = reason, fields = mapOf("watch_face" to EventValue("Tide")),
        queuedAt = 900L, startedAt = null, executedAt = 1_200L, receivedAt = null, watchTime = null, text = "Watch face: Tide",
    )

    @Test fun aResultGoesOutWithItsActorAndReasonNeverRetained() {
        bridge.forward(record(EventKind.WATCH_SETTING_CHANGE_DONE, reason = "User went outside"))
        val m = link.published.last()
        assertEquals(topic, m.topic)
        assertFalse(m.retain)
        assertEquals(
            """{"id":"e1","kind":"WATCH_SETTING_CHANGE_DONE","family":"APP","role":"RESULT",""" +
                """"actor":{"type":"PLUGIN","id":"home_assistant_mqtt","name":"Home Assistant","version":"0.1.8"},""" +
                """"created_at":1000,"executed_at":1200,"reason":"User went outside","correlation_id":"r1",""" +
                """"outcome":{"status":"OK"},"fields":{"watch_face":"Tide"}}""",
            m.payload,
        )
    }

    @Test fun withoutAReasonTheMessageHasNoReasonField() {
        bridge.forward(record(EventKind.WATCH_BUTTON_PRESSED))
        assertFalse(link.published.last().payload.contains("reason"))
    }

    @Test fun anEventOfNoWatchGoesToTheBridgeTopic() {
        bridge.forward(record(EventKind.PLUGIN_STATUS_CHANGED, watch = null))
        assertEquals("${BrokerConfig.DEFAULT_BASE_TOPIC}/bridge/event/activity", link.published.last().topic)
    }

    @Test fun valuesLastSeenAndLocaleAreNotForwardedNorAskedFor() {
        val before = link.published.size
        EventForward.LEFT_OUT.forEach { bridge.forward(record(it)) }
        assertEquals(before, link.published.size)
        val q = EventForward.query()
        assertTrue(q.includeOwn)
        assertTrue(q.kinds.none { it in EventForward.LEFT_OUT })
        assertTrue(EventKind.NOTIFICATION_RECEIVED in q.kinds && EventKind.WATCH_SETTING_CHANGE_DONE in q.kinds)
    }

    @Test fun eventsWhileTheBrokerIsAwayGoOutAtTheNextConnectionTheNewestKept() {
        link.connected = false
        repeat(Bridge.MAX_QUEUED + 5) { bridge.forward(record(EventKind.WATCH_BUTTON_PRESSED).copy(id = "e$it")) }
        bridge.buttonPressed(gbx)
        assertTrue(link.published.none { it.topic == topic })
        link.connected = true
        bridge.onConnected()
        val sent = link.published.filter { it.topic == topic }
        assertEquals(Bridge.MAX_QUEUED, sent.size)
        assertTrue(sent.first().payload.contains("\"id\":\"e5\""))
        assertEquals("a press is never pushed out by events", 1, link.published.count { it.topic.endsWith("/event/button") })
    }

    @Test fun thePluginSubscribesAndForwardsOnlyWithTheSwitchOn() = runTest {
        val h = FakeHost()
        val w = h.add(node, "CASIO GBX-H5600", Watches.GBX_CAPS, Watches.GBX_CATALOG)
        // Kept ids: the watch's topics are known at once (one without looks for its device first, AdoptionTest).
        h.storage(w).putAll(mapOf(HaIds.KEY_PREFIX to ExternalIds.ID_PREFIX, HaIds.KEY_NODE to node))
        Watches.config().save(h.plugin)
        val l = FakeLink()
        val off = HomeAssistantPlugin({ l }, {})
        off.activate(h)
        assertTrue("off by default: no subscription", h.subscriptions.none { it != null })
        off.onEvent(WatchEvent.Logged(record(EventKind.WATCH_BUTTON_PRESSED)))
        assertTrue(l.published.none { it.topic == topic })
        off.deactivate()
        assertNull("a stop ends the subscription", h.subscriptions.last())

        Watches.config().copy(forwardEvents = true).save(h.plugin)
        val l2 = FakeLink()
        val on = HomeAssistantPlugin({ l2 }, {})
        on.activate(h)
        assertEquals(EventForward.query(), h.subscriptions.last())
        on.onEvent(WatchEvent.Logged(record(EventKind.WATCH_BUTTON_PRESSED)))
        assertTrue(l2.published.any { it.topic == topic })
        on.deactivate()
    }
}
