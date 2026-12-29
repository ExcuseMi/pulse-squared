package io.github.excusemi.pulsesquared.screenshots

import android.content.res.Configuration
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Base for the screenshot tests. They only RECORD pictures (task recordRoborazziBetaDebug); they never
 * compare, so a changed screen does not fail the build. Each screen has its own test file: extend this,
 * and call [snapBoth] (light and dark) or [snap] once per test method.
 *
 * Phone size 412x915 dp. Pictures land in app/build/outputs/roborazzi/<name>_<light|dark>.png.
 * With `-PshotsLocale=nl` every screen is recorded in that language as <name>_<light|dark>_nl.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
abstract class ScreenshotTest {
    @get:Rule
    val composeRule = createComposeRule()

    /** The language of the whole run (`-PshotsLocale=nl`), empty for the default English. */
    private val runLocale: String = System.getProperty("shots.locale").orEmpty()

    @Before
    fun applyRunLocale() {
        // Nothing left running in the header's indicator from another test.
        io.github.excusemi.pulsesquared.ui.design.Work.reset()
        if (runLocale.isNotEmpty()) {
            RuntimeEnvironment.setQualifiers("+$runLocale")
            // The plugins' own texts (name, description, what they need) follow the app's locale, as on a phone.
            io.github.excusemi.pulsesquared.i18n.AppLocale.current = io.github.excusemi.pulsesquared.plugin.api.PluginLocale.DEFAULT.copy(languageTags = listOf(runLocale), appLanguage = runLocale)
        }
    }

    /** A text of the app in the run's language: what a test looks for on screen (a Dutch run has no English "Details"). */
    protected fun str(id: Int, vararg args: Any): String =
        androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(id, *args)

    /** A string resource by its name ("catalog_set_step_reminder_title"), for the texts the catalog names by key. */
    protected fun str(name: String): String = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().let { c ->
        c.getString(c.resources.getIdentifier(name, "string", c.packageName))
    }

    /** A catalog setting's title in the run's language (its row's test tag is "setting:<title>"). */
    protected fun settingTitle(id: String): String = str("catalog_set_${id}_title")

    /**
     * Shows [content] in the app theme, light or dark, full screen, runs [before] (e.g. a scroll), and records `<name>_<theme>.png`.
     * Then checks the picture: no text cut off ("..." or clipped) except [allowCut] (user data that may be longer than a
     * line, such as a URL), and no switch that sticks out of the screen.
     */
    protected fun snap(name: String, dark: Boolean, before: () -> Unit = {}, allowCut: Set<String> = emptySet(), content: @Composable () -> Unit) {
        composeRule.setContent { ThemedFrame(dark, content) }
        before()
        record(name, dark, allowCut)
    }

    /**
     * [snap] light and dark in one test: [content] is shown and [before] runs once, then the theme turns dark, as it does
     * on a phone in the evening. The same two pictures and checks as two tests.
     */
    protected fun snapBoth(name: String, before: () -> Unit = {}, allowCut: Set<String> = emptySet(), content: @Composable () -> Unit) {
        val dark = mutableStateOf(false)
        composeRule.setContent { ThemedFrame(dark.value, content) }
        before()
        record(name, false, allowCut)
        dark.value = true
        composeRule.waitForIdle()
        record(name, true, allowCut)
    }

    /** Records what is shown now as `<name>_<theme>.png` and checks its texts and switches. */
    private fun record(name: String, dark: Boolean, allowCut: Set<String>) {
        val file = "build/outputs/roborazzi/${name}_${if (dark) "dark" else "light"}${if (runLocale.isEmpty()) "" else "_$runLocale"}"
        composeRule.onRoot().captureRoboImage("$file.png")
        java.io.File("$file.txt").also { it.parentFile?.mkdirs() }.writeText(TextAudit.lines(composeRule).joinToString("\n") { (if (it.cut) "CUT\t" else "TEXT\t") + it.text.replace("\n", " / ") })
        assertEquals("texts cut off on $name, ${if (dark) "dark" else "light"}", emptyList<String>(), TextAudit.cut(composeRule) - allowCut)
        assertEquals("switches outside the screen on $name, ${if (dark) "dark" else "light"}", emptyList<String>(), TextAudit.switchesOutside(composeRule))
    }
}

@Composable
internal fun ThemedFrame(dark: Boolean, content: @Composable () -> Unit) {
    val base = LocalConfiguration.current
    val config = Configuration(base).apply {
        val night = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
    }
    CompositionLocalProvider(LocalConfiguration provides config) {
        PulseSquaredTheme(darkTheme = dark) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
        }
    }
}
