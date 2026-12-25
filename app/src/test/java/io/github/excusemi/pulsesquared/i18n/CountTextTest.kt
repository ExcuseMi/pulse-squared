package io.github.excusemi.pulsesquared.i18n

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * No count glued to a noun in the code of a screen: `"${'$'}n settings"` reads "1 settings" and cannot follow the
 * plural rules of another language. A count text is a `<plurals>` resource (values/, values-nl/ and values-de/) shown with
 * pluralStringResource. Screen code is a Kotlin file under a `ui` package or one that uses Compose, in the app and the
 * plugins. Files still to fix are in src/test/resources/i18n/count-text-allow.txt with their count, which may only
 * fall. A line whose number is never 1 (a constant) or that is no count text (a name, then a verb) carries
 * `// never 1` on its line. String resources (all languages) get the same check: `%1${'$'}d settings` in a
 * `<string>` is a finding, a `<plurals>` item is not.
 */
class CountTextTest {
    private val roots = listOf(File("src/main/java"), File("src/testing/java"), File("src/updater/java"), File("src/github/java"), File("src/gms/java"), File("../plugins"))
    private val allowFile = File("src/test/resources/i18n/count-text-allow.txt")

    @Test fun noNewCountTextsBuiltByConcatenation() {
        val found = (files().associate { name(it) to matches(it.readText()) } + resFiles().associate { name(it) to resMatches(it.readText(), german = it.parentFile.name == "values-de") } +
            textTables().associate { name(it) to tableMatches(it.readText()) })
            .filterValues { it.isNotEmpty() }
        val allowed = allowFile.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            .associate { it.substringBefore(' ') to it.substringAfter(' ').trim().toInt() }
        val over = found.filter { (f, m) -> m.size > (allowed[f] ?: 0) }
        assertEquals("count + noun built in code: use a <plurals> resource (see CountTextTest)",
            "", over.entries.joinToString("\n") { (f, m) -> "$f: ${m.size} (allowed ${allowed[f] ?: 0})\n" + m.joinToString("\n") { "  $it" } })
        val under = allowed.filter { (f, n) -> (found[f]?.size ?: 0) < n }.map { (f, n) -> "$f ${found[f]?.size ?: 0} (was $n)" }
        assertEquals("lower these in count-text-allow.txt (the list only gets shorter)", emptyList<String>(), under)
    }

    private fun files(): List<File> = roots.flatMap { r ->
        r.walkTopDown().filter { it.extension == "kt" }.filter {
            val p = it.invariantSeparatorsPath
            (r.name == "java" || "/src/main/" in p) && "/upstream/" !in p
        }.filter { "/ui/" in it.invariantSeparatorsPath || it.readText().contains("import androidx.compose") }.toList()
    }

    private fun resFiles(): List<File> = (listOf(File("src/main/res")) + (File("../plugins").listFiles()?.map { File(it, "src/main/res") } ?: emptyList()))
        .flatMap { r -> listOf("values", "values-nl", "values-de").flatMap { File(r, it).listFiles()?.filter { f -> f.name.startsWith("strings") && f.extension == "xml" } ?: emptyList() } }

    /** The plugins' text tables (`"key" to "text"`, [io.github.excusemi.pulsesquared.plugin.api.PluginStrings]). */
    private fun textTables(): List<File> = roots.flatMap { r -> r.walkTopDown().filter { it.name.endsWith("Texts.kt") && "/src/main/" in it.invariantSeparatorsPath }.toList() }

    private fun name(f: File) = f.canonicalFile.relativeTo(File("..").canonicalFile).invariantSeparatorsPath

