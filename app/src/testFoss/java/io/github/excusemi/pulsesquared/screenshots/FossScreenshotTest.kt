package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import io.github.excusemi.pulsesquared.flavor.Flavor
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.phoneevents.SourceState
import io.github.excusemi.pulsesquared.ui.settings.AboutContent
import io.github.excusemi.pulsesquared.ui.settings.PhoneEventsContent
import io.github.excusemi.pulsesquared.ui.settings.PhoneEventsUi
import io.github.excusemi.pulsesquared.update.STORE_UPDATES_TAG
import io.github.excusemi.pulsesquared.update.storeRows
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The foss build: About says updates come from the store (no update rows); Phone events offers Driving as Android Auto
 * alone and shows Sleep as not in this version.
 */
class FossScreenshotTest : ScreenshotTest() {
    private val about = @androidx.compose.runtime.Composable { AboutContent("0.1.403", "1.4.2", updates = { storeRows() }) }
    private val phone = PhoneEventsUi(
        sources = mapOf(PhoneSource.HOME to SourceState(true), PhoneSource.SLEEP to SourceState(false, PhoneSource.NOT_IN_BUILD)),
        caps = Flavor.sensing.supported,
    )

    @Test(timeout = 120_000) fun aboutLight() = snap("foss_about", false, content = about)
    @Test(timeout = 120_000) @Config(qualifiers = "+nl") fun aboutDutch() = snap("foss_about_nl", false, content = about)
    @Test(timeout = 120_000) fun phoneEventsLight() = snap("foss_phone_events", false) { PhoneEventsContent(phone) }
    @Test(timeout = 120_000) @Config(qualifiers = "+nl") fun phoneEventsDutch() = snap("foss_phone_events_nl", false) { PhoneEventsContent(phone) }

    @Test(timeout = 60_000) fun aboutHasNoUpdateRows() {
        englishOnly()
        composeRule.setContent { about() }
        composeRule.onNodeWithTag(STORE_UPDATES_TAG).assertExists()
        composeRule.onNodeWithText("Check for updates").assertDoesNotExist()
        composeRule.onNodeWithText("Updates come from the store you installed the app from, such as IzzyOnDroid or Obtainium").assertExists()
    }

    @Test(timeout = 60_000) fun phoneEventsSayWhatIsNotInThisVersion() {
        englishOnly()
        composeRule.setContent { PhoneEventsContent(phone) }
        composeRule.onNodeWithText("Android Auto: driving").assertExists()
        composeRule.onNodeWithText("Not in this version").assertExists()
    }

    /** These check the English texts; a run in another language (-PshotsLocale) records the screens only. */
    private fun englishOnly() = org.junit.Assume.assumeTrue(System.getProperty("shots.locale").isNullOrEmpty())
}
