package io.github.excusemi.pulsesquared.plugin.api

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Android compiles regular expressions with ICU, which refuses a closing brace that is not escaped when its opening
 * brace was escaped (`\{name}`), while the JVM that runs these tests accepts it. That difference made
 * PluginStrings fail to initialise on phones, so the Home Assistant plugin could not load. This scans every main
 * source of the repo for a regex literal with an escaped `\{` and an unescaped `}`.
 */
class AndroidRegexTest {
    @Test
    fun noRegexLeavesAClosingBraceUnescapedAfterAnEscapedOpeningOne() {
        val repo = File("..").canonicalFile
        val literal = Regex("""Regex\(\s*(""${'"'}.*?""${'"'}|"(?:[^"\\]|\\.)*")""")
        val offenders = repo.walkTopDown()
            .onEnter { it.name !in setOf("build", ".gradle", ".git", "node_modules") }
            .filter { it.isFile && it.extension == "kt" && "/src/main/" in it.path }
            .flatMap { f ->
                f.readLines().withIndex().flatMap { (i, line) ->
                    literal.findAll(line).map { it.groupValues[1] }
                        .filter { badBrace(it.removeSurrounding("\"\"\"").removeSurrounding("\"")) }
                        .map { "${f.relativeTo(repo)}:${i + 1}: ${line.trim()}" }
                }
            }.toList()
        assertEquals("regexes Android refuses (escape the closing brace too)", emptyList<String>(), offenders)
    }

    /** True when the pattern opens a literal brace with `\{` and later has a `}` with no backslash before it. */
    private fun badBrace(p: String): Boolean {
        val raw = p.replace("\\\\", "\\")
        if ("\\{" !in raw) return false
        return Regex("""(?<!\\)\}""").containsMatchIn(raw.replace(Regex("""\{\d+(,\d*)?\}"""), ""))
    }
}
