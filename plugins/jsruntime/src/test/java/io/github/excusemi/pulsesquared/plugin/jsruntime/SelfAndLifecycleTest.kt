package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import io.github.excusemi.pulsesquared.plugin.api.ValueInfo
import io.github.excusemi.pulsesquared.plugin.api.ValueType
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.LocalDate

/**
 * Plugin interface 0.4.28: the health values of today only of today's read, PLUGIN_STARTED and SETTINGS_CHANGED once
 * per instance, `plugin` (its id and its instance's watch) and `storage.shared` for all instances.
 */
class SelfAndLifecycleTest {
    private val a = WatchId("gshock-aaaaaaaaaaaa")
    private val b = WatchId("gshock-bbbbbbbbbbbb")

    private class Host(val base: FakeHost = FakeHost()) : PluginHost by base {
        val perWatch = HashMap<WatchId, MemStorage>()
        override fun storage(watch: WatchId): PluginStorage = perWatch.getOrPut(watch) { MemStorage() }
    }

    private class Watches(val on: Boolean, val list: List<WatchId>, val first: WatchId) : InstanceWatches {
        override fun parallel() = on
        override fun watches(id: String) = list
        override fun owner() = first
    }

    private val manifest = """
        id: counter
        name: Counter
        version: 0.2.0
        spi: ${PluginApi.VERSION}
        permissions:
          events: [WATCH_BUTTON_PRESSED]
          actions: [watch.setSetting:note]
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
        on('PLUGIN_STARTED', (e) => watch.setSetting('note', 'started' + ' ' + String(e.watch) + ' ' + (plugin.watch ? plugin.watch.model + ' ' + plugin.watch.address : 'none')));
        on('SETTINGS_CHANGED', (e) => watch.setSetting('note', 'changed' + ' ' + e.fields.key + ' ' + String(e.watch)));
        on('WATCH_BUTTON_PRESSED', () => {
          const n = (storage.shared.get('n') || 0) + 1;
          storage.shared.set('n', n);
          const own = (storage.get('n') || 0) + 1;
          storage.set('n', own);
          watch.setSetting('note', plugin.id + ' ' + plugin.version + ' ' + n + ' ' + own);
        });
    """.trimIndent()

