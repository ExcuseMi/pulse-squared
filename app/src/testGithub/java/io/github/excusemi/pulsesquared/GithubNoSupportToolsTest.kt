package io.github.excusemi.pulsesquared

import android.content.Context
import android.content.res.Configuration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.flavor.Flavor
import io.github.excusemi.pulsesquared.flavor.NoSupport
import io.github.excusemi.pulsesquared.search.SearchContext
import io.github.excusemi.pulsesquared.search.SearchRegistry
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.activity.ActivityContent
import io.github.excusemi.pulsesquared.ui.activity.ActivityKind
import io.github.excusemi.pulsesquared.ui.activity.activityChipTag
import io.github.excusemi.pulsesquared.ui.settings.TroubleshootingScreen
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The github build has no support tools (log upload, watch data upload, Support ID, remote help, the technical log
 * filter): none in its texts, its search or its pages. Sharing the App log stays. The testing build keeps them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class GithubNoSupportToolsTest {
    @get:Rule val rule = createComposeRule()
    private val app: Context get() = ApplicationProvider.getApplicationContext()

    private val words = listOf("remote help", "hulp op afstand", "support id", "technical log", "technisch logboek",
        "switch to stable", "leave the testing build", "overstappen op stabiel", "zu stabil wechseln",
        "send logs", "logboek versturen", "log upload", "upload logs",
        "fernhilfe", "support-id", "technisches protokoll", "protokolle senden")
    private fun support(text: String?) = text != null && words.any { text.contains(it, ignoreCase = true) }

    private fun inLanguage(lang: String): Context =
        app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) })

    @Test fun theBuildHasNoSupportTools() {
        assertEquals("github", Flavor.NAME)
        assertSame(NoSupport, Flavor.support)
    }

    @Test fun noTextOfTheBuildNamesASupportTool() {
        for (lang in listOf("en", "nl", "de")) {
            val c = inLanguage(lang)
            val found = R.string::class.java.fields.mapNotNull { f ->
                runCatching { c.getString(f.getInt(null)) }.getOrNull()?.takeIf(::support)?.let { "${f.name}: $it" }
            }
            assertEquals(lang, emptyList<String>(), found)
        }
    }

    @Test fun searchFindsNoSupportTool() {
        for (lang in listOf("en", "nl", "de")) {
            val all = SearchRegistry.build(SearchContext(inLanguage(lang)))
            val found = all.filter { e -> (listOf(e.title, e.subtitle) + e.path + e.words).any(::support) || e.key in testingKeys }.map { it.key }
            assertEquals(lang, emptyList<String>(), found)
        }
    }

    /** "Switch to stable" is the testing build's: no row among this build's update rows, no code and no text of it. */
    @Test fun aboutHasNoSwitchToStable() {
        var more: Int? = null
        rule.setContent { more = io.github.excusemi.pulsesquared.update.UpdateSources.moreRows().size }
        rule.waitForIdle()
        assertEquals(0, more)
        assertEquals(emptyList<String>(), R.string::class.java.fields.map { it.name }.filter { it.startsWith("stable_") })
    }

    /** Troubleshooting: the App log (shared from its page) and nothing else. */
    @Test fun troubleshootingHasTheAppLogOnly() {
        rule.setContent { PulseSquaredTheme { TroubleshootingScreen(onBack = {}, onOpenAppLog = {}) } }
        rule.onNodeWithTag("troubleshooting-app-log").assertExists()
        assertEquals(emptyList<String>(), shownTexts().filter(::support))
    }

    @Test fun activityHasNoTechnicalLogFilter() {
        rule.setContent { PulseSquaredTheme { ActivityContent(emptyList()) } }
        rule.onNodeWithTag(activityChipTag(null)).assertExists()
        rule.onNodeWithTag(activityChipTag(ActivityKind.APP_LOG)).assertDoesNotExist()
        assertEquals(emptyList<String>(), shownTexts().filter(::support))
    }

    private fun shownTexts(): List<String> {
        val out = mutableListOf<String>()
        fun walk(n: androidx.compose.ui.semantics.SemanticsNode) {
            n.config.getOrNull(SemanticsProperties.Text)?.forEach { out += it.text }
            n.children.forEach(::walk)
        }
        walk(rule.onRoot(useUnmergedTree = true).fetchSemanticsNode())
        return out
    }

    /** The testing build's search rows (TestingSupport.searchEntries). */
    private val testingKeys = setOf("troubleshooting/share_log", "troubleshooting/share_data", "troubleshooting/remote", "about/stable")
}
