package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.messages.LocalSendTest
import io.github.excusemi.pulsesquared.messages.MSG_NO_CHANNEL_TAG
import io.github.excusemi.pulsesquared.messages.MSG_TEST_TAG
import io.github.excusemi.pulsesquared.messages.SendFailure
import io.github.excusemi.pulsesquared.messages.SendOutcome
import io.github.excusemi.pulsesquared.messages.SendResult
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.providers.core.ActionStep
import io.github.excusemi.pulsesquared.providers.ui.ActionChoice
import io.github.excusemi.pulsesquared.ui.device.WatchButtonContent
import io.github.excusemi.pulsesquared.ui.device.WatchButtonUi
import io.github.excusemi.pulsesquared.watchbutton.ButtonStep
import org.junit.Test
import org.robolectric.annotation.Config

/** The watch button's "Send a message" step: filled in with an email account, after a test, and with no account yet. */
class SendMessageScreenshotTest : ScreenshotTest() {
    private fun choice(channels: List<Pair<String, String>>): ActionChoice {
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
        val p = AutomationsProvider.provider(AutomationsProvider.ResWords(res), channels = channels)
        return ActionChoice.of(io.github.excusemi.pulsesquared.providers.core.ActionRef(p, p.actions.first { it.id == AutomationsProvider.SEND }))
    }

    private val key = AutomationsProvider.key(AutomationsProvider.SEND)
    private val filled = ButtonStep.Action(ActionStep(key, mapOf("channel" to "email:a1", "to" to "ann@example.org, bob@example.org",
        "subject" to "I need help", "text" to "I pressed the button on my watch.", "location" to "true", "tell_sent" to "false", "tell_failed" to "true")))
    private val fresh = ButtonStep.Action(ActionStep(key, emptyMap()))

    private fun page(step: ButtonStep.Action, channels: List<Pair<String, String>>, result: SendResult = SendResult.Sent) = @Composable {
        CompositionLocalProvider(LocalSendTest provides { p -> SendOutcome(result, io.github.excusemi.pulsesquared.messages.Recipients.split(p["to"]).size) }) {
            io.github.excusemi.pulsesquared.providers.ui.ActionStepPage(step.step, choice(channels), onChange = {}, onRemove = {}, onBack = {}, overRoutine = false)
        }
    }

    private val email = listOf("email:a1" to str(io.github.excusemi.pulsesquared.R.string.msg_channel_email, "Work"))
    private val toTest = { composeRule.onNodeWithTag(MSG_TEST_TAG).performScrollTo(); Unit }
    private val tested = { composeRule.onNodeWithTag(MSG_TEST_TAG).performScrollTo().performClick(); composeRule.waitForIdle(); Unit }

    @Test fun filledLight() = snap("send_message_step", false, before = toTest, content = page(filled, email))
    @Test fun filledDark() = snap("send_message_step", true, before = toTest, content = page(filled, email))
    @Test @Config(qualifiers = "+nl") fun filledDutch() = snap("send_message_step_nl", false, before = toTest, content = page(filled, email))
    @Test fun sentLight() = snap("send_message_sent", false, before = tested, content = page(filled, email))
    @Test fun failedLight() = snap("send_message_failed", false, before = tested, content = page(filled, email, SendResult.Failed(SendFailure.AUTH, "AUTH 535")))
    @Test fun noAccountLight() = snap("send_message_no_account", false, before = { composeRule.onNodeWithTag(MSG_NO_CHANNEL_TAG).performScrollTo(); Unit }, content = page(fresh, emptyList()))
    @Test @Config(qualifiers = "+nl") fun noAccountDutch() = snap("send_message_no_account_nl", false, before = { composeRule.onNodeWithTag(MSG_NO_CHANNEL_TAG).performScrollTo(); Unit }, content = page(fresh, emptyList()))
}
