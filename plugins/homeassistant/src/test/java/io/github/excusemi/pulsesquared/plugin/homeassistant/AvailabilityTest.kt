package io.github.excusemi.pulsesquared.plugin.homeassistant

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every entity shows its last value while the app is online (not "unavailable" after a plugin
 * update): no expire_after, the states follow a changed config once Home Assistant set the entities up, and a value
 * not read yet keeps its retained last value.
 */
class AvailabilityTest {
    private val host = FakeHost()
    private val node = "gshock-aabbccddeeff"
    private val gbx = host.add(node, "CASIO GBX-H5600", Watches.GBX_CAPS, Watches.GBX_CATALOG).also {
        host.values[it]!!["watch.battery"] = 80
        host.values[it]!!["health.hr_rest"] = 52
    }
    private val cfg = Watches.config().copy(mode = ConnectMode.THROUGH_HA, haUrl = "https://ha.example", haToken = "t")
    private val link = FakeLink(hasWill = false)
    private val delayed = mutableListOf<Pair<Long, () -> Unit>>()

    private fun bridge(version: String) = Bridge(host, host::state, link, cfg, version, later = { ms, b -> delayed += ms to b }) {}

    private fun runDelayed() {
        val now = delayed.toList()
        delayed.clear()
        now.forEach { it.second() }
    }

    private fun stateAfter(n: Int, obj: String) = link.published.drop(n).lastOrNull { it.topic == "${BrokerConfig.DEFAULT_BASE_TOPIC}/$node/state/$obj" }

    @Test fun anAppRestartWithANewPluginVersionSendsTheStatesAgainAfterTheConfigs() {
        bridge("0.1.0").onConnected()
        runDelayed()
        // The app restarts with a new plugin version: every config changes (origin sw_version), and Home Assistant
        // sets the entities up again, so the states are sent again once it had the time.
        val b = bridge("0.1.1")
        b.onConnected()
        assertTrue("states follow the changed configs", delayed.isNotEmpty() && delayed.all { it.first >= Bridge.ANNOUNCE_DELAY_MS })
        val n = link.published.size
        runDelayed()
        assertEquals("80", stateAfter(n, "battery")?.payload)
        assertEquals("52", stateAfter(n, "hr_rest")?.payload)
        assertTrue("no config in the announce", link.published.drop(n).none { it.topic.endsWith("/config") })
        // Unchanged configs (a heartbeat, a value update) send no announce.
        b.heartbeat()
        b.sync(gbx)
        assertTrue(delayed.isEmpty())
    }

    @Test fun homeAssistantComingOnlineGetsTheStatesAgainAfterItsEntitiesAreSetUp() = runTest {
        val b = bridge("0.1.1")
        b.onConnected()
        runDelayed()
        b.handle("homeassistant/status", "online")
        val n = link.published.size
        runDelayed()
        assertEquals("80", stateAfter(n, "battery")?.payload)
        assertEquals("online", link.published.drop(n).lastOrNull { it.topic == "${BrokerConfig.DEFAULT_BASE_TOPIC}/$node/availability" }?.payload)
    }

    @Test fun aValueTheWatchNeverGaveIsUnknownNotUnavailable() {
        bridge("0.1.1").onConnected()
        val configs = link.configs()
        assertTrue("no sensor expires", configs.values.none { it.contains("expire_after") })
        // No message at all for a value the watch never gave: Home Assistant shows it as unknown.
        assertTrue(link.published.none { it.topic == "${BrokerConfig.DEFAULT_BASE_TOPIC}/$node/state/temperature" })
        assertTrue(configs.containsKey("homeassistant/sensor/$node/temperature/config"))
    }

