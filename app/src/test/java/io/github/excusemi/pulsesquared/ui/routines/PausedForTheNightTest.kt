package io.github.excusemi.pulsesquared.ui.routines

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Routines tab and the routines list say while routines are paused for the night. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class PausedForTheNightTest {
    @get:Rule val compose = createComposeRule()

    @Test fun theRoutinesTabSaysItWhilePaused() {
        compose.setContent { RoutinesContent(RoutinesUi(model = "GBX-H5600", pausedForNight = true)) }
        compose.onNodeWithTag(ROUTINES_PAUSED_TAG).performScrollTo()
        compose.onNodeWithText("changes to the light, signal and heart rate wait for the morning", substring = true).assertExists()
    }

    @Test fun notByDay() {
        compose.setContent { RoutinesContent(RoutinesUi(model = "GBX-H5600")) }
        compose.onNodeWithTag(ROUTINES_PAUSED_TAG).assertDoesNotExist()
    }
}
