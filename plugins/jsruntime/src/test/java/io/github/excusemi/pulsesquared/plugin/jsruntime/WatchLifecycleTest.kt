package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.ConnectionKind
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import io.github.excusemi.pulsesquared.plugin.api.UiBlock
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Several watches over time: a watch removed, its data deleted (the first watch's too), a watch paired after a plugin
 * was turned on; per instance: blocks, a required setting, an overrun.
 */
class WatchLifecycleTest {
    private val a = WatchId("gshock-aaaaaaaaaaaa")
    private val b = WatchId("gshock-bbbbbbbbbbbb")

    private class Host(val base: FakeHost = FakeHost()) : PluginHost by base {
        val perWatch = HashMap<WatchId, MemStorage>()
        override fun storage(watch: WatchId): PluginStorage = perWatch.getOrPut(watch) { MemStorage() }
    }

    private class Watches(var list: List<WatchId>, val first: WatchId, var open: WatchId? = null) : InstanceWatches {
        override fun parallel() = true
        override fun watches(id: String) = list
        override fun owner() = first
        override fun opened() = open
    }

    private fun manifest(settings: String = "") = """
        id: counter
        name: Counter
        version: 0.1.0
        spi: ${PluginApi.VERSION}
        permissions:
          events: [WATCH_BUTTON_PRESSED, HOME_ENTERED]
          actions: [watch.setSetting:note]
          storage: true
    """.trimIndent() + "\n" + settings

    /** Each instance counts in memory and in its store, and shows its watch in its blocks. */
    private val code = """
        let n = 0;
        on('HOME_ENTERED', () => {
          n++;
          storage.set('n', n);
          storage.shared.set('seen', true);
          ui.show([{ type: 'text', text: plugin.watch ? plugin.watch.id : 'none' }]);
          watch.setSetting('note', String(n));
        });
        on('WATCH_BUTTON_PRESSED', () => { for (;;) {} });
    """.trimIndent()

    private val home = WatchEvent.Logged(
        EventRecord("p1", EventKind.HOME_ENTERED, EventActor(ActorType.PHONE, "phone", "Phone"), 1_000L, "UTC", null, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private fun press(w: WatchId) = WatchEvent.Logged(
        EventRecord("e-" + w.key, EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private fun host(settings: String = "", code: String = this.code): Host {
        val host = Host()
        host.base.contextNow = EventContext.of(listOf(
            PairedWatch(a, "CASIO GBX-H5600", emptySet(), connected = true),
            PairedWatch(b, "CASIO GMW-B5000", emptySet(), connected = true),
        ))
        UserPluginStore(host.storage()).save(StoredPlugin("counter", PluginFiles(mapOf(Manifest.FILE to manifest(settings), "index.js" to code)), on = true,
            approved = setOf("event:WATCH_BUTTON_PRESSED", "event:HOME_ENTERED", "watch.setSetting:note", "storage")))
        return host
    }

    private fun sent(host: Host) = host.base.writes.map { it.watch to it.note }.also { host.base.writes.clear() }

    private suspend fun runtime(host: Host, watches: Watches, files: PluginStoreFiles? = null): JsRuntimePlugin {
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        rt.instances = watches
        rt.storeFiles = files
        rt.activate(host)
        return rt
    }

    private fun <T> withDir(block: (File) -> T): T {
        val dir = kotlin.io.path.createTempDirectory("lifecycle").toFile()
        try { return block(dir) } finally { dir.deleteRecursively() }
    }

    @Test fun aRemovedWatchsInstanceStopsAtOnceAndDeletingItsDataStaysDeleted() = withDir { dir ->
        runBlocking {
            val host = host()
            val files = PluginStoreFiles(File(dir, PluginStoreFiles.EXPORT_DIR))
            val watches = Watches(listOf(a, b), first = a)
            val rt = runtime(host, watches, files)
            rt.onEvent(home)
            assertEquals(setOf(a to "1", b to "1"), sent(host).toSet())
            assertTrue(files.file("counter", b.key).isFile)
            // Removed: the app no longer lists it for the plugin, and the runtime hears WatchRemoved.
            watches.list = listOf(a)
            rt.onEvent(WatchEvent.WatchRemoved(b))
            assertEquals(mapOf(a.key to listOf("counter")), rt.instanceMap())
            rt.onEvent(home)
            assertEquals(listOf(a to "2"), sent(host))
            // Its data deleted: the store is gone and no later event writes it again.
            rt.onEvent(WatchEvent.WatchForgotten(b))
            assertFalse(files.file("counter", b.key).exists())
            assertFalse(files.uiFile("counter@${b.key}").exists())
            rt.onEvent(home)
            assertFalse(files.file("counter", b.key).exists())
            rt.deactivate()
        }
    }

    @Test fun deletingTheFirstWatchsDataDeletesItsStoreAndBlocksNotTheSharedStore() = withDir { dir ->
        runBlocking {
            val host = host()
            val files = PluginStoreFiles(File(dir, PluginStoreFiles.EXPORT_DIR))
            val watches = Watches(listOf(a), first = a)
            val rt = runtime(host, watches, files)
            rt.onEvent(home)
            // The first watch's instance keeps the plugin's own files.
            assertTrue(files.file("counter", null).isFile)
            assertTrue(files.uiFile("counter").isFile)
            watches.list = emptyList()
            rt.onEvent(WatchEvent.WatchRemoved(a))
            rt.onEvent(WatchEvent.WatchForgotten(a))
            assertFalse(files.file("counter", null).exists())
            assertFalse(files.uiFile("counter").exists())
            assertNull(rt.views["counter"]!!.ui)
            assertTrue(files.sharedFile("counter").isFile)
            rt.deactivate()
        }
    }

    @Test fun aWatchPairedAfterThePluginWasTurnedOnGetsItsInstance() = runBlocking {
        val host = host()
        val watches = Watches(emptyList(), first = a)
        val rt = runtime(host, watches)
        assertTrue(rt.instanceMap().isEmpty())
        // The page says why it does not run.
        val noWatch = listOf(RuntimeTexts.EN, RuntimeTexts.NL).map { it.getValue("status_on_no_watch") }
        assertTrue(rt.views["counter"]!!.note, rt.views["counter"]!!.note in noWatch)
        // The first watch is paired and connects.
        watches.list = listOf(a)
        rt.onEvent(WatchEvent.Connected(a, ConnectionKind.USER))
        assertEquals(mapOf(a.key to listOf("counter")), rt.instanceMap())
        rt.onEvent(home)
        assertEquals(listOf(a to "1"), sent(host))
        rt.deactivate()
    }

    @Test fun thePageShowsTheOpenedWatchsBlocks() = runBlocking {
        val host = host()
        val watches = Watches(listOf(a, b), first = a, open = a)
        val rt = runtime(host, watches)
        rt.onEvent(home)
        assertEquals(listOf(UiBlock.Text(a.key)), rt.views["counter"]!!.ui!!.blocks)
        watches.open = b
        rt.refreshWatches("counter")
        assertEquals(listOf(UiBlock.Text(b.key)), rt.views["counter"]!!.ui!!.blocks)
        rt.deactivate()
    }

    @Test fun aRequiredSettingEmptyForOneWatchHoldsOnlyItsInstance() = runBlocking {
        val required = """
            settings:
              - key: name
                type: text
                required: true
        """.trimIndent() + "\n"
        val host = host(required)
        host.storage().put("counter.watch_settings", """{"name":{"${a.key}":"Ann"}}""")
        val watches = Watches(listOf(a, b), first = a)
        val rt = runtime(host, watches)
        assertEquals(mapOf(a.key to listOf("counter")), rt.instanceMap())
        assertNotNull(rt.views["counter"]!!.waitLine)
        assertEquals("name", rt.views["counter"]!!.missing?.key)
        // Filled in for the second watch: its instance starts.
        rt.setSetting("counter", "name", "Bob", pack = false, watch = b.key)
        assertEquals(mapOf(a.key to listOf("counter"), b.key to listOf("counter")), rt.instanceMap())
        assertNull(rt.views["counter"]!!.waitLine)
        rt.deactivate()
    }

    @Test fun anOverrunRestartsOnlyThatInstance() = runBlocking {
        val host = host()
        val watches = Watches(listOf(a, b), first = a)
        val rt = runtime(host, watches)
        rt.onEvent(home)
        assertEquals(setOf(a to "1", b to "1"), sent(host).toSet())
        // The second watch's instance runs over its time: it starts again, the first goes on with what it had.
        rt.onEvent(press(b))
        rt.onEvent(home)
        assertEquals(setOf(a to "2", b to "1"), sent(host).toSet())
        rt.deactivate()
    }

    @Test fun aSecretSetBeforeSeveralWatchesIsMaskedForTheFirstWatch() = runBlocking {
        val secret = """
            settings:
              - key: token
                type: secret
        """.trimIndent() + "\n"
        val host = host(secret, "on('HOME_ENTERED', () => log('token ' + settings.token));")
        // Set while one watch at a time: the plugin's value of before, read by the first watch's instance.
        host.storage().put("counter.secret", """{"token":"tok-12345"}""")
        val rt = runtime(host, Watches(listOf(a), first = a))
        rt.onEvent(home)
        val lines = rt.views["counter"]!!.runs.flatMap { it.lines }
        assertTrue(lines.toString(), "log: token ${Secrets.MARK}" in lines)
        assertTrue(lines.toString(), lines.none { "tok-12345" in it })
        rt.deactivate()
    }
}
