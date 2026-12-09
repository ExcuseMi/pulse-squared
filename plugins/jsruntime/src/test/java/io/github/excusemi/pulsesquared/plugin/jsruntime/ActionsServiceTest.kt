package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A JS plugin's actions (plugin interface 0.4.20): manifest.yaml `provides.actions`, `actions.on(id, handler)` for a
 * declared id only, the handler's result (returned, resolved after an await, or thrown) as the run's result, the
 * params typed by their fields, and older plugins still loading.
 */
class ActionsServiceTest {
    private val w = WatchId("gshock-aabbccddeeff")

    private val manifest = """
        id: lights
        name: Lights
        version: 1.0.0
        spi: ${PluginApi.VERSION}
        provides:
          actions:
            - id: greet
              name: act_greet
              description: Says hello
              fields:
                - key: who
                  type: text
                  label: Who
                - key: times
                  type: number
                  label: Times
            - id: fail
              name: Fail
            - id: later
              name: Later
        strings:
          en:
            act_greet: Greet
          nl:
            act_greet: Groeten
    """.trimIndent() + "\n"

    private fun started(code: String): JsRuntimePlugin = runBlocking {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(StoredPlugin("lights", PluginFiles(mapOf(Manifest.FILE to manifest, "index.js" to code)), on = true, approved = emptySet()))
        JsRuntimePlugin(QuickJsEngine()) { 5_000L }.also { it.activate(host) }
    }

    private fun errors(provides: String, spi: String = PluginApi.VERSION) =
        (ManifestParser.parse("id: x\nname: X\nversion: 1\nspi: $spi\nprovides:\n$provides") as ManifestResult.Invalid).errors.map { "${it.field}: ${it.message}" }

    @Test fun theManifestDeclaresActions() {
        val m = (ManifestParser.parse(manifest) as ManifestResult.Ok).manifest
        assertEquals(listOf("greet", "fail", "later"), m.providedActions.map { it.id })
        assertEquals(listOf("who", "times"), m.providedActions[0].fields.map { it.key })
        assertTrue(errors("  actions:\n    - id: A\n      name: A\n").single().startsWith("provides.actions[0].id:"))
        assertTrue(errors("  actions:\n    - id: a\n").single().startsWith("provides.actions[0].name:"))
        assertTrue(errors("  actions:\n    - id: a\n      name: A\n      fields:\n        - key: s\n          type: secret\n          label: S\n").single().contains("an action field is"))
    }

    @Test fun anOlderInterfaceCannotDeclareThemButStillLoads() {
        assertTrue(errors("  actions:\n    - id: a\n      name: A\n", spi = "0.4.19").single().contains("needs spi: 0.4.20"))
        for (v in listOf("0.4.17", "0.4.18", "0.4.19")) assertTrue(v, ManifestParser.parse("id: x\nname: X\nversion: 1\nspi: $v\n") is ManifestResult.Ok)
        assertTrue(ManifestParser.parse("id: x\nname: X\nversion: 1\nspi: 0.4.19\nprovides:\n  conditions:\n    - id: a\n      name: A\n") is ManifestResult.Ok)
    }

    @Test fun theHandlersResultIsTheRunsResult() = runBlocking {
        val rt = started(
            "actions.on('greet', async (p, ctx) => 'hello ' + p.who + ' x' + (p.times + 1) + ' at ' + ctx.trigger + ' on ' + ctx.watch);" +
                "actions.on('fail', () => { throw new Error('the lamp is gone'); });",
        )
        val ok = rt.runActionOf("lights", "greet", mapOf("who" to "Ann", "times" to "2"), w, "Arrived home", "b1", 5_000)
        assertEquals("hello Ann x3 at Arrived home on ${w.key}", ok.getOrThrow())
        val bad = rt.runActionOf("lights", "fail", emptyMap(), w, "Watch button", "button", 5_000)
        assertEquals("the lamp is gone", bad.exceptionOrNull()?.message)
        rt.deactivate()
    }

    @Test fun aHandlerWithoutResultIsDoneAndAMissingOneFails() = runBlocking {
        val rt = started("actions.on('greet', () => {});")
        assertEquals("done", rt.runActionOf("lights", "greet", emptyMap(), w, "t", "b", 5_000).getOrThrow())
        assertTrue(rt.runActionOf("lights", "later", emptyMap(), w, "t", "b", 5_000).exceptionOrNull()?.message.orEmpty().contains("no handler"))
        assertTrue(rt.runActionOf("other", "greet", emptyMap(), w, "t", "b", 5_000).exceptionOrNull()?.message.orEmpty().contains("not running"))
        rt.deactivate()
    }

    @Test fun anUndeclaredIdIsRefused() {
        val m = (ManifestParser.parse(manifest) as ManifestResult.Ok).manifest
        val e = runCatching { JsActions.on(m, "{\"id\":\"nope\"}") }.exceptionOrNull()
        assertTrue(e?.message.orEmpty(), e is JsRefused && e.message!!.contains("id is one of greet, fail, later"))
        val none = (ManifestParser.parse("id: x\nname: X\nversion: 1\nspi: ${PluginApi.VERSION}\n") as ManifestResult.Ok).manifest
        assertTrue(runCatching { JsActions.on(none, "{\"id\":\"a\"}") }.exceptionOrNull()?.message.orEmpty().contains("not declared"))
    }

    @Test fun theAdapterReadsActionsInTheAppsLanguage() = runBlocking {
        val rt = started("actions.on('greet', () => 'hi');")
        val p = JsRuntimePlugin.providedSources()?.single { it.id == "lights" }!!
        // FakeHost's locale is nl-BE.
        assertEquals(listOf("Groeten", "Fail", "Later"), p.actions.map { it.name })
        rt.deactivate()
    }
}
