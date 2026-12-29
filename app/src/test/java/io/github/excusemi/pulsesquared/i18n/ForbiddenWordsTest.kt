package io.github.excusemi.pulsesquared.i18n

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The texts a person reads never use the inner words provider, source, fact or automation (EN), nor their Dutch
 * and German words: the app's and every plugin's strings files (all languages), the plugins' Texts.kt tables and the JS plugins'
 * manifests. Ids, keys, placeholders ({source}) and code keep them; only the texts are checked.
 */
class ForbiddenWordsTest {
    private val words = Regex(
        """\b(providers?|sources?|facts?|automations?|aanbieders?|bron|bronnen|feit|feiten|automatisering(en)?|automatisaties?|anbieter|quellen?|fakt(en)?|automatisierung(en)?)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val repo = File("..").canonicalFile
    private val skipped = setOf(".git", "build", ".gradle", ".kotlin", ".idea", ".claude", "gshockapi", "node_modules")

    private fun files(filter: (File) -> Boolean): List<File> = repo.walkTopDown()
        .onEnter { it == repo || it.name !in skipped }
        .filter { it.isFile && filter(it) }.toList()

    private fun rel(f: File) = f.relativeTo(repo).invariantSeparatorsPath

    private fun hit(text: String): String? = words.find(text.replace(Regex("""\{[^}]*}"""), ""))?.value

    @Test fun stringsFilesUseNoneOfTheWords() {
        val xml = files { it.extension == "xml" && it.name.startsWith("strings") && it.parentFile.name.startsWith("values") && "/src/main/res/" in it.invariantSeparatorsPath }
        assertTrue("too few strings files found from ${repo.path}", xml.size > 40)
        val hits = xml.flatMap { f ->
            val t = StringTable.read(f)
            (t.strings + t.plurals.flatMap { (k, v) -> v.map { (q, s) -> "$k[$q]" to s } }).mapNotNull { (k, s) -> hit(s)?.let { "${rel(f)}: $k (\"$it\"): $s" } }
        }
        assertTrue("UI texts with a forbidden word:\n" + hits.joinToString("\n"), hits.isEmpty())
    }

    @Test fun pluginTextTablesUseNoneOfTheWords() {
        val tables = files { it.name.endsWith("Texts.kt") && "/src/main/" in it.invariantSeparatorsPath }
        assertTrue("too few Texts.kt found", tables.size >= 4)
        val pair = Regex("""^\s*"([^"]+)"\s+to\s+"((?:[^"\\]|\\.)*)"""")
        val hits = tables.flatMap { f ->
            f.readLines().mapNotNull { line -> pair.find(line)?.let { m -> hit(m.groupValues[2])?.let { "${rel(f)}: ${m.groupValues[1]} (\"$it\")" } } }
        }
        assertTrue("plugin texts with a forbidden word:\n" + hits.joinToString("\n"), hits.isEmpty())
    }

    @Test fun jsPluginManifestsUseNoneOfTheWords() {
        val manifests = files { it.name == "manifest.yaml" && (it.invariantSeparatorsPath.contains("/plugins-js/") || it.invariantSeparatorsPath.contains("/official-plugins/")) }
        assertTrue("no JS plugin manifest found", manifests.isNotEmpty())
        val keyed = Regex("""^\s*-?\s*[\w.]+:\s*(.*)$""")
        val hits = manifests.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, raw ->
                val line = raw.trim()
                if (line.startsWith("#") || line.isEmpty()) return@mapIndexedNotNull null
                val value = keyed.find(raw)?.groupValues?.get(1) ?: line
                // A list or a flow mapping is code: ids and keys.
                if (value.startsWith("[") || value.trimStart('-', ' ').startsWith("{") || ' ' !in value) return@mapIndexedNotNull null
                hit(value)?.let { "${rel(f)}:${i + 1} (\"$it\"): $line" }
            }
        }
        assertTrue("plugin manifest texts with a forbidden word:\n" + hits.joinToString("\n"), hits.isEmpty())
    }
}
