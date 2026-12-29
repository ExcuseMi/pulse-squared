package io.github.excusemi.pulsesquared.i18n

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rules for every text a person reads, checked over all files so a slip cannot come back: a %% only where the text is
 * formatted, no em or en dash in the code, one Dutch word per thing, a Dutch name and description for the JS plugins,
 * a label on every icon button.
 */
class TextRulesTest {
    private val repo = File("..").canonicalFile
    private val skipped = setOf(".git", "build", ".gradle", ".kotlin", ".idea", ".claude", "gshockapi", "node_modules")

    private fun files(filter: (File) -> Boolean): List<File> = repo.walkTopDown()
        .onEnter { it == repo || it.name !in skipped }
        .filter { it.isFile && filter(it) }.toList()

    private fun rel(f: File) = f.relativeTo(repo).invariantSeparatorsPath

    private fun stringsFiles(folder: (String) -> Boolean) = files {
        it.extension == "xml" && it.name.startsWith("strings") && folder(it.parentFile.name) && "/src/" in it.invariantSeparatorsPath && "/test/" !in it.invariantSeparatorsPath
    }

    private fun texts(f: File): Map<String, String> = StringTable.read(f).let { t -> t.strings + t.plurals.flatMap { (k, v) -> v.map { (q, s) -> "$k[$q]" to s } } }

    /**
     * "under 1%" read "under 1%%": a text without placeholders fetched without arguments is not formatted, so its %%
     * stays. Such a text is fetched with arguments (`getString(id, *emptyArray<Any>())`), as DutchScreensTest formats it.
     */
    @Test fun aTextWithADoubledPercentIsFormattedWhenFetched() {
        val xml = stringsFiles { it.startsWith("values") }
        assertTrue("too few strings files", xml.size > 40)
        val keys = xml.flatMap { f -> texts(f).filter { (_, s) -> "%%" in s && StringTable.placeholders(s).isEmpty() }.keys }.toSet()
        assertTrue("the %% texts are not found: out of date", "battery_drain_under_one" in keys)
        val bare = Regex("""\b(getString|stringResource)\(\s*R\.string\.(\w+)\s*\)""")
        val hits = files { it.extension == "kt" && "/src/main/" in it.invariantSeparatorsPath }.flatMap { f ->
            bare.findAll(f.readText()).filter { it.groupValues[2] in keys }.map { "${rel(f)}: ${it.value}" }.toList()
        }
        assertEquals("a text with %% fetched without arguments", emptyList<String>(), hits)
    }

