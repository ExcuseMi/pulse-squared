package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A JS plugin's actions (plugin interface 0.5.0): manifest.yaml `provides.actions`, `actions.on(id, handler)` for a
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
              params:
                - {id: who, type: text, label: Who}
                - {id: times, type: number, label: Times}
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
        assertEquals(listOf("greet", "fail", "later"), m.routines.actions.map { it.id })
        assertEquals(listOf("who", "times"), m.routines.actions[0].params.map { it.id })
        assertTrue(errors("  actions:\n    - id: A\n      name: A\n").single().startsWith("provides.actions[0].id:"))
        assertTrue(errors("  actions:\n    - id: a\n").single().startsWith("provides.actions[0].name:"))
        assertTrue(errors("  actions:\n    - id: a\n      name: A\n      params:\n        - {id: s, type: secret, label: S}\n").single().contains("params[0].type"))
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

    /** Review 12-18 04-M6: an action asked while the runtime starts its plugins failed as "off"; it waits for the start. */
    @Test fun anActionAskedWhileTheRuntimeStartsRunsAfterTheStart() = runBlocking {
        val base = FakeHost()
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        // The start is slow after the plugins started (the subscription comes before the runtime is active).
        val host = object : io.github.excusemi.pulsesquared.plugin.api.PluginHost by base {
            override fun subscribe(query: io.github.excusemi.pulsesquared.plugin.api.EventQuery?) {
                entered.complete(Unit); Thread.sleep(800); base.subscribe(query)
            }
        }
        UserPluginStore(base.storage()).save(StoredPlugin("lights", PluginFiles(mapOf(Manifest.FILE to manifest, "index.js" to "actions.on('greet', () => 'hi');")), on = true, approved = emptySet()))
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        val start = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { rt.activate(host) }
        kotlinx.coroutines.withTimeout(5_000) { entered.await() }
        val r = JsRuntimePlugin.runAction("lights", "greet", emptyMap(), w, "Plugin started", "b1", 10_000)
        assertEquals("hi", r.getOrThrow())
        start.join()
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
        assertEquals(listOf("Groeten", "Fail", "Later"), p.routines.actions.map { it.name })
        rt.deactivate()
    }
}
