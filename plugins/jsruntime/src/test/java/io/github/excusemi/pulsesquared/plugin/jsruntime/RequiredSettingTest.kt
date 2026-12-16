package io.github.excusemi.pulsesquared.plugin.jsruntime

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `required: true` on a manifest.yaml setting (plugin interface 0.4.23): parsed, checked, and a plugin with one
 * empty cannot be switched on; one that runs stops when it is cleared. A new plugin starts off.
 */
class RequiredSettingTest {
    private val settings = """

        settings:
          - key: token
            type: secret
            label: Token
            required: true
          - key: webhook_url
            type: text
            label: Webhook
            required: true
          - key: loud
            type: boolean
            label: Loud
    """.trimIndent()

    private fun manifest() = PluginLibraryTest.manifest("req", extra = "\n" + settings)

    @Test fun parsedAndChecked() {
        val m = (ManifestParser.parse(manifest()) as ManifestResult.Ok).manifest
        val f = m.settings
        assertEquals(listOf(true, true, false), f.map { it.required })
        assertEquals("token", SettingField.missing(f, mapOf("token" to "", "webhook_url" to ""))?.key)
        assertEquals("webhook_url", SettingField.missing(f, mapOf("token" to "t", "webhook_url" to "not an address"))?.key)
        assertNull(SettingField.missing(f, mapOf("token" to "t", "webhook_url" to "https://example.org/hook")))
    }

    @Test fun anythingButTrueOrFalseIsAnError() {
        val bad = manifest().replace("required: true\n  - key: webhook_url", "required: yes please\n  - key: webhook_url")
        val r = ManifestParser.parse(bad)
        assertTrue(r is ManifestResult.Invalid && r.errors.any { it.field.orEmpty().endsWith(".required") })
    }

    @Test fun cannotBeSwitchedOnUntilFilledAndStopsWhenCleared() = runBlocking {
        val host = FakeHost()
        val files = PluginFiles(mapOf(Manifest.FILE to manifest(), "index.js" to PluginLibraryTest.code()))
        UserPluginStore(host.storage()).save(StoredPlugin("req", files, on = false, approved = setOf("event:WATCH_BUTTON_PRESSED", "watch.setSetting:note"), source = PluginSource.folder("req")))
        val rt = JsRuntimePlugin(QuickJsEngine()) { System.currentTimeMillis() }
        rt.activate(host)
        assertEquals("token", rt.views["req"]?.missing?.key)

        rt.setOn("req", true)
        assertFalse(UserPluginStore(host.storage()).load("req")!!.on)
        assertTrue(rt.views["req"]?.note.toString(), rt.views["req"]?.note.orEmpty().let { it.contains("Fill in Token first") || it.contains("Vul eerst Token in") })

        rt.setSetting("req", "token", "abc", pack = false)
        rt.setSetting("req", "webhook_url", "https://example.org/hook", pack = false)
        assertNull(rt.views["req"]?.missing)
        rt.setOn("req", true)
        assertTrue(UserPluginStore(host.storage()).load("req")!!.on)
        assertNull(rt.views["req"]?.note)

        // Cleared while it runs: it stops, with which one.
        rt.setSetting("req", "token", "", pack = false)
        assertFalse(UserPluginStore(host.storage()).load("req")!!.on)
        assertTrue(rt.views["req"]?.note.toString(), rt.views["req"]?.note.orEmpty().let { it.contains("Fill in Token first") || it.contains("Vul eerst Token in") })
        rt.deactivate()
    }
}
