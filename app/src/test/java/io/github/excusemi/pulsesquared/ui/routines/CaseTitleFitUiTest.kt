package io.github.excusemi.pulsesquared.ui.routines

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import org.junit.Rule as JRule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A case's title fits by the width its row really gets, not by the screen's width in the configuration. The phone
 * path: the configuration said one width (portrait, or the screen less a guessed inset) while the row was laid out at
 * another, so a title that fit in landscape still read "en nog 1".
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CaseTitleFitUiTest {
    @get:JRule val rule = createAndroidComposeRule<ComponentActivity>()

    private val routine = WhileRoutine("w1", "Licht", listOf("auto_light"), ValueRules(listOf(
        ValueRule(mapOf("auto_light" to "on"), Rule(listOf(Condition.AfterWaking(60), Condition.NightRead()))),
    ), mapOf("auto_light" to "off")), on = true)

    private fun show(screenWidthDp: Int, content: @Composable (@Composable () -> Unit) -> Unit) = rule.setContent {
        val config = Configuration(LocalConfiguration.current).apply { this.screenWidthDp = screenWidthDp }
        CompositionLocalProvider(LocalConfiguration provides config) {
            PulseSquaredTheme { content { WhileRoutineContent(WhileRoutineUi(routine)) } }
        }
    }

    /** Landscape, the configuration still saying a portrait width: all conditions, as the row has room. */
    @Test @Config(qualifiers = "nl-w800dp-h360dp-450dpi") fun wideRowNamesAllWhateverTheConfigurationSays() {
        show(384) { it() }
        rule.onNodeWithText("Binnen 1 u na het wakker worden, nacht gelezen").assertExists()
    }

    /** A narrow row in a wide configuration: the short title, never three lines. */
    @Test @Config(qualifiers = "nl-w800dp-h360dp-450dpi") fun narrowRowShortensWhateverTheConfigurationSays() {
        show(800) { Box(Modifier.width(240.dp)) { it() } }
        rule.onNodeWithText("Binnen 1 u na het wakker worden en nog 1").assertExists()
    }
}
