package io.github.excusemi.pulsesquared.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.notifications.AppEntry
import io.github.excusemi.pulsesquared.notifications.NotificationAccessCheck
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * One switch "Send phone notifications to the watch" (off: nothing else), under it when on a switch per app and a
 * "Selected (N)" filter. No three-way mode. Without notification access the reason and a button to Android's settings.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class PhoneNotificationsScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val apps = listOf(AppEntry("com.whatsapp", "WhatsApp"), AppEntry("com.gm", "Gmail"), AppEntry("com.signal", "Signal"))
    private val radios = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

    private fun toggles() = rule.onAllNodes(isToggleable()).fetchSemanticsNodes().size

    @Test fun offShowsOnlyTheSwitch() {
        rule.setContent { PulseSquaredTheme { PhoneNotificationsContent(PhoneNotificationsUi(on = false, apps = apps), {}, { _, _ -> }) } }
        rule.onNodeWithText("Send phone notifications to the watch").assertExists()
        rule.onNodeWithText("Nothing is sent to the watch").assertExists()
        assertEquals(1, toggles())
        listOf("WhatsApp", "All apps", "Only selected apps", "Off").forEach { rule.onNodeWithText(it).assertDoesNotExist() }
        assertEquals(0, rule.onAllNodes(radios).fetchSemanticsNodes().size)
    }

    @Test fun turningItOnShowsTheChosenAppsAndAddsFromASearchableSheet() {
        var ui by mutableStateOf(PhoneNotificationsUi(on = false, apps = apps))
        val saved = ArrayList<Pair<String, Boolean>>()
        rule.setContent {
            PulseSquaredTheme {
                PhoneNotificationsContent(ui, { ui = ui.copy(on = it) }, { pkg, on ->
                    saved += pkg to on
                    ui = ui.copy(chosen = if (on) ui.chosen + pkg else ui.chosen - pkg)
                })
            }
        }
        rule.onNodeWithText("Send phone notifications to the watch").performClick()
        rule.waitForIdle()
        // The send switch and "Not while I use the phone": no app is on, so no app row.
        assertEquals(2, toggles())
        rule.onNodeWithText("Not while I use the phone").assertExists()
        rule.onNodeWithText("Weekends and holidays").assertExists()
        rule.onNodeWithText("Gmail").assertDoesNotExist()
        rule.onNodeWithTag("pn-add-app").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Gmail").performClick()
        rule.waitForIdle()
        assertEquals(listOf("com.gm" to true), saved)
        // Gmail is on the page now, with its switches; the others are not.
        assertEquals(4, toggles()) // plus Gmail and its "quiet on weekends"
        rule.onNodeWithText("Gmail").assertExists()
        rule.onNodeWithText("WhatsApp").assertDoesNotExist()
    }

    @Test fun withoutAccessTheReasonAndAButtonAreShown() {
        var opened = 0
        rule.setContent {
            PulseSquaredTheme {
                PhoneNotificationsContent(PhoneNotificationsUi(on = true, apps = apps, warning = NotificationAccessCheck.WARNING), {}, { _, _ -> },
                    onOpenAccess = { opened++ })
            }
        }
        rule.onNodeWithText(NotificationAccessCheck.WARNING).assertExists()
        rule.onNodeWithText("Open notification access").performClick()
        assertEquals(1, opened)
    }
}
