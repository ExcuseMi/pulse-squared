package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Several watches: a JS plugin runs once per watch it is on for. Each instance has its own storage and settings, gets
 * the events of its watch and the phone's, and sends its watch actions to its own watch. The setup of one watch's
 * time (storage, settings) becomes the first watch's instance unchanged (the migration).
 */
class InstancesTest {
    private val a = WatchId("gshock-aaaaaaaaaaaa")
    private val b = WatchId("gshock-bbbbbbbbbbbb")

    /** [FakeHost] with a store of its own per watch ([PluginHost.storage] of a watch). */
    private class Host(val base: FakeHost = FakeHost()) : PluginHost by base {
        val perWatch = HashMap<WatchId, MemStorage>()
        override fun storage(watch: WatchId): PluginStorage = perWatch.getOrPut(watch) { MemStorage() }
    }

    private class Watches(var on: Boolean, var list: List<WatchId>, val first: WatchId) : InstanceWatches {
        override fun parallel() = on
        override fun watches(id: String) = list
        override fun owner() = first
    }

    private val manifest = """
        id: counter
        name: Counter
        version: 0.1.0
        spi: ${PluginApi.VERSION}
        permissions:
          events: [WATCH_BUTTON_PRESSED, HOME_ENTERED]
          actions: [watch.notify]
          storage: true
        settings:
          - key: greeting
            type: text
            default: Hello
          - key: url
            type: text
            default: none
            shared: true
    """.trimIndent() + "\n"

    private val code = """
        function count() { const n = (storage.get('n') || 0) + 1; storage.set('n', n); return n; }
        on('WATCH_BUTTON_PRESSED', () => watch.notify(settings.greeting, String(count()) + ' ' + settings.url));
        on('HOME_ENTERED', () => watch.notify('home', String(count())));
    """.trimIndent()

    private fun press(w: WatchId, id: String) = WatchEvent.Logged(
        EventRecord(id, EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private val home = WatchEvent.Logged(
        EventRecord("p1", EventKind.HOME_ENTERED, EventActor(ActorType.PHONE, "phone", "Phone"), 1_000L, "UTC", null, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    /** A host with the plugin of one watch's time: on, its storage n = 5 and its greeting set to "Hi". */
    private fun before(): Host {
        val host = Host()
        host.base.contextNow = EventContext.of(listOf(
            PairedWatch(a, "CASIO GBX-H5600", emptySet(), connected = true),
            PairedWatch(b, "CASIO GMW-B5000", emptySet(), connected = true),
        ))
        UserPluginStore(host.storage()).save(StoredPlugin("counter", PluginFiles(mapOf(Manifest.FILE to manifest, "index.js" to code)), on = true,
            approved = setOf("event:WATCH_BUTTON_PRESSED", "event:HOME_ENTERED", "watch.notify", "storage")))
        JsStorage(host.storage(), "counter").write(mapOf("n" to "5"))
        host.storage().put("counter.settings", "{\"greeting\":\"Hi\",\"url\":\"https://home\"}")
        return host
    }

    private fun sent(host: Host) = host.base.writes.map { it.watch to (it.what as WatchNotification).let { n -> "${n.title} ${n.text}" } }.also { host.base.writes.clear() }

    @Test fun oneWatchAtATimeIsOneRunnerForTheConnectedWatch() = runBlocking {
        val host = before()
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        rt.instances = Watches(on = false, list = listOf(a, b), first = a)
        rt.activate(host)
        rt.onEvent(press(b, "e1"))
        rt.onEvent(home)
        // As before: the press's watch, and the phone event to the first connected watch; one store.
        assertEquals(listOf(b to "Hi 6 https://home", a to "home 7"), sent(host))
        assertTrue(host.perWatch.isEmpty())
    }

    @Test fun theSetupOfOneWatchBecomesTheFirstWatchsInstance() = runBlocking {
        val host = before()
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        val watches = Watches(on = true, list = listOf(a), first = a)
        rt.instances = watches
        rt.activate(host)
        rt.onEvent(press(a, "e1"))
        // Its storage (5, now 6), its own setting and the shared one, as before; nothing in a watch's store.
        assertEquals(listOf(a to "Hi 6 https://home"), sent(host))
        assertEquals("6", JsStorage(host.storage(), "counter").all()["n"])
        // A press on a watch it is not on for reaches no instance.
        rt.onEvent(press(b, "e2"))
        assertEquals(emptyList<Pair<WatchId, String>>(), sent(host))
        assertTrue(host.perWatch.values.all { it.map.isEmpty() })
    }

    @Test fun eachWatchItIsOnForHasItsOwnInstance() = runBlocking {
        val host = before()
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        val watches = Watches(on = true, list = listOf(a), first = a)
        rt.instances = watches
        rt.activate(host)
        watches.list = listOf(a, b)
        rt.instancesChanged("counter")
        rt.onEvent(press(b, "e1"))
        // Its own storage (from 1), its own greeting (the default), the shared URL.
        assertEquals(listOf(b to "Hello 1 https://home"), sent(host))
        assertEquals("1", JsStorage(host.perWatch.getValue(b), "counter").all()["n"])
        // A phone event reaches every instance, each sending to its own watch.
        rt.onEvent(home)
        assertEquals(setOf(a to "home 6", b to "home 2"), sent(host).toSet())
        // Its greeting for the second watch is that watch's only.
        rt.setSetting("counter", "greeting", "Yo", pack = false, watch = b.key)
        rt.onEvent(press(a, "e2")); rt.onEvent(press(b, "e3"))
        assertEquals(listOf(a to "Hi 7 https://home", b to "Yo 3 https://home"), sent(host))
        assertEquals(mapOf(a.key to listOf("counter"), b.key to listOf("counter")), rt.instanceMap())
        // Off for the first watch: only the second one's instance runs.
        watches.list = listOf(b)
        rt.instancesChanged("counter")
        rt.onEvent(home)
        assertEquals(listOf(b to "home 4"), sent(host))
    }

    @Test fun aSharedSettingNeedsAManifestSettingAndNotPerWatch() {
        val bad = manifest.replace("    shared: true\n", "    shared: true\n    per_watch: true\n")
        val r = ManifestParser.parse(bad)
        assertTrue(r.toString(), r is ManifestResult.Invalid && r.errors.any { it.field.orEmpty().endsWith(".shared") })
        val m = (ManifestParser.parse(manifest) as ManifestResult.Ok).manifest
        assertEquals(listOf(false, true), m.settings.map { it.shared })
    }
}
