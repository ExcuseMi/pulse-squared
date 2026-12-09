package io.github.excusemi.pulsesquared.ui.design

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One look on every screen: Material's Card, Button and TopAppBar are used only in the component files of
 * ui/design (SwCard, GroupCard, SwButton, SwTextButton, SwDialog, SwTopBar). A screen that calls one itself fails here.
 */
class UiComponentsOnlyTest {
    private val main = File("src/main/java/io/github/excusemi/pulsesquared")
    private val design = File(main, "ui/design")

    private val raw = listOf(
        "Card", "ElevatedCard", "OutlinedCard", "Button", "OutlinedButton", "TextButton", "FilledTonalButton",
        "ElevatedButton", "TopAppBar", "CenterAlignedTopAppBar", "MediumTopAppBar", "LargeTopAppBar",
    )
    private val call = Regex("""(?<![\w.])(?:androidx\.compose\.material3\.)?(${raw.joinToString("|")})\s*\(""")
    private val import = Regex("""^import androidx\.compose\.material3\.(${raw.joinToString("|")})$""", RegexOption.MULTILINE)

    /** Every use of a raw Material component in [text] (comments left out), as `line: name`. */
    fun violations(text: String): List<String> =
        text.lines().mapIndexedNotNull { i, line ->
            val code = line.substringBefore("//").trim()
            if (code.startsWith("*") || code.startsWith("/*")) return@mapIndexedNotNull null
            (call.find(code) ?: import.find(code))?.let { "${i + 1}: ${it.groupValues[1]}" }
        }

    @Test
    fun screensUseOnlyTheDesignComponents() {
        val found = main.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && !it.path.startsWith(design.path) }
            .flatMap { f -> violations(f.readText()).map { "${f.relativeTo(main)}:$it" } }
            .toList()
        assertEquals("Use SwCard / GroupCard / SwButton / SwTextButton / SwDialog / SwTopBar from ui/design:\n" + found.joinToString("\n"), emptyList<String>(), found)
    }

    @Test
    fun theCheckSeesRawCallsQualifiedCallsAndImports() {
        assertEquals(1, violations("    TextButton(onClick = {}) { Text(\"x\") }").size)
        assertEquals(1, violations("androidx.compose.material3.OutlinedButton(onClick = {})").size)
        assertEquals(1, violations("import androidx.compose.material3.Card").size)
        assertEquals(1, violations("TopAppBar(title = {})").size)
        assertTrue(violations("SwButton(\"x\", {})\nAppButton(\"x\", {})\nSwCard {}\n// TextButton(\n IconButton(onClick = {})").isEmpty())
        assertTrue("the design files are where they are allowed", File(design, "Controls.kt").readText().let { violations(it).isNotEmpty() })
    }
}
