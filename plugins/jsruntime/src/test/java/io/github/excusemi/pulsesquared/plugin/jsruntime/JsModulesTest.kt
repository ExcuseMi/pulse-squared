package io.github.excusemi.pulsesquared.plugin.jsruntime

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Imports between a plugin's own files (and its pack's lib/), and every way out refused. */
class JsModulesTest {
    private val engine = QuickJsEngine()
    private val manifest = PluginLibraryTest.manifest("note")
    private val main = "import { text } from './lib/text.js';\non('WATCH_BUTTON_PRESSED', () => { watch.setSetting('note', text(), { reason: 'test' }); });\n"

    private suspend fun run(files: Map<String, String>): RunOutcome {
        val m = (ManifestParser.parse(files.getValue(Manifest.FILE)) as ManifestResult.Ok).manifest
        val r = UserPluginRunner(m, files.getValue(m.main), m.permissions.toSet(), engine, modules = JsModules.modules(files))
        r.start()?.let { throw it }
        return r.use { it.handle("WATCH_BUTTON_PRESSED", "{\"kind\":\"WATCH_BUTTON_PRESSED\"}")!! }
    }

    @Test fun aPluginImportsItsOwnLibFiles() = runBlocking {
        val files = mapOf(
            Manifest.FILE to manifest, "index.js" to main,
            "lib/text.js" to "import { two } from './two.js';\nexport function text() { return 'one ' + two; }\n",
            "lib/two.js" to "export const two = 'two';\n",
        )
        assertTrue(PluginCheck.check(PluginFiles(files), engine).errors.isEmpty())
        assertEquals("one two", run(files).actions.single().value)
    }

    @Test fun aPluginInAPackImportsThePacksSharedLib() = runBlocking {
        val tree = mapOf(
            "my-pack/pack.yaml" to "id: mine\nname: Mine\nversion: 1.0.0\n",
            "my-pack/lib/text.js" to "export function text() { return 'shared'; }\n",
            "my-pack/note/manifest.yaml" to manifest,
            "my-pack/note/index.js" to main.replace("./lib/text.js", "../lib/text.js"),
        ).mapValues { it.value.toByteArray() }
        val scan = PluginTree.scan(tree)
        assertEquals(emptyList<ManifestError>(), scan.errors)
        val files = scan.plugins.single().files.files
        assertEquals(setOf(Manifest.FILE, "index.js", "_pack/lib/text.js", "_pack/pack.yaml"), files.keys)
        assertTrue(PluginCheck.check(PluginFiles(files), engine).errors.isEmpty())
        assertEquals("shared", run(files).actions.single().value)
        assertEquals("my-pack/lib/text.js", PluginTree.folderPath("my-pack/note", "_pack/lib/text.js"))
        assertEquals("my-pack/note/index.js", PluginTree.folderPath("my-pack/note", "index.js"))
    }

    @Test fun everyPathOutOfThePluginIsRefused() = runBlocking {
        val own = setOf("index.js", "lib/a.js", "_pack/lib/s.js")
        fun refused(base: String, name: String) =
            assertTrue("$base imports $name", JsModules.resolve(base, name, own) is JsModules.Resolved.Refused)
        refused("index.js", "../../lib/s.js")
        refused("index.js", "../other/index.js")
        refused("index.js", "../index.js")
        refused("lib/a.js", "../../index.js")
        refused("index.js", "/etc/passwd.js")
        refused("index.js", "https://example.org/x.js")
        refused("index.js", "lodash")
        refused("index.js", "node_modules/lodash/index.js")
        refused("index.js", "./_pack/lib/s.js")
        refused("index.js", "./lib/a.json")
        refused("index.js", "./missing.js")
        refused("_pack/lib/s.js", "../../index.js")
        refused("_pack/lib/s.js", "../../lib/a.js")
        assertEquals(JsModules.Resolved.File("lib/a.js"), JsModules.resolve("index.js", "./lib/../lib/a.js", own))
        assertEquals(JsModules.Resolved.File("_pack/lib/s.js"), JsModules.resolve("lib/a.js", "../../lib/s.js", own))

        // In the engine: the import fails with the reason, the code never gets anything from outside.
        for (name in listOf("../../secret.js", "https://example.org/x.js", "fs", "../lib/text.js")) {
            val files = mapOf(Manifest.FILE to manifest, "index.js" to main.replace("./lib/text.js", name), "lib/text.js" to "export function text() { return 'x'; }\n")
            val errors = PluginCheck.check(PluginFiles(files), engine).errors
            assertTrue("$name: $errors", errors.any { "import '$name'" in it.message })
        }
    }

    @Test fun aPluginsOwnFileCannotTakeThePacksPlace() {
        val tree = mapOf(Manifest.FILE to manifest, "index.js" to main, "_pack/lib/text.js" to "export const x = 1;\n").mapValues { it.value.toByteArray() }
        val scan = PluginTree.scan(tree)
        assertTrue(scan.plugins.isEmpty())
        assertTrue(scan.errors.toString(), scan.errors.any { "_pack/" in it.message })
    }
}