    private fun press(w: WatchId, id: String) = WatchEvent.Logged(
        EventRecord(id, EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private fun host(js: String = code): Host {
        val host = Host()
        host.base.contextNow = EventContext.of(listOf(
            PairedWatch(a, "CASIO GBX-H5600", emptySet(), connected = true, model = "GBX-H5600-1"),
            PairedWatch(b, "CASIO DW-H5600", emptySet(), connected = true, model = "DW-H5600-1"),
        ))
        UserPluginStore(host.storage()).save(StoredPlugin("counter", PluginFiles(mapOf(Manifest.FILE to manifest, "index.js" to js)), on = true,
            approved = setOf("event:WATCH_BUTTON_PRESSED", "watch.setSetting:note", "storage")))
        return host
    }

    private fun sent(host: Host) = host.base.writes.map { it.watch to it.note }.also { host.base.writes.clear() }

    @Test fun twoWatchesEachStartOnceKnowTheirWatchAndShareTheSharedStore() = runBlocking {
        val host = host()
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        rt.instances = Watches(on = true, list = listOf(a, b), first = a)
        rt.activate(host)
        // PLUGIN_STARTED once per instance, each with its own watch.
        assertEquals(
            setOf(a to "started ${a.key} GBX-H5600-1 AA:AA:AA:AA:AA:AA", b to "started ${b.key} DW-H5600-1 BB:BB:BB:BB:BB:BB"),
            sent(host).also { assertEquals(2, it.size) }.toSet(),
        )
        // plugin.id is the id the app writes ("js:<id>"); the shared store counts both, each own store its own.
        rt.onEvent(press(a, "e1")); rt.onEvent(press(b, "e2")); rt.onEvent(press(a, "e3"))
        assertEquals(listOf(a to "js:counter 0.2.0 1 1", b to "js:counter 0.2.0 2 1", a to "js:counter 0.2.0 3 2"), sent(host))
        // SETTINGS_CHANGED once per instance it is for: a shared setting all, one watch's value only that watch's instance.
        rt.setSetting("counter", "url", "https://home", pack = false)
        assertEquals(setOf(a to "changed url undefined", b to "changed url undefined"), sent(host).also { assertEquals(2, it.size) }.toSet())
        rt.setSetting("counter", "greeting", "Yo", pack = false, watch = b.key)
        assertEquals(listOf(b to "changed greeting ${b.key}"), sent(host))
    }

    @Test fun oneWatchAtATimeIsOneInstanceOfNoWatch() = runBlocking {
        val host = host()
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        rt.instances = Watches(on = false, list = listOf(a, b), first = a)
        rt.activate(host)
        // One instance, plugin.watch null; its actions go to the connected watch.
        assertEquals(1, sent(host).also { assertEquals("started undefined none", it.single().second) }.size)
        rt.onEvent(press(b, "e1"))
        assertEquals(listOf(b to "js:counter 0.2.0 1 1"), sent(host))
    }

    @Test fun codeWithItsOwnPluginNameStillRuns() = runBlocking {
        val host = host("var plugin = 'mine';\non('WATCH_BUTTON_PRESSED', () => watch.setSetting('note', String(plugin) + ' ' + 'x'));")
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        rt.activate(host)
        rt.onEvent(press(a, "e1"))
        assertEquals(listOf(a to "mine x"), sent(host))
    }

    private val catalog = listOf(
        ValueInfo("health.kcal_today", "kcal", DataUse.STEPS, ValueType.WHOLE, "kcal"),
        ValueInfo("health.steps_today", "steps", DataUse.STEPS, ValueType.WHOLE, "steps"),
        ValueInfo("health.closed_day_steps", "steps", DataUse.STEPS, ValueType.WHOLE, "steps"),
        ValueInfo("health.hr_rest", "rest", DataUse.HEART_RATE, ValueType.WHOLE, "bpm"),
    )

    private fun values(ctx: EventContext, today: LocalDate, uses: Set<DataUse> = setOf(DataUse.STEPS)) =
        JsonParser.parseString(JsState.json(ctx, catalog, uses, today = today)).asJsonObject["watches"].asJsonArray[0].asJsonObject["values"].asJsonObject

    @Test fun yesterdaysKcalAfterMidnightIsNotTodays() {
        val read = mapOf("health.kcal_today" to 2_345, "health.steps_today" to 9_000, "health.closed_day_steps" to 8_000, "health.hr_rest" to 52, "health.recorded_at" to "2026-12-08T23:40:00")
        val ctx = EventContext.of(listOf(PairedWatch(a, "CASIO GBX-H5600", emptySet(), connected = true)), mapOf(a to read))
        // 00:05 the next day, no read yet: the values of today are absent; when it was read and the closed day stay.
        val after = values(ctx, LocalDate.of(2026, 12, 9))
        assertFalse(after.has("health.kcal_today"))
        assertFalse(after.has("health.steps_today"))
        assertEquals(8_000, after["health.closed_day_steps"].asInt)
        assertEquals("2026-12-08T23:40:00", after["health.recorded_at"].asString)
        // The same day: all of them.
        val same = values(ctx, LocalDate.of(2026, 12, 8))
        assertEquals(2_345, same["health.kcal_today"].asInt)
        // recorded_at comes with any health value, here the heart rate's alone (its catalog kind is STEPS).
        val hr = values(ctx, LocalDate.of(2026, 12, 8), setOf(DataUse.HEART_RATE))
        assertEquals(setOf("health.hr_rest", "health.recorded_at"), hr.keySet())
        assertFalse(values(ctx, LocalDate.of(2026, 12, 9), setOf(DataUse.HEART_RATE)).has("health.hr_rest"))
    }

    @Test fun aReadDatedAfterThePhonesTodayIsKept() {
        // The watch a few seconds ahead around midnight: its read of the new day is fresh, not of an earlier day.
        val read = mapOf("health.kcal_today" to 12, "health.recorded_at" to "2026-12-09T00:00:05")
        val ctx = EventContext.of(listOf(PairedWatch(a, "CASIO GBX-H5600", emptySet(), connected = true)), mapOf(a to read))
        assertEquals(12, values(ctx, LocalDate.of(2026, 12, 8))["health.kcal_today"].asInt)
    }
}
