package io.github.excusemi.pulsesquared.ui.design

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One design on every screen: no row of buttons at the bottom of a screen (changes save by
 * themselves), every screen in the SwScreen frame, and the system back works wherever a back arrow is shown.
 */
class UniformScreensTest {
    private val main = File("src/main/java/io/github/excusemi/pulsesquared")
    private fun sources() = main.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    @Test
    fun noButtonRowsAndNoOldTitles() {
        val found = sources().flatMap { f ->
            f.readLines().mapIndexedNotNull { i, l ->
                val code = l.substringBefore("//")
                listOf("ButtonsRow(", "ButtonData(", "ScreenTitle(").firstOrNull { it in code }?.let { "${f.relativeTo(main)}:${i + 1}: $it" }
            }
        }
        assertEquals("bottom button rows and old titles are gone: use SwScreen, auto-save and top bar actions", emptyList<String>(), found)
    }

    /** A screen that takes onBack hands it to SwScreen (which handles the system back) or handles the back itself. */
    @Test
    fun everyScreenWithABackArrowAlsoTakesTheSystemBack() {
        val screen = Regex("""fun (\w+Screen)\([^)]*onBack: \(\) -> Unit""")
        val missing = sources().flatMap { f ->
            val text = f.readText()
            screen.findAll(text).map { it.groupValues[1] }.filter {
                // SourcePage draws a SwScreen.
                "SwScreen(" !in text && "BackHandler" !in text && "CategoryScreen(" !in text && "SourcePage(" !in text
            }.map { "${f.relativeTo(main)}: $it" }.toList()
        }
        assertEquals("screens with onBack but no system back", emptyList<String>(), missing)
    }

    /**
     * Every screen is drawn in the shared frame (SwScreen or SwFrame, which apply the system bar insets): directly or
     * through the functions it calls. A screen that builds its own frame would draw under the status bar again.
     */
    @Test
    fun everyScreenIsDrawnInTheSharedFrame() {
        val fn = Regex("""@Composable\s+(?:(?:internal|private|public)\s+)?fun (\w+)\(""")
        val bodies = HashMap<String, String>()
        for (f in sources()) {
            val text = f.readText()
            val starts = fn.findAll(text).toList()
            starts.forEachIndexed { i, m ->
                val end = if (i + 1 < starts.size) starts[i + 1].range.first else text.length
                bodies[m.groupValues[1]] = bodies[m.groupValues[1]].orEmpty() + text.substring(m.range.last, end)
            }
        }
        val call = Regex("""(?<![\w.])(\w+)\(""")
        val frame = Regex("""\bSw(Screen|Frame)\s*[({]""")
        val framed = HashMap<String, Boolean>()
        fun isFramed(name: String, depth: Int = 0): Boolean = framed.getOrPut(name) {
            val body = bodies[name] ?: return false
            if (frame.containsMatchIn(body)) return@getOrPut true
            depth < 4 && call.findAll(body).map { it.groupValues[1] }.filter { it != name && it in bodies }.distinct().any { isFramed(it, depth + 1) }
        }
        val screens = bodies.keys.filter { it.endsWith("Screen") && it != "SwScreen" }
        assertTrue("screens found", screens.size > 10)
        assertEquals("screens not drawn in SwScreen / SwFrame", emptyList<String>(), screens.filter { !isFramed(it) }.sorted())
    }
}
