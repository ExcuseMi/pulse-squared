package io.github.excusemi.pulsesquared.plugin.homeassistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a person sees (settings defaults, the device and origin in Home Assistant, the topics, the ids) says Pulse
 * Squared, never an older name. What the person entered is never overwritten, and a base topic of their own moves
 * every topic while the unique ids stay, so the entities keep working.
 */
class NewSetupNamesTest {
    private val gbx = "gshock-aabbccddeeff"
    private val old = Regex("smart[^a-z]?sync|square[^a-z]?wave", RegexOption.IGNORE_CASE)

    private fun published(cfg: BrokerConfig): FakeLink {
        val host = FakeHost()
        host.add(gbx, "CASIO GBX-H5600", Watches.GBX_CAPS, Watches.GBX_CATALOG).also {
            host.values[it]!!.putAll(mapOf("watch.battery" to 80, "watch.firmware" to "1.02"))
        }
        val link = FakeLink()
        Bridge(host, host::state, link, cfg, "0.1.0") {}.onConnected()
        return link
    }

    private fun uniqueIds(link: FakeLink) =
        link.configs().values.mapNotNull { Regex(""""unique_id":"([^"]+)"""").find(it)?.groupValues?.get(1) }.toSortedSet()

    private fun topics(link: FakeLink) =
        link.configs().values.flatMap { c -> Regex(""""[a-z_]*topic":"([^"]+)"""").findAll(c).map { it.groupValues[1] } }.toSet()

    @Test fun aNewSetupUsesTheNewName() {
        val cfg = BrokerConfig.load(MemStorage())
        assertEquals("pulsesquared", cfg.baseTopic)
        assertTrue(cfg.clientId, cfg.clientId.startsWith("pulsesquared-"))
    }

    @Test fun whatThePersonEnteredStays() {
        val s = MemStorage()
        s.put(BrokerConfig.KEY_BASE_TOPIC, "home/watches")
        s.put(BrokerConfig.KEY_CLIENT_ID, "kitchen-phone")
        val cfg = BrokerConfig.load(s)
        assertEquals("home/watches", cfg.baseTopic)
        assertEquals("kitchen-phone", cfg.clientId)
    }

    @Test fun aClientIdAnOlderVersionMadeIsReplacedOnce() {
        val s = MemStorage()
        s.put(BrokerConfig.KEY_CLIENT_ID, ExternalIds.OLD_CLIENT_ID_PREFIXES.first() + "1a2b3c4d")
        val cfg = BrokerConfig.load(s)
        assertTrue(cfg.clientId, cfg.clientId.startsWith("pulsesquared-"))
        assertEquals(cfg.clientId, s.get(BrokerConfig.KEY_CLIENT_ID))
        assertEquals(cfg.clientId, BrokerConfig.load(s).clientId)
    }

    @Test fun anOwnBaseTopicMovesEveryTopicAndKeepsTheUniqueIds() {
        val before = published(Watches.config().copy(baseTopic = ExternalIds.BASE_TOPIC))
        val after = published(Watches.config().copy(baseTopic = "home/watches"))
        assertTrue(uniqueIds(before).size > 5)
        assertEquals(uniqueIds(before), uniqueIds(after))
        val bad = topics(after).filterNot { it.startsWith("home/watches/") }
        assertEquals("topics outside the base topic", emptyList<String>(), bad)
        val states = after.published.map { it.topic }.filterNot { it.startsWith("home/watches/") || it.startsWith("homeassistant/") }
        assertEquals("published outside the base topic", emptyList<String>(), states)
        assertTrue(after.subscriptions.toString(), "home/watches/+/set/#" in after.subscriptions && after.subscriptions.all { it.startsWith("home/watches/") || it.startsWith("homeassistant/") })
    }

    @Test fun nothingANewSetupShowsNamesTheOldProject() {
        val cfg = BrokerConfig.load(MemStorage())
        assertFalse(cfg.toString(), old.containsMatchIn(cfg.baseTopic) || old.containsMatchIn(cfg.clientId))
        val link = published(Watches.config().copy(baseTopic = cfg.baseTopic))
        val shown = link.published.map { m -> m.topic + " " + m.payload }
        assertTrue(shown.size > 5)
        val hits = shown.filter { old.containsMatchIn(it) }
        assertEquals("no older name anywhere", emptyList<String>(), hits)
    }
}