    companion object {
        /** Words after a template that are no plural noun. */
        private val NOT_NOUNS = setOf(
            "is", "was", "has", "does", "as", "its", "this", "us", "yes", "plus", "less", "across", "always", "perhaps", "minus",
            "ms", "bpm", "kcal", "hrs",
        )
        private val LITERAL = Regex("\"(?:[^\"\\\\\\n]|\\\\.)*\"")
        /** A template ("${'$'}n", "${'$'}{x.size}") then a word ending in s: "${'$'}n settings". */
        private val GLUED = Regex("""\$(\{[^}]*\}|[A-Za-z_][A-Za-z0-9_]*)\s+(?:[A-Z]{2,}\s+)?([a-z]{2,})\b""")
        /** A literal that starts with a plural word, added to something: `n.toString() + " settings"`. */
        private val ADDED = Regex("""\+\s*"\s+(?:[A-Z]{2,}\s+)?([a-z]{2,})\b""")

        private fun strip(text: String) = text.replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
            .lines().filter { !it.contains("// never 1") && !it.trimStart().startsWith("//") }

        /** A `<string>` with a number then a plural word: "%1${'$'}d settings", "%d JS plugins". */
        private val RES_STRING = Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""")
        private val RES_GLUED = Regex("""%(\d\${'$'})?d\s+(?:[A-Z]{2,}[ -])?([a-z]{2,})""")
        /** German writes its nouns with a capital: "%1${'$'}d Einstellungen"; the short units have one form. */
        private val GERMAN_NOUN = Regex("""%(?:\d\${'$'})?d\s+(?:[A-Z]{2,}[ -])?(\p{Lu}\p{Ll}+)""")
        private val GERMAN_UNITS = setOf("Min", "Std", "Tg", "Fuß")
        /** Strings whose number is never 1: the step goal is 1000 at least. */
        private val NEVER_ONE = setOf("today_of_goal_steps", "today_step_goal_range")

        /** A table entry with a placeholder then a plural word under a key that is no plural form: "{count} entities". */
        private val TABLE_ENTRY = Regex(""""([A-Za-z0-9_.]+)"\s+to\s+"((?:[^"\\]|\\.)*)"""")
        private val TABLE_GLUED = Regex("""\{[A-Za-z0-9_]+}\s+(?:[A-Z]{2,}[ -])?([a-z]{2,})""")

        fun tableMatches(code: String): List<String> = strip(code).filter { line ->
            TABLE_ENTRY.findAll(line).any { m ->
                "." !in m.groupValues[1] && TABLE_GLUED.findAll(m.groupValues[2]).any { plural(it.groupValues[1]) || dutchPlural(it.groupValues[1]) }
            }
        }.map { it.trim().take(120) }

        fun resMatches(xml: String, german: Boolean = false): List<String> = RES_STRING.findAll(xml).filter { m ->
            m.groupValues[1] !in NEVER_ONE && if (german) GERMAN_NOUN.findAll(m.groupValues[2]).any { it.groupValues[1] !in GERMAN_UNITS }
            else RES_GLUED.findAll(m.groupValues[2]).any { plural(it.groupValues[2].lowercase()) || dutchPlural(it.groupValues[2]) }
        }.map { it.value.take(120) }.toList()

        /** Dutch plurals end in -en or -s; a few words that are no noun stay out. */
        private fun dutchPlural(w: String) = w.endsWith("en") && w !in setOf("tussen", "en", "van", "geen", "alleen", "binnen", "boven", "beneden", "open")

        private fun plural(w: String) = w.endsWith("s") && w !in NOT_NOUNS

        /** The lines of [text] with a count text built by concatenation. */
        fun matches(text: String): List<String> = strip(text).filter { line ->
            val code = line.substringBefore("Timber.").substringBefore("AppLog.log(").substringBefore("log(")
            LITERAL.findAll(code).any { lit -> GLUED.findAll(lit.value).any { plural(it.groupValues[2]) } } ||
                ADDED.findAll(code).any { plural(it.groupValues[1]) }
        }.map { it.trim().take(120) }
    }
}

/** What the count text check finds and what it lets pass. */
class CountTextRulesTest {
    private fun n(code: String) = CountTextTest.matches(code).size

    @Test fun findsCountsGluedToANoun() {
        assertEquals(1, n("""Text("${'$'}count settings")"""))
        assertEquals(1, n("""Text("${'$'}{m.jsPlugins} JS plugins")"""))
        assertEquals(1, n("""Text("${'$'}{w.days} days, ${'$'}{w.nights} nights")"""))
        assertEquals(1, n("""val s = n.toString() + " entities""""))
    }

    @Test fun letsPluralsUnitsVerbsAndLogsPass() {
        assertEquals(0, n("""Text(pluralStringResource(R.plurals.x, n, n))"""))
        assertEquals(0, n("""Text("${'$'}min min ago")"""))
        assertEquals(0, n("""Text("${'$'}what is already like that.")"""))
        assertEquals(0, n("""Timber.d("read ${'$'}n values")"""))
        assertEquals(0, n("""Text("every ${'$'}MIN minutes") // never 1"""))
        assertEquals(0, n("""// Text("${'$'}n settings")"""))
    }

    @Test fun findsCountTextsInPluginTables() {
        assertEquals(1, CountTextTest.tableMatches(""""device_choice" to "{name} ({count} entities, {node})",""").size)
        assertEquals(0, CountTextTest.tableMatches(""""device_choice.other" to "{name} ({count} entities, {node})",""").size)
        assertEquals(0, CountTextTest.tableMatches(""""intro" to "at most every {min} min",""").size)
    }

    private fun r(xml: String) = CountTextTest.resMatches(xml).size

    @Test fun findsCountStringsInResources() {
        assertEquals(1, r("""<string name="a">%1${'$'}d settings and %2${'$'}d JS plugins</string>"""))
        assertEquals(1, r("""<string name="a">%1${'$'}d instellingen en %2${'$'}d JS-plugins</string>"""))
        assertEquals(0, r("""<plurals name="a"><item quantity="one">%1${'$'}d setting</item></plurals>"""))
        assertEquals(0, r("""<string name="a">%1${'$'}d h %2${'$'}d min</string>"""))
        assertEquals(0, r("""<string name="a">Height must be between %1${'$'}d and %2${'$'}d cm.</string>"""))
        assertEquals(1, CountTextTest.resMatches("""<string name="a">%1${'$'}d Einstellungen</string>""", german = true).size)
        assertEquals(0, CountTextTest.resMatches("""<string name="a">%1${'$'}d Std. %2${'$'}d Min., %1${'$'}d frei</string>""", german = true).size)
        assertEquals(0, r("""<string name="today_of_goal_steps">of %1${'$'}d steps</string>"""))
    }
}
