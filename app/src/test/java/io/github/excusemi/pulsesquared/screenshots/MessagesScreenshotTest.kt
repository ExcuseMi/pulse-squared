package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.messages.ChannelKind
import io.github.excusemi.pulsesquared.messages.ChannelSetup
import io.github.excusemi.pulsesquared.messages.LocalMessageChannel
import io.github.excusemi.pulsesquared.messages.LocalSendTest
import io.github.excusemi.pulsesquared.messages.MSG_PREVIEW_TAG
import io.github.excusemi.pulsesquared.messages.MessageChannel
import io.github.excusemi.pulsesquared.messages.MessagesContent
import io.github.excusemi.pulsesquared.messages.MessagesSettings
import io.github.excusemi.pulsesquared.messages.MessagesUi
import io.github.excusemi.pulsesquared.messages.OutMessage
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

/** Send a message with its ways: the step with the way chosen, the placeholders as chips and the preview; the Messages page. */
class MessagesScreenshotTest : ScreenshotTest() {
    private fun choice(channels: List<Pair<String, String>>): ActionChoice {
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
        val p = AutomationsProvider.provider(AutomationsProvider.ResWords(res), channels = channels)
        return ActionChoice.of(io.github.excusemi.pulsesquared.providers.core.ActionRef(p, p.actions.first { it.id == AutomationsProvider.SEND }))
    }

    private class Fake(override val id: String, override val label: String, override val kind: ChannelKind, override val ready: Boolean = true) : MessageChannel {
        override val logLabel = label
        override val setup: ChannelSetup = ChannelSetup.Messages
        override suspend fun send(message: OutMessage) = SendResult.Sent
    }

    private var talkReady = false

    private val ways: List<Fake> get() = listOf(
        Fake("email:a1", str(R.string.msg_channel_email, "Work"), ChannelKind.EMAIL),
        Fake("ntfy", str(R.string.msg_way_ntfy), ChannelKind.NTFY),
        Fake("ha", str(R.string.msg_way_ha), ChannelKind.HA),
        Fake("sms", str(R.string.msg_way_sms), ChannelKind.SMS),
        Fake("telegram", str(R.string.msg_way_telegram), ChannelKind.TELEGRAM),
        Fake("nctalk", str(R.string.msg_way_talk), ChannelKind.NCTALK, ready = talkReady),
        Fake("web", str(R.string.msg_way_web), ChannelKind.WEB),
    )

    private val key = AutomationsProvider.key(AutomationsProvider.SEND)

    private fun step(channel: String, to: String) = ButtonStep.Action(ActionStep(key, mapOf("channel" to channel, "to" to to,
        "text" to str(R.string.sg_on_my_way_text), "tell_sent" to "false", "tell_failed" to "true")))

    private fun page(step: ButtonStep.Action) = @Composable {
        val all = ways
        CompositionLocalProvider(
            LocalSendTest provides { _ -> SendOutcome(SendResult.Sent, 1) },
            LocalMessageChannel provides { id -> all.firstOrNull { it.id == id } },
        ) {
            io.github.excusemi.pulsesquared.providers.ui.ActionStepPage(step.step, choice(all.map { it.id to it.label }), onChange = {}, onRemove = {}, onBack = {}, overRoutine = false)
        }
    }

    private val toPreview = { composeRule.onNodeWithTag(MSG_PREVIEW_TAG).performScrollTo(); Unit }
    private val telegram get() = step("telegram", "-1001234567")
    private val sms get() = step("sms", "+32 470 12 34 56")

