package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The plugins' versions under the host's storage rules: a value at most 64K characters, a refused batch writes nothing. */
class PluginStorePartsTest {
    /** The app's rules ([StorageRules]): one value over [MAX] characters refuses the whole batch; [refuseAll] refuses every write. */
    class RuleStorage : PluginStorage {
        val map = LinkedHashMap<String, String>()
        var refused = 0
        var refuseAll = false
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) = putAll(mapOf(key to value))
        override fun delete(key: String) { map.remove(key) }
        override fun keys(): Set<String> = map.keys.toSet()
        override fun putAll(values: Map<String, String?>) {
            if (refuseAll || values.values.any { (it?.length ?: 0) > MAX }) { refused++; return }
            values.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
        }

        companion object { const val MAX = 64 * 1024 }
    }

    private var now = 1_000_000L
    private val storage = RuleStorage()
    private val store = UserPluginStore(storage)
    private val library = PluginLibrary(store, QuickJsEngine()) { now }

    private fun files(version: String, size: Int) = PluginFiles(mapOf(
        Manifest.FILE to PluginLibraryTest.manifest("big", version),
        "index.js" to PluginLibraryTest.code(version) + "// " + "x".repeat(size) + "\n",
    ))

    private suspend fun install(vararg versions: PluginFiles) = versions.forEach { v ->
        assertEquals(Offer.Waiting, library.offer("big", v, PluginSource.folder("big")))
        assertNotNull(library.approve("big"))
    }

    @Test fun aPluginUpdatedOnceIsRemovedAndRestored() = runBlocking {
        val v1 = files("0.1.0", 40_000)
        val v2 = files("0.2.0", 40_000)
        install(v1, v2)
        assertTrue(library.offerRemovalByPerson("big"))
        assertEquals("big", library.remove("big")?.id)
        assertNull(store.load("big"))
        assertTrue(store.ids().isEmpty())
        assertTrue(store.pendingIds().isEmpty())
        assertEquals(listOf("big"), library.removed().map { it.id })
        assertEquals(0, storage.refused)
        assertEquals(v2, library.restore("big")!!.files)
        assertEquals(v2, store.load("big")!!.files)
        assertEquals(v1.files, store.previous("big")!!.files)
    }

    @Test fun aPluginOverOneValueIsKeptInPartsAndRollsBack() = runBlocking {
        val v1 = files("0.1.0", 100_000)
        val v2 = files("0.2.0", 100_000)
        assertTrue(PluginTree.scan(v1.files.mapKeys { "big/" + it.key }.mapValues { it.value.toByteArray() }).errors.isEmpty())
        install(v1, v2)
        assertEquals(v2, store.load("big")!!.files)
        assertEquals(v1, library.rollback("big")!!.files)
        assertEquals(v1, store.load("big")!!.files)
        assertEquals(0, storage.refused)
        // Smaller again: no part of before is left behind.
        install(files("0.3.0", 10))
        assertTrue(storage.keys().toString(), storage.keys().none { it.startsWith("big.files.") })
    }

    /** Plugin "big" of exactly [bytes] as stored ([UserPluginStore.encodedSize]). */
    private fun ofSize(bytes: Int): PluginFiles {
        val base = files("0.1.0", 0)
        return files("0.1.0", bytes - UserPluginStore.encodedSize(base.files))
    }

    private fun scan(f: PluginFiles) = PluginTree.scan(f.files.mapKeys { "big/" + it.key }.mapValues { it.value.toByteArray() })

    @Test fun aPluginOfTheLimitIsTakenOneByteOverIsAnError() = runBlocking {
        assertEquals(512 * 1024, PluginTree.MAX_PLUGIN_BYTES)
        val at = ofSize(PluginTree.MAX_PLUGIN_BYTES)
        assertEquals(PluginTree.MAX_PLUGIN_BYTES, UserPluginStore.encodedSize(at.files))
        assertTrue(scan(at).errors.toString(), scan(at).errors.isEmpty())
        val over = scan(ofSize(PluginTree.MAX_PLUGIN_BYTES + 1))
        assertTrue(over.plugins.isEmpty())
        assertTrue(over.errors.toString(), over.errors.single().message.startsWith("too big:"))
        // One of the limit, updated once, is removed and restored within the storage's 64K characters a value.
        install(at, ofSize(PluginTree.MAX_PLUGIN_BYTES - 10))
        assertTrue(library.offerRemovalByPerson("big"))
        assertEquals("big", library.remove("big")?.id)
        assertNull(store.load("big"))
        assertEquals(at.files, library.restore("big")!!.let { store.previous("big")!!.files })
        assertEquals(0, storage.refused)
        assertTrue(storage.map.values.all { it.length <= RuleStorage.MAX })
    }

    @Test fun aRemovalTheStorageRefusesLeavesThePluginAsItWas() = runBlocking {
        install(files("0.1.0", 10))
        assertTrue(library.offerRemovalByPerson("big"))
        storage.refuseAll = true
        assertNull(library.remove("big"))
        assertNotNull(store.load("big"))
    }

    @Test fun theRuntimeKeepsAPluginWhoseRemovalWasNotWritten() = runBlocking {
        val base = FakeHost()
        val host = object : PluginHost by base { override fun storage(): PluginStorage = storage }
        install(files("0.1.0", 10))
        store.save(store.load("big")!!.copy(on = true, approved = setOf("event:WATCH_BUTTON_PRESSED", "watch.setSetting:note")))
        val rt = JsRuntimePlugin(QuickJsEngine()) { now }
        rt.activate(host)
        assertTrue(rt.views["big"]!!.stored.on)
        assertTrue(library.offerRemovalByPerson("big"))
        storage.refuseAll = true
        rt.approveChange("big")
        storage.refuseAll = false
        assertNotNull(rt.views["big"])
        assertNotNull(store.load("big"))
        rt.deactivate()
    }

    @Test fun sevenDaysAfterARemovalItsSettingsSecretsAndMarksGo() = runBlocking {
        install(files("0.1.0", 10))
        val kept = listOf("settings", "secret", "watch_settings", "watch_secret", "calendar.sent", "calendar.held", "timers")
        kept.forEach { storage.put("big.$it", "{}") }
        assertTrue(library.offerRemovalByPerson("big"))
        library.remove("big")
        now += UserPluginStore.KEEP_REMOVED_MS + 1
        assertTrue(library.removed().isEmpty())
        assertEquals(listOf("big.unwanted"), storage.keys().filter { it.startsWith("big.") })
    }
}
