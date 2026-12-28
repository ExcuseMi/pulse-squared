package io.github.excusemi.pulsesquared.i18n

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * No message built in English outside the screens: a view model or a helper behind a screen (a non-Compose file under
 * a `ui` package) that writes a sentence ("Own point 2 saved", "$what failed") hands the person English in every
 * language. Such a text is a string resource read with the context, or a key the screen words. A finding is a literal
 * with two words in a row once templates are taken out, on a line that is no comment and no log. A text that is the
 * same in every language carries `// same in every language`, words looked for in another text (never shown)
 * `// matched, not shown`. Files still to move are in
 * src/test/resources/i18n/message-text-allow.txt with their count, which may only fall.
 */
class MessageTextTest {
    private val roots = listOf(File("src/main/java"), File("src/testing/java"), File("src/updater/java"), File("src/github/java"), File("src/gms/java"), File("../plugins"))
    private val allowFile = File("src/test/resources/i18n/message-text-allow.txt")

    @Test fun noNewMessagesBuiltInEnglish() {
        val found = files().associate { name(it) to matches(it.readText()) }.filterValues { it.isNotEmpty() }
        val allowed = allowFile.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            .associate { it.substringBefore(' ') to it.substringAfter(' ').trim().toInt() }
        val over = found.filter { (f, m) -> m.size > (allowed[f] ?: 0) }
        assertEquals("English message built in code: use a string resource (see MessageTextTest)",
            "", over.entries.joinToString("\n") { (f, m) -> "$f: ${m.size} (allowed ${allowed[f] ?: 0})\n" + m.joinToString("\n") { "  $it" } })
        val under = allowed.filter { (f, n) -> (found[f]?.size ?: 0) < n }.map { (f, n) -> "$f ${found[f]?.size ?: 0} (was $n)" }
        assertEquals("lower these in message-text-allow.txt (the list only gets shorter)", emptyList<String>(), under)
    }

    private fun files(): List<File> = roots.flatMap { r ->
        r.walkTopDown().filter { it.extension == "kt" }.filter {
            val p = it.invariantSeparatorsPath
            (r.name == "java" || "/src/main/" in p) && "/upstream/" !in p
        }.filter { scoped(it.invariantSeparatorsPath, it.readText()) }.toList()
    }

    private fun name(f: File) = f.canonicalFile.relativeTo(File("..").canonicalFile).invariantSeparatorsPath

    companion object {
        private val LITERAL = Regex("\"(?:[^\"\\\\\\n]|\\\\.)*\"")
        private val TWO_WORDS = Regex("""[A-Za-z]{2,} +[A-Za-z]{2,}""")
        /** A [io.github.excusemi.pulsesquared.log.Words] lookup: a key with its English fallback, worded per language. */
        private val WORDS_LOOKUP = Regex("""\bt\(\s*"[a-z0-9_.]+"\s*,\s*"(?:[^"\\\n]|\\.)*"""")
        private val LOGS = listOf("Timber.", "AppLog.", "Log.", "log(", "logger(", "ConnectionKeepAlive.log", "WorkTime(", "testTag(", "@Suppress")

        /**
         * A view model anywhere, a file under `ui/` that is no Compose screen (those are HardCodedTextTest's), and a
         * plugin's file that sets its status line or words a result (`PluginStatus.`, `*Result.kt`).
         */
        fun scoped(path: String, text: String): Boolean =
            path.endsWith("ViewModel.kt") || path.endsWith("ViewModels.kt") || ("/ui/" in path && "import androidx.compose" !in text) ||
                ("/pulsesquared/plugin/" in path && ("PluginStatus." in text || path.endsWith("Result.kt")))

        /** The lines of [text] with a sentence literal. */
        fun matches(text: String): List<String> = HardCodedTextTest.strip(text).lines().filter { "// matched, not shown" !in it }.filter { line ->
            val code = LOGS.fold(line) { acc, l -> acc.substringBefore(l) }.replace(WORDS_LOOKUP, "")
            LITERAL.findAll(code).any { lit ->
                TWO_WORDS.containsMatchIn(lit.value.replace(Regex("""\$\{[^}]*}"""), "#").replace(Regex("""\$\w+"""), "#"))
            }
        }.map { it.trim().take(120) }
    }
}

/** What the message check finds and what it lets pass. */
class MessageTextRulesTest {
    private fun n(code: String) = MessageTextTest.matches(code).size

    @Test fun findsSentences() {
        assertEquals(1, n("""_ui.update { it.copy(message = "Own point ${'$'}n saved and shown.") }"""))
        assertEquals(1, n("""false to "${'$'}{station.name} sent to the watch and selected.""""))
        assertEquals(1, n(""""${'$'}what: talking to the watch...""""))
    }

    @Test fun letsResourcesKeysLogsAndCommentsPass() {
        assertEquals(0, n("""context.getString(R.string.tide_msg_sent, station.name)"""))
        assertEquals(0, n("""private fun nameKey(n: Int) = "tide_point_name_${'$'}n""""))
        assertEquals(0, n("""Timber.w(it, "Health: reading the stored history failed")"""))
        assertEquals(0, n("""// "Sending a port" """))
        assertEquals(0, n("""val s = "Pulse Squared" // same in every language"""))
        assertEquals(0, n(""""%02d:%02d".format(h, m)"""))
        assertEquals(0, n("""w.t("workout_no_data", "no data")"""))
    }

    @Test fun scopesViewModelsAndUiHelpers() {
        assertEquals(true, MessageTextTest.scoped("a/ui/tide/TidePageViewModel.kt", "import androidx.compose.runtime"))
        assertEquals(true, MessageTextTest.scoped("a/ui/watchhealth/TidePortSender.kt", "package x"))
        assertEquals(false, MessageTextTest.scoped("a/ui/tide/TidePage.kt", "import androidx.compose.runtime"))
        assertEquals(false, MessageTextTest.scoped("a/tide/OpenMeteo.kt", "package x"))
        assertEquals(true, MessageTextTest.scoped("p/pulsesquared/plugin/tasker/TaskerPlugin.kt", "host.status(PluginStatus.Ok(x))"))
        assertEquals(true, MessageTextTest.scoped("p/pulsesquared/plugin/homeassistant/ConnectResult.kt", "package x"))
    }
}