    @Test fun stepLight() = snap("messages_step", false, before = toPreview, content = page(telegram))
    @Test fun stepDark() = snap("messages_step", true, before = toPreview, content = page(telegram))
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun stepDutch360() = snap("messages_step_nl_360", false, before = toPreview, content = page(telegram))
    /** The preview with where the phone is now (a place of the person's, the distance to Home); without, it shows marks. */
    private val onMyWay get() = step("telegram", "-1001234567").let { ButtonStep.Action(it.step.copy(params = it.step.params + ("text" to "Onderweg naar huis, {near}, nog {distance}, rond {eta}."))) }
    @Test @Config(qualifiers = "+nl") fun previewRealDutch() = snap("messages_step_preview_real_nl", false, before = {
        composeRule.waitForIdle(); toPreview()
        composeRule.onNodeWithText("Voorbeeld: Onderweg naar huis, Zwembad, nog 3,2 km, rond 17:04.").assertExists(); Unit
    }) {
        CompositionLocalProvider(io.github.excusemi.pulsesquared.messages.LocalPreviewValues provides {
            mapOf("near" to "Zwembad", "distance" to "3,2 km", "eta" to "17:04")
        }) { page(onMyWay)() }
    }
    @Test @Config(qualifiers = "+nl") fun previewUnknownDutch() = snap("messages_step_preview_unknown_nl", false, before = {
        composeRule.waitForIdle(); toPreview()
        composeRule.onNodeWithText("Voorbeeld: Onderweg naar huis, [buurt], nog [afstand], rond [tijd].").assertExists(); Unit
    }) {
        CompositionLocalProvider(io.github.excusemi.pulsesquared.messages.LocalPreviewValues provides { null }) { page(onMyWay)() }
    }
    /** "Travel by" under the text while it has {eta}; the preview says the way its time took. */
    @Test @Config(qualifiers = "+nl") fun travelBikeDutch() = snap("messages_step_travel_nl", false, before = {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.messages.MSG_TRAVEL_TAG).performScrollTo()
        composeRule.onNodeWithText("Voorbeeld (met de fiets): Onderweg naar huis, Zwembad, nog 3,2 km, rond 17:17.").assertExists(); Unit
    }) {
        CompositionLocalProvider(io.github.excusemi.pulsesquared.messages.LocalPreviewValues provides { t ->
            mapOf("near" to "Zwembad", "distance" to "3,2 km", "eta" to "17:17", "travel" to t.id)
        }) { page(ButtonStep.Action(onMyWay.step.copy(params = onMyWay.step.params + ("travel" to "bike"))))() }
    }
    @Test fun smsStepLight() = snap("messages_step_sms", false, before = toPreview, content = page(sms))
    @Test fun notSetUpLight() = snap("messages_step_not_set_up", false, content = page(step("nctalk", "")))

    /** Talk set up: "Pick a conversation" under "Conversation"; the picker with the user's conversations. */
    @Test fun talkStepLight() {
        talkReady = true
        val picked = ButtonStep.Action(ActionStep(key, mapOf("channel" to "nctalk", "to" to "k3y9t0ken", "to_name" to "Sam",
            "text" to str(R.string.sg_on_my_way_text))))
        snap("messages_step_talk", false, before = { composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.messages.MSG_TALK_PICK_TAG).performScrollTo(); Unit },
            content = page(picked))
    }
    /** A code typed by hand: its conversation's name is looked up, kept in the step and shown in place of the code. */
    @Test @Config(qualifiers = "+nl") fun talkCodeShowsItsNameDutch() {
        talkReady = true
        var kept: ButtonStep.Action? = null
        val content = @Composable {
            var s by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(step("nctalk", "abcd2345")) }
            val all = ways
            CompositionLocalProvider(
                LocalSendTest provides { _ -> SendOutcome(SendResult.Sent, 1) },
                LocalMessageChannel provides { id -> all.firstOrNull { it.id == id } },
                io.github.excusemi.pulsesquared.messages.LocalFindTalkRooms provides {
                    io.github.excusemi.pulsesquared.messages.TalkSend.Rooms(listOf(io.github.excusemi.pulsesquared.messages.TalkSend.Room("abc123", "Bike club"),
                        io.github.excusemi.pulsesquared.messages.TalkSend.Room("abcd2345", "Family")))
                },
            ) {
                io.github.excusemi.pulsesquared.providers.ui.ActionStepPage(s.step, choice(all.map { it.id to it.label }), onChange = { ButtonStep.Action(it).let { a -> s = a; kept = a } },
                    onRemove = {}, onBack = {}, overRoutine = false)
            }
        }
        snap("messages_step_talk_name_nl", false, before = {
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.messages.MSG_TALK_PICK_TAG).performScrollTo()
            composeRule.onNodeWithText("Family").assertExists()
            org.junit.Assert.assertEquals("Family", kept?.step?.params?.get("to_name"))
            org.junit.Assert.assertEquals("abcd2345", kept?.step?.params?.get("to"))
            Unit
        }, content = content)
    }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun talkNotSetUpDutch360() =
        snap("messages_step_talk_not_set_up_nl_360", false, before = { composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.messages.MSG_TALK_PICK_TAG).performScrollTo(); Unit },
            content = page(step("nctalk", "")))
    private val talkPicker = @Composable {
        io.github.excusemi.pulsesquared.messages.MessagePickDialog(str(R.string.msg_talk_pick_title),
            listOf("k3y9t0ken" to "Sam", "abc123" to "Note to self", "x7y8z9" to "Bike club"), {}) {}
    }
    @Test fun talkPickerLight() = snap("messages_talk_picker", false, content = talkPicker)
    @Test fun talkPickerDark() = snap("messages_talk_picker", true, content = talkPicker)

    /** Android refused at once (restricted settings of an app installed from a file): the steps and Open app info. */
    private val restricted = @Composable { io.github.excusemi.pulsesquared.ui.design.RestrictedSettingsDialog({}, {}) }
    @Test fun restrictedLight() = snap("restricted_settings", false, content = restricted)
    @Test fun restrictedDark() = snap("restricted_settings", true, content = restricted)
    /** For SMS: the steps on the phone, App info's menu then Permissions > SMS. */
    private val restrictedSms = @Composable { io.github.excusemi.pulsesquared.ui.design.RestrictedSettingsDialog({}, {}, sms = true) }
    @Test @Config(qualifiers = "+nl") fun restrictedSmsDutch() = snap("restricted_settings_sms_nl", false, before = {
        composeRule.onNodeWithText("Dan Rechten > Sms > Toestaan", substring = true).assertExists(); Unit
    }, content = restrictedSms)

    private val pageUi = MessagesUi(MessagesSettings(telegramToken = "123:abc", talkServer = "cloud.example.org", talkUser = "ann"), sms = false)

    @Test fun pageLight() = snap("messages_page", false) { MessagesContent(pageUi) }
    /** Talk filled in and tested: OK with the number of conversations. */
    @Test fun pageTalkTested() = snap("messages_page_talk_tested", false, before = {
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.messages.MESSAGES_TALK_TEST_TAG).performScrollTo().performClick(); composeRule.waitForIdle()
    }) {
        MessagesContent(pageUi.copy(settings = pageUi.settings.copy(talkPassword = "app-pw")), onTalkTest = {
            io.github.excusemi.pulsesquared.messages.TalkSend.Rooms(listOf(io.github.excusemi.pulsesquared.messages.TalkSend.Room("a", "Sam")))
        })
    }
    @Test fun pageDark() = snap("messages_page", true) { MessagesContent(pageUi) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun pageDutch360() = snap("messages_page_nl_360", false) { MessagesContent(pageUi) }
    @Test fun rowLight() = snap("messages_connection_row", false) {
        io.github.excusemi.pulsesquared.ui.design.SwScreen("Connections") { io.github.excusemi.pulsesquared.messages.MessagesConnectionRowContent(pageUi.copy(sms = true)) }
    }
}
