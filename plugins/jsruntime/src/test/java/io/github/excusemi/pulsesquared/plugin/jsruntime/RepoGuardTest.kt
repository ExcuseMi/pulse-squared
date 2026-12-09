package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Repo rules: versions agree, the host finds the runtime, it reaches the app only through plugin-api. */
class RepoGuardTest {
    private val module = File(".").canonicalFile

    @Test fun theBuildFileAndThePluginNameTheSameVersion() {
        val declared = Regex("""(?m)^version = '([^']+)'""").find(File("build.gradle").readText())?.groupValues?.get(1)
        assertEquals(JsRuntimePlugin.VERSION, declared)
        assertTrue(PluginApi.compatible(JsRuntimePlugin().apiVersion))
        assertTrue(File(module, "CHANGELOG.md").readText().contains("## ${JsRuntimePlugin.VERSION}"))
    }

    @Test fun theServiceFileNamesThePlugin() {
        val f = File(module, "src/main/resources/META-INF/services/io.github.excusemi.pulsesquared.plugin.api.WatchPlugin")
        assertEquals(JsRuntimePlugin::class.java.name, f.readText().trim())
    }

    @Test fun sourcesImportNoAppClass() {
        val sources = File(module, "src/main").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        // mqtt/ is the shared MQTT library (one connection for the plugins that use it), not the app.
        val allowed = listOf("io.github.excusemi.pulsesquared.plugin.api.", "io.github.excusemi.pulsesquared.plugin.jsruntime.", "io.github.excusemi.pulsesquared.mqtt.")
        val hits = sources.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) ->
                val imp = l.trim().takeIf { it.startsWith("import ") }?.removePrefix("import ") ?: return@filter false
                (imp.startsWith("io.github.excusemi.pulsesquared.") || imp.startsWith("org.avmedia.")) && allowed.none { imp.startsWith(it) }
            }.map { (i, l) -> "${f.name}:${i + 1}: ${l.trim()}" }
        }
        assertTrue("reach-in past plugin-api:\n" + hits.joinToString("\n"), hits.isEmpty())
        // A test may use another plugin module (TrmnlParityTest: the Kotlin TRMNL plugin); the runtime itself never does.
        val shipped = File(module, "build.gradle").readLines().filterNot { it.trim().startsWith("testImplementation") }.joinToString("\n")
        assertEquals(setOf(":plugin-api"), Regex("""project\('([^']+)'\)""").findAll(shipped).map { it.groupValues[1] }.toSet())
    }
}
