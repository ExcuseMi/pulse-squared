package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A JS plugin's triggers (plugin interface 0.4.21): manifest.yaml `provides.triggers` read and checked,
 * `triggers.fire` passed to the host only for a declared id and declared fields, older plugins still loading, and what
 * the app's adapter reads.
 */
class TriggersServiceTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private val press = WatchEvent.Logged(
        EventRecord("e1", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private val manifest = """
        id: door
        name: Door
        version: 1.0.0
        spi: ${PluginApi.VERSION}
        permissions:
          events: [WATCH_BUTTON_PRESSED]
        provides:
          triggers:
            - id: rang
              name: trig_rang
              description: Someone rang
              fields: [who, floor]
            - id: open
              name: Door open
        strings:
          en:
            trig_rang: Doorbell
          nl:
            trig_rang: Deurbel
    """.trimIndent() + "\n"

    private class Ran(val host: FakeHost, val rt: JsRuntimePlugin) {
        val runs get() = rt.views["door"]?.runs.toString()
    }

    private fun run(code: String): Ran = runBlocking {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(
            StoredPlugin("door", PluginFiles(mapOf(Manifest.FILE to manifest, "index.js" to code)), on = true, approved = setOf("event:WATCH_BUTTON_PRESSED")),
        )
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        rt.activate(host)
        rt.onEvent(press)
        Ran(host, rt)
    }

    private fun errors(provides: String, spi: String = PluginApi.VERSION) =
        (ManifestParser.parse("id: x\nname: X\nversion: 1\nspi: $spi\nprovides:\n$provides") as ManifestResult.Invalid).errors.map { "${it.field}: ${it.message}" }

    @Test fun theManifestDeclaresTriggers() {
        val m = (ManifestParser.parse(manifest) as ManifestResult.Ok).manifest
        assertEquals(listOf("rang", "open"), m.providedTriggers.map { it.id })
        assertEquals(listOf("who", "floor"), m.providedTriggers[0].fields)
        assertTrue(errors("  triggers:\n    - id: A\n      name: A\n").single().startsWith("provides.triggers[0].id:"))
        assertTrue(errors("  triggers:\n    - id: a\n").single().startsWith("provides.triggers[0].name:"))
        assertTrue(errors("  triggers:\n    - id: a\n      name: A\n      fields: [Who]\n").single().startsWith("provides.triggers[0].fields:"))
        assertTrue(errors("  triggers:\n    - id: a\n      name: A\n      fields: who\n").single().contains("a list of names"))
        assertTrue(errors("  triggers:\n    - id: a\n      name: A\n      urgent: true\n").single().contains("unknown field"))
    }

    @Test fun anOlderInterfaceCannotDeclareThemButOlderPluginsStillLoad() {
        assertTrue(errors("  triggers:\n    - id: a\n      name: A\n", spi = "0.4.20").single().contains("needs spi: 0.4.21"))
        for (v in listOf("0.4.17", "0.4.18", "0.4.19", "0.4.20")) {
            assertTrue(v, ManifestParser.parse("id: x\nname: X\nversion: 1\nspi: $v\n") is ManifestResult.Ok)
            assertTrue(v, PluginApi.compatible(v))
        }
        assertTrue(ManifestParser.parse("id: x\nname: X\nversion: 1\nspi: 0.4.20\nprovides:\n  actions:\n    - id: a\n      name: A\n") is ManifestResult.Ok)
    }

    @Test fun fireGivesTheDeclaredTriggerWithItsFields() {
        val ran = run("on('WATCH_BUTTON_PRESSED', () => { triggers.fire('rang', { who: 'Ann', floor: 2 }); triggers.fire('open', null, { watch: 'w2' }); });")
        assertEquals(
            listOf(Triple("rang", null, mapOf("who" to "Ann", "floor" to "2")), Triple("open", WatchId("w2"), emptyMap())),
            ran.host.triggersFired,
        )
    }

    @Test fun anUndeclaredIdOrFieldIsRefused() {
        val ran = run(
            "on('WATCH_BUTTON_PRESSED', () => {" +
                " try { triggers.fire('nope'); } catch (e) { log('A ' + e.message); }" +
                " try { triggers.fire('rang', { colour: 'red' }); } catch (e) { log('B ' + e.message); }" +
                " try { triggers.fire('rang', 'Ann'); } catch (e) { log('C ' + e.message); }" +
                " try { triggers.fire('open', { who: { a: 1 } }); } catch (e) { log('D ' + e.message); } });",
        )
        assertEquals(emptyList<Any>(), ran.host.triggersFired)
        assertTrue(ran.runs, ran.runs.contains("A triggers.fire: id is one of rang, open"))
        assertTrue(ran.runs, ran.runs.contains("B triggers.fire: field colour is not declared (one of who, floor)"))
        assertTrue(ran.runs, ran.runs.contains("C triggers.fire(id, fields): fields is an object"))
        assertTrue(ran.runs, ran.runs.contains("D triggers.fire: field who is a text"))
    }

    @Test fun aPluginWithoutTriggersCannotFireOne() {
        val m = (ManifestParser.parse("id: x\nname: X\nversion: 1\nspi: ${PluginApi.VERSION}\n") as ManifestResult.Ok).manifest
        val e = runCatching { JsTriggers.fire(m, "{\"id\":\"a\"}") }.exceptionOrNull()
        assertTrue(e?.message.orEmpty(), e is JsRefused && e.message!!.contains("not declared"))
    }

    @Test fun theAdapterReadsTriggersInTheAppsLanguage() = runBlocking {
        val ran = run("")
        val p = JsRuntimePlugin.providedSources()?.single { it.id == "door" }!!
        // FakeHost's locale is nl-BE.
        assertEquals(listOf("Deurbel", "Door open"), p.triggers.map { it.name })
        assertEquals(listOf("who", "floor"), p.triggers[0].fields)
        ran.rt.deactivate()
    }
}
