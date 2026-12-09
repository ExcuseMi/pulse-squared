package io.github.excusemi.pulsesquared.watch

import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.healthconnect.HcRecords
import io.github.excusemi.pulsesquared.plugin.homeassistant.Topics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A watch keeps its id (and with it every store, Home Assistant's ids and Health Connect's record ids) when it is
 * paired again under a new Bluetooth address. A re-pair once gave the watch a new id from its new address: Home
 * Assistant got a second device with 84 new entities and the automations broke.
 */
class WatchIdentityTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val kv = Mem()
    private val ids = WatchIdentity(kv)
    private val gbx = "CASIO GBX-H5600"

    /** A watch paired before this version: the address its id came from in the versions before. */
    private val installed = "AA:00:00:00:00:03"
    private val installedId = "gshock-aa0000000003"
    private val newAddress = "D1:22:33:44:55:66"

    private val names = HashMap<String, String>()
    private val seen = HashSet<String>()

    private fun settle(address: String, name: String = gbx, paired: List<String>) =
        ids.settle(address, name, seen.toList(), paired, names::get) { it in seen }

    /** A watch connected once: the host keeps its capabilities under its id ([known]) and its name. */
    private fun connected(address: String, name: String = gbx): String {
        ids.ownWatch(address)
        val id = ids.of(address)
        seen += id
        names[id] = name
        return id
    }

    private fun haIds(id: String) = Topics("pulsesquared", "homeassistant").let { t -> listOf("battery", "steps_today").map { t.uniqueId(WatchId(id), it) } }

    @Test fun anInstalledWatchKeepsTheIdOfItsAddressAtTheUpgrade() {
        assertEquals(installedId, ids.of(installed))
        assertFalse(ids.decided(installed))
        assertEquals(installedId, connected(installed))
        assertEquals(installedId, ids.of(installed))
    }

    @Test fun aRePairWithANewAddressKeepsTheIdAndWithItTheHomeAssistantAndHealthConnectIds() {
        val before = connected(installed)
        val ha = haIds(before)
        val hc = HcRecords.clientRecordId(before, "day/2026-11-24")
        // Paired again on the watch: the old address is no longer paired, the same name connects under a new one.
        val s = settle(newAddress, paired = listOf(newAddress))
        assertEquals(installedId, s.id)
        assertEquals(WatchKeys.of(newAddress), s.mergeFrom)
        assertEquals(installedId, ids.of(newAddress))
        assertEquals(ha, haIds(ids.of(newAddress)))
        assertEquals(hc, HcRecords.clientRecordId(ids.of(newAddress), "day/2026-11-24"))
        // Decided once: a later connection asks nothing again.
        assertEquals(installedId, settle(newAddress, paired = listOf(newAddress)).id)
    }

    @Test fun theSameWatchAnswerGivesTheNewAddressTheOldId() {
        val old = connected(installed)
        // Both still paired: only the person can say it is the same watch.
        assertEquals(WatchKeys.of(newAddress), settle(newAddress, paired = listOf(installed, newAddress)).id)
        val s = ids.sameWatch(newAddress, installed)
        assertEquals(old, s.id)
        assertEquals(WatchKeys.of(newAddress), s.mergeFrom)
        assertEquals(old, ids.of(newAddress))
        assertTrue("removing the old card keeps the watch's data", ids.sharedWithOther(installed, listOf(installed, newAddress)))
        assertEquals(newAddress, ids.addressOf(old, listOf(installed, newAddress)))
    }

    @Test fun twoWatchesOfOneModelGetDifferentIds() {
        val a = connected(installed)
        val b = settle(newAddress, paired = listOf(installed, newAddress)).id
        assertNotEquals(a, b)
        assertNull(settle(newAddress, paired = listOf(installed, newAddress)).mergeFrom)
        ids.ownWatch(newAddress)
        assertNotEquals(ids.of(installed), ids.of(newAddress))
        assertFalse(ids.sharedWithOther(installed, listOf(installed, newAddress)))
        assertNotEquals(haIds(a), haIds(b))
    }

    @Test fun twoUnpairedWatchesOfTheNameAreNoMatch() {
        connected(installed)
        connected("AA:BB:CC:DD:EE:01")
        assertEquals(WatchKeys.of(newAddress), settle(newAddress, paired = listOf(newAddress)).id)
    }

    @Test fun aWatchSeenUnderItsOwnIdIsNeverTakenForAnother() {
        connected(installed)
        seen += WatchKeys.of(newAddress)
        assertEquals(WatchKeys.of(newAddress), settle(newAddress, paired = listOf(newAddress)).id)
    }

    @Test fun whatWasStoredUnderTheNewAddressJoinsButNeverReplacesTheWatchsIds() {
        val store = WatchStore(kv)
        store.put(installedId, "plugin.homeassistant.w.ha.id_prefix", "kept")
        store.put(installedId, "battery", "70")
        val temp = WatchKeys.of(newAddress)
        store.put(temp, "plugin.homeassistant.w.ha.id_prefix", "new")
        store.put(temp, "health.last_read.at", "2026-11-25T08:00")
        store.mergeInto(temp, installedId)
        assertEquals("kept", store.get(installedId, "plugin.homeassistant.w.ha.id_prefix")?.value)
        assertEquals("70", store.get(installedId, "battery")?.value)
        assertEquals("2026-11-25T08:00", store.get(installedId, "health.last_read.at")?.value)
        assertTrue(kv.keys().none { WatchKeys.belongsTo(it, temp) })
    }
}
