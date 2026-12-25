package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.ui.patterns.BuzzPatternsContent
import io.github.excusemi.pulsesquared.ui.patterns.LocalOpenPatterns
import io.github.excusemi.pulsesquared.ui.patterns.PatternChoiceRow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** The Alert patterns page (the four, each with its pattern during Do Not Disturb), a pattern's dialog, and the short pattern choice. */
class BuzzPatternsScreenshotTest : ScreenshotTest() {
    private val list = BuzzPattern.DEFAULTS.map { if (it.id == BuzzPattern.IMPORTANT || it.id == BuzzPattern.NORMAL) it.copy(dnd = BuzzPattern.LIST) else it }

    @androidx.compose.runtime.Composable
    private fun Page() = io.github.excusemi.pulsesquared.ui.design.SwScreen(str(R.string.bz_title), onBack = {}) { BuzzPatternsContent(list) }

    @Test fun pageLight() = snap("buzz_patterns", false) { Page() }
    @Test fun pageDark() = snap("buzz_patterns", true) { Page() }
    @Test @Config(qualifiers = "+nl") fun pageDutch() = snap("buzz_patterns_nl", false) { Page() }

    private fun shot(name: String) { composeRule.waitForIdle(); com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/$name.png") }

    @Test fun eachRowSaysHowOftenAndItsPatternDuringDnd() {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) { androidx.compose.material3.Surface { Page() } } }
        composeRule.onNodeWithText(str(R.string.bz_row, "2 times", str(R.string.bz_list))).assertExists()
        composeRule.onNodeWithText(str(R.string.bz_row, "3 times", str(R.string.bz_urgent))).assertExists()
        // Only in the list cannot get quieter: its line has no Do Not Disturb part.
        composeRule.onNodeWithText(str(R.string.bz_list_line)).assertExists()
        composeRule.onNodeWithText(str(R.string.bz_row, str(R.string.bz_list_line), str(R.string.bz_list))).assertDoesNotExist()
        // No own patterns, no adding.
        composeRule.onNodeWithTag("bz-add").assertDoesNotExist()
    }

    @Test fun aPatternsDialogPicksItsDndPatternAtOnceAndTries() {
        var tried: BuzzPattern? = null
        var set: Pair<String, String>? = null
        composeRule.setContent {
            io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) {
                androidx.compose.material3.Surface {
                    Column(Modifier.padding(16.dp)) {
                        BuzzPatternsContent(list, io.github.excusemi.pulsesquared.ui.patterns.PatternActions(setDnd = { a, b -> set = a to b }, tryOn = { tried = it }, connected = true))
                    }
                }
            }
        }
        composeRule.onNodeWithTag("bz:urgent").performClick()
        composeRule.onNodeWithTag("bz-count-3").assertDoesNotExist()
        shot("buzz_pattern_dnd_light")
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.patterns.TRY_TAG).performClick()
        assertEquals(BuzzPattern.URGENT, tried?.id)
        composeRule.onNodeWithTag("bz-dnd-list").performClick()
        assertEquals(BuzzPattern.URGENT to BuzzPattern.LIST, set)
    }

    @Test fun onlyInTheListOffersNoDndChoice() {
        composeRule.setContent {
            io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) { androidx.compose.material3.Surface { Column { BuzzPatternsContent(list) } } }
        }
        composeRule.onNodeWithTag("bz:list").performClick()
        composeRule.onNodeWithText(str(R.string.bz_dnd)).assertDoesNotExist()
        composeRule.onNodeWithTag("bz-dnd-normal").assertDoesNotExist()
    }

    @Test fun theVibrateOnlySwitchIsOffUntilTurnedOn() {
        var on: Boolean? = null
        composeRule.setContent {
            io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) {
                androidx.compose.material3.Surface { Column { BuzzPatternsContent(list, io.github.excusemi.pulsesquared.ui.patterns.PatternActions(setVibrateOnly = { on = it })) } }
            }
        }
        composeRule.onNodeWithText(str(R.string.bz_dnd_vibrate)).performClick()
        assertEquals(true, on)
    }

    @Test fun theAppNameSwitchIsOffUntilTurnedOn() {
        var on: Boolean? = null
        composeRule.setContent {
            io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) {
                androidx.compose.material3.Surface { Column { BuzzPatternsContent(list, io.github.excusemi.pulsesquared.ui.patterns.PatternActions(setAppName = { on = it })) } }
            }
        }
        composeRule.onNodeWithText(str(R.string.bz_app_name)).performClick()
        assertEquals(true, on)
    }

    @Test fun theChoiceIsOneRowAndAShortDialogOfTheFour() {
        var picked: String? = "x"
        composeRule.setContent {
            io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) {
                androidx.compose.material3.Surface {
                    CompositionLocalProvider(LocalOpenPatterns provides {}) {
                        Column(Modifier.padding(16.dp)) {
                            PatternChoiceRow(str(R.string.bz_pattern), list, BuzzPattern.IMPORTANT, Modifier) { picked = it }
                        }
                    }
                }
            }
        }
        // The row says only the pattern's name.
        composeRule.onNodeWithText(str(R.string.bz_important)).performClick()
        shot("buzz_pattern_picker_light")
        composeRule.onNodeWithText(str(R.string.bz_urgent)).performClick()
        assertEquals(BuzzPattern.URGENT, picked)
    }
}
