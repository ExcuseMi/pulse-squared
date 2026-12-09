package io.github.excusemi.pulsesquared.mqtt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One connection for every user of the same broker; subscriptions once; messages to whoever listens; a second broker waits. */
class MqttHubTest {
    private class FakeConnection : MqttConnection {
        var events: MqttConnection.Events? = null
        var broker: MqttBroker? = null
        var will: Will? = null
        var closedWith: Will? = null
        var closed = false
        override var connected = false
        val published = mutableListOf<Triple<String, String, Boolean>>()
        val subs = mutableListOf<String>()
        val unsubs = mutableListOf<String>()
        override fun connect(broker: MqttBroker, will: Will?, events: MqttConnection.Events) { this.broker = broker; this.will = will; this.events = events }
        override fun publish(topic: String, payload: String, retain: Boolean): Boolean { if (!connected) return false; published += Triple(topic, payload, retain); return true }
        override fun subscribe(filter: String): Boolean { subs += filter; return true }
        override fun unsubscribe(filter: String): Boolean { unsubs += filter; return true }
        override fun close(goodbye: Will?) { closed = true; closedWith = goodbye; connected = false }
        fun up() { connected = true; events!!.connected() }
    }

    private class Recorder : MqttSession.Listener {
        val lines = mutableListOf<String>()
        override fun onConnected() { lines += "connected" }
        override fun onConnectionLost(reason: String) { lines += "lost: $reason" }
        override fun onMessage(topic: String, payload: String) { lines += "$topic=$payload" }
    }

    private val made = mutableListOf<FakeConnection>()
    private val hub = MqttHub { FakeConnection().also { made += it } }
    private val home = MqttBroker("broker.lan", 1883, username = "sw", password = "pw", clientId = "pulsesquared-1")
    private val other = MqttBroker("other.lan", 1883, clientId = "pulsesquared-2")

    @Test fun twoUsersOfOneBrokerShareOneConnectionWithTheFirstsWill() {
        val ha = Recorder(); val js = Recorder()
        val a = hub.open("homeassistant", home, Will("pulsesquared/availability", "offline"), ha)
        val b = hub.open("jsruntime", home.copy(clientId = "pulsesquared-9"), Will("x", "y"), js)
        assertEquals(1, made.size)
        assertEquals("pulsesquared-1", made[0].broker!!.clientId)
        assertEquals("pulsesquared/availability", made[0].will!!.topic)
        made[0].up()
        assertEquals(listOf("connected"), ha.lines)
        assertEquals(listOf("connected"), js.lines)
        assertTrue(a.hasWill); assertFalse(b.hasWill)
        assertTrue(b.publish("pulsesquared/js/x", "1", retain = true))
        assertEquals(Triple("pulsesquared/js/x", "1", true), made[0].published.single())
        // A session that opens on a connection already up hears it at once.
        val late = Recorder()
        hub.open("late", home, null, late)
        assertEquals(listOf("connected"), late.lines)
    }

    @Test fun aFilterIsSubscribedOnceAndMessagesGoOnlyToWhoListens() {
        val ha = Recorder(); val js = Recorder()
        val a = hub.open("homeassistant", home, null, ha)
        val b = hub.open("jsruntime", home, null, js)
        made[0].up()
        assertTrue(a.subscribe("pulsesquared/+/set")); assertTrue(b.subscribe("pulsesquared/+/set")); assertTrue(b.subscribe("other/#"))
        assertEquals(listOf("pulsesquared/+/set", "other/#"), made[0].subs)
        made[0].events!!.message("other/a/b", "hi")
        made[0].events!!.message("pulsesquared/light/set", "on")
        assertEquals(listOf("connected", "pulsesquared/light/set=on"), ha.lines)
        assertEquals(listOf("connected", "other/a/b=hi", "pulsesquared/light/set=on"), js.lines)
        // The broker's subscription ends with its last holder.
        a.unsubscribe("pulsesquared/+/set")
        assertTrue(made[0].unsubs.isEmpty())
        b.close()
        assertEquals(listOf("other/#", "pulsesquared/+/set"), made[0].unsubs.sorted())
    }

    @Test fun aReconnectClearsSubscriptionsSoEachSessionSubscribesAgain() {
        val js = Recorder()
        val b = hub.open("jsruntime", home, null, js)
        made[0].up()
        b.subscribe("a/#")
        made[0].events!!.lost("gone")
        made[0].up()
        assertTrue(b.subscribe("a/#"))
        assertEquals(listOf("a/#", "a/#"), made[0].subs)
        assertEquals(listOf("connected", "lost: gone", "connected"), js.lines)
    }

    @Test fun theConnectionClosesWithItsLastSessionAndTheGoodbyeIsPublished() {
        val a = hub.open("homeassistant", home, Will("w", "offline"), Recorder())
        val b = hub.open("jsruntime", home, null, Recorder())
        made[0].up()
        a.close(Will("w", "offline"))
        assertFalse(made[0].closed)
        assertEquals(Triple("w", "offline", true), made[0].published.single())
        assertFalse(a.connected); assertFalse(a.publish("x", "1", false))
        b.close()
        assertTrue(made[0].closed)
    }

    @Test fun aSecondBrokerWaitsUntilTheFirstIsLeftThenConnects() {
        val ha = Recorder(); val js = Recorder()
        val a = hub.open("homeassistant", home, null, ha)
        val b = hub.open("jsruntime", other, null, js)
        made[0].up()
        assertEquals(listOf("lost: MQTT is connected to tcp://broker.lan:1883 for homeassistant"), js.lines)
        assertFalse(b.publish("x", "1", false)); assertFalse(b.subscribe("x"))
        a.close()
        assertEquals(2, made.size)
        assertEquals(other, made[1].broker)
        made[1].up()
        assertTrue(js.lines.last() == "connected")
        assertTrue(b.publish("x", "1", false))
    }

    @Test fun aJoinWaitsForAConnectionAttachesToItAndNeverOpensOne() {
        val js = Recorder()
        val j = hub.open("x", home, null, Recorder()).also { it.close() }
        assertEquals(1, made.size)
        val joined = hub.join("jsruntime", Will("js", "offline"), js)
        assertEquals(1, made.size)
        assertEquals(listOf("lost: ${MqttHub.NO_CONNECTION}"), js.lines)
        hub.open("homeassistant", other, Will("ha", "offline"), Recorder())
        assertEquals(other, made[1].broker)
        assertEquals("ha", made[1].will!!.topic)
        made[1].up()
        assertEquals("connected", js.lines.last())
        assertFalse(joined.hasWill)
        assertTrue(joined.publish("a", "1", false))
        assertFalse(j.connected)
    }

    @Test fun theReasonNeverHoldsThePassword() {
        assertEquals("bad *** for sw", home.scrub("bad pw for sw"))
        assertFalse(home.toString().contains("pw,"))
    }

    @Test fun filtersMatchAsMqttDoes() {
        assertTrue(MqttHub.matches("a/+/c", "a/b/c"))
        assertFalse(MqttHub.matches("a/+/c", "a/b/d"))
        assertTrue(MqttHub.matches("a/#", "a"))
        assertTrue(MqttHub.matches("a/#", "a/b/c"))
        assertFalse(MqttHub.matches("a/b", "a/b/c"))
        assertFalse(MqttHub.matches("#", "\$SYS/x"))
        assertTrue(MqttHub.matches("+/+", "a/b"))
    }
}
