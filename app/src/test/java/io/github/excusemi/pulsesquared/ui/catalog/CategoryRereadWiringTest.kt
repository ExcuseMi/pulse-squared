package io.github.excusemi.pulsesquared.ui.catalog

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The wiring of the catalog pages' rereads (review of emu476): every composable that gets a CategoryViewModel tells it
 * while its page is on screen (WhileShown), and the view model's gate reads from needsRead, its loading and the queue.
 */
class CategoryRereadWiringTest {
    private val root = File("src/main/java/io/github/excusemi/pulsesquared")
    private val getsOne = Regex("""CategoryViewModel\s*=\s*hiltViewModel\(""")
    private val tells = Regex("""\bWhileShown\(\s*[A-Za-z]+\.reread\s*\)""")

    @Test fun everyPageOfACategoryViewModelSaysWhenItIsOnScreen() {
        val counts = root.walkTopDown().filter { it.name.endsWith(".kt") }.mapNotNull { f ->
            val text = f.readText()
            val n = getsOne.findAll(text).count()
            if (n == 0) null else Triple(f.name, n, tells.findAll(text).count())
        }.toList()
        assertEquals("the callers known at the review", 8, counts.sumOf { it.second })
        val short = counts.filter { it.third < it.second }
        assertTrue("pages without WhileShown for their CategoryViewModel: $short", short.isEmpty())
    }

    @Test fun theViewModelBuildsItsGateFromNeedsRead() {
        val text = File(root, "ui/catalog/CategoryViewModel.kt").readText()
        assertTrue(Regex("""ShownReread\([\s\S]{0,300}it\.needsRead""").containsMatchIn(text))
        assertTrue("the queue's read goes through the gate", text.contains("reread.ask()"))
        assertTrue("no refresh on a reconnect outside the gate", !Regex("""distinctUntilChanged\(\)\.drop\(1\)""").containsMatchIn(text))
    }
}
