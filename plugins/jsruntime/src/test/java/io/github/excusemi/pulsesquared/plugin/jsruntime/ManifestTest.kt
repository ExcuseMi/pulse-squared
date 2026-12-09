package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManifestTest {
    private fun errors(yaml: String) = (ManifestParser.parse(yaml) as ManifestResult.Invalid).errors

    @Test fun theDocsExampleIsValidAndUsesIndexJs() {
        val ex = DocsExample.plugin
        val m = (ManifestParser.parse(ex.files.manifestText!!) as ManifestResult.Ok).manifest
        assertEquals("index.js", m.main)
        assertEquals(setOf("en", "nl"), m.strings.keys)
        assertEquals("Knop gedrukt", m.strings["nl"]?.get("pressed"))
    }

    @Test fun theDocsExamplePassesCheck() = runBlocking {
        val r = PluginCheck.check(DocsExample.plugin.files, QuickJsEngine())
        assertTrue(r.lines().toString(), r.ok && r.undeclared.isEmpty())
    }

    @Test fun mainMayNameAnotherFile() {
        val m = (ManifestParser.parse("id: a\nname: A\nversion: 1\nspi: ${PluginApi.VERSION}\nmain: other.js\n") as ManifestResult.Ok).manifest
        assertEquals("other.js", m.main)
    }

    @Test fun betaIsOptionalAndOffWhenLeftOut() {
        val base = "id: a\nname: A\nversion: 1\nspi: ${PluginApi.VERSION}\n"
        fun parsed(yaml: String) = (ManifestParser.parse(yaml) as ManifestResult.Ok).manifest
        assertEquals(false, parsed(base).beta)
        assertEquals(true, parsed(base + "beta: true\n").beta)
        assertEquals(false, parsed(base + "beta: false\n").beta)
        // The catalog's row and the list's row carry it.
        val entry = CatalogEntry("a", parsed(base + "beta: true\n"), PluginFiles(emptyMap()), "a")
        assertEquals(true, entry.texts("en").beta)
        assertEquals(false, CatalogEntry("a", parsed(base), PluginFiles(emptyMap()), "a").texts("en").beta)
    }

    @Test fun betaIsTrueOrFalseAndNeedsItsPluginInterface() {
        assertEquals(listOf("beta"), errors("id: a\nname: A\nversion: 1\nspi: ${PluginApi.VERSION}\nbeta: yes please\n").map { it.field })
        assertEquals(listOf("beta"), errors("id: a\nname: A\nversion: 1\nspi: 0.4.26\nbeta: true\n").map { it.field })
    }

    @Test fun anErrorNamesFileLineAndField() {
        val e = errors("id: a\nname: A\nversion: 1\nspi: ${PluginApi.VERSION}\npermissions:\n  events: [WATCH_BUTTON_PRESSED, NO_SUCH_EVENT]\n  actions: [watch.explode]\ncolour: red\n")
        assertEquals(
            listOf(
                "manifest.yaml:8 colour: unknown field (known: author, beta, calendarLeadMinutes, description, id, main, name, permissions, provides, settings, spi, strings, uses, version)",
                "manifest.yaml:6 permissions.events: unknown event kind NO_SUCH_EVENT",
                "manifest.yaml:7 permissions.actions: unknown action watch.explode (watch.notify, watch.setSetting:<setting>, phone.notify)",
            ),
            e.map { it.toString() },
        )
    }

    @Test fun anIncompatibleInterfaceVersionIsRefusedWithTheReason() {
        val e = errors("id: a\nname: A\nversion: 1\nspi: 9.0.0\n").single()
        assertEquals("manifest.yaml:4 spi: this app runs plugin interface ${PluginApi.VERSION}; 9.0.0 is not compatible", e.toString())
    }

    @Test fun missingFieldsAndABadIdAndBrokenYaml() {
        assertEquals(listOf("id", "name", "version", "spi"), errors("description: x\n").map { it.field })
        assertEquals("id", errors("id: Not An Id\nname: A\nversion: 1\nspi: ${PluginApi.VERSION}\n").single().field)
        assertTrue(errors("id: [a\n").single().line != null)
    }

    @Test fun checkListsEventsAndCallsAndWhatTheManifestLacks() = runBlocking {
        val files = PluginFiles(
            mapOf(
                Manifest.FILE to "id: a\nname: A\nversion: 1\nspi: ${PluginApi.VERSION}\npermissions:\n  events: [WATCH_BUTTON_PRESSED]\n  actions: [watch.notify]\n",
                "index.js" to "on('WATCH_BUTTON_PRESSED', e => { watch.notify('a', 'b'); watch.setSetting('step_goal', 8000) })",
            ),
        )
        val r = PluginCheck.check(files, QuickJsEngine())
        assertTrue(r.errors.toString(), r.ok)
        assertEquals(setOf("WATCH_BUTTON_PRESSED"), r.listens)
        assertEquals(setOf("watch.notify", "watch.setSetting:step_goal"), r.calls)
        assertEquals(listOf("watch.setSetting:step_goal"), r.undeclared)
        val broken = PluginCheck.check(PluginFiles(files.files + ("index.js" to "on('WATCH_BUTTON_PRESSED', e => {")), QuickJsEngine())
        assertEquals("index.js", broken.errors.single().file)
    }
}
