package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The versions of a plugin: the guards on them (refusals, rollback). */
class PluginLibraryTest {
    private var now = System.currentTimeMillis() + 60_000
    private val store = UserPluginStore(MemStorage())
    private val library = PluginLibrary(store, QuickJsEngine()) { now }

    companion object {
        fun manifest(id: String, version: String = "0.1.0", actions: String = "watch.setSetting:note", extra: String = "") = """
            # a comment
            id: $id
            name: ${id.replaceFirstChar { it.uppercase() }}
            version: $version
            spi: ${PluginApi.VERSION}
            permissions:
              events: [WATCH_BUTTON_PRESSED]
              actions: [$actions]
        """.trimIndent() + extra + "\n"

        fun code(message: String = "hi") = "on('WATCH_BUTTON_PRESSED', () => { watch.setSetting('note', '$message', { reason: 'test' }); });\n"

        fun zip(files: Map<String, String>): ByteArray {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { z -> files.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
            return out.toByteArray()
        }
    }

    @Test fun approveKeepsThePreviousVersionAndRollbackRestoresIt() = runBlocking {
        val v1 = PluginFiles(mapOf(Manifest.FILE to manifest("note"), "index.js" to code("one")))
        val v2 = PluginFiles(mapOf(Manifest.FILE to manifest("note", "0.2.0"), "index.js" to code("two")))
        assertEquals(Offer.Waiting, library.offer("note", v1, PluginSource.folder("note")))
        library.approve("note")
        assertEquals(Offer.Waiting, library.offer("note", v2, PluginSource.folder("note")))
        val c = library.change("note")!!
        assertEquals(listOf("Note 0.1.0 → 0.2.0", "From: User (note)", "Changed index.js (+1 -1)", "Changed manifest.yaml (+1 -1)"), c.summary)
        assertTrue(c.diff.first { it.file == "index.js" }.lines.contains("+ " + code("two").trimEnd()))
        library.approve("note")
        assertEquals(v2, store.load("note")!!.files)
        library.rollback("note")
        assertEquals(v1, store.load("note")!!.files)
        // The version left is not offered again from where it came until it changes.
        assertEquals(Offer.Declined, library.offer("note", v2, PluginSource.folder("note")))
        // A second tap goes forward again.
        library.rollback("note")
        assertEquals(v2, store.load("note")!!.files)
    }

    @Test fun aUserCopyCannotTakeAnOfficialPluginsId() = runBlocking {
        val files = PluginFiles(mapOf(Manifest.FILE to manifest("note"), "index.js" to code()))
        store.save(StoredPlugin("note", files, on = true, approved = emptySet(), source = PluginSource(PluginSource.Kind.CHANNEL, "Pulse Squared", Channels.OFFICIAL_ID, "note")))
        val o = library.offer("note", PluginFiles(files.files + ("index.js" to code("mine"))), PluginSource.folder("note"))
        assertEquals(Offer.Refused(listOf("note is the id of a plugin from Official: give your copy an id of its own")), o)
    }

    @Test fun aPluginOverTheSizeLimitIsRefused() {
        val big = "// " + "x".repeat(PluginTree.MAX_PLUGIN_BYTES) + "\n"
        val scan = PluginTree.scan(mapOf("big/manifest.yaml" to manifest("big").toByteArray(), "big/index.js" to big.toByteArray()))
        assertTrue(scan.errors.single().toString(), scan.errors.single().message.startsWith("too big:"))
    }
}
