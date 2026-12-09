package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.SourceSettings
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A JS plugin's notification sources: manifest.yaml `provides.sources` read and checked, `watch.notify` with and
 * without a source (a message of that source, or the plugin's own as before), `sources.skipped` and `sources.setup`,
 * and what the app's provider adapter reads ([JsRuntimePlugin.providedSources]).
 */
class SourcesServiceTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private val press = WatchEvent.Logged(
        EventRecord("e1", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private val manifest = """
        id: gh
        name: GitHub
        version: 0.2.0
        spi: ${PluginApi.VERSION}
        permissions:
          events: [WATCH_BUTTON_PRESSED]
          actions: [watch.notify]
        provides:
          sources:
            - id: reviews
              name: src_reviews
              kind: message
              when: always
              wait: 60
              fields:
                - key: drafts
                  type: boolean
                  label: Drafts
            - id: ci
              name: CI
              urgent: true
        strings:
          en:
            src_reviews: Reviews and mentions
          nl:
            src_reviews: Reviews en vermeldingen
    """.trimIndent() + "\n"

    private class Ran(val host: FakeHost, val rt: JsRuntimePlugin) {
        val lines get() = rt.views["gh"]?.runs.orEmpty().flatMap { it.lines }
    }

    private fun run(code: String, m: String = manifest, settings: SourceSettings? = null): Ran = runBlocking {
        val host = FakeHost().apply { settingsNow = settings }
        UserPluginStore(host.storage()).save(
            StoredPlugin("gh", PluginFiles(mapOf(Manifest.FILE to m, "index.js" to code)), on = true, approved = setOf("event:WATCH_BUTTON_PRESSED", "watch.notify")),
        )
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        rt.activate(host)
        rt.onEvent(press)
        Ran(host, rt)
    }

    @Test fun theManifestDeclaresItsSources() {
        val m = (ManifestParser.parse(manifest) as ManifestResult.Ok).manifest
        assertEquals(listOf("reviews", "ci"), m.sources.map { it.id })
        val r = m.sources[0]
        assertEquals(listOf("src_reviews", "message", "always", 60), listOf(r.name, r.kind, r.whenPreset, r.wait))
        assertEquals(SettingField.Type.BOOLEAN, r.fields.single().type)
        assertTrue(m.sources[1].urgent)
    }

    @Test fun aWrongSourceDeclarationNamesItsField() {
        fun errors(provides: String, actions: String = "[watch.notify]", spi: String = PluginApi.VERSION) =
            (ManifestParser.parse("id: x\nname: X\nversion: 1\nspi: $spi\npermissions:\n  actions: $actions\nprovides:\n$provides") as ManifestResult.Invalid).errors.map { "${it.field}: ${it.message}" }
        assertTrue(errors("  sources:\n    - id: a\n      name: A\n      kind: sms\n").single().startsWith("provides.sources[0].kind:"))
        assertTrue(errors("  sources:\n    - id: a\n      name: A\n      wait: 45\n").single().startsWith("provides.sources[0].wait:"))
        assertTrue(errors("  sources:\n    - id: a\n      name: A\n      when: asleep\n").single().startsWith("provides.sources[0].when:"))
        assertTrue(errors("  sources:\n    - id: a\n      name: A\n    - id: a\n      name: B\n").single().contains("a twice"))
        assertTrue(errors("  sources:\n    - id: default\n      name: A\n").single().startsWith("provides.sources[0].id:"))
        assertTrue(errors("  sources:\n    - id: a\n      name: A\n      fields:\n        - key: t\n          type: secret\n          label: T\n").single().contains("a source field is"))
        assertTrue(errors("  sources:\n    - id: a\n      name: A\n", actions = "[phone.notify]").single().contains("watch.notify"))
        assertTrue(errors("  widgets: []\n").single().startsWith("provides.widgets: unknown field"))
        // A plugin of the interface before cannot declare sources.
        assertTrue(errors("  sources:\n    - id: a\n      name: A\n", spi = "0.4.17").single().contains("needs spi: 0.4.18"))
    }

    @Test fun aPluginOfTheInterfaceBeforeStillLoads() {
        val old = "id: x\nname: X\nversion: 1\nspi: 0.4.17\npermissions:\n  actions: [watch.notify]\n"
        assertTrue(ManifestParser.parse(old) is ManifestResult.Ok)
    }

    @Test fun notifyWithASourceIsAMessageOfIt() {
        val ran = run("on('WATCH_BUTTON_PRESSED', () => { watch.notify('PR 12', 'review asked', { source: 'reviews', key: 'pr:12', deadline: 5000, reason: 'review' }); });")
        val (source, msg) = ran.host.messages.single()
        assertEquals("reviews", source)
        assertEquals(listOf("PR 12", "review asked", "pr:12", 5000L, "review", "GitHub"), listOf(msg.title, msg.text, msg.key, msg.deadline, msg.reason, msg.app))
        assertTrue(ran.lines.toString(), ran.lines.any { it.startsWith("notify source reviews") })
    }

    @Test fun notifyWithoutASourceIsAsBefore() {
        val ran = run("on('WATCH_BUTTON_PRESSED', () => { watch.notify('Hi', 'there'); });")
        assertEquals("no source, key or deadline: the old call (the plugin's default source)", emptyList<Any>(), ran.host.messages)
        assertEquals(1, ran.host.writes.size)
        // A key alone: a message of its first source (the host's default resolves to it).
        val keyed = run("on('WATCH_BUTTON_PRESSED', () => { watch.notify('Hi', 'there', { key: 'k1' }); });")
        assertEquals("default" to "k1", keyed.host.messages.single().let { it.first to it.second.key })
    }

    @Test fun anUndeclaredSourceIsRefused() {
        val ran = run("on('WATCH_BUTTON_PRESSED', () => { try { watch.notify('t', 'm', { source: 'nope' }); } catch (e) { log(e.message); } });")
        assertTrue(ran.host.writes.isEmpty())
        assertTrue(ran.rt.views["gh"]?.runs.toString(), ran.rt.views["gh"]?.runs.toString().contains("source is one of reviews, ci"))
    }

    @Test fun skippedAndSetupReachTheHost() {
        val settings = SourceSettings(true, "both", 15, mapOf("drafts" to "true"), false)
        val ran = run(
            "on('WATCH_BUTTON_PRESSED', (e) => { sources.skipped('reviews', 'skipped repo'); const s = sources.setup('ci', e.watch); log(s.remindOn + ' ' + s.wait + ' ' + s.fields.drafts); });",
            settings = settings,
        )
        assertEquals("one runner (one watch at a time): every watch", Triple("reviews", null, "skipped repo"), ran.host.skips.single())
        assertTrue(ran.rt.views["gh"]?.runs.toString(), ran.rt.views["gh"]?.runs.toString().contains("both 15 true"))
    }

    @Test fun theAdapterReadsTheSourcesInTheAppsLanguage() {
        val ran = run("on('WATCH_BUTTON_PRESSED', () => {});")
        val p = JsRuntimePlugin.providedSources()?.single { it.id == "gh" }!!
        assertTrue(p.notifies && p.on && p.running)
        // FakeHost's locale is nl-BE.
        assertEquals(listOf("Reviews en vermeldingen", "CI"), p.sources.map { it.name })
        runBlocking { ran.rt.deactivate() }
        assertNull("the runtime off: none known", JsRuntimePlugin.providedSources())
    }

    @Test fun aRhythmIsOneMessageKeyForAllItsBeats() {
        val ran = run("on('WATCH_BUTTON_PRESSED', () => { watch.rhythm([0, 700], { source: 'ci' }); });")
        runBlocking { kotlinx.coroutines.delay(1_500) }
        val keys = ran.host.messages.map { it.first to it.second.key }
        assertEquals(2, keys.size)
        assertEquals("ci", keys.map { it.first }.distinct().single())
        assertTrue(keys.toString(), keys.map { it.second }.distinct().single()!!.startsWith(JsRuntimePlugin.RHYTHM_KEY))
        assertEquals(NotificationKind.GENERIC, ran.host.messages.first().second.kind)
    }
}
