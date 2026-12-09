package io.github.excusemi.pulsesquared.providers.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenContent
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.providers.builtin.health.HealthSupplier
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NTFY_INSTANT_TAG
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NTFY_TOPIC_TAG
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyAddContent
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyAddUi
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfySourceContent
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfySubscription
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfySupplier
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyTopic
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyTopics
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.SignIn
import io.github.excusemi.pulsesquared.providers.core.Layer
import io.github.excusemi.pulsesquared.providers.core.Outcome
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import io.github.excusemi.pulsesquared.screenshots.ScreenshotTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Sources with the ntfy and health signal groups; ntfy's add page (topics found on the account, one typed); a
 * subscription's page (urgent switch, server, sign-in, instant); a health signal's page.
 */
class BuiltinSourcesScreenshotTest : ScreenshotTest() {
    private val t0 = 1_764_684_000_000L
    private val res get() = RuntimeEnvironment.getApplication().resources

    private fun sources() = SourcesUi(others = HealthSupplier.specs(res).map { s ->
        OtherSource(HealthSupplier.ID.value + "/" + s.id, s.name, HealthSupplier.provider(res).name, s.defaultOn,
            if (s.id == "battery_low") Outcome(t0, "W1", Layer.SENT_WATCH, "on") else null, providerId = HealthSupplier.ID.value)
    } + listOf(
        OtherSource(NtfySupplier.key("s1"), "pulse-squared", "ntfy", true, Outcome(t0 + 60_000, "W1", Layer.SENT_PHONE, "urgent"), providerId = NtfySupplier.ID.value),
        OtherSource(NtfySupplier.key("s2"), "Backups", "ntfy", false, null, providerId = NtfySupplier.ID.value),
    ))

    private val list = @Composable { SourcesContent(sources()) }

    private val add = @Composable {
        NtfyAddContent(NtfyAddUi(server = "https://ntfy.example.org", signIn = SignIn.TOKEN, token = "tk_x", instant = true,
            topics = NtfyTopics.Found("alex", listOf(NtfyTopic("alerts", reserved = true), NtfyTopic("backups", "Backups"), NtfyTopic("pulse-squared", reserved = true))),
            picked = setOf("pulse-squared", "backups")))
    }

    private val subscription = @Composable {
        val sub = NtfySubscription("s1", "pulse-squared", "https://ntfy.example.org", token = "tk_x", instant = true)
        val spec = NtfySupplier.spec(res, sub)
        val setup = SourceSetup.defaults(spec, true)
        NtfySourceContent(SourcePageUi(spec.name, setup, outcomes = listOf(Outcome(t0, "W1", Layer.SENT_WATCH, "urgent, always"))), spec, sub) { note ->
            WhenContent(WhenUi(WhenFeature.SOURCE, WhenChoice(on = true, preset = "not_asleep_driving"), connected = true), gateNote = note)
        }
    }

    private val health = @Composable {
        val spec = HealthSupplier.specs(res).first { it.id == "still" }
        SourcePage(SourcePageUi(spec.name, SourceSetup.defaults(spec, true)), onAbout = spec.description,
            whenCard = { note -> WhenContent(WhenUi(WhenFeature.SOURCE, WhenChoice(on = true, preset = "not_asleep_driving"), connected = true), gateNote = note) })
    }

    @Test fun sourcesLight() = snap("sources_builtin", false, content = list)
    @Test fun sourcesDark() = snap("sources_builtin", true, content = list)
    @Test @Config(qualifiers = "+nl") fun sourcesDutch() = snap("sources_builtin_nl", false, content = list)
    @Test fun addLight() = snap("ntfy_add", false, content = add)
    @Test fun addDark() = snap("ntfy_add", true, content = add)
    @Test @Config(qualifiers = "+nl") fun addDutch() = snap("ntfy_add_nl", false, content = add)
    @Test fun subscriptionLight() = snap("ntfy_subscription", false, content = subscription)
    @Test fun subscriptionDark() = snap("ntfy_subscription", true, content = subscription)
    @Test @Config(qualifiers = "+nl") fun subscriptionDutch() = snap("ntfy_subscription_nl", false, content = subscription)
    @Test fun healthLight() = snap("source_health", false, content = health)
    @Test fun healthDark() = snap("source_health", true, content = health)
    @Test @Config(qualifiers = "+nl") fun healthDutch() = snap("source_health_nl", false, content = health)

    @Test fun ntfyShowsItsAddRowWithoutSubscriptions() {
        composeRule.setContent { SourcesContent(SourcesUi()) }
        composeRule.onNodeWithTag(NTFY_ADD_TAG).assertExists()
    }

    @Test fun pickedTopicsAndInstantAreThere() {
        composeRule.setContent { add() }
        composeRule.onNodeWithTag(NTFY_TOPIC_TAG + "alerts").assertExists()
    }

    @Test fun theSubscriptionPageHasItsInstantSwitch() {
        composeRule.setContent { subscription() }
        composeRule.onNodeWithTag(NTFY_INSTANT_TAG).assertExists()
    }
}
