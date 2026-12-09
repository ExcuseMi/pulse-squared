package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** storage.*: permission, quota, bad input, kept across a restart, a dry run stores nothing, gone with the plugin. */
class StorageServiceTest {
    private fun manifest(storage: Boolean = true) = (ManifestParser.parse(
        """
        id: keeper
        name: Keeper
        version: 0.1.0
        spi: ${PluginApi.VERSION}
        permissions:
          storage: $storage
        """.trimIndent(),
    ) as ManifestResult.Ok).manifest

    private val mem = MemStorage()

    /** The logs of one LOCALE_CHANGED (no permission needed) through [code]'s handler, in a fresh warm context. */
    private fun run(code: String, approved: Set<String> = setOf("storage"), m: Manifest = manifest()): List<String> = runBlocking {
        val r = UserPluginRunner(m, "on('LOCALE_CHANGED', () => { $code });", approved, QuickJsEngine(), store = JsStorage(mem, "keeper"))
        assertEquals(null, r.start())
        r.handle("LOCALE_CHANGED", "{\"kind\":\"LOCALE_CHANGED\"}")!!.let { listOfNotNull(it.error?.message) + it.logs }.also { r.close() }
    }

    @Test fun valuesComeBackAfterARestartAsTheyWereSet() {
        run("storage.set('n', 3); storage.set('o', { a: [1, 'x'], b: true }); storage.set('gone', 1); storage.remove('gone');")
        // A new context (the app started again) reads them from the runtime's storage.
        assertEquals(
            listOf("3 {\"a\":[1,\"x\"],\"b\":true} undefined n,o"),
            run("log([storage.get('n'), JSON.stringify(storage.get('o')), String(storage.get('gone')), storage.keys().join(',')].join(' '));"),
        )
        assertTrue(mem.keys().single() == "keeper.store")
    }

    @Test fun withoutThePermissionEveryCallIsRefused() {
        val code = "for (const f of [() => storage.get('a'), () => storage.set('a', 1), () => storage.keys()]) { try { f(); log('ran'); } catch (e) { log(e.message); } }"
        assertEquals(List(3) { "not in manifest.yaml: storage" }, run(code, m = manifest(storage = false)))
        assertEquals(List(3) { "not approved: storage" }, run(code, approved = emptySet()))
        assertTrue(mem.keys().isEmpty())
    }

    @Test fun theQuotaAndBadInputAreRefusedAndNothingIsHalfWritten() {
        val logs = run(
            """
            const tries = [
              () => storage.set('big', 'x'.repeat(${JsStorage.MAX_VALUE})),
              () => storage.set('', 1),
              () => storage.set('k'.repeat(${JsStorage.MAX_KEY + 1}), 1),
              () => storage.set('f', () => 1),
              () => storage.set('u', undefined),
              () => { for (let i = 0; i < ${JsStorage.MAX_KEYS + 1}; i++) storage.set('k' + i, i); },
            ];
            for (const f of tries) { try { f(); log('stored'); } catch (e) { log(e.message); } }
            log(storage.keys().length);
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                "storage: a value of more than 1 MB", "storage: a key of 1 to 100 characters", "storage: a key of 1 to 100 characters",
                "storage.set(key, value): a value JSON can hold", "storage.set(key, value): a value JSON can hold",
                "storage: more than 4096 keys", "4096",
            ),
            logs,
        )
        assertTrue(JsStorage.size(JsStorage(mem, "keeper").all()) <= JsStorage.MAX_BYTES)
    }

    @Test fun fourMegabytesFitAndOneByteMoreDoesNot() {
        // Four values of just under 1 MB (the JSON text has its two quotes) and their keys: 4 MB less 28 bytes, so a fifth key of 200 does not fit.
        val each = JsStorage.MAX_VALUE - 10
        val logs = run(
            """
            for (const k of ['a', 'b', 'c', 'd']) storage.set(k, 'x'.repeat($each));
            log('four');
            try { storage.set('e', 'x'.repeat(200)); log('stored'); } catch (e) { log(e.message); }
            storage.set('a', 'y'.repeat($each));
            log(storage.keys().join(','));
            """.trimIndent(),
        )
        assertEquals(listOf("four", "storage: more than 4 MB", "a,b,c,d"), logs)
        val kept = JsStorage(mem, "keeper").all()
        assertTrue(JsStorage.size(kept) <= JsStorage.MAX_BYTES && JsStorage.size(kept) > JsStorage.MAX_BYTES - 1024)
        assertTrue(kept.getValue("a").startsWith("\"y"))
    }

    @Test fun aStoreOnDiskIsItsOwnFileAndComesBack() {
        val dir = java.nio.file.Files.createTempDirectory("stores").toFile()
        val files = PluginStoreFiles(dir)
        fun runner() = UserPluginRunner(manifest(), "on('LOCALE_CHANGED', (e) => { if (!storage.get('n')) storage.set('n', 'x'.repeat(1000000)); log(storage.get('n').length); });", setOf("storage"), QuickJsEngine(), store = JsStorage(DiskStoreFile(files.file("keeper", null))))
        runBlocking {
            for (i in 1..2) {
                val r = runner()
                assertEquals(null, r.start())
                assertEquals(listOf("1000000"), r.handle("LOCALE_CHANGED", """{"kind":"LOCALE_CHANGED"}""")!!.let { listOfNotNull(it.error?.message) + it.logs })
                r.close()
            }
        }
        assertEquals(listOf("keeper.json"), dir.list()!!.toList())
        files.deleteAll("keeper")
        assertTrue(dir.list()!!.isEmpty())
        dir.deleteRecursively()
    }

    @Test fun aDryRunStoresNothing() = runBlocking {
        val r = UserPluginRunner(manifest(), "on('LOCALE_CHANGED', () => { storage.set('a', 1); log(storage.get('a')); });", setOf("storage"), QuickJsEngine(), store = JsStorage(mem, "keeper"))
        val out = r.dryRun("LOCALE_CHANGED", "{\"kind\":\"LOCALE_CHANGED\"}")
        assertEquals(listOf("1"), out.logs)
        assertTrue(mem.keys().isEmpty())
    }

    @Test fun theStoreGoesWhenTheRemovedPluginIsNoLongerKept() {
        val s = UserPluginStore(mem)
        val p = StoredPlugin("keeper", PluginFiles(mapOf(Manifest.FILE to "id: keeper")), on = false, approved = emptySet())
        s.save(p)
        JsStorage(mem, "keeper").write(mapOf("a" to "1"))
        s.remove("keeper", "Keeper", 0)
        // Kept while it may be restored.
        assertEquals(mapOf("a" to "1"), JsStorage(mem, "keeper").all())
        s.forgetRemoved("keeper", data = true)
        assertTrue(JsStorage(mem, "keeper").all().isEmpty())
    }
}
