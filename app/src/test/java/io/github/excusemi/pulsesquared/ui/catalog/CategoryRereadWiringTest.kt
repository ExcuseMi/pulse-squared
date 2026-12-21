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

    /** emu476b: the reread and a read on the watch's way back wait for the watch's setup of the link. */
    @Test fun theReadsWaitForTheSetupOfTheLink() {
        val text = File(root, "ui/catalog/CategoryViewModel.kt").readText()
        assertTrue("the gate's watch is back once set up", Regex("""ShownReread\([\s\S]{0,200}readsReady""").containsMatchIn(text))
        assertTrue("the wait gives up when no page of it is on screen", text.contains("awaitLink(") && text.contains("reread.onScreen"))
        assertTrue("a refresh dropped while waiting is read by the gate once a page shows", Regex("""if \(!awaitSetUp\(\)\)[\s\S]{0,200}reread\.ask\(\)""").containsMatchIn(text))
        assertTrue("refresh waits while the watch is on its way back", Regex("""fun refresh\(\)[\s\S]{0,1200}awaitSetUp\(\)[\s\S]{0,600}store\.read""").containsMatchIn(text))
    }

    /** emu479b: a read that gave up its wait for the watch shows as not read (Try again), never "Reading" for ever. */
    @Test fun aGivenUpReadIsShownAsNotRead() {
        val text = File(root, "ui/catalog/CategoryViewModel.kt").readText()
        assertTrue(Regex("""if \(!awaitSetUp\(\)\) \{\s*local\.update \{ it\.copy\(loading = false, read = true, failed = true\) \}""").containsMatchIn(text))
        val vm = File(root, "ui/watchhealth/NotificationSettingsViewModel.kt").readText()
        assertTrue(Regex("""if \(reads\.ready\(::refresh\)\) readAll\(\)\s*//[^\n]*\n\s*else if \(_ui\.value\.sounds == null\)""").containsMatchIn(vm))
    }
}
