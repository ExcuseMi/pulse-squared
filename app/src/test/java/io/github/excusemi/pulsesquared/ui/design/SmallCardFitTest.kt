package io.github.excusemi.pulsesquared.ui.design

import androidx.activity.ComponentActivity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Flag
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What fits on a small card on a small phone (360 dp, 16 dp page margins): the value gets smaller, and too narrow a card is told, so nothing is cut. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-420dpi")
class SmallCardFitTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun card(label: String, value: String?, word: Boolean = false) = SmallCard(label, label, label, value, "", Icons.Filled.Flag, Color.Green, {}, word)

    private fun with(scale: Float, check: SmallCardFit.(third: Int, half: Int) -> Unit) {
        rule.setContent {
            PulseSquaredTheme(darkTheme = false) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                    val d = LocalDensity.current
                    val room = with(d) { (Space.gutter * 2).toPx() }
                    val gap = with(d) { Space.row.toPx() }
                    val width = 360 * d.density - room
                    rememberSmallCardFit().check(((width - gap * 2) / 3).toInt(), ((width - gap) / 2).toInt())
                }
            }
        }
        rule.waitForIdle()
    }

    @Test fun aLongerValueIsSmaller() = with(1f) { third, half ->
        assertEquals(22, valueSize(card("Active", "48"), third, half = false))
        assertTrue(valueSize(card("Energy", "123,456,7"), third, half = false)!! < 22)
        assertEquals(28, valueSize(card("Active", "48"), half, half = true))
        // Words take two lines before they are given up.
        assertEquals(18, valueSize(card("Recovery", "Very poor", word = true), third, half = false))
    }

    @Test fun aWordTooLongForAThirdIsTold() = with(1f) { third, half ->
        assertTrue(fits(card("Distance", "12.34"), third, half = false))
        assertTrue(fits(card("Distance", null), third, half = false))
        assertFalse(fits(card("Geschwindigkeit", "12"), third, half = false))
        assertFalse(fits(card("Recovery", "Beeinträchtigungen", word = true), third, half = false))
        assertNull(valueSize(card("Energy", "123,456,789,012,345"), third, half = false))
        assertTrue(fits(card("Geschwindigkeit", "12"), half, half = true))
    }

    @Test fun aLargeFontNeedsMoreRoom() = with(2f) { third, half ->
        assertFalse(fits(card("Distance", "12.34"), third, half = false))
        assertTrue(fits(card("Distance", "12.34"), half, half = true))
    }
}
