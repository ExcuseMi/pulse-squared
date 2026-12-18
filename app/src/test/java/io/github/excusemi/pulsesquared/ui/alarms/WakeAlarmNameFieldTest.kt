package io.github.excusemi.pulsesquared.ui.alarms

import android.content.Context
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Emulator 12-18: the name dialog of an alarm without a name opened with "Geen" in the field, so typing gave
 * "GeenOpstaan". The field holds the name itself; "None" is only the placeholder (and the row's value).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "nl")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WakeAlarmNameFieldTest {
    @get:Rule val rule = createComposeRule()
    private fun str(id: Int) = ApplicationProvider.getApplicationContext<Context>().getString(id)
    private var saved: String? = null

    private fun open(name: String) {
        rule.setContent { PulseSquaredTheme(darkTheme = false) { Surface { WakeAlarmNameRow(name) { saved = it } } } }
        rule.onNodeWithTag(WAKEALARM_NAME_TAG).performClick()
    }

    private fun field() = rule.onNode(hasSetTextAction(), useUnmergedTree = true)
    private fun typed() = field().fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    @Test fun noNameStartsEmptyWithNoneAsPlaceholder() {
        val none = str(R.string.wakealarm_name_none)
        assertEquals("Geen", none)
        open("")
        assertEquals("", typed())
        // The row's value and the field's placeholder.
        assertEquals(2, rule.onAllNodesWithText(none, useUnmergedTree = true).fetchSemanticsNodes().size)
        field().performTextInput("Opstaan")
        rule.onNodeWithText(str(R.string.ok)).performClick()
        assertEquals("Opstaan", saved)
    }

    @Test fun aNameStartsWithTheName() {
        open("Werk")
        assertEquals("Werk", typed())
    }
}