    /** No em or en dash in the code (texts and log lines); a pattern that finds them in others' texts says why on its line. */
    @Test fun theCodeHasNoEmDash() {
        val kt = files { it.extension == "kt" && "/src/main/" in it.invariantSeparatorsPath }
        assertTrue("too few sources", kt.size > 100)
        val hits = kt.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line -> if (('—' in line || '–' in line) && "Regex(" !in line) "${rel(f)}:${i + 1}: ${line.trim()}" else null }
        }
        assertEquals("em or en dash in the code", emptyList<String>(), hits)
    }

    /** The German texts have no em or en dash either, app and store. */
    @Test fun germanHasNoEmDash() {
        val xml = stringsFiles { it == "values-de" }
        assertTrue("too few German strings files", xml.size > 40)
        val store = files { it.extension == "txt" && it.parentFile.name == "de-DE" }.flatMap { f -> f.readLines().mapIndexed { i, s -> "${rel(f)}:${i + 1}" to s } }
        assertTrue("no German store text", store.isNotEmpty())
        assertEquals("em or en dash in German", emptyList<String>(), (xml.flatMap { f -> texts(f).map { (k, s) -> "${rel(f)}: $k" to s } } + store)
            .filter { (_, s) -> '—' in s || '–' in s }.map { it.first })
    }

    /** One German word per thing, and no polite form: the app says "du". "Private Plugin" is TRMNL's own name. */
    @Test fun germanUsesOneWordPerThing() {
        val words = Regex("""\b(Plug-ins?|Schritte-Ziel|Schritt-Erinnerung|Uhr-Einstellungen|Uhr-Akku|Warnmuster|Alarmmuster|Ihnen)\b""")
        val hits = stringsFiles { it == "values-de" }.flatMap { f -> texts(f).mapNotNull { (k, s) -> words.find(s)?.let { "${rel(f)}: $k (\"${it.value}\"): $s" } } }
        assertEquals("German texts with another word for the same thing", emptyList<String>(), hits)
    }

    /** One Dutch word per thing: wekker (the watch's alarms), training, plug-in. "Private Plugin" is TRMNL's own name. */
    @Test fun dutchUsesOneWordPerThing() {
        val words = Regex("""\b(plugins?|workouts?|alarmen)\b""", RegexOption.IGNORE_CASE)
        fun hit(s: String) = words.find(s.replace("Private Plugin", ""))?.value
        val xml = stringsFiles { it == "values-nl" }
        assertTrue("too few Dutch strings files", xml.size > 40)
        val hits = xml.flatMap { f -> texts(f).mapNotNull { (k, s) -> hit(s)?.let { "${rel(f)}: $k (\"$it\"): $s" } } } +
            manifests().flatMap { f -> dutchBlock(f).mapNotNull { (k, s) -> hit(s)?.let { "${rel(f)}: $k (\"$it\")" } } } +
            dutchTables().flatMap { (f, t) -> t.mapNotNull { (k, s) -> hit(s)?.let { "${rel(f)}: $k (\"$it\")" } } }
        assertEquals("Dutch texts with another word for the same thing", emptyList<String>(), hits)
    }

    /** The `val NL = mapOf(...)` tables of the plugins' Texts.kt: key to text. */
    private fun dutchTables(): List<Pair<File, Map<String, String>>> {
        val pair = Regex("""^\s*"([^"]+)"\s+to\s+"((?:[^"\\]|\\.)*)"""")
        val tables = files { it.name.endsWith("Texts.kt") && "/src/main/" in it.invariantSeparatorsPath && "/plugins/" in it.invariantSeparatorsPath }
        assertTrue("too few Texts.kt found", tables.size >= 4)
        return tables.map { f ->
            val lines = f.readLines()
            val start = lines.indexOfFirst { "val NL = mapOf(" in it }
            f to (if (start < 0) emptyMap() else lines.drop(start + 1).takeWhile { it.trim() != ")" }
                .mapNotNull { l -> pair.find(l)?.let { it.groupValues[1] to it.groupValues[2] } }.toMap())
        }
    }

    private fun manifests() = files { it.name == "manifest.yaml" && rel(it).let { p -> p.startsWith("plugins-js/") || p.startsWith("plugins/examples/") } }

    /** The `nl:` block under `strings:` of a manifest: key to text (folded texts joined). */
    private fun dutchBlock(f: File): Map<String, String> {
        val lines = f.readLines()
        val start = lines.indexOfFirst { it == "  nl:" }.takeIf { it >= 0 } ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        var key: String? = null
        for (line in lines.drop(start + 1)) {
            if (line.isNotBlank() && !line.startsWith("    ")) break
            val m = Regex("""^ {4}([\w.]+):\s*(.*)$""").find(line)
            if (m != null) { key = m.groupValues[1]; out[key] = m.groupValues[2].removePrefix(">-").trim() }
            else key?.let { out[it] = (out[it] + " " + line.trim()).trim() }
        }
        return out
    }

    /** A JS plugin with Dutch texts has its Dutch description, and its Dutch name unless the name is a brand (TRMNL). */
    @Test fun aJsPluginWithDutchHasItsDutchNameAndDescription() {
        val all = manifests()
        assertTrue("no JS plugin manifests found", all.size >= 3)
        val missing = all.flatMap { f ->
            val nl = dutchBlock(f).takeIf { it.isNotEmpty() } ?: return@flatMap emptyList()
            val name = f.readLines().firstOrNull { it.startsWith("name:") }?.substringAfter(':')?.trim().orEmpty()
            listOfNotNull("plugin.description".takeIf { it !in nl }, "plugin.name".takeIf { it !in nl && name.any(Char::isLowerCase) }).map { "${rel(f)}: $it" }
        }
        assertEquals("JS plugins without these Dutch texts", emptyList<String>(), missing)
    }

    /** TalkBack reads only "button" for an icon button whose icon has no label. */
    @Test fun everyIconButtonHasALabel() {
        val unlabeled = Regex("""IconButton\([^{}]*\)\s*\{\s*(?:[\w.]*\.)?Icon\([^)]*contentDescription\s*=\s*null""")
        val hits = files { it.extension == "kt" && "/src/main/" in it.invariantSeparatorsPath }.flatMap { f ->
            val text = f.readText()
            unlabeled.findAll(text).map { "${rel(f)}:${text.substring(0, it.range.first).count { c -> c == '\n' } + 1}" }.toList()
        }
        assertEquals("icon buttons without a contentDescription", emptyList<String>(), hits)
    }
}
