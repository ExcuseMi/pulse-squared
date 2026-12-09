package io.github.excusemi.pulsesquared.watch

import io.github.excusemi.pulsesquared.ui.devices.DeviceItem
import io.github.excusemi.pulsesquared.ui.devices.DevicesModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A watch removed and paired again under a new address (the GBX-H5600 gets a new random address at each pairing):
 * its id is kept marked removed, so the person is asked which watch it is, and what was kept per address follows the id.
 */
class RePairLeftoversTest {
    private class Mem : KeyValueStore {
        val m = LinkedHashMap<String, String>()
        override operator fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val kv = Mem()
    private var now = 1_000L
    private val ids = WatchIdentity(kv) { now }
    private val gbx = "CASIO GBX-H5600"
    private val a = "AA:00:00:00:00:01"
    private val b = "AA:00:00:00:00:02"
    private val again = "D1:22:33:44:55:66"

    private fun card(address: String, name: String = "GBX-H5600") =
        DeviceItem(name, address, isLastUsed = false, modelName = gbx, watchKey = ids.of(address))

    @Test fun aRemovedWatchKeepsItsIdAndIsAskedAboutNextToTheOtherWatchOfItsModel() {
        ids.ownWatch(a); ids.ownWatch(b)
        val idA = ids.of(a)
        ids.forget(a, gbx)
        // Its id stays with its address (it was deleted before: a re-add then fell back to the name alone).
        assertEquals(idA, ids.of(a))
        assertEquals(listOf(idA), ids.removed(listOf(b)).map { it.id })
        // Paired again: B is still a card of the model, A a removed watch of it: two candidates, so the person is asked.
        val asked = DevicesModel.rePairCandidates(again, gbx, listOf(card(b)), ids.removed(listOf(b, again)))
        assertEquals(listOf(b, a), asked.map { it.address })
        assertEquals(listOf(false, true), asked.map { it.removed })
        // The answer: A. The new address takes A's id; A is no longer a removed candidate (its id is paired).
        ids.sameWatch(again, a)
        assertEquals(idA, ids.of(again))
        assertTrue(ids.removed(listOf(b, again)).isEmpty())
    }

    @Test fun twoRemovedWatchesOfOneModelAreBothOfferedAndNeverGuessed() {
        ids.ownWatch(a); ids.ownWatch(b)
        ids.forget(a, gbx); now = 2_000L; ids.forget(b, gbx)
        val removed = ids.removed(listOf(again))
        assertEquals(listOf(ids.of(b), ids.of(a)), removed.map { it.id })
        val asked = DevicesModel.rePairCandidates(again, gbx, emptyList(), removed) { if (it == ids.of(a)) "Blue one" else null }
        assertEquals(listOf("GBX-H5600", "Blue one"), asked.map { it.name })
        // Another model is never offered; the automatic path takes neither of two.
        assertTrue(DevicesModel.rePairCandidates(again, "CASIO DW-H5600", emptyList(), removed).isEmpty())
        val names = mapOf(ids.of(a) to gbx, ids.of(b) to gbx)
        val s = ids.settle(again, gbx, names.keys.toList(), listOf(again), names::get) { false }
        assertEquals(WatchKeys.of(again), s.id)
        assertNull(s.mergeFrom)
    }

    @Test fun aWatchPairedAgainUnderTheSameAddressIsNoCandidate() {
        ids.ownWatch(a)
        ids.forget(a, gbx)
        assertTrue(ids.removed(listOf(a)).isEmpty())
    }

    @Test fun theValuesKeptPerAddressFollowTheIdAfterARemoval() {
        val store = WatchStore(kv)
        val values = AddressValues(kv, store)
        ids.ownWatch(a)
        val id = ids.of(a)
        kv.put("WatchAlias_$a", "Blue one"); kv.put("KeepConnected_$a", "off"); kv.put("WatchRole_$a", "sync")
        kv.put("DeviceName_$a", gbx); kv.put("home.snapshot.$a", "{\"batteryLevel\":70}")
        // Removed: kept under the id, then the address's own go with the removal.
        values.keep(a, id)
        listOf("WatchAlias_", "KeepConnected_", "WatchRole_", "DeviceName_", "home.snapshot.").forEach { kv.delete(it + a) }
        ids.forget(a, gbx)
        // Paired again: the new address got its defaults at the pairing.
        kv.put("KeepConnected_$again", "on"); kv.put("DeviceName_$again", gbx)
        ids.sameWatch(again, a)
        val moved = values.move(ids.addressesOf(id, except = again).firstOrNull(), again, id)
        assertEquals("Blue one", kv["WatchAlias_$again"])
        assertEquals("the person's choice wins over the new default", "off", kv["KeepConnected_$again"])
        assertEquals("sync", kv["WatchRole_$again"])
        assertEquals("{\"batteryLevel\":70}", kv["home.snapshot.$again"])
        assertEquals(gbx, kv["DeviceName_$again"])
        assertEquals(listOf(AddressValues.Kind.ALIAS, AddressValues.Kind.KEEP_CONNECTED, AddressValues.Kind.ROLE, AddressValues.Kind.SNAPSHOT), moved)
        // Once: nothing is left to move.
        assertTrue(values.move(a, again, id).isEmpty())
        assertTrue(kv.keys().none { it.startsWith("address.") })
    }

    @Test fun theValuesOfAnOldCardFollowTheSameWatchAnswer() {
        val values = AddressValues(kv)
        ids.ownWatch(a)
        kv.put("WatchAlias_$a", "Blue one"); kv.put("WatchRole_$a", "always"); kv.put("home.snapshot.$a", "{}")
        val s = ids.sameWatch(again, a)
        values.move(a, again, s.id)
        assertEquals("Blue one", kv["WatchAlias_$again"])
        assertEquals("always", kv["WatchRole_$again"])
        assertEquals("{}", kv["home.snapshot.$again"])
        assertNull(kv["WatchAlias_$a"]); assertNull(kv["WatchRole_$a"]); assertNull(kv["home.snapshot.$a"])
    }
}