    @Test fun aValueNotReadYetAfterAnAppRestartKeepsItsRetainedLastValue() {
        bridge("0.1.1").onConnected()
        host.values[gbx]!!.remove("health.hr_rest")
        val n = link.published.size
        val b = bridge("0.1.1")
        b.onConnected()
        runDelayed()
        b.sync(gbx)
        val hr = link.published.drop(n).filter { it.topic == "${BrokerConfig.DEFAULT_BASE_TOPIC}/$node/state/hr_rest" }
        assertTrue("never emptied, only its last value again", hr.isNotEmpty() && hr.all { it.payload == "52" })
        // The topic is still known, so it is emptied when the entity goes (health no longer shared).
        val off = Bridge(host, host::state, link, cfg.copy(shareHealth = false), "0.1.1") {}
        off.onConnected()
        assertEquals("", link.last("${BrokerConfig.DEFAULT_BASE_TOPIC}/$node/state/hr_rest")?.payload)
    }

    @Test fun anUpdateWithValuesNotReadYetSendsTheirLastValuesAgainNeverUnknown() {
        // Without it, after an app update the sleep sensors were "unknown" until the next read.
        host.values[gbx]!!.putAll(mapOf("health.sleep_score" to 54, "health.sleep_deep_min" to 58, "health.sleep_fell_asleep" to "2026-11-26T03:04:00"))
        bridge("0.1.0").onConnected()
        runDelayed()
        // The app restarts with a new version: the context has no sleep values yet, every config changes.
        listOf("health.sleep_score", "health.sleep_deep_min", "health.sleep_fell_asleep", "health.hr_rest").forEach { host.values[gbx]!!.remove(it) }
        val n = link.published.size
        val b = bridge("0.1.1")
        b.onConnected()
        runDelayed()
        val sent = link.published.drop(n)
        fun state(obj: String) = sent.lastOrNull { it.topic == "${BrokerConfig.DEFAULT_BASE_TOPIC}/$node/state/$obj" }?.payload
        assertEquals("54", state("sleep_score"))
        assertEquals("58", state("sleep_deep"))
        assertEquals("52", state("hr_rest"))
        assertTrue(state("sleep_fell_asleep")!!.startsWith("2026-11-26T03:04"))
        assertTrue("nothing emptied", sent.none { it.payload.isEmpty() })
        // A new value replaces the kept one, and is the one kept from then on.
        host.values[gbx]!!["health.sleep_score"] = 71
        b.sync(gbx)
        val m = link.published.size
        val c = bridge("0.1.2")
        c.onConnected()
        runDelayed()
        assertEquals("71", link.published.drop(m).lastOrNull { it.topic == "${BrokerConfig.DEFAULT_BASE_TOPIC}/$node/state/sleep_score" }?.payload)
    }

    @Test fun aValueThatGoesAwayIsEmptiedAndNotSentAgain() {
        host.values[gbx]!!["health.sleep_score"] = 54
        bridge("0.1.0").onConnected()
        host.values[gbx]!!.remove("health.sleep_score")
        // Health no longer shared: its entities go, their states are emptied and forgotten.
        Bridge(host, host::state, link, cfg.copy(shareHealth = false), "0.1.0") {}.onConnected()
        val topic = "${BrokerConfig.DEFAULT_BASE_TOPIC}/$node/state/sleep_score"
        assertEquals("", link.last(topic)?.payload)
        val n = link.published.size
        bridge("0.1.1").onConnected()
        runDelayed()
        assertTrue("not brought back", link.published.drop(n).none { it.topic == topic && it.payload.isNotEmpty() })
        // A removed watch: every topic emptied, nothing kept for it.
        val b = bridge("0.1.1")
        b.onConnected()
        b.removeWatch(gbx)
        assertTrue(host.storage().keys().none { it.startsWith(Bridge.STATES_KEY) })
    }

    @Test fun workoutDistanceAndEnergyAreConfirmedTheirEntityIdsStay() {
        val byObj = Entities.VALUES.associateBy { it.obj }
        assertEquals("Last workout distance", byObj.getValue("workout_distance").name)
        assertEquals("Last workout energy", byObj.getValue("workout_kcal").name)
        assertEquals("last_workout_distance_unconfirmed_unit_likely_km", byObj.getValue("workout_distance").entityId)
        assertEquals("last_workout_energy_unconfirmed", byObj.getValue("workout_kcal").entityId)
    }
}
