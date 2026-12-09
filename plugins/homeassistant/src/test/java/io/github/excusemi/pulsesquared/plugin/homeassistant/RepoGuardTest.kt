package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Repo rules, as in the app: versions agree, the plugin is found by the host, it reaches the app only through
 * plugin-api, and no text has private references, AI lines or em-dashes.
 */
class RepoGuardTest {
    private val module = File(".").canonicalFile
    private val repo = File("../..").canonicalFile

    @Test fun theBuildFileAndThePluginNameTheSameVersion() {
        val declared = Regex("""(?m)^version = '([^']+)'""").find(File("build.gradle").readText())?.groupValues?.get(1)
        assertEquals(HomeAssistantPlugin.VERSION, declared)
        assertTrue(PluginApi.compatible(HomeAssistantPlugin().apiVersion))
        assertTrue(File(module, "CHANGELOG.md").readText().contains("## ${HomeAssistantPlugin.VERSION}"))
    }

    @Test fun theServiceFileNamesThePlugin() {
        val f = File(module, "src/main/resources/META-INF/services/io.github.excusemi.pulsesquared.plugin.api.WatchPlugin")
        assertEquals(HomeAssistantPlugin::class.java.name, f.readText().trim())
    }

    @Test fun sourcesImportNoAppOrLibraryClass() {
        val sources = File(module, "src/main").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(sources.size > 5)
        // mqtt/ is the shared MQTT library (one connection for the plugins that use it), not the app.
        val allowed = listOf("io.github.excusemi.pulsesquared.plugin.api.", "io.github.excusemi.pulsesquared.plugin.homeassistant.", "io.github.excusemi.pulsesquared.mqtt.")
        val hits = sources.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) ->
                val t = l.trim()
                val imp = if (t.startsWith("import ")) t.removePrefix("import ") else return@filter false
                ((imp.startsWith("io.github.excusemi.pulsesquared.") || imp.startsWith("org.avmedia.")) && allowed.none { imp.startsWith(it) }) ||
                    imp.startsWith("io.github.izivkov") || imp.contains("gshockapi", ignoreCase = true)
            }.map { (i, l) -> "${f.name}:${i + 1}: ${l.trim()}" }
        }
        assertTrue("reach-in past plugin-api:\n" + hits.joinToString("\n"), hits.isEmpty())
        val build = File(module, "build.gradle").readText()
        assertEquals(setOf(":plugin-api"), Regex("""project\('([^']+)'\)""").findAll(build).map { it.groupValues[1] }.toSet())
    }

    /**
     * The text guard of the plugins: plugin-api, every plugin and their guides in docs/ (the app has its own,
     * PrivateReferencesTest).
     */
    @Test fun noFileHasPrivateReferencesAiLinesOrEmDashes() {
        val pattern = Regex(
            listOf(
                """notes?,? section""", """\(notes""", """\bnotes [A-Z][0-9]?\b""", """the notes""",
                """CASIO WATCHES""", """\bas Casio\b""", """AsCasio""", """\bCasio:""",
                """\b(owner|user)\b,?\s+20\d\d-\d\d-\d\d""", """\((owner|user),?\s*20\d\d""",
                """\blogs?\s+(of\s+)?20\d\d-\d\d-\d\d""", """parse_\w+\.py""", """\u2014""",
            ).joinToString("|"),
            RegexOption.IGNORE_CASE,
        )
        val ext = setOf("kt", "kts", "java", "md", "yml", "yaml", "gradle", "txt", "json", "xml", "properties", "pro", "toml")
        // From the class, so a renamed package cannot make the guard scan (and refuse) its own patterns.
        val self = File(module, "src/test/java/" + RepoGuardTest::class.java.name.replace('.', '/') + ".kt").canonicalFile
        assertTrue("guard file not found: $self", self.isFile)
        val guides = listOf("homeassistant", "healthconnect", "trmnl").map { File(repo, "docs/$it.md") }
        guides.forEach { assertTrue("guide not found: $it", it.isFile) }
        val files = listOf(File(repo, "plugin-api"), File(repo, "plugins")).flatMap { root ->
            root.walkTopDown()
                .onEnter { it.name !in setOf(".git", "build", ".gradle", "vendor", ".kotlin") }
                .filter { it.isFile && it.extension in ext && it.canonicalFile != self }.toList()
        } + guides
        assertTrue("the scan found too few files, wrong working directory? ${repo.path}", files.size > 15)
        val hits = files.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) -> pattern.containsMatchIn(l) }
                .map { (i, l) -> "${f.relativeTo(repo).invariantSeparatorsPath}:${i + 1}: ${l.trim()}" }
        }
        assertTrue("Private references, AI lines or em-dashes:\n" + hits.joinToString("\n"), hits.isEmpty())
    }
}
