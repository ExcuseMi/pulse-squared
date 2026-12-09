package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A JS plugin's watch content (plugin interface 0.4.22): manifest.yaml `provides.content` read and checked,
 * `content.set` passed to the host only for a declared slot kind, plugins of 0.4.17 to 0.4.21 still loading, and the
 * implicit role of a plugin that may set the face (`watch.setSetting:watch_face`).
 */
class ContentServiceTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private val press = WatchEvent.Logged(
        EventRecord("e1", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private val manifest = """
        id: meeting
        name: Meeting
        version: 1.0.0
        spi: ${PluginApi.VERSION}
        permissions:
          events: [WATCH_BUTTON_PRESSED]
        provides:
          content:
            - slots: [CUSTOM_ITEM, WORLD_CITY]
              name: Next meeting
    """.trimIndent() + "\n"

    private fun errors(provides: String, spi: String = PluginApi.VERSION) =
        (ManifestParser.parse("id: x\nname: X\nversion: 1\nspi: $spi\nprovides:\n$provides") as ManifestResult.Invalid).errors.map { "${it.field}: ${it.message}" }

    @Test fun theManifestDeclaresContent() {
        val m = (ManifestParser.parse(manifest) as ManifestResult.Ok).manifest
        assertEquals(listOf(ManifestContent(listOf("CUSTOM_ITEM", "WORLD_CITY"), "Next meeting")), m.content)
        assertTrue(errors("  content:\n    - slots: [ALARM]\n").single().startsWith("provides.content[0].slots: one of FACE, CUSTOM_ITEM, WORLD_CITY"))
        assertTrue(errors("  content:\n    - name: X\n").single().startsWith("provides.content[0].slots:"))
        assertTrue(errors("  content:\n    - slots: [FACE]\n      id: x\n").single().contains("unknown field"))
    }

    @Test fun olderPluginsLoadAndCannotDeclareIt() {
        assertTrue(errors("  content:\n    - slots: [FACE]\n", spi = "0.4.21").single().contains("needs spi: 0.4.22"))
        for (v in listOf("0.4.17", "0.4.18", "0.4.19", "0.4.20", "0.4.21")) {
            assertTrue(v, PluginApi.compatible(v))
            assertTrue(v, ManifestParser.parse("id: x\nname: X\nversion: 1\nspi: $v\n") is ManifestResult.Ok)
        }
    }

    @Test fun setChecksTheSlot() {
        val m = (ManifestParser.parse(manifest) as ManifestResult.Ok).manifest
        assertEquals(JsContent.SetCall("WORLD_CITY:2", "Asia/Tokyo", null), JsContent.set(m, """{"slot":"world_city:2","value":"Asia/Tokyo"}"""))
        assertEquals(JsContent.SetCall("CUSTOM_ITEM", "steps", "w1"), JsContent.set(m, """{"slot":"CUSTOM_ITEM","value":"steps","watch":"w1"}"""))
        fun refused(json: String) = runCatching { JsContent.set(m, json) }.exceptionOrNull()?.message.orEmpty()
        assertTrue(refused("""{"slot":"FACE","value":"tide"}""").contains("slot is one of CUSTOM_ITEM, WORLD_CITY"))
        assertTrue(refused("""{"slot":"WORLD_CITY","value":"x"}""").contains("WORLD_CITY:1"))
        assertTrue(refused("""{"slot":"CUSTOM_ITEM:1","value":"x"}""").contains("has no number"))
        assertTrue(refused("""{"slot":"CUSTOM_ITEM","value":""}""").contains("a value"))
        val none = (ManifestParser.parse("id: x\nname: X\nversion: 1\nspi: ${PluginApi.VERSION}\n") as ManifestResult.Ok).manifest
        assertTrue(runCatching { JsContent.set(none, """{"slot":"FACE","value":"x"}""") }.exceptionOrNull()?.message.orEmpty().contains("not declared"))
    }

    @Test fun setReachesTheHost() = runBlocking {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(
            StoredPlugin("meeting", PluginFiles(mapOf(Manifest.FILE to manifest, "index.js" to "on('WATCH_BUTTON_PRESSED', () => { content.set('WORLD_CITY:1', 'Asia/Tokyo'); });")),
                on = true, approved = setOf("event:WATCH_BUTTON_PRESSED")),
        )
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        rt.activate(host)
        rt.onEvent(press)
        repeat(50) { if (host.contents.isEmpty()) delay(20) }
        assertEquals(listOf(Triple("WORLD_CITY:1", w.key, "Asia/Tokyo")), host.contents.toList())
        val p = JsRuntimePlugin.providedSources()!!.single { it.id == "meeting" }
        assertEquals(listOf("CUSTOM_ITEM", "WORLD_CITY"), p.content.single().slots)
        assertEquals(false, p.setsFace)
        rt.deactivate()
    }
}
