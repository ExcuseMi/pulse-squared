package io.github.excusemi.pulsesquared.providers.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenContent
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.providers.builtin.email.EMAIL_ADD_RULE_TAG
import io.github.excusemi.pulsesquared.providers.builtin.email.EMAIL_INSTANT_TAG
import io.github.excusemi.pulsesquared.providers.builtin.email.EMAIL_SAVE_TAG
import io.github.excusemi.pulsesquared.providers.builtin.email.EMAIL_VALUES_TAG
import io.github.excusemi.pulsesquared.providers.builtin.email.EmailAccount
import io.github.excusemi.pulsesquared.providers.builtin.email.EmailAccountContent
import io.github.excusemi.pulsesquared.providers.builtin.email.EmailAccountUi
import io.github.excusemi.pulsesquared.providers.builtin.email.EmailOutcome
import io.github.excusemi.pulsesquared.providers.builtin.email.EmailPreset
import io.github.excusemi.pulsesquared.providers.builtin.email.EmailRule
import io.github.excusemi.pulsesquared.providers.builtin.email.EmailSourceContent
import io.github.excusemi.pulsesquared.providers.builtin.email.EmailSupplier
import io.github.excusemi.pulsesquared.providers.builtin.email.EmailTest
import io.github.excusemi.pulsesquared.providers.builtin.email.ImapFolder
import io.github.excusemi.pulsesquared.providers.builtin.email.RuleKind
import io.github.excusemi.pulsesquared.providers.core.Layer
import io.github.excusemi.pulsesquared.providers.core.Outcome
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import io.github.excusemi.pulsesquared.screenshots.ScreenshotTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Email: the Sources page's Email group (sources, the account row, Add account); a new Gmail account after a test that
 * worked; a saved account with its rules (and a failed test); an "Important senders" source page.
 */
class EmailScreenshotTest : ScreenshotTest() {
    private val t0 = 1_764_684_000_000L
    private val res get() = RuntimeEnvironment.getApplication().resources

    private val senders = EmailRule("r1", RuleKind.SENDERS, values = listOf("boss@example.org", "school.example", "anna@example.org"))
    private val account = EmailAccount("a1", "Work", EmailPreset.GMAIL, "imap.gmail.com", user = "ann@example.org", password = "x", instant = true,
        rules = listOf(EmailRule.inbox(), senders, EmailRule("r2", RuleKind.FOLDER, folder = "Entw&APw-rfe"), EmailRule("r3", RuleKind.SUBJECT, values = listOf("invoice", "alarm"))))
    private val folders = listOf(ImapFolder("INBOX", emptySet(), "/"), ImapFolder("Entw&APw-rfe", emptySet(), "/"), ImapFolder("[Gmail]/All Mail", emptySet(), "/"))

    private fun sources(): SourcesUi {
        val p = EmailSupplier.provider(res, listOf(account))
        return SourcesUi(others = p.sources.map { s ->
            OtherSource(s.key(p.id), s.name, p.name, s.defaultOn, if (s.id == "a1.r1") Outcome(t0, "W1", Layer.SENT_WATCH, "on") else null, providerId = p.id.value)
        }, emailAccounts = listOf("a1" to "Work"))
    }

    private val list = @Composable { SourcesContent(sources()) }

    private val add = @Composable {
        EmailAccountContent(EmailAccountUi(account.copy(name = "", instant = false), isNew = true, test = EmailTest.Ok(folders, idle = true)))
    }

    private val saved = @Composable {
        EmailAccountContent(EmailAccountUi(account, isNew = false, test = EmailTest.Failed(EmailOutcome.AuthFailed("x"))))
    }

    private val source = @Composable {
        val spec = EmailSupplier.spec(res, account, senders, several = false)
        EmailSourceContent(SourcePageUi(spec.name, SourceSetup.defaults(spec, true), outcomes = listOf(Outcome(t0, "W1", Layer.SENT_WATCH, "on"))), spec, account, senders) { note ->
            WhenContent(WhenUi(WhenFeature.SOURCE, WhenChoice(on = true, preset = "not_asleep_driving"), connected = true), gateNote = note)
        }
    }

    @Test fun sourcesLight() = snap("sources_email", false, content = list)
    @Test fun sourcesDark() = snap("sources_email", true, content = list)
    @Test @Config(qualifiers = "+nl") fun sourcesDutch() = snap("sources_email_nl", false, content = list)
    @Test fun addLight() = snap("email_add", false, content = add)
    @Test fun addDark() = snap("email_add", true, content = add)
    @Test @Config(qualifiers = "+nl") fun addDutch() = snap("email_add_nl", false, content = add)
    @Test fun accountLight() = snap("email_account", false, content = saved)
    @Test fun accountDark() = snap("email_account", true, content = saved)
    @Test @Config(qualifiers = "+nl") fun accountDutch() = snap("email_account_nl", false, content = saved)
    @Test fun sourceLight() = snap("email_source", false, content = source)
    @Test fun sourceDark() = snap("email_source", true, content = source)
    @Test @Config(qualifiers = "+nl") fun sourceDutch() = snap("email_source_nl", false, content = source)

    @Test fun emailShowsItsAddRowWithoutAccounts() {
        composeRule.setContent { SourcesContent(SourcesUi()) }
        composeRule.onNodeWithTag(EMAIL_ADD_TAG).assertExists()
    }

    @Test fun theAddPageHasSaveAndInstant() {
        composeRule.setContent { add() }
        composeRule.onNodeWithTag(EMAIL_SAVE_TAG).assertExists()
        composeRule.onNodeWithTag(EMAIL_INSTANT_TAG).assertExists()
    }

    @Test fun theAccountPageOffersTheThreeRules() {
        composeRule.setContent { saved() }
        listOf("senders", "folder", "subject").forEach { composeRule.onNodeWithTag(EMAIL_ADD_RULE_TAG + it).assertExists() }
    }

    @Test fun theSourcePageHasTheSenders() {
        composeRule.setContent { source() }
        composeRule.onNodeWithTag(EMAIL_VALUES_TAG).assertExists()
    }
}
