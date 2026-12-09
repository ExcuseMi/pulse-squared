package io.github.excusemi.pulsesquared.theme

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Text is in ink; colour goes on marks only (dots, icons, bars). A problem line is
 * ProblemText (an icon in the status colour, the words in ink). Destructive buttons (Remove, Delete) keep their colour.
 */
class TextInkGuardTest {
    private val colour = Regex("""\bText\((?:(?!\btint\b).)*\bcolor = (?:MaterialTheme\.colorScheme\.(?:error|primary|tertiary|secondary)\b|Sw\.colors\.)""")

    @Test fun noTextIsColoured() {
        val roots = listOf(File("src/main/java"), File("src/updater/java"), File("../plugins"))
        val found = roots.flatMap { root -> root.walkTopDown().filter { it.extension == "kt" && "/src/main/" in it.path }.toList() }
            .flatMap { f -> f.readLines().mapIndexedNotNull { i, l -> if (colour.containsMatchIn(l)) "${f.path}:${i + 1}" else null } }
        assertEquals(emptyList<String>(), found)
    }
}
