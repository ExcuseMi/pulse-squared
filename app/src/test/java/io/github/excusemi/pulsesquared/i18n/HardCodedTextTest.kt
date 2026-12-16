package io.github.excusemi.pulsesquared.i18n

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * No user-visible text written in the code of a screen: a text literal given to Text(...), a shared component (a
 * title, a row, a label, a button) or a title/subtitle/label/contentDescription argument is a finding. Texts come
 * from string resources (values/ and values-nl/). Files still to move are in src/test/resources/i18n/hardcoded-allow.txt
 * with their count, which may only fall: a file over its count, or a new file with findings, fails; a file under its
 * count fails too until the list is lowered. A literal that is the same in every language (a brand, a unit) carries
 * `// same in every language` on its line. The catalog (package catalog) is data with keys of its own, checked by
 * TranslationsTest; an animation's `label = "..."` is no text, so `label` is not looked at.
 */
class HardCodedTextTest {
    private val roots = listOf(File("src/main/java"), File("src/testing/java"), File("src/updater/java"), File("src/github/java"), File("src/gms/java"), File("../plugins"))
    private val allowFile = File("src/test/resources/i18n/hardcoded-allow.txt")

    @Test fun noNewHardCodedTexts() {
        val found = scan()
        val allowed = allowList()
        val over = found.filter { (f, n) -> n > (allowed[f] ?: 0) }.map { (f, n) -> "$f: $n (allowed ${allowed[f] ?: 0})" }
        assertEquals("hard-coded texts on screens: use a string resource (see the first lines of HardCodedTextTest)\n" +
            over.joinToString("\n") + "\n" + found.filterKeys { k -> over.any { it.startsWith("$k:") } }.keys.flatMap { findings(it) }.joinToString("\n"),
            emptyList<String>(), over)
        val under = allowed.filter { (f, n) -> (found[f] ?: 0) < n }.map { (f, n) -> "$f ${found[f] ?: 0} (was $n)" }
        assertEquals("lower these in hardcoded-allow.txt (the list only gets shorter)", emptyList<String>(), under)
    }

    private fun allowList(): Map<String, Int> = allowFile.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        .associate { it.substringBefore(' ') to it.substringAfter(' ').trim().toInt() }

    private fun files(): List<File> = roots.flatMap { r ->
        r.walkTopDown().filter { it.extension == "kt" && "/src/main/" in it.invariantSeparatorsPath.let { p -> if (r.name == "java") "/src/main/$p" else p } }
            .filter { "/upstream/" !in it.invariantSeparatorsPath && "/pulsesquared/catalog/" !in it.invariantSeparatorsPath }.toList()
    }

    private fun name(f: File) = f.canonicalFile.relativeTo(File("..").canonicalFile).invariantSeparatorsPath

    private fun scan(): Map<String, Int> = files().associate { name(it) to count(it.readText()) }.filterValues { it > 0 }

    private fun findings(path: String): List<String> = File("..", path).readText().let { strip(it) }.let { text ->
        matches(text).map { "  $path: ${it.take(80)}" }
    }

    companion object {
        private const val TEXT = "\"[^\"\\n]*\""
        private val CALLS = listOf(
            "Text", "SwScreen", "SwTopBar", "SectionLabel", "RowText", "SwButton", "SwTextButton", "InfoNote", "ChoiceDialog", "NumberDialog",
            "TextDialog", "SwDialog", "LabelAction", "SwChip", "SwListRow", "EmptyLine", "HintLine", "CategorySection", "SignalLine", "StatRow",
            "SwitchLine", "SwitchRow", "ValueLine", "ValueRow", "RemoveDialog", "AppSnackbar",
            // A platform AlertDialog.Builder.
            "setTitle", "setMessage", "setPositiveButton", "setNegativeButton", "setNeutralButton",
        )
        private val NAMED = listOf("title", "subtitle", "contentDescription", "text", "confirm", "dismiss", "note", "placeholder", "disabledReason")
        val PATTERNS = listOf(
            Regex("""\b(${CALLS.joinToString("|")})\(\s*$TEXT"""),
            Regex("""\b(${NAMED.joinToString("|")})\s*=\s*$TEXT"""),
        )

        /** [text] without comments and without lines marked as the same in every language. */
        fun strip(text: String): String = text.replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
            .lines().filter { !it.contains("// same in every language") }.joinToString("\n") { it.replace(Regex("""^\s*//.*"""), "") }

        /** The findings in [text]: a literal with a word in it once `${'$'}name` and `${'$'}{...}` are taken out. */
        fun matches(text: String): List<String> = strip(text).let { t ->
            PATTERNS.flatMap { p -> p.findAll(t).map { it.value }.filter { m -> words(m.substring(m.indexOf('"'))) }.toList() }
        }

        private fun words(literal: String) = Regex("[A-Za-z]{2}").containsMatchIn(literal.replace(Regex("""\$\{[^}]*}"""), "").replace(Regex("""\$\w+"""), ""))

        fun count(text: String): Int = matches(text).size
    }
}
